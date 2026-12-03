package com.soraguard.app.data

import android.content.Context
import com.soraguard.app.BuildConfig
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.LocalDate

private val Context.soraguardDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "soraguard_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

enum class BlockResponseMode { ZERO_IP, NXDOMAIN }
enum class AppThemeMode { DARK, LIGHT, SYSTEM }

data class SoraGuardSettings(
    val protectionWanted: Boolean = false,
    val onboardingDismissed: Boolean = false,
    val dnsProviderId: String = "adguard_unfiltered_doh",
    val customDnsUrl: String = "",
    val blockMode: BlockResponseMode = BlockResponseMode.ZERO_IP,
    val cnameCloakingProtection: Boolean = true,
    val safeSearchEnabled: Boolean = false,
    val ipv6Enabled: Boolean = true,
    val httpsProxyEnabled: Boolean = false,
    val httpsMitmEnabled: Boolean = false,
    val proxyPort: Int = 8080,
    val autoBypassPinnedHttps: Boolean = true,
    val autoProtectLogin: Boolean = true,
    val autoProtectShop: Boolean = true,
    val autoProtectCookieDialog: Boolean = true,
    val stealthRemoveTrackingParams: Boolean = true,
    val stealthHideReferer: Boolean = true,
    val stealthSendDntGpc: Boolean = true,
    val stealthStripXClientData: Boolean = true,
    val autoUpdateFilters: Boolean = true,
    val autoUpdateIntervalHours: Int = 24,
    val updateOnlyOnWifi: Boolean = true,
    val autoCheckAppUpdates: Boolean = true,
    val appUpdateUrl: String = BuildConfig.DEFAULT_UPDATE_URL,
    val lastAppUpdateCheckMs: Long = 0L,
    val lastPromptedUpdateKey: String = "",
    val lastNotifiedUpdateKey: String = "",
    val autoStartOnBoot: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val widgetOpacity: Int = 55,
    val dismissedRecommendations: Set<String> = emptySet(),
    val customRules: String = "",
    val bypassedApps: Set<String> = emptySet(),
    val blockedApps: Set<String> = emptySet(),
    val httpsExcludedDomains: Set<String> = DEFAULT_HTTPS_EXCLUSIONS,
    val totalBlocked: Long = 0L,
    val todayBlocked: Long = 0L,
    val todayDate: String = LocalDate.now().toString(),
    val totalQueries: Long = 0L,
    val cnameBlocked: Long = 0L,
    val paramsStripped: Long = 0L,
    val cosmeticInjected: Long = 0L
) {
    companion object {
        val DEFAULT_HTTPS_EXCLUSIONS = setOf(
            "googleapis.com",
            "gstatic.com",
            "play.google.com",
            "accounts.google.com",
            "recaptcha.net",
            "hcaptcha.com",
            "challenges.cloudflare.com",
            "paypal.com",
            "stripe.com",
            "klarna.com",
            "adyen.com",
            "sparkasse.de",
            "ing.de",
            "dkb.de",
            "commerzbank.de",
            "deutsche-bank.de",
            "postbank.de",
            "volksbank.de",
            "vr.de",
            "comdirect.de",
            "consorsbank.de",
            "targobank.de",
            "n26.com",
            "revolut.com",
            "elster.de",
            "whatsapp.net",
            "whatsapp.com",
            "fbcdn.net",
            "fbsbx.com",
            "signal.org",
            "telegram.org",
            "discord.com",
            "discord.gg",
            "mtalk.google.com",
            "fcm.googleapis.com",
            "apple.com",
            "icloud.com",
            "microsoftonline.com",
            "live.com",
            "netflix.com",
            "disneyplus.com"
        )
    }
}

class SettingsStore(private val context: Context) {

