package com.soraguard.app.filter

import com.soraguard.app.data.FilterSubscriptionEntity
import com.soraguard.app.util.tr

object FilterCatalog {
    const val CAT_ADS = "Werbung"
    const val CAT_PRIVACY = "Datenschutz & Tracker"
    const val CAT_ANNOYANCES = "Belästigungen & Cookies"
    const val CAT_REGIONAL = "Sprache (Deutsch)"
    const val CAT_SECURITY = "Sicherheit & Malware"
    const val CAT_TELEMETRY = "Geräte-Telemetrie"
    const val CAT_CUSTOM = "Benutzerdefiniert"

    fun localizedCategory(cat: String): String = when (cat) {
        CAT_ADS -> tr("Werbung", "Ads")
        CAT_PRIVACY -> tr("Datenschutz & Tracker", "Privacy & Trackers")
        CAT_ANNOYANCES -> tr("Belästigungen & Cookies", "Annoyances & Cookies")
        CAT_REGIONAL -> tr("Sprache (Deutsch)", "Language (German)")
        CAT_SECURITY -> tr("Sicherheit & Malware", "Security & Malware")
        CAT_TELEMETRY -> tr("Geräte-Telemetrie", "Device Telemetry")
        CAT_CUSTOM -> tr("Benutzerdefiniert", "Custom")
        else -> cat
    }

    fun localizedName(sub: FilterSubscriptionEntity): String = when (sub.id) {
        "adguard_dns" -> "AdGuard DNS Filter"
        "adguard_base" -> tr("AdGuard Basisfilter", "AdGuard Base Filter")
        "adguard_mobile" -> tr("AdGuard Filter für Mobilgeräte", "AdGuard Mobile Ads Filter")
        "adguard_tracking" -> tr("AdGuard Tracking-Schutz", "AdGuard Tracking Protection")
        "adguard_url_tracking" -> tr("AdGuard URL-Tracking-Filter", "AdGuard URL Tracking Filter")
        "adguard_german" -> tr("AdGuard Deutsch (DACH)", "AdGuard German (DACH)")
        "adguard_cookies" -> tr("AdGuard Cookie-Hinweise", "AdGuard Cookie Notices")
        "adguard_annoyances" -> tr("AdGuard Popups & Overlays", "AdGuard Popups & Overlays")
        "hagezi_tif_mini" -> tr("HaGeZi Malware & Phishing (TIF)", "HaGeZi Malware & Phishing (TIF)")
        "hagezi_pro" -> "HaGeZi Multi PRO (DNS)"
        "oisd_small" -> "OISD Blocklist (Small)"
        "hagezi_samsung_xiaomi" -> tr("HaGeZi Samsung-Telemetrie", "HaGeZi Samsung Telemetry")
        else -> sub.name
    }

    fun localizedDescription(sub: FilterSubscriptionEntity): String = when (sub.id) {
        "adguard_dns" -> tr(
            "Systemweiter Hauptfilter gegen Werbung, Tracker & Mobile-Ads auf DNS-Ebene",
            "System-wide primary DNS filter against ads, trackers & mobile ad networks"
        )
        "adguard_base" -> tr(
            "Offizieller AdGuard-Basisfilter inkl. EasyList für Web- & HTTPS-Filterung",
            "Official AdGuard Base filter incl. EasyList for web & HTTPS filtering"
        )
        "adguard_mobile" -> tr(
            "Speziell für mobile Werbenetzwerke, In-App-Banner & mobile Webseiten",
            "Tailored for mobile ad networks, in-app banners & mobile websites"
        )
        "adguard_tracking" -> tr(
            "Umfassender Schutz vor Online-Trackern, Analyse-Skripten und Fingerprinting",
            "Comprehensive protection against trackers, analytics scripts & fingerprinting"
        )
        "adguard_url_tracking" -> tr(
            "Entfernt Tracking-Parameter (utm_*, fbclid, gclid, si …) aus Links",
            "Strips tracking parameters (utm_*, fbclid, gclid, si …) from links"
        )
        "adguard_german" -> tr(
            "Spezifische Werbe- und Kosmetikfilter für deutschsprachige Websites & Apps",
            "Targeted ad and cosmetic filters for German-language websites & apps"
        )
        "adguard_cookies" -> tr(
            "Blendet nervige Cookie-Banner aus und hält Webseiten scrollbar.",
            "Hides annoying cookie banners and keeps web pages scrollable."
        )
        "adguard_annoyances" -> tr(
            "Blendet Newsletter-Popups, App-Hinweise und störende Werbe-Fenster aus.",
            "Hides newsletter popups, app prompts, and intrusive overlay windows."
        )
        "hagezi_tif_mini" -> tr(
            "Tagesaktuelle Bedrohungsliste gegen Phishing, Malware, Betrug & Ransomware",
            "Daily threat intelligence list against phishing, malware, scams & ransomware"
        )
        "hagezi_pro" -> tr(
            "Optionale erweiterte DNS-Blockliste zusätzlich zu AdGuard DNS (strenger gegen Ads & Metriken)",
            "Optional extended DNS blocklist on top of AdGuard DNS (stricter against ads & metrics)"
        )
        "oisd_small" -> tr(
            "Optionale, sehr verträgliche Zusatz-DNS-Liste mit minimalen Fehlblockierungen",
            "Optional, highly compatible extra DNS list with minimal false positives"
        )
        "hagezi_samsung_xiaomi" -> tr(
            "Blockiert native Samsung-Tracker & System-Telemetrie auf Galaxy-Geräten",
            "Blocks native Samsung trackers & system telemetry on Galaxy devices"
        )
        else -> sub.description
    }

