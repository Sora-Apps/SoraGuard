package com.soraguard.app.data

import org.json.JSONArray
import org.json.JSONObject

object BackupManager {

    fun exportJson(settings: SoraGuardSettings, filters: List<FilterSubscriptionEntity>): String {
        val root = JSONObject()
        root.put("app", "SoraGuard")
        root.put("schemaVersion", 1)
        root.put("exportedAtMs", System.currentTimeMillis())

        val s = JSONObject().apply {
            put("dnsProviderId", settings.dnsProviderId)
            put("customDnsUrl", settings.customDnsUrl)
            put("blockMode", settings.blockMode.name)
            put("cnameCloakingProtection", settings.cnameCloakingProtection)
            put("safeSearchEnabled", settings.safeSearchEnabled)
            put("ipv6Enabled", settings.ipv6Enabled)
            put("httpsProxyEnabled", settings.httpsProxyEnabled)
            put("httpsMitmEnabled", settings.httpsMitmEnabled)
            put("proxyPort", settings.proxyPort)
            put("autoBypassPinnedHttps", settings.autoBypassPinnedHttps)
            put("autoProtectLogin", settings.autoProtectLogin)
            put("autoProtectShop", settings.autoProtectShop)
            put("autoProtectCookieDialog", settings.autoProtectCookieDialog)
            put("stealthRemoveTrackingParams", settings.stealthRemoveTrackingParams)
            put("stealthHideReferer", settings.stealthHideReferer)
            put("stealthSendDntGpc", settings.stealthSendDntGpc)
            put("stealthStripXClientData", settings.stealthStripXClientData)
            put("autoUpdateFilters", settings.autoUpdateFilters)
            put("autoUpdateIntervalHours", settings.autoUpdateIntervalHours)
            put("updateOnlyOnWifi", settings.updateOnlyOnWifi)
            put("autoCheckAppUpdates", settings.autoCheckAppUpdates)
            put("appUpdateUrl", settings.appUpdateUrl)
            put("autoStartOnBoot", settings.autoStartOnBoot)
            put("themeMode", settings.themeMode.name)
            put("widgetOpacity", settings.widgetOpacity)
            put("customRules", settings.customRules)
            put("bypassedApps", JSONArray(settings.bypassedApps.sorted()))
            put("blockedApps", JSONArray(settings.blockedApps.sorted()))
            put("httpsExcludedDomains", JSONArray(settings.httpsExcludedDomains.sorted()))
        }
        root.put("settings", s)

        val filterArr = JSONArray()
        filters.forEach { f ->
            filterArr.put(JSONObject().apply {
                put("id", f.id)
                put("name", f.name)
                put("description", f.description)
                put("category", f.category)
                put("url", f.url)
                put("enabled", f.enabled)
                put("isBuiltIn", f.isBuiltIn)
            })
        }
        root.put("filters", filterArr)
        return root.toString(2)
    }

    data class ImportedBackup(
        val settings: SoraGuardSettings,
        val filterEnabledStates: Map<String, Boolean>,
        val customFilters: List<FilterSubscriptionEntity>
    )