    private object Keys {
        val PROTECTION_WANTED = booleanPreferencesKey("protection_wanted")
        val ONBOARDING_DISMISSED = booleanPreferencesKey("onboarding_dismissed")
        val DNS_PROVIDER = stringPreferencesKey("dns_provider")
        val CUSTOM_DNS = stringPreferencesKey("custom_dns")
        val BLOCK_MODE = stringPreferencesKey("block_mode")
        val CNAME_CLOAKING = booleanPreferencesKey("cname_cloaking")
        val SAFE_SEARCH = booleanPreferencesKey("safe_search")
        val IPV6 = booleanPreferencesKey("ipv6")
        val HTTPS_PROXY = booleanPreferencesKey("https_proxy")
        val HTTPS_MITM = booleanPreferencesKey("https_mitm")
        val PROXY_PORT = intPreferencesKey("proxy_port")
        val AUTO_BYPASS_PINNED = booleanPreferencesKey("auto_bypass_pinned")
        val AUTO_PROTECT_LOGIN = booleanPreferencesKey("auto_protect_login")
        val AUTO_PROTECT_SHOP = booleanPreferencesKey("auto_protect_shop")
        val AUTO_PROTECT_COOKIE_DIALOG = booleanPreferencesKey("auto_protect_cookie_dialog")
        val STEALTH_PARAMS = booleanPreferencesKey("stealth_params")
        val STEALTH_REFERER = booleanPreferencesKey("stealth_referer")
        val STEALTH_DNT = booleanPreferencesKey("stealth_dnt")
        val STEALTH_X_CLIENT_DATA = booleanPreferencesKey("stealth_x_client_data")
        val AUTO_UPDATE = booleanPreferencesKey("auto_update")
        val AUTO_UPDATE_HOURS = intPreferencesKey("auto_update_hours")
        val UPDATE_WIFI_ONLY = booleanPreferencesKey("update_wifi_only")
        val AUTO_CHECK_APP_UPDATES = booleanPreferencesKey("auto_check_app_updates")
        val APP_UPDATE_URL = stringPreferencesKey("app_update_url")
        val LAST_APP_UPDATE_CHECK_MS = longPreferencesKey("last_app_update_check_ms")
        val LAST_PROMPTED_UPDATE_KEY = stringPreferencesKey("last_prompted_update_key")
        val LAST_NOTIFIED_UPDATE_KEY = stringPreferencesKey("last_notified_update_key")
        val AUTO_BOOT = booleanPreferencesKey("auto_boot")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val WIDGET_OPACITY = intPreferencesKey("widget_opacity")
        val DISMISSED_RECS = stringSetPreferencesKey("dismissed_recommendations")
        val CUSTOM_RULES = stringPreferencesKey("custom_rules")
        val BYPASSED_APPS = stringSetPreferencesKey("bypassed_apps")
        val BLOCKED_APPS = stringSetPreferencesKey("blocked_apps")
        val HTTPS_EXCLUDED = stringSetPreferencesKey("https_excluded")
        val TOTAL_BLOCKED = longPreferencesKey("total_blocked")
        val TODAY_BLOCKED = longPreferencesKey("today_blocked")
        val TODAY_DATE = stringPreferencesKey("today_date")
        val TOTAL_QUERIES = longPreferencesKey("total_queries")
        val CNAME_BLOCKED = longPreferencesKey("cname_blocked")
        val PARAMS_STRIPPED = longPreferencesKey("params_stripped")
        val COSMETIC_INJECTED = longPreferencesKey("cosmetic_injected")
    }

