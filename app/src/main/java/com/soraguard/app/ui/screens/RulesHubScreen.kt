package com.soraguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.data.FilterSubscriptionEntity
import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.filter.CompiledFilterStats
import com.soraguard.app.filter.FilterCatalog
import com.soraguard.app.filter.FilterDecision
import com.soraguard.app.ui.AppFirewallMode
import com.soraguard.app.ui.InstalledAppInfo
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraHairline
import com.soraguard.app.ui.theme.SoraPanel
import com.soraguard.app.ui.theme.SoraScreenHeader
import com.soraguard.app.ui.theme.SoraSectionHeader
import com.soraguard.app.ui.theme.SoraSegmentedControl
import com.soraguard.app.ui.theme.SoraSwitch
import com.soraguard.app.ui.theme.SoraToggleRow
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.util.L10n
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Unified "Regeln" Hub combining:
 * 0 = Filterlisten & Schutzmodule (CNAME, Stealth, HTTPS-Proxy, SafeSearch & Filter lists)
 * 1 = Apps (Per-app Firewall)
 * 2 = Eigene (Rule Tester & Custom AdGuard Rules)
 */
@Composable
fun RulesHubScreen(
    settings: SoraGuardSettings,
    caInstalledInSystem: Boolean,
    filters: List<FilterSubscriptionEntity>,
    compiledStats: CompiledFilterStats,
    isLoadingFilters: Boolean,
    installedApps: List<InstalledAppInfo>,
    isLoadingApps: Boolean,
    isTv: Boolean = false,
    onEnsureAppsLoaded: () -> Unit,
    onSetAppMode: (String, AppFirewallMode) -> Unit,
    onToggleCname: (Boolean) -> Unit,
    onToggleHttpsProxy: (Boolean) -> Unit,
    onToggleStealth: (Boolean) -> Unit,
    onToggleSafeSearch: (Boolean) -> Unit,
    onOpenHttpsSetup: () -> Unit,
    onToggleFilter: (String, Boolean) -> Unit,
    onUpdateAllNow: () -> Unit,
    onAddCustomFilter: (String, String) -> Unit,
    onDeleteCustomFilter: (String) -> Unit,
    onSaveCustomRules: (String) -> Unit,
    onTestRule: (String) -> Pair<FilterDecision, Pair<String, List<String>>>
) {
    var activeSegment by rememberSaveable { mutableIntStateOf(0) } // 0=Filterlisten, 1=Apps, 2=Eigene
    var showAddDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        SoraScreenHeader(
            title = ctr("Regeln", "Rules"),
            trailing = if (activeSegment == 0) {
                {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = { showAddDialog = true })
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = ctr("Liste hinzufügen", "Add list"),
                                tint = SoraGuardColors.Cyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = ctr("Liste", "List"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            } else {
                null
            }
        )

        SoraSegmentedControl(
            options = listOf(
                ctr("Filterlisten", "Filter lists"),
                "Apps",
                ctr("Eigene", "Custom")
            ),
            selectedIndex = activeSegment.coerceIn(0, 2),
            onSelect = { activeSegment = it },
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp)
        )

        Spacer(Modifier.height(10.dp))

        when (activeSegment) {
            0 -> RulesListsAndModulesTab(
                settings = settings,
                caInstalledInSystem = caInstalledInSystem,
                filters = filters,
                compiledStats = compiledStats,
                isLoading = isLoadingFilters,
                isTv = isTv,
                onToggleCname = onToggleCname,
                onToggleHttpsProxy = onToggleHttpsProxy,
                onToggleStealth = onToggleStealth,
                onToggleSafeSearch = onToggleSafeSearch,
                onOpenHttpsSetup = onOpenHttpsSetup,
                onToggleFilter = onToggleFilter,
                onUpdateAllNow = onUpdateAllNow,
                onDeleteCustomFilter = onDeleteCustomFilter
            )

            1 -> AppsScreen(
                apps = installedApps,
                isLoading = isLoadingApps,
                bypassedApps = settings.bypassedApps,
                blockedApps = settings.blockedApps,
                onEnsureLoaded = onEnsureAppsLoaded,
                onSetMode = onSetAppMode
            )

            2 -> RulesCustomAndTesterTab(
                customRules = settings.customRules,
                onSaveCustomRules = onSaveCustomRules,
                onTestRule = onTestRule
            )
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(ctr("Eigene Filterliste hinzufügen", "Add custom filter list")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        ctr("Unterstützt AdGuard-, ABP-, uBlock- und Hosts-Listen (.txt).", "Supports AdGuard, ABP, uBlock and hosts lists (.txt)."),
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(ctr("Filter-URL (https://…)", "Filter URL (https://…)"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                val trimmedUrl = url.trim()
                val validHttpsUrl = trimmedUrl.startsWith("https://", ignoreCase = true) && trimmedUrl.length > 10
                Button(
                    enabled = validHttpsUrl,
                    onClick = {
                        onAddCustomFilter(name, trimmedUrl)
                        showAddDialog = false
                    }
                ) {
                    Text(ctr("Laden & aktivieren", "Download & enable"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text(ctr("Abbrechen", "Cancel")) }
            }
        )
    }
}

@Composable
private fun RulesListsAndModulesTab(
    settings: SoraGuardSettings,
    caInstalledInSystem: Boolean,
    filters: List<FilterSubscriptionEntity>,
    compiledStats: CompiledFilterStats,
    isLoading: Boolean,
    isTv: Boolean = false,
    onToggleCname: (Boolean) -> Unit,
    onToggleHttpsProxy: (Boolean) -> Unit,
    onToggleStealth: (Boolean) -> Unit,
    onToggleSafeSearch: (Boolean) -> Unit,
    onOpenHttpsSetup: () -> Unit,
    onToggleFilter: (String, Boolean) -> Unit,
    onUpdateAllNow: () -> Unit,
    onDeleteCustomFilter: (String) -> Unit
) {
    val locale = currentAppLocale()
    val numFmt = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val dateFmt = remember(locale) {
        SimpleDateFormat(if (L10n.isGerman(locale)) "dd.MM.yy HH:mm" else "yyyy-MM-dd HH:mm", locale)
    }
    val grouped = remember(filters) { filters.groupBy { it.category } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Compact Active Engine Summary Strip
        item(key = "engine_summary") {
            SoraPanel {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val totalRuleCount = compiledStats.totalActiveRules
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = ctr(
                                "${numFmt.format(totalRuleCount)} aktive Regeln",
                                "${numFmt.format(totalRuleCount)} active rules"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${numFmt.format(compiledStats.totalDomainBlockRules)} DNS · " +
                                "${numFmt.format(compiledStats.totalUrlRules)} URL · " +
                                "${numFmt.format(compiledStats.totalCosmeticRules)} CSS",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = SoraGuardColors.Cyan
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onUpdateAllNow)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = SoraGuardColors.Cyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = ctr("Aktualisieren", "Update"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SoraGuardColors.Cyan,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // 2. Schutzmodule (grouped cleanly right here with all filters, NOT on Home!)
        item(key = "protection_modules") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SoraSectionHeader(title = ctr("Schutzmodule", "Protection Modules"))
                SoraPanel {
                    SoraToggleRow(
                        title = ctr("CNAME-Cloaking-Schutz", "CNAME Cloaking Shield"),
                        subtitle = ctr("Enttarnt getarnte First-Party-Tracker", "Unmasks disguised first-party trackers"),
                        checked = settings.cnameCloakingProtection,
                        onCheckedChange = onToggleCname
                    )
                    SoraHairline(startIndent = 16.dp)
                    SoraToggleRow(
                        title = ctr("Stealth-URLs & GPC", "Stealth URLs & GPC"),
                        subtitle = ctr("Entfernt utm, fbclid, gclid & sendet GPC", "Strips utm, fbclid, gclid & sends GPC"),
                        checked = settings.stealthRemoveTrackingParams,
                        onCheckedChange = onToggleStealth
                    )
                    if (!isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        SoraHairline(startIndent = 16.dp)
                        SoraToggleRow(
                            title = ctr("HTTPS-Proxy & Kosmetikfilter", "HTTPS Proxy & Cosmetics"),
                            subtitle = if (caInstalledInSystem) {
                                ctr("Port ${settings.proxyPort} · Werbeboxen & Cookie-Banner", "Port ${settings.proxyPort} · Ad boxes & cookie banners")
                            } else {
                                ctr("CA-Zertifikat im Setup einrichten für CSS-Filter", "Install CA certificate in Setup for CSS filtering")
                            },
                            badge = if (caInstalledInSystem) ctr("CA aktiv", "CA ready") else "Setup",
                            badgeColor = if (caInstalledInSystem) SoraGuardColors.Emerald else SoraGuardColors.Amber,
                            checked = settings.httpsProxyEnabled,
                            onCheckedChange = { wantEnable ->
                                if (wantEnable && !caInstalledInSystem) {
                                    onOpenHttpsSetup()
                                } else {
                                    onToggleHttpsProxy(wantEnable)
                                }
                            }
                        )
                    }
                    SoraHairline(startIndent = 16.dp)
                    SoraToggleRow(
                        title = "SafeSearch",
                        subtitle = ctr("Jugendschutz für Suchmaschinen erzwingen", "Enforce family-safe search results"),
                        checked = settings.safeSearchEnabled,
                        onCheckedChange = onToggleSafeSearch
                    )
                }
            }
        }

        // 3. Filter Categories — each category grouped in ONE clean hairline SoraPanel!
        grouped.forEach { (category, list) ->
            item(key = "cat_group_$category") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoraSectionHeader(title = FilterCatalog.localizedCategory(category))
                    SoraPanel {
                        list.forEachIndexed { idx, sub ->
                            val updatedText = if (sub.lastUpdatedMs > 0L) {
                                dateFmt.format(Date(sub.lastUpdatedMs))
                            } else {
                                ctr("Beim Aktivieren", "On enable")
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .soraFocusRing(RoundedCornerShape(10.dp))
                                    .clickable { onToggleFilter(sub.id, !sub.enabled) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = FilterCatalog.localizedName(sub),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = FilterCatalog.localizedDescription(sub),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = ctr(
                                            "${numFmt.format(sub.ruleCount)} Regeln · $updatedText",
                                            "${numFmt.format(sub.ruleCount)} rules · $updatedText"
                                        ),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                                    )
                                }
                                if (!sub.isBuiltIn) {
                                    IconButton(onClick = { onDeleteCustomFilter(sub.id) }) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = ctr("Löschen", "Delete"),
                                            tint = SoraGuardColors.Red,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                SoraSwitch(
                                    checked = sub.enabled,
                                    onCheckedChange = null
                                )
                            }
                            if (idx < list.lastIndex) {
                                SoraHairline(startIndent = 16.dp)
                            }
                        }
                    }
                }
            }

        }

        item(key = "rules_bottom_spacer") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun RulesCustomAndTesterTab(
    customRules: String,
    onSaveCustomRules: (String) -> Unit,
    onTestRule: (String) -> Pair<FilterDecision, Pair<String, List<String>>>
) {
    var rulesDraft by remember(customRules) { mutableStateOf(customRules) }
    var testInput by remember { mutableStateOf("doubleclick.net") }
    var testResult by remember { mutableStateOf<Pair<FilterDecision, Pair<String, List<String>>>?>(null) }

    val parsedCustomRules = remember(rulesDraft) {
        val rawLines = rulesDraft.lines()
        val active = rawLines.mapIndexedNotNull { lineIdx, raw ->
            val t = raw.trim()
            val isComment = t.isEmpty() || t.startsWith("!") ||
                (t.startsWith("#") && !t.startsWith("##") && !t.startsWith("#@#") && !t.startsWith("#$#") && !t.startsWith("#@$#"))
            if (isComment) null else (lineIdx to t)
        }
        rawLines to active
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Live Rule & URL Tester
        item(key = "tester") {
            SoraPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Science, contentDescription = null, tint = SoraGuardColors.Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(ctr("Live Regel- & URL-Tester", "Live Rule & URL Tester"), fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = testInput,
                        onValueChange = { testInput = it },
                        label = {
                            Text(
                                ctr("Domain oder URL testen", "Test domain or URL"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(
                        onClick = { testResult = onTestRule(testInput) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(ctr("Gegen aktive Filter prüfen", "Check against active filters"))
                    }

                    testResult?.let { (decision, paramResult) ->
                        val (cleanedUrl, removedParams) = paramResult
                        val accent: Color = when {
                            decision.blocked -> SoraGuardColors.Red
                            decision.whitelisted -> SoraGuardColors.Amber
                            else -> SoraGuardColors.Emerald
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = accent.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = when {
                                        decision.blocked -> ctr("BLOCKIERT (${decision.filterName})", "BLOCKED (${decision.filterName})")
                                        decision.whitelisted -> ctr("AUSNAHME / ERLAUBT (${decision.filterName})", "EXCEPTION / ALLOWED (${decision.filterName})")
                                        else -> ctr("ERLAUBT (keine Blockierregel)", "ALLOWED (no blocking rule)")
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    color = accent
                                )
                                decision.matchedRule?.let {
                                    Text(ctr("Regel: $it", "Rule: $it"), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                }
                                if (removedParams.isNotEmpty()) {
                                    Text(
                                        ctr(
                                            "Entfernte Parameter: ${removedParams.joinToString(", ")}\nBereinigt: $cleanedUrl",
                                            "Stripped parameters: ${removedParams.joinToString(", ")}\nCleaned: $cleanedUrl"
                                        ),
                                        fontSize = 12.sp,
                                        color = SoraGuardColors.Cyan
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Active Custom Rules Quick List
        val (rawLines, activeEntries) = parsedCustomRules
        if (activeEntries.isNotEmpty()) {
            item(key = "active_custom") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoraSectionHeader(
                        title = ctr("Eigene Regeln (${activeEntries.size})", "Custom rules (${activeEntries.size})")
                    )
                    SoraPanel {
                        activeEntries.forEachIndexed { idx, (lineIdx, ruleLine) ->
                            val isAllow = ruleLine.startsWith("@@") || ruleLine.contains("#@#") || ruleLine.contains("#@$#")
                            val isCosmetic = ruleLine.contains("##") || ruleLine.contains("#@#") || ruleLine.contains("#$#") || ruleLine.contains("#@$#")
                            val displayDomain = ruleLine.removePrefix("@@").removePrefix("||").removeSuffix("^")
                            val tint = when {
                                isAllow -> SoraGuardColors.Emerald
                                isCosmetic -> SoraGuardColors.Cyan
                                else -> SoraGuardColors.Red
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = displayDomain,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            isAllow -> ctr("Zugelassen · $ruleLine", "Allowed · $ruleLine")
                                            isCosmetic -> ctr("Kosmetik · $ruleLine", "Cosmetic · $ruleLine")
                                            else -> ctr("Blockiert · $ruleLine", "Blocked · $ruleLine")
                                        },
                                        fontSize = 11.sp,
                                        color = tint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val updated = rawLines.toMutableList().apply {
                                            if (lineIdx in indices) removeAt(lineIdx)
                                        }
                                        val nextText = updated.joinToString("\n")
                                        rulesDraft = nextText
                                        onSaveCustomRules(nextText)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = ctr("Regel entfernen", "Remove rule"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (idx < activeEntries.lastIndex) {
                                SoraHairline(startIndent = 16.dp)
                            }
                        }
                    }
                }
            }
        }

        // 3. Custom AdGuard Rules Editor
        item(key = "editor") {
            SoraPanel {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(ctr("Eigene AdGuard-Regeln", "Custom AdGuard Rules"), fontWeight = FontWeight.SemiBold)
                    Text(
                        ctr(
                            "Syntax: ||domain.de^ (blockieren) · @@||erlaubt.de^ (Whitelist) · seite.de##.werbung (CSS)",
                            "Syntax: ||domain.com^ (block) · @@||allowed.com^ (allowlist) · site.com##.ad (CSS)"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = rulesDraft,
                        onValueChange = { rulesDraft = it },
                        placeholder = { Text(ctr("||tracker.beispiel.de^\n@@||meine-app.de^", "||tracker.example.com^\n@@||my-app.com^")) },
                        minLines = 6,
                        maxLines = 14,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSaveCustomRules(rulesDraft) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Regeln speichern & anwenden", "Save & apply rules"))
                    }
                }
            }
        }

        item(key = "custom_spacer") { Spacer(Modifier.height(12.dp)) }
    }
}
