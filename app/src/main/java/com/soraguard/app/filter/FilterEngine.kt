package com.soraguard.app.filter

import java.io.BufferedReader
import java.util.concurrent.atomic.AtomicReference

data class FilterDecision(
    val blocked: Boolean,
    val whitelisted: Boolean = false,
    val filterName: String? = null,
    val matchedRule: String? = null
)

data class UrlRule(
    val pattern: String,
    val isException: Boolean,
    val filterName: String,
    val rawRule: String,
    val thirdPartyOnly: Boolean = false,
    val firstPartyOnly: Boolean = false,
    val allowedPageDomains: Set<String> = emptySet(),
    val excludedPageDomains: Set<String> = emptySet(),
    val resourceTypes: Set<String> = emptySet()
)

data class RemoveParamRule(
    val domainScope: String?,
    val urlPattern: String?,
    val valueMatch: String? = null,
    val regex: Regex? = null,
    val isException: Boolean = false
)

data class CompiledFilterStats(
    val totalDomainBlockRules: Int = 0,
    val totalDomainAllowRules: Int = 0,
    val totalUrlRules: Int = 0,
    val totalRemoveParamRules: Int = 0,
    val totalCosmeticRules: Int = 0,
    val customRuleCount: Int = 0,
    val activeFilterCount: Int = 0
) {
    val totalActiveRules: Int
        get() = totalDomainBlockRules + totalUrlRules + totalRemoveParamRules + totalCosmeticRules
}

class CompiledFilterSnapshot(
    val filterNames: List<String>,
    val blockedDomains: DomainHashTable,
    val allowedDomains: DomainHashTable,
    val customBlocked: Set<String>,
    val customAllowed: Set<String>,
    val urlRulesByDomain: Map<String, List<UrlRule>>,
    val genericUrlRules: List<UrlRule>,
    val removeParamByExactName: Map<String, List<RemoveParamRule>>,
    val removeParamRegexRules: List<RemoveParamRule>,
    val genericCosmeticSelectors: List<String>,
    val domainCosmeticSelectors: Map<String, List<String>>,
    val domainCosmeticExceptions: Map<String, Set<String>>,
    val domainCssInjections: Map<String, List<String>> = emptyMap(),
    val domainCssInjectionExceptions: Map<String, Set<String>> = emptyMap(),
    val stats: CompiledFilterStats
) {
    companion object {
        fun empty(): CompiledFilterSnapshot = CompiledFilterSnapshot(
            filterNames = emptyList(),
            blockedDomains = DomainHashTable(1024),
            allowedDomains = DomainHashTable(1024),
            customBlocked = emptySet(),
            customAllowed = emptySet(),
            urlRulesByDomain = emptyMap(),
            genericUrlRules = emptyList(),
            removeParamByExactName = emptyMap(),
            removeParamRegexRules = emptyList(),
            genericCosmeticSelectors = emptyList(),
            domainCosmeticSelectors = emptyMap(),
            domainCosmeticExceptions = emptyMap(),
            domainCssInjections = emptyMap(),
            domainCssInjectionExceptions = emptyMap(),
            stats = CompiledFilterStats()
        )
    }
}

class FilterEngine {

    private val snapshotRef = AtomicReference(CompiledFilterSnapshot.empty())

    val stats: CompiledFilterStats
        get() = snapshotRef.get().stats

    fun swapSnapshot(snapshot: CompiledFilterSnapshot) {
        snapshotRef.set(snapshot)
    }

    /**
     * Evaluates a DNS domain query (or CNAME target / HTTPS CONNECT host).
     * Priority: Custom Allow -> Custom Block -> Filter Allow -> Filter Block.
     */
    fun checkDomain(rawDomain: String): FilterDecision {
        val domain = normalizeDomain(rawDomain) ?: return FilterDecision(false)
        val snap = snapshotRef.get()

        if (snap.customAllowed.isNotEmpty()) {
            matchInExactSet(domain, snap.customAllowed)?.let { matched ->
                return FilterDecision(
                    blocked = false,
                    whitelisted = true,
                    filterName = com.soraguard.app.util.tr("Eigene Regeln", "Custom Rules"),
                    matchedRule = "@@||$matched^"
                )
            }
        }

        if (snap.customBlocked.isNotEmpty()) {
            matchInExactSet(domain, snap.customBlocked)?.let { matched ->
                return FilterDecision(
                    blocked = true,
                    filterName = com.soraguard.app.util.tr("Eigene Regeln", "Custom Rules"),
                    matchedRule = "||$matched^"
                )
            }
        }

        // Essential web infrastructure / auth / captcha / consent safeguard
        matchInExactSet(domain, ESSENTIAL_SAFE_DOMAINS)?.let { matched ->
            return FilterDecision(
                blocked = false,
                whitelisted = true,
                filterName = com.soraguard.app.util.tr("Kompatibilitäts-Schutz", "Compatibility Safeguard"),
                matchedRule = "@@||$matched^"
            )
        }

        snap.allowedDomains.matchDomainOrParent(domain)?.let { match ->
            val fname = snap.filterNames.getOrNull(match.filterIndex) ?: com.soraguard.app.util.tr("Ausnahme", "Exception")
            return FilterDecision(
                blocked = false,
                whitelisted = true,
                filterName = fname,
                matchedRule = "@@||${match.matchedDomain}^"
            )
        }

        snap.blockedDomains.matchDomainOrParent(domain)?.let { match ->
            val fname = snap.filterNames.getOrNull(match.filterIndex) ?: com.soraguard.app.util.tr("Filterliste", "Filter list")
            return FilterDecision(
                blocked = true,
                filterName = fname,
                matchedRule = "||${match.matchedDomain}^"
            )
        }

        return FilterDecision(false)
    }