    private fun readSettings(p: androidx.datastore.preferences.core.Preferences): SoraGuardSettings {
        val currentDay = LocalDate.now().toString()
        val storedDay = p[Keys.TODAY_DATE] ?: currentDay
        val todayBlocked = if (storedDay == currentDay) p[Keys.TODAY_BLOCKED] ?: 0L else 0L
        return SoraGuardSettings(
            protectionWanted = p[Keys.PROTECTION_WANTED] ?: false,
            onboardingDismissed = p[Keys.ONBOARDING_DISMISSED] ?: false,
            dnsProviderId = p[Keys.DNS_PROVIDER] ?: "adguard_unfiltered_doh",
            customDnsUrl = p[Keys.CUSTOM_DNS] ?: "",
            blockMode = runCatching { BlockResponseMode.valueOf(p[Keys.BLOCK_MODE] ?: "ZERO_IP") }
                .getOrDefault(BlockResponseMode.ZERO_IP),
            cnameCloakingProtection = p[Keys.CNAME_CLOAKING] ?: true,
            safeSearchEnabled = p[Keys.SAFE_SEARCH] ?: false,
            ipv6Enabled = p[Keys.IPV6] ?: true,
            httpsProxyEnabled = p[Keys.HTTPS_PROXY] ?: false,
            httpsMitmEnabled = p[Keys.HTTPS_MITM] ?: false,
            proxyPort = (p[Keys.PROXY_PORT] ?: 8080).coerceIn(1024, 65535),
            autoBypassPinnedHttps = p[Keys.AUTO_BYPASS_PINNED] ?: true,
            autoProtectLogin = p[Keys.AUTO_PROTECT_LOGIN] ?: true,
            autoProtectShop = p[Keys.AUTO_PROTECT_SHOP] ?: true,
            autoProtectCookieDialog = p[Keys.AUTO_PROTECT_COOKIE_DIALOG] ?: true,
            stealthRemoveTrackingParams = p[Keys.STEALTH_PARAMS] ?: true,
            stealthHideReferer = p[Keys.STEALTH_REFERER] ?: true,
            stealthSendDntGpc = p[Keys.STEALTH_DNT] ?: true,
            stealthStripXClientData = p[Keys.STEALTH_X_CLIENT_DATA] ?: true,
            autoUpdateFilters = p[Keys.AUTO_UPDATE] ?: true,
            autoUpdateIntervalHours = (p[Keys.AUTO_UPDATE_HOURS] ?: 24).coerceIn(6, 168),
            updateOnlyOnWifi = p[Keys.UPDATE_WIFI_ONLY] ?: true,
            autoCheckAppUpdates = p[Keys.AUTO_CHECK_APP_UPDATES] ?: true,
            appUpdateUrl = p[Keys.APP_UPDATE_URL]?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_UPDATE_URL,
            lastAppUpdateCheckMs = p[Keys.LAST_APP_UPDATE_CHECK_MS] ?: 0L,
            lastPromptedUpdateKey = p[Keys.LAST_PROMPTED_UPDATE_KEY] ?: "",
            lastNotifiedUpdateKey = p[Keys.LAST_NOTIFIED_UPDATE_KEY] ?: "",
            autoStartOnBoot = p[Keys.AUTO_BOOT] ?: false,
            themeMode = runCatching { AppThemeMode.valueOf(p[Keys.THEME_MODE] ?: "DARK") }
                .getOrDefault(AppThemeMode.DARK),
            widgetOpacity = (p[Keys.WIDGET_OPACITY] ?: 55).coerceIn(35, 95),
            dismissedRecommendations = p[Keys.DISMISSED_RECS] ?: emptySet(),
            customRules = p[Keys.CUSTOM_RULES] ?: "",
            bypassedApps = p[Keys.BYPASSED_APPS] ?: emptySet(),
            blockedApps = p[Keys.BLOCKED_APPS] ?: emptySet(),
            httpsExcludedDomains = p[Keys.HTTPS_EXCLUDED] ?: SoraGuardSettings.DEFAULT_HTTPS_EXCLUSIONS,
            totalBlocked = p[Keys.TOTAL_BLOCKED] ?: 0L,
            todayBlocked = todayBlocked,
            todayDate = currentDay,
            totalQueries = p[Keys.TOTAL_QUERIES] ?: 0L,
            cnameBlocked = p[Keys.CNAME_BLOCKED] ?: 0L,
            paramsStripped = p[Keys.PARAMS_STRIPPED] ?: 0L,
            cosmeticInjected = p[Keys.COSMETIC_INJECTED] ?: 0L
        )
    }

    val settingsFlow: Flow<SoraGuardSettings> = context.soraguardDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { p -> readSettings(p) }

    suspend fun current(): SoraGuardSettings = settingsFlow.first()

    suspend fun update(transform: (SoraGuardSettings) -> SoraGuardSettings) {
        context.soraguardDataStore.edit { p ->
            val updated = transform(readSettings(p))
            p[Keys.PROTECTION_WANTED] = updated.protectionWanted
            p[Keys.ONBOARDING_DISMISSED] = updated.onboardingDismissed
            p[Keys.DNS_PROVIDER] = updated.dnsProviderId
            p[Keys.CUSTOM_DNS] = updated.customDnsUrl
            p[Keys.BLOCK_MODE] = updated.blockMode.name
            p[Keys.CNAME_CLOAKING] = updated.cnameCloakingProtection
            p[Keys.SAFE_SEARCH] = updated.safeSearchEnabled
            p[Keys.IPV6] = updated.ipv6Enabled
            p[Keys.HTTPS_PROXY] = updated.httpsProxyEnabled
            p[Keys.HTTPS_MITM] = updated.httpsMitmEnabled
            p[Keys.PROXY_PORT] = updated.proxyPort.coerceIn(1024, 65535)
            p[Keys.AUTO_BYPASS_PINNED] = updated.autoBypassPinnedHttps
            p[Keys.AUTO_PROTECT_LOGIN] = updated.autoProtectLogin
            p[Keys.AUTO_PROTECT_SHOP] = updated.autoProtectShop
            p[Keys.AUTO_PROTECT_COOKIE_DIALOG] = updated.autoProtectCookieDialog
            p[Keys.STEALTH_PARAMS] = updated.stealthRemoveTrackingParams
            p[Keys.STEALTH_REFERER] = updated.stealthHideReferer
            p[Keys.STEALTH_DNT] = updated.stealthSendDntGpc
            p[Keys.STEALTH_X_CLIENT_DATA] = updated.stealthStripXClientData
            p[Keys.AUTO_UPDATE] = updated.autoUpdateFilters
            p[Keys.AUTO_UPDATE_HOURS] = updated.autoUpdateIntervalHours.coerceIn(6, 168)
            p[Keys.UPDATE_WIFI_ONLY] = updated.updateOnlyOnWifi
            p[Keys.AUTO_CHECK_APP_UPDATES] = updated.autoCheckAppUpdates
            p[Keys.APP_UPDATE_URL] = updated.appUpdateUrl.trim()
            p[Keys.LAST_APP_UPDATE_CHECK_MS] = updated.lastAppUpdateCheckMs
            p[Keys.LAST_PROMPTED_UPDATE_KEY] = updated.lastPromptedUpdateKey
            p[Keys.LAST_NOTIFIED_UPDATE_KEY] = updated.lastNotifiedUpdateKey
            p[Keys.AUTO_BOOT] = updated.autoStartOnBoot
            p[Keys.THEME_MODE] = updated.themeMode.name
            p[Keys.WIDGET_OPACITY] = updated.widgetOpacity.coerceIn(35, 95)
            p[Keys.DISMISSED_RECS] = updated.dismissedRecommendations
            p[Keys.CUSTOM_RULES] = updated.customRules
            p[Keys.BYPASSED_APPS] = updated.bypassedApps
            p[Keys.BLOCKED_APPS] = updated.blockedApps
            p[Keys.HTTPS_EXCLUDED] = updated.httpsExcludedDomains
        }
    }