    fun parseJson(json: String, base: SoraGuardSettings): ImportedBackup {
        val root = JSONObject(json)
        val appTag = root.optString("app", "")
        if (appTag.isNotEmpty() && appTag != "SoraGuard") {
            error(com.soraguard.app.util.tr("Ungültiges Backup-Format", "Invalid backup format"))
        }
        val s = root.getJSONObject("settings")
        fun jsonSet(key: String, fallback: Set<String>): Set<String> {
            val arr = s.optJSONArray(key) ?: return fallback
            return buildSet {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
        val rawUpdateUrl = s.optString("appUpdateUrl", base.appUpdateUrl).trim()
        val safeUpdateUrl = if (rawUpdateUrl.isEmpty() ||
            com.soraguard.app.util.AppUpdateManager.resolveFeedUrl(rawUpdateUrl).isSuccess
        ) {
            rawUpdateUrl
        } else {
            base.appUpdateUrl
        }
        val restored = base.copy(
            dnsProviderId = s.optString("dnsProviderId", base.dnsProviderId),
            customDnsUrl = s.optString("customDnsUrl", base.customDnsUrl),
            blockMode = runCatching { BlockResponseMode.valueOf(s.optString("blockMode", base.blockMode.name)) }
                .getOrDefault(base.blockMode),
            cnameCloakingProtection = s.optBoolean("cnameCloakingProtection", base.cnameCloakingProtection),
            safeSearchEnabled = s.optBoolean("safeSearchEnabled", base.safeSearchEnabled),
            ipv6Enabled = s.optBoolean("ipv6Enabled", base.ipv6Enabled),
            httpsProxyEnabled = s.optBoolean("httpsProxyEnabled", base.httpsProxyEnabled),
            httpsMitmEnabled = s.optBoolean("httpsMitmEnabled", base.httpsMitmEnabled),
            proxyPort = s.optInt("proxyPort", base.proxyPort).coerceIn(1024, 65535),
            autoBypassPinnedHttps = s.optBoolean("autoBypassPinnedHttps", base.autoBypassPinnedHttps),
            autoProtectLogin = s.optBoolean("autoProtectLogin", base.autoProtectLogin),
            autoProtectShop = s.optBoolean("autoProtectShop", base.autoProtectShop),
            autoProtectCookieDialog = s.optBoolean("autoProtectCookieDialog", base.autoProtectCookieDialog),
            stealthRemoveTrackingParams = s.optBoolean("stealthRemoveTrackingParams", base.stealthRemoveTrackingParams),
            stealthHideReferer = s.optBoolean("stealthHideReferer", base.stealthHideReferer),
            stealthSendDntGpc = s.optBoolean("stealthSendDntGpc", base.stealthSendDntGpc),
            stealthStripXClientData = s.optBoolean("stealthStripXClientData", base.stealthStripXClientData),
            autoUpdateFilters = s.optBoolean("autoUpdateFilters", base.autoUpdateFilters),
            autoUpdateIntervalHours = s.optInt("autoUpdateIntervalHours", base.autoUpdateIntervalHours).coerceIn(6, 168),
            updateOnlyOnWifi = s.optBoolean("updateOnlyOnWifi", base.updateOnlyOnWifi),
            autoCheckAppUpdates = s.optBoolean("autoCheckAppUpdates", base.autoCheckAppUpdates),
            appUpdateUrl = safeUpdateUrl,
            autoStartOnBoot = s.optBoolean("autoStartOnBoot", base.autoStartOnBoot),
            themeMode = runCatching { AppThemeMode.valueOf(s.optString("themeMode", base.themeMode.name)) }
                .getOrDefault(base.themeMode),
            widgetOpacity = s.optInt("widgetOpacity", base.widgetOpacity).coerceIn(35, 95),
            customRules = s.optString("customRules", base.customRules).take(262_144),
            bypassedApps = jsonSet("bypassedApps", base.bypassedApps),
            blockedApps = jsonSet("blockedApps", base.blockedApps),
            httpsExcludedDomains = jsonSet("httpsExcludedDomains", base.httpsExcludedDomains)
                .map { it.lowercase().removePrefix("www.") }
                .filter { it.isNotEmpty() }
                .take(250)
                .toSet()
        )

        val builtInIds = com.soraguard.app.filter.FilterCatalog.defaultSubscriptions().map { it.id }.toSet()
        val states = mutableMapOf<String, Boolean>()
        val customs = mutableListOf<FilterSubscriptionEntity>()
        val arr = root.optJSONArray("filters")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = obj.optString("id").trim()
                val safeId = sanitizeFilterId(rawId) ?: continue
                val enabled = obj.optBoolean("enabled", true)
                states[safeId] = enabled
                if (!obj.optBoolean("isBuiltIn", true) && safeId !in builtInIds && customs.size < 50) {
                    val url = obj.optString("url").trim()
                    if (!url.startsWith("https://", ignoreCase = true)) continue
                    customs.add(
                        FilterSubscriptionEntity(
                            id = safeId,
                            name = obj.optString("name", com.soraguard.app.util.tr("Benutzerdefinierte Liste", "Custom List")).take(80),
                            description = obj.optString("description", url).take(200),
                            category = obj.optString("category", com.soraguard.app.filter.FilterCatalog.CAT_CUSTOM),
                            url = url,
                            assetFileName = null,
                            enabled = enabled,
                            isBuiltIn = false
                        )
                    )
                }
            }
        }
        return ImportedBackup(restored, states, customs)
    }

    fun sanitizeFilterId(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > 64) return null
        if (!clean.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }) {
            return null
        }
        return clean
    }
}