    fun defaultSubscriptions(nowMs: Long = System.currentTimeMillis()): List<FilterSubscriptionEntity> = listOf(
        FilterSubscriptionEntity(
            id = "adguard_dns",
            name = "AdGuard DNS Filter",
            description = "Systemweiter Hauptfilter gegen Werbung, Tracker & Mobile-Ads auf DNS-Ebene",
            category = CAT_ADS,
            url = "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
            assetFileName = "adguard_dns.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_base",
            name = "AdGuard Basisfilter",
            description = "Offizieller AdGuard-Basisfilter inkl. EasyList für Web- & HTTPS-Filterung",
            category = CAT_ADS,
            url = "https://filters.adtidy.org/android/filters/2_optimized.txt",
            assetFileName = "adguard_base.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_mobile",
            name = "AdGuard Filter für Mobilgeräte",
            description = "Speziell für mobile Werbenetzwerke, In-App-Banner & mobile Webseiten",
            category = CAT_ADS,
            url = "https://filters.adtidy.org/android/filters/11_optimized.txt",
            assetFileName = "adguard_mobile.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_tracking",
            name = "AdGuard Tracking-Schutz",
            description = "Umfassender Schutz vor Online-Trackern, Analyse-Skripten und Fingerprinting",
            category = CAT_PRIVACY,
            url = "https://filters.adtidy.org/android/filters/3_optimized.txt",
            assetFileName = "adguard_tracking.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_url_tracking",
            name = "AdGuard URL-Tracking-Filter",
            description = "Entfernt Tracking-Parameter (utm_*, fbclid, gclid, si …) aus Links",
            category = CAT_PRIVACY,
            url = "https://filters.adtidy.org/android/filters/17.txt",
            assetFileName = "adguard_url_tracking.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_german",
            name = "AdGuard Deutsch (DACH)",
            description = "Spezifische Werbe- und Kosmetikfilter für deutschsprachige Websites & Apps",
            category = CAT_REGIONAL,
            url = "https://filters.adtidy.org/android/filters/6_optimized.txt",
            assetFileName = "adguard_german.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_cookies",
            name = "AdGuard Cookie-Hinweise",
            description = "Blendet nervige Cookie-Banner aus und hält Webseiten scrollbar.",
            category = CAT_ANNOYANCES,
            url = "https://filters.adtidy.org/android/filters/18_optimized.txt",
            assetFileName = "adguard_cookies.txt.gz",
            enabled = false,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "adguard_annoyances",
            name = "AdGuard Popups & Overlays",
            description = "Blendet Newsletter-Popups, App-Hinweise und störende Werbe-Fenster aus.",
            category = CAT_ANNOYANCES,
            url = "https://filters.adtidy.org/android/filters/19_optimized.txt",
            assetFileName = "adguard_popups.txt.gz",
            enabled = false,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "hagezi_tif_mini",
            name = "HaGeZi Malware & Phishing (TIF)",
            description = "Tagesaktuelle Bedrohungsliste gegen Phishing, Malware, Betrug & Ransomware",
            category = CAT_SECURITY,
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/tif.mini.txt",
            assetFileName = "hagezi_tif_mini.txt.gz",
            enabled = true,
            isBuiltIn = true,
            lastUpdatedMs = nowMs
        ),
        FilterSubscriptionEntity(
            id = "hagezi_pro",
            name = "HaGeZi Multi PRO (DNS)",
            description = "Starke erweiterte DNS-Blockliste gegen Ads, Tracker, Metriken & Affiliate",
            category = CAT_PRIVACY,
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/pro.txt",
            assetFileName = null,
            enabled = false,
            isBuiltIn = true,
            lastUpdatedMs = 0L
        ),
        FilterSubscriptionEntity(
            id = "oisd_small",
            name = "OISD Blocklist (Small)",
            description = "Sehr kompatible Zusatz-Blockliste mit minimalen Fehlblockierungen",
            category = CAT_ADS,
            url = "https://small.oisd.nl/",
            assetFileName = null,
            enabled = false,
            isBuiltIn = true,
            lastUpdatedMs = 0L
        ),
        FilterSubscriptionEntity(
            id = "hagezi_samsung_xiaomi",
            name = "HaGeZi Samsung-Telemetrie",
            description = "Blockiert native Samsung-Tracker & System-Telemetrie auf Galaxy-Geräten",
            category = CAT_TELEMETRY,
            url = "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/native.samsung.txt",
            assetFileName = null,
            enabled = false,
            isBuiltIn = true,
            lastUpdatedMs = 0L
        )
    )
}