    suspend fun appendCustomRule(rule: String) {
        val clean = rule.trim()
        if (clean.isEmpty()) return
        update { s ->
            val lines = s.customRules.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            if (clean !in lines) lines.add(0, clean)
            s.copy(customRules = lines.joinToString("\n"))
        }
    }

    suspend fun addHttpsExcludedDomain(domain: String) {
        val clean = domain.trim().lowercase().removePrefix("www.")
        if (clean.isEmpty()) return
        update { s ->
            if (clean in s.httpsExcludedDomains || s.httpsExcludedDomains.size >= MAX_HTTPS_EXCLUDED_DOMAINS) {
                s
            } else {
                s.copy(httpsExcludedDomains = s.httpsExcludedDomains + clean)
            }
        }
    }

    suspend fun persistStatsDelta(
        queriesDelta: Long,
        blockedDelta: Long,
        cnameDelta: Long,
        paramsDelta: Long,
        cosmeticDelta: Long
    ) {
        if (queriesDelta == 0L && blockedDelta == 0L && cnameDelta == 0L && paramsDelta == 0L && cosmeticDelta == 0L) return
        val currentDay = LocalDate.now().toString()
        context.soraguardDataStore.edit { p ->
            val storedDay = p[Keys.TODAY_DATE] ?: currentDay
            val baseToday = if (storedDay == currentDay) p[Keys.TODAY_BLOCKED] ?: 0L else 0L
            p[Keys.TODAY_DATE] = currentDay
            p[Keys.TODAY_BLOCKED] = baseToday + blockedDelta
            p[Keys.TOTAL_BLOCKED] = (p[Keys.TOTAL_BLOCKED] ?: 0L) + blockedDelta
            p[Keys.TOTAL_QUERIES] = (p[Keys.TOTAL_QUERIES] ?: 0L) + queriesDelta
            p[Keys.CNAME_BLOCKED] = (p[Keys.CNAME_BLOCKED] ?: 0L) + cnameDelta
            p[Keys.PARAMS_STRIPPED] = (p[Keys.PARAMS_STRIPPED] ?: 0L) + paramsDelta
            p[Keys.COSMETIC_INJECTED] = (p[Keys.COSMETIC_INJECTED] ?: 0L) + cosmeticDelta
        }
    }

    suspend fun markAppUpdateChecked(timestampMs: Long = System.currentTimeMillis()) {
        context.soraguardDataStore.edit { p ->
            p[Keys.LAST_APP_UPDATE_CHECK_MS] = timestampMs
        }
    }

    suspend fun markUpdatePrompted(releaseKey: String) {
        val clean = releaseKey.trim()
        if (clean.isEmpty()) return
        context.soraguardDataStore.edit { p ->
            p[Keys.LAST_PROMPTED_UPDATE_KEY] = clean
        }
    }

    suspend fun markUpdateNotified(releaseKey: String) {
        val clean = releaseKey.trim()
        if (clean.isEmpty()) return
        context.soraguardDataStore.edit { p ->
            p[Keys.LAST_NOTIFIED_UPDATE_KEY] = clean
        }
    }

    suspend fun resetStats() {
        context.soraguardDataStore.edit { p ->
            p[Keys.TOTAL_BLOCKED] = 0L
            p[Keys.TODAY_BLOCKED] = 0L
            p[Keys.TOTAL_QUERIES] = 0L
            p[Keys.CNAME_BLOCKED] = 0L
            p[Keys.PARAMS_STRIPPED] = 0L
            p[Keys.COSMETIC_INJECTED] = 0L
        }
    }

    companion object {
        private const val MAX_HTTPS_EXCLUDED_DOMAINS = 250
    }
}