    /**
     * Evaluates a full HTTP/HTTPS URL with proper $domain=, $third-party, and resource-type scoping.
     */
    fun checkUrl(
        url: String,
        hostHeader: String? = null,
        refererHeader: String? = null,
        secFetchDest: String? = null,
        skipDomainCheck: Boolean = false
    ): FilterDecision {
        val lowerUrl = url.lowercase()
        val host = hostHeader?.lowercase()?.trim()?.let { rawHost ->
            if (rawHost.startsWith("[")) rawHost.substring(1).substringBefore(']')
            else rawHost.substringBefore(':')
        }?.takeIf { it.isNotEmpty() }
            ?: extractHostTolerant(url)
            ?: return FilterDecision(false)

        if (!skipDomainCheck) {
            val domainDecision = checkDomain(host)
            if (domainDecision.whitelisted) return domainDecision
            if (domainDecision.blocked) return domainDecision
        }

        val pageHost = refererHeader?.let { ref -> extractHostTolerant(ref) }
        val detectedType = detectResourceType(lowerUrl, secFetchDest)
        val snap = snapshotRef.get()

        var matchedBlock: UrlRule? = null

        // Check domain-scoped URL rules (walking parent domains)
        var start = 0
        while (start < host.length) {
            val suffix = host.substring(start)
            val rules = snap.urlRulesByDomain[suffix]
            if (rules != null) {
                for (r in rules) {
                    if (!ruleOptionsMatch(r, host, pageHost, detectedType)) continue
                    if (matchesWildcard(lowerUrl, r.pattern)) {
                        if (r.isException) {
                            return FilterDecision(
                                blocked = false,
                                whitelisted = true,
                                filterName = r.filterName,
                                matchedRule = r.rawRule
                            )
                        }
                        if (matchedBlock == null) matchedBlock = r
                    }
                }
            }
            val dot = host.indexOf('.', start)
            if (dot < 0 || dot + 1 >= host.length) break
            start = dot + 1
        }

        // Check generic URL path patterns (never block top-level HTML documents or web fonts generically)
        if (detectedType != "document" && detectedType != "font") {
            for (r in snap.genericUrlRules) {
                if (!ruleOptionsMatch(r, host, pageHost, detectedType)) continue
                if (matchesWildcard(lowerUrl, r.pattern)) {
                    if (r.isException) {
                        return FilterDecision(
                            blocked = false,
                            whitelisted = true,
                            filterName = r.filterName,
                            matchedRule = r.rawRule
                        )
                    }
                    if (matchedBlock == null) matchedBlock = r
                }
            }
        }

        return if (matchedBlock != null) {
            FilterDecision(
                blocked = true,
                filterName = matchedBlock.filterName,
                matchedRule = matchedBlock.rawRule
            )
        } else {
            FilterDecision(false)
        }
    }

    private fun ruleOptionsMatch(
        rule: UrlRule,
        requestHost: String,
        pageHost: String?,
        detectedType: String?
    ): Boolean {
        // $third-party / $~third-party check
        if (rule.thirdPartyOnly) {
            if (pageHost == null) return false
            if (areSameSite(requestHost, pageHost)) return false
        }
        if (rule.firstPartyOnly) {
            if (pageHost != null && !areSameSite(requestHost, pageHost)) return false
        }

        // $domain=a.de|b.de / ~c.de check
        if (rule.allowedPageDomains.isNotEmpty()) {
            if (pageHost == null) return false
            if (rule.allowedPageDomains.none { hostMatchesScope(pageHost, it) }) return false
        }
        if (rule.excludedPageDomains.isNotEmpty() && pageHost != null) {
            if (rule.excludedPageDomains.any { hostMatchesScope(pageHost, it) }) return false
        }

        // Resource type check ($script, $image, $stylesheet, $xmlhttprequest, $subdocument, $font)
        if (rule.resourceTypes.isNotEmpty()) {
            if (detectedType == null) return false
            if (detectedType !in rule.resourceTypes) return false
        }
        return true
    }

    private fun detectResourceType(lowerUrl: String, secFetchDest: String?): String? {
        when (secFetchDest?.lowercase()?.trim()) {
            "script", "worker", "sharedworker", "serviceworker" -> return "script"
            "style" -> return "stylesheet"
            "image" -> return "image"
            "font" -> return "font"
            "iframe", "frame", "object", "embed" -> return "subdocument"
            "audio", "video" -> return "media"
            "empty" -> return "xmlhttprequest"
            "document" -> return "document"
        }
        val path = lowerUrl.substringBefore('?').substringBefore('#')
        return when {
            path.endsWith(".js") || path.endsWith(".mjs") -> "script"
            path.endsWith(".css") -> "stylesheet"
            path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
                path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") ||
                path.endsWith(".ico") -> "image"
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf") || path.endsWith(".otf") -> "font"
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".m3u8") -> "media"
            else -> null
        }
    }

    /**
     * Strips tracking query parameters according to AdGuard's $removeparam rules + standard trackers.
     */
    fun stripTrackingParams(url: String): Pair<String, List<String>> {
        val qIdx = url.indexOf('?')
        if (qIdx < 0 || qIdx == url.length - 1) return url to emptyList()

        val hashIdx = url.indexOf('#', qIdx)
        val base = url.substring(0, qIdx)
        val query = if (hashIdx >= 0) url.substring(qIdx + 1, hashIdx) else url.substring(qIdx + 1)
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        if (query.isEmpty()) return url to emptyList()

        val host = extractHostTolerant(url).orEmpty()
        val lowerUrl = url.lowercase()
        val snap = snapshotRef.get()

        val parts = query.split('&')
        val kept = ArrayList<String>(parts.size)
        val removed = mutableListOf<String>()

        for (part in parts) {
            if (part.isEmpty()) continue
            val eqIdx = part.indexOf('=')
            val key = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase()
            val valueLower = if (eqIdx >= 0) part.substring(eqIdx + 1).lowercase() else ""
            val partLower = part.lowercase()
            if (shouldStripParam(key, valueLower, partLower, host, lowerUrl, snap)) {
                removed.add(key)
            } else {
                kept.add(part)
            }
        }

        if (removed.isEmpty()) return url to emptyList()
        val rebuilt = if (kept.isEmpty()) {
            base + fragment
        } else {
            "$base?${kept.joinToString("&")}$fragment"
        }
        return rebuilt to removed
    }

    private fun shouldStripParam(
        paramLower: String,
        valueLower: String,
        partLower: String,
        hostLower: String,
        lowerUrl: String,
        snap: CompiledFilterSnapshot
    ): Boolean {
        // Check explicit @@...$removeparam exceptions first
        var matchedBlock = false
        snap.removeParamByExactName[paramLower]?.let { candidates ->
            for (rule in candidates) {
                if (rule.domainScope != null && !hostMatchesScope(hostLower, rule.domainScope)) continue
                if (rule.urlPattern != null && !matchesWildcard(lowerUrl, rule.urlPattern)) continue
                if (rule.valueMatch != null && rule.valueMatch != valueLower) continue
                if (rule.isException) return false
                matchedBlock = true
            }
        }
        for (rule in snap.removeParamRegexRules) {
            if (rule.domainScope != null && !hostMatchesScope(hostLower, rule.domainScope)) continue
            if (rule.urlPattern != null && !matchesWildcard(lowerUrl, rule.urlPattern)) continue
            if (rule.regex != null && (rule.regex.containsMatchIn(partLower) || rule.regex.containsMatchIn(paramLower))) {
                if (rule.isException) return false
                matchedBlock = true
            }
        }
        if (matchedBlock) return true
        return paramLower in BUILTIN_TRACKING_PARAMS || paramLower.startsWith("utm_")
    }

    data class CosmeticCssResult(val css: String, val selectorCount: Int)

    /**
     * Builds a safe CSS stylesheet for cosmetic element hiding on the given host.
     */
    fun buildCosmeticCss(rawHost: String): CosmeticCssResult? {
        val host = normalizeDomain(rawHost) ?: return null
        val snap = snapshotRef.get()

        val exceptions = mutableSetOf<String>()
        val selectors = LinkedHashSet<String>()
        val cssInjectExceptions = mutableSetOf<String>()
        val cssInjections = LinkedHashSet<String>()

        var start = 0
        while (start < host.length) {
            val suffix = host.substring(start)
            snap.domainCosmeticExceptions[suffix]?.let { exceptions.addAll(it) }
            snap.domainCosmeticSelectors[suffix]?.let { selectors.addAll(it) }
            snap.domainCssInjectionExceptions[suffix]?.let { cssInjectExceptions.addAll(it) }
            snap.domainCssInjections[suffix]?.let { cssInjections.addAll(it) }
            val dot = host.indexOf('.', start)
            if (dot < 0 || dot + 1 >= host.length) break
            start = dot + 1
        }

        var addedGeneric = 0
        for (sel in snap.genericCosmeticSelectors) {
            if (addedGeneric >= 250) break
            if (sel !in exceptions) {
                selectors.add(sel)
                addedGeneric++
            }
        }
        selectors.removeAll(exceptions)
        cssInjections.removeAll(cssInjectExceptions)

        if (selectors.isEmpty() && cssInjections.isEmpty()) return null
        val sb = StringBuilder(selectors.size * 24 + cssInjections.size * 48)
        var count = 0
        if (selectors.isNotEmpty()) {
            var selCount = 0
            for (sel in selectors) {
                if (selCount > 0 && selCount % 25 == 0) {
                    sb.append("{display:none!important;}\n")
                } else if (selCount > 0) {
                    sb.append(',')
                }
                sb.append(sel)
                selCount++
                count++
            }
            sb.append("{display:none!important;}")
        }
        if (cssInjections.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            for (rule in cssInjections) {
                sb.append(rule).append('\n')
                count++
            }
        }
        return CosmeticCssResult(sb.toString(), count)
    }

    class SnapshotBuilder(initialDomainCapacity: Int = 1 shl 19) {
        private val filterNames = mutableListOf<String>()
        private val blockedDomains = DomainHashTable(initialDomainCapacity)
        private val allowedDomains = DomainHashTable(1 shl 12)
        private val customBlocked = HashSet<String>()
        private val customAllowed = HashSet<String>()
        private val urlRulesByDomain = HashMap<String, MutableList<UrlRule>>()
        private val genericUrlRules = ArrayList<UrlRule>()
        private val removeParamByExactName = HashMap<String, MutableList<RemoveParamRule>>()
        private val removeParamRegexRules = ArrayList<RemoveParamRule>()
        private var removeParamTotalCount = 0
        private val genericCosmetic = LinkedHashSet<String>()
        private val domainCosmetic = HashMap<String, MutableList<String>>()
        private val domainCosmeticExc = HashMap<String, MutableSet<String>>()
        private val domainCssInject = HashMap<String, MutableList<String>>()
        private val domainCssInjectExc = HashMap<String, MutableSet<String>>()

        private var urlRuleCount = 0
        private var cosmeticCount = 0
        private var cssInjectCount = 0
        private var customRuleCount = 0

        fun addFilterStream(
            filterName: String,
            reader: BufferedReader,
            allowDnsDomainBlocking: Boolean = true,
            allowGenericCosmeticOverride: Boolean? = null
        ): Int {
            val filterIdx = filterNames.size.coerceAtMost(126).toByte()
            filterNames.add(filterName)
            val allowGenericCosmetic = allowGenericCosmeticOverride ?: (
                !filterName.contains("Belästigungen", ignoreCase = true) &&
                    !filterName.contains("Annoyances", ignoreCase = true) &&
                    !filterName.contains("Cookie", ignoreCase = true) &&
                    !filterName.contains("Popup", ignoreCase = true)
                )
            var ruleCount = 0
            reader.forEachLine { rawLine ->
                if (parseLine(
                        rawLine = rawLine,
                        filterName = filterName,
                        filterIdx = filterIdx,
                        isCustom = false,
                        allowGenericCosmetic = allowGenericCosmetic,
                        allowDnsDomainBlocking = allowDnsDomainBlocking
                    )
                ) {
                    ruleCount++
                }
            }
            return ruleCount
        }

        fun addCustomRules(customRulesText: String) {
            if (customRulesText.isBlank()) return
            val customLabel = com.soraguard.app.util.tr("Eigene Regeln", "Custom Rules")
            val filterIdx = filterNames.size.coerceAtMost(126).toByte()
            filterNames.add(customLabel)
            customRulesText.lineSequence().forEach { line ->
                if (parseLine(
                        rawLine = line,
                        filterName = customLabel,
                        filterIdx = filterIdx,
                        isCustom = true,
                        allowGenericCosmetic = true,
                        allowDnsDomainBlocking = true
                    )
                ) {
                    customRuleCount++
                }
            }
        }

        fun build(): CompiledFilterSnapshot {
            val hasCustom = customRuleCount > 0 || customBlocked.isNotEmpty() || customAllowed.isNotEmpty()
            return CompiledFilterSnapshot(
                filterNames = filterNames.toList(),
                blockedDomains = blockedDomains,
                allowedDomains = allowedDomains,
                customBlocked = customBlocked,
                customAllowed = customAllowed,
                urlRulesByDomain = urlRulesByDomain,
                genericUrlRules = genericUrlRules,
                removeParamByExactName = removeParamByExactName,
                removeParamRegexRules = removeParamRegexRules,
                genericCosmeticSelectors = genericCosmetic.toList(),
                domainCosmeticSelectors = domainCosmetic,
                domainCosmeticExceptions = domainCosmeticExc,
                domainCssInjections = domainCssInject,
                domainCssInjectionExceptions = domainCssInjectExc,
                stats = CompiledFilterStats(
                    totalDomainBlockRules = blockedDomains.count + customBlocked.size,
                    totalDomainAllowRules = allowedDomains.count + customAllowed.size,
                    totalUrlRules = urlRuleCount,
                    totalRemoveParamRules = removeParamTotalCount,
                    totalCosmeticRules = cosmeticCount + cssInjectCount,
                    customRuleCount = customRuleCount,
                    activeFilterCount = (filterNames.size - if (hasCustom) 1 else 0).coerceAtLeast(0)
                )
            )
        }

        private data class ParsedOptions(
            val isPureDnsSafe: Boolean,
            val supportedForUrl: Boolean,
            val thirdPartyOnly: Boolean = false,
            val firstPartyOnly: Boolean = false,
            val allowedPageDomains: Set<String> = emptySet(),
            val excludedPageDomains: Set<String> = emptySet(),
            val resourceTypes: Set<String> = emptySet()
        )

        private fun parseOptions(optionsPart: String): ParsedOptions {
            if (optionsPart.isEmpty()) {
                return ParsedOptions(isPureDnsSafe = true, supportedForUrl = true)
            }
            var pureDns = true
            var thirdParty = false
            var firstParty = false
            val allowedDoms = mutableSetOf<String>()
            val excludedDoms = mutableSetOf<String>()
            val resTypes = mutableSetOf<String>()

            for (rawTok in optionsPart.split(',')) {
                val tok = rawTok.trim().lowercase()
                if (tok.isEmpty()) continue
                when {
                    tok == "important" || tok == "all" -> Unit
                    tok == "document" -> {
                        pureDns = false
                        resTypes.add("document")
                    }
                    tok == "third-party" || tok == "3p" -> {
                        pureDns = false
                        thirdParty = true
                    }
                    tok == "~third-party" || tok == "1p" || tok == "~3p" -> {
                        pureDns = false
                        firstParty = true
                    }
                    tok == "script" || tok == "image" || tok == "stylesheet" ||
                        tok == "font" || tok == "media" || tok == "subdocument" -> {
                        pureDns = false
                        resTypes.add(tok)
                    }
                    tok == "xmlhttprequest" || tok == "xhr" -> {
                        pureDns = false
                        resTypes.add("xmlhttprequest")
                    }
                    tok == "frame" -> {
                        pureDns = false
                        resTypes.add("subdocument")
                    }
                    tok.startsWith("domain=") -> {
                        pureDns = false
                        val domList = tok.removePrefix("domain=").split('|')
                        for (d in domList) {
                            val clean = d.trim()
                            if (clean.isEmpty() || clean.contains('*')) {
                                // Wildcard TLD domain scopes (e.g. foo.*) -> skip rule to avoid false positives
                                return ParsedOptions(isPureDnsSafe = false, supportedForUrl = false)
                            }
                            if (clean.startsWith('~')) {
                                normalizeDomain(clean.substring(1))?.let { excludedDoms.add(it) }
                            } else {
                                normalizeDomain(clean)?.let { allowedDoms.add(it) }
                            }
                        }
                    }
                    else -> {
                        // Any unknown / special modifier (badfilter, replace, redirect, csp, app, popup,
                        // ping, websocket, header, cookie, permissions, ~script, etc.) -> skip cleanly!
                        return ParsedOptions(isPureDnsSafe = false, supportedForUrl = false)
                    }
                }
            }
            return ParsedOptions(
                isPureDnsSafe = pureDns,
                supportedForUrl = true,
                thirdPartyOnly = thirdParty,
                firstPartyOnly = firstParty,
                allowedPageDomains = allowedDoms,
                excludedPageDomains = excludedDoms,
                resourceTypes = resTypes
            )
        }

        private fun parseLine(
            rawLine: String,
            filterName: String,
            filterIdx: Byte,
            isCustom: Boolean,
            allowGenericCosmetic: Boolean,
            allowDnsDomainBlocking: Boolean
        ): Boolean {
            val line = rawLine.trim()
            if (line.isEmpty()) return false
            val first = line[0]
            if (first == '!' || first == '[') return false

            // Fast early-exit for browser-extension-only scriptlets/HTML filters/extended-CSS
            if (line.contains("#%#") || line.contains("#?#") || line.contains("$$")) {
                return false
            }

            // Domain-scoped AdGuard CSS injection rules (#$# / #@$#) — unlocks scroll-locks & overlays safely
            val cssInjectExcIdx = line.indexOf("#@$#")
            if (cssInjectExcIdx > 0) {
                return parseCssInjection(line, cssInjectExcIdx, isException = true)
            }
            val cssInjectIdx = line.indexOf("#$#")
            if (cssInjectIdx > 0) {
                return parseCssInjection(line, cssInjectIdx, isException = false)
            }
            if (cssInjectIdx == 0 || cssInjectExcIdx == 0) return false

            val cosmeticExcIdx = line.indexOf("#@#")
            if (cosmeticExcIdx >= 0) {
                return parseCosmetic(line, cosmeticExcIdx, isException = true, allowGenericCosmetic)
            }
            val cosmeticIdx = line.indexOf("##")
            if (cosmeticIdx >= 0) {
                return parseCosmetic(line, cosmeticIdx, isException = false, allowGenericCosmetic)
            }
            if (first == '#') return false

            // Skip raw regex rules (/.*/$...) before allocating option splits
            if (first == '/' && line.length > 2 && line.indexOf('/', 1) > 1 && line.contains('$')) {
                return false
            }

            // Hosts file format: "0.0.0.0 domain.com [domain2.com] [# comment]"
            if (line.startsWith("0.0.0.0 ") || line.startsWith("0.0.0.0\t") ||
                line.startsWith("127.0.0.1 ") || line.startsWith("127.0.0.1\t")
            ) {
                val withoutComment = line.substringBefore('#').trim()
                val tokens = withoutComment.split(' ', '\t').filter { it.isNotEmpty() }
                if (tokens.size < 2) return false
                var addedAny = false
                for (idx in 1 until tokens.size) {
                    val domain = normalizeDomain(tokens[idx]) ?: continue
                    if (domain == "localhost" || domain == "localhost.localdomain") continue
                    if (isCustom) customBlocked.add(domain) else blockedDomains.put(domain, filterIdx)
                    addedAny = true
                }
                return addedAny
            }

            val isException = line.startsWith("@@")
            val body = if (isException) line.substring(2) else line
            val dollarIdx = findOptionsDollarIndex(body)
            val patternPart = if (dollarIdx >= 0) body.substring(0, dollarIdx) else body
            val optionsPart = if (dollarIdx >= 0) body.substring(dollarIdx + 1) else ""

            if (optionsPart.contains("removeparam=", ignoreCase = true)) {
                return parseRemoveParam(patternPart, optionsPart, isException)
            }

            val opts = parseOptions(optionsPart)

            // AdGuard / ABP domain anchor: ||example.com^ or ||example.com/path
            if (patternPart.startsWith("||")) {
                val after = patternPart.substring(2)
                val pureDomainCandidate = when {
                    after.endsWith("^") && !after.contains('/') && !after.contains('*') ->
                        after.substring(0, after.length - 1)
                    !after.contains('/') && !after.contains('*') && !after.contains('^') ->
                        after
                    else -> null
                }

                if (pureDomainCandidate != null && opts.isPureDnsSafe) {
                    val domain = normalizeDomain(pureDomainCandidate) ?: return false
                    if (isCustom) {
                        if (isException) customAllowed.add(domain) else customBlocked.add(domain)
                        return true
                    }
                    if (isException) {
                        allowedDomains.put(domain, filterIdx)
                        return true
                    }
                    if (allowDnsDomainBlocking) {
                        blockedDomains.put(domain, filterIdx)
                        return true
                    }
                    // Browser-only list (Base/Mobile/Tracking/Annoyances): do NOT dump raw domains
                    // into system-wide DNS where browser surrogates/redirects cannot run.
                    return false
                }

                // URL / scoped rule for HTTP/HTTPS proxy & WebView
                if (!opts.supportedForUrl) return false
                // Require either an actual path '/' OR an explicit scoping option ($domain= / $third-party / resource type)
                val hasPath = after.contains('/')
                val hasScopeConstraint = opts.thirdPartyOnly || opts.allowedPageDomains.isNotEmpty() || opts.resourceTypes.isNotEmpty()
                if (!hasPath && !hasScopeConstraint) return false

                val hostEnd = after.indexOfFirst { it == '/' || it == '^' || it == '*' || it == ':' }
                val hostPart = if (hostEnd > 0) after.substring(0, hostEnd) else after
                val scopeDomain = normalizeDomain(hostPart) ?: return false
                val cleanPattern = after.lowercase()
                if (cleanPattern.length >= 4 && urlRuleCount < MAX_URL_RULES) {
                    val rule = UrlRule(
                        pattern = cleanPattern,
                        isException = isException,
                        filterName = filterName,
                        rawRule = line,
                        thirdPartyOnly = opts.thirdPartyOnly,
                        firstPartyOnly = opts.firstPartyOnly,
                        allowedPageDomains = opts.allowedPageDomains,
                        excludedPageDomains = opts.excludedPageDomains,
                        resourceTypes = opts.resourceTypes
                    )
                    urlRulesByDomain.getOrPut(scopeDomain) { ArrayList(2) }.add(rule)
                    urlRuleCount++
                    return true
                }
                return false
            }

            // Plain domain line (OISD / hosts-only lists)
            if (!patternPart.contains('/') && !patternPart.contains('|') && optionsPart.isEmpty()) {
                val clean = patternPart.removePrefix("*.").removeSuffix("^")
                val domain = normalizeDomain(clean)
                if (domain != null) {
                    if (isCustom) {
                        if (isException) customAllowed.add(domain) else customBlocked.add(domain)
                        return true
                    }
                    if (isException) {
                        allowedDomains.put(domain, filterIdx)
                        return true
                    }
                    if (allowDnsDomainBlocking) {
                        blockedDomains.put(domain, filterIdx)
                        return true
                    }
                    return false
                }
            }

            // Generic URL substring/path pattern (e.g. /pagead/js/, /doubleclick/)
            if (opts.supportedForUrl &&
                patternPart.startsWith("/") &&
                !patternPart.endsWith("/") &&
                !patternPart.startsWith("/*") &&
                !patternPart.startsWith("//") &&
                !looksLikeRegex(patternPart) &&
                patternPart.length >= 8 &&
                genericUrlRules.size < MAX_GENERIC_URL_RULES
            ) {
                val clean = patternPart.lowercase()
                genericUrlRules.add(
                    UrlRule(
                        pattern = clean,
                        isException = isException,
                        filterName = filterName,
                        rawRule = line,
                        thirdPartyOnly = opts.thirdPartyOnly,
                        firstPartyOnly = opts.firstPartyOnly,
                        allowedPageDomains = opts.allowedPageDomains,
                        excludedPageDomains = opts.excludedPageDomains,
                        resourceTypes = opts.resourceTypes
                    )
                )
                urlRuleCount++
                return true
            }

            return false
        }

        private fun looksLikeRegex(pattern: String): Boolean {
            return pattern.contains('\\') ||
                pattern.contains('(') ||
                pattern.contains(')') ||
                pattern.contains('[') ||
                pattern.contains(']') ||
                pattern.contains('{')
        }

        private fun findOptionsDollarIndex(body: String): Int {
            val rpIdx = body.indexOf("\$removeparam=", ignoreCase = true)
            if (rpIdx >= 0) return rpIdx
            // Scan backwards skipping escaped \$ or regex literals inside removeparam=/.../
            for (i in body.length - 1 downTo 1) {
                if (body[i] == '$' && body[i - 1] != '\\') {
                    return i
                }
            }
            return -1
        }

        private fun parseCosmetic(
            line: String,
            sepIdx: Int,
            isException: Boolean,
            allowGenericCosmetic: Boolean
        ): Boolean {
            val sepLen = if (isException) 3 else 2
            val domainsStr = line.substring(0, sepIdx).trim()
            val selector = line.substring(sepIdx + sepLen).trim()
            if (selector.isEmpty() || selector.length > 220) return false
            val lower = selector.lowercase()
            if (lower.contains('<') ||
                lower.contains(';') ||
                lower.contains('{') ||
                lower.contains('}') ||
                lower.contains("url(") ||
                lower.contains("@import") ||
                lower.contains("expression(") ||
                lower.contains("javascript:") ||
                lower.contains("behavior:") ||
                lower.contains("-moz-binding") ||
                lower.contains(":-abp-") ||
                lower.contains(":has-text(") ||
                lower.contains(":matches-css") ||
                lower.contains(":upward(") ||
                lower.contains(":xpath(") ||
                lower.contains(":remove(")
            ) {
                return false
            }

            if (domainsStr.isEmpty()) {
                if (!isException && allowGenericCosmetic && genericCosmetic.size < MAX_GENERIC_COSMETIC) {
                    genericCosmetic.add(selector)
                    cosmeticCount++
                    return true
                }
                return false
            }

            var added = false
            for (rawDom in domainsStr.split(',')) {
                val trimmed = rawDom.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith('~')) {
                    val excDom = normalizeDomain(trimmed.substring(1)) ?: continue
                    if (!isException) {
                        domainCosmeticExc.getOrPut(excDom) { HashSet() }.add(selector)
                    }
                    continue
                }
                val dom = normalizeDomain(trimmed) ?: continue
                if (isException) {
                    domainCosmeticExc.getOrPut(dom) { HashSet() }.add(selector)
                    added = true
                } else if (cosmeticCount < MAX_DOMAIN_COSMETIC) {
                    domainCosmetic.getOrPut(dom) { ArrayList(2) }.add(selector)
                    cosmeticCount++
                    added = true
                }
            }
            return added
        }

        /**
         * Parses domain-scoped AdGuard CSS-injection rules (e.g. `site.de#$#body { overflow: auto !important; }`)
         * strictly validated as pure CSS with zero HTML tags, zero external URLs, and zero script constructs.
         */
        private fun parseCssInjection(line: String, sepIdx: Int, isException: Boolean): Boolean {
            val sepLen = if (isException) 4 else 3
            val domainsStr = line.substring(0, sepIdx).trim()
            if (domainsStr.isEmpty()) return false // Never inject unscoped global CSS rules
            val cssRule = line.substring(sepIdx + sepLen).trim()
            if (cssRule.length < 5 || cssRule.length > 320) return false
            val openBrace = cssRule.indexOf('{')
            val closeBrace = cssRule.lastIndexOf('}')
            if (openBrace <= 0 || closeBrace <= openBrace + 1 || closeBrace != cssRule.length - 1) return false

            val lower = cssRule.lowercase()
            if (lower.contains('<') ||
                lower.contains("url(") ||
                lower.contains("@import") ||
                lower.contains("expression(") ||
                lower.contains("javascript:") ||
                lower.contains("behavior:") ||
                lower.contains("-moz-binding") ||
                lower.contains(":-abp-") ||
                lower.contains(":has-text(") ||
                lower.contains(":matches-css") ||
                lower.contains(":upward(") ||
                lower.contains(":xpath(") ||
                lower.contains(":remove(")
            ) {
                return false
            }

            var added = false
            for (rawDom in domainsStr.split(',')) {
                val trimmed = rawDom.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith('~')) {
                    val excDom = normalizeDomain(trimmed.substring(1)) ?: continue
                    if (!isException) {
                        domainCssInjectExc.getOrPut(excDom) { HashSet() }.add(cssRule)
                    }
                    continue
                }
                val dom = normalizeDomain(trimmed) ?: continue
                if (isException) {
                    domainCssInjectExc.getOrPut(dom) { HashSet() }.add(cssRule)
                    added = true
                } else if (cssInjectCount < MAX_DOMAIN_CSS_INJECTIONS) {
                    domainCssInject.getOrPut(dom) { ArrayList(2) }.add(cssRule)
                    cssInjectCount++
                    added = true
                }
            }
            return added
        }

        private fun parseRemoveParam(patternPart: String, optionsPart: String, isException: Boolean): Boolean {
            val optTokens = optionsPart.split(',').map { it.trim() }
            if (optTokens.any { it.startsWith("domain=", true) || it.startsWith("~", true) }) {
                return false
            }

            var domainScope: String? = null
            var urlPattern: String? = null
            val pat = patternPart.trim()
            when {
                pat.isEmpty() || pat == "*" -> Unit
                pat.startsWith("||") -> {
                    val after = pat.substring(2)
                    val hostEnd = after.indexOfFirst { it == '/' || it == '^' || it == '*' || it == '?' }
                    val hostCandidate = if (hostEnd > 0) after.substring(0, hostEnd) else after
                    domainScope = normalizeDomain(hostCandidate) ?: return false
                    val rest = if (hostEnd > 0) after.substring(hostEnd).lowercase() else ""
                    if (rest.isNotEmpty() && rest != "/" && rest != "^") {
                        urlPattern = (domainScope + rest).lowercase()
                    }
                }
                else -> {
                    val cleaned = pat.lowercase()
                    if (cleaned.length < 3 || looksLikeRegex(cleaned)) return false
                    urlPattern = cleaned
                }
            }

            val token = optTokens
                .firstOrNull { it.startsWith("removeparam=", ignoreCase = true) }
                ?.substringAfter('=')
                ?.trim()
                ?: return false
            if (token.isEmpty() || token.startsWith("~")) return false

            if (token.startsWith("/") && token.endsWith("/") && token.length > 2) {
                val regexStr = token.substring(1, token.length - 1)
                val compiled = runCatching { Regex(regexStr, RegexOption.IGNORE_CASE) }.getOrNull()
                    ?: return false
                removeParamRegexRules.add(RemoveParamRule(domainScope, urlPattern, null, compiled, isException))
                removeParamTotalCount++
                return true
            }

            val eqIdx = token.indexOf('=')
            val paramName = (if (eqIdx >= 0) token.substring(0, eqIdx) else token).lowercase()
            val valueMatch = if (eqIdx >= 0) token.substring(eqIdx + 1).lowercase().takeIf { it.isNotEmpty() } else null
            if (paramName.isEmpty()) return false
            if (!isException && domainScope == null && urlPattern == null) {
                if (paramName.length < 3 || paramName in PROTECTED_GLOBAL_PARAMS) return false
            }
            removeParamByExactName.getOrPut(paramName) { ArrayList(2) }
                .add(RemoveParamRule(domainScope, urlPattern, valueMatch, null, isException))
            removeParamTotalCount++
            return true
        }
    }

    companion object {
        private const val MAX_URL_RULES = 45_000
        private const val MAX_GENERIC_URL_RULES = 4_000
        private const val MAX_GENERIC_COSMETIC = 1_500
        private const val MAX_DOMAIN_COSMETIC = 90_000
        private const val MAX_DOMAIN_CSS_INJECTIONS = 40_000

        private val MULTI_PART_TLDS = setOf("co.uk", "org.uk", "com.au", "co.jp", "com.br", "co.de")

        /**
         * Fast pre-filter used while caching downloaded filter lists so browser-extension scriptlets,
         * extended CSS, and massive unsupported bare-domain pixel lines don't bloat disk or startup scan.
         */
        fun isPotentiallySupportedLine(rawLine: String, allowDnsDomainBlocking: Boolean): Boolean {
            val line = rawLine.trim()
            if (line.isEmpty()) return false
            val first = line[0]
            if (first == '!' || first == '[') return false
            if (line.contains("#%#") || line.contains("#?#") || line.contains("$$")) return false
            if (line.contains("##") || line.contains("#@#") || line.contains("#$#") || line.contains("#@$#")) {
                return true
            }
            if (first == '#') return false
            if (first == '/' && line.length > 2 && line.indexOf('/', 1) > 1 && line.contains('$')) return false
            if (line.startsWith("0.0.0.0 ") || line.startsWith("0.0.0.0\t") ||
                line.startsWith("127.0.0.1 ") || line.startsWith("127.0.0.1\t")
            ) return true
            if (line.startsWith("@@") || line.contains("removeparam=", ignoreCase = true)) return true
            if (line.startsWith("||")) {
                if (allowDnsDomainBlocking) return true
                // For browser-only lists, skip pure ||domain^ lines (already compiled into AdGuard DNS)
                val after = line.substring(2)
                val isPureDomain = !after.contains('/') && !after.contains('*') && !after.contains('$')
                return !isPureDomain
            }
            if (line.startsWith("/")) return true
            // Skip bare "email.example.com$image" lines (365k+ in AdGuard Tracking) which lack "||" and "/"
            if (line.contains('$') && !line.contains('/')) return false
            return allowDnsDomainBlocking
        }

        private val BUILTIN_TRACKING_PARAMS = setOf(
            "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
            "mc_cid", "mc_eid", "igshid", "igsh", "si", "ref_src", "ref_url",
            "spm", "wickedid", "oly_anon_id", "oly_enc_id", "_hsenc", "_hsmi",
            "vero_id", "mkt_tok", "wt_mc", "xtor", "icid", "ncid"
        )

        private val PROTECTED_GLOBAL_PARAMS = setOf(
            "id", "v", "q", "k", "p", "s", "c", "t", "pid", "var", "from", "flow", "form",
            "code", "state", "token", "goto", "redirect", "redirect_uri", "return", "returnurl",
            "callback", "next", "lang", "locale", "page", "sort", "filter", "key", "auth",
            "session", "nonce", "client_id", "scope", "response_type", "ref", "source", "type"
        )

        // Critical web infrastructure, auth, captcha, payment & CMP domains that must not break sites
        val ESSENTIAL_SAFE_DOMAINS = setOf(
            "gstatic.com",
            "googleapis.com",
            "fonts.googleapis.com",
            "fonts.gstatic.com",
            "accounts.google.com",
            "mtalk.google.com",
            "fcm.googleapis.com",
            "g.whatsapp.net",
            "chat.cdn.whatsapp.net",
            "mmg.whatsapp.net",
            "login.microsoftonline.com",
            "appleid.apple.com",
            "recaptcha.net",
            "hcaptcha.com",
            "challenges.cloudflare.com",
            "cdn.jsdelivr.net",
            "cdnjs.cloudflare.com",
            "code.jquery.com",
            "unpkg.com",
            "paypal.com",
            "stripe.com",
            "klarna.com",
            "cdn.cookielaw.org",
            "app.usercentrics.eu",
            "web.cmp.usercentrics.eu",
            "cdn.privacy-mgmt.com",
            "sdk.privacy-center.org",
            "consent.cookiebot.com",
            "cdn.consentmanager.net",
            "cmp.osano.com",
            "consent.trustarc.com",
            // OS Connectivity Checks & Hotel / ICE Train Captive Portals
            "connectivitycheck.gstatic.com",
            "connectivitycheck.android.com",
            "clients3.google.com",
            "captive.apple.com",
            "detectportal.firefox.com",
            "wifi.bahn.de",
            "portal.wifionice.de"
        )

        /**
         * Tolerant URL host extractor that handles unencoded real-world query characters
         * (|, {, }, ^, [, ], spaces) where strict java.net.URI throws URISyntaxException.
         */
        fun extractHostTolerant(rawUrl: String): String? {
            val s = rawUrl.trim()
            if (s.isEmpty()) return null
            val schemeEnd = s.indexOf("://")
            val afterScheme = if (schemeEnd >= 0) s.substring(schemeEnd + 3) else return null
            var end = afterScheme.length
            for (i in afterScheme.indices) {
                val c = afterScheme[i]
                if (c == '/' || c == '?' || c == '#') {
                    end = i
                    break
                }
            }
            var authority = afterScheme.substring(0, end)
            val atIdx = authority.lastIndexOf('@')
            if (atIdx >= 0) authority = authority.substring(atIdx + 1)
            val host = if (authority.startsWith("[")) {
                val close = authority.indexOf(']')
                if (close > 1) authority.substring(1, close) else return null
            } else {
                authority.substringBefore(':')
            }
            return host.trim().lowercase().takeIf { it.isNotEmpty() }
        }

        fun normalizeDomain(raw: String): String? {
            var s = raw.trim().lowercase()
            if (s.endsWith('.')) s = s.dropLast(1)
            if (s.length < 3 || s.length > 253) return null
            if (!s.contains('.')) return null
            for (i in s.indices) {
                val c = s[i]
                val ok = (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '.' || c == '_'
                if (!ok) return null
            }
            if (s.startsWith('.') || s.startsWith('-') || s.contains("..")) return null
            return s
        }

        fun areSameSite(hostA: String, hostB: String): Boolean {
            val a = registrableDomain(hostA)
            val b = registrableDomain(hostB)
            return a.equals(b, ignoreCase = true)
        }

        private fun registrableDomain(host: String): String {
            val clean = host.lowercase().trimEnd('.')
            val parts = clean.split('.')
            if (parts.size <= 2) return clean
            val last2 = "${parts[parts.size - 2]}.${parts.last()}"
            return if (last2 in MULTI_PART_TLDS) {
                "${parts[parts.size - 3]}.$last2"
            } else {
                last2
            }
        }

        private fun matchInExactSet(domain: String, set: Set<String>): String? {
            if (set.isEmpty()) return null
            var start = 0
            while (start < domain.length) {
                val candidate = if (start == 0) domain else domain.substring(start)
                if (candidate in set) return candidate
                val dot = domain.indexOf('.', start)
                if (dot < 0 || dot + 1 >= domain.length) break
                start = dot + 1
            }
            return null
        }

        private fun hostMatchesScope(host: String, scope: String): Boolean {
            return host == scope || host.endsWith(".$scope")
        }

        private fun isSeparatorChar(c: Char): Boolean {
            return !(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-' || c == '.' || c == '%')
        }

        fun matchesWildcard(text: String, pattern: String): Boolean {
            if (!pattern.contains('*') && !pattern.contains('^')) {
                return text.contains(pattern)
            }
            val segments = pattern.split('*')
            var pos = 0
            for (seg in segments) {
                if (seg.isEmpty()) continue
                val found = findSegmentWithSeparators(text, seg, pos)
                if (found < 0) return false
                pos = found
            }
            return true
        }

        private fun findSegmentWithSeparators(text: String, seg: String, startPos: Int): Int {
            if (!seg.contains('^')) {
                val idx = text.indexOf(seg, startPos)
                return if (idx < 0) -1 else idx + seg.length
            }
            val tLen = text.length
            val sLen = seg.length
            var start = startPos
            while (start <= tLen) {
                var ti = start
                var si = 0
                var matched = true
                while (si < sLen) {
                    val sc = seg[si]
                    if (sc == '^') {
                        if (ti == tLen) {
                            si++
                            continue
                        }
                        if (isSeparatorChar(text[ti])) {
                            ti++
                            si++
                            continue
                        }
                        matched = false
                        break
                    } else {
                        if (ti >= tLen || text[ti] != sc) {
                            matched = false
                            break
                        }
                        ti++
                        si++
                    }
                }
                if (matched) return ti
                if (start == tLen) break
                start++
            }
            return -1
        }
    }
}
