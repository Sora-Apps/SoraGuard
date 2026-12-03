package com.soraguard.app.proxy

import com.soraguard.app.util.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

enum class AutoProtectedSiteType {
    NONE,
    LOGIN,
    SHOP,
    COOKIE_DIALOG
}

enum class SiteProtectStage {
    CONNECT,
    REQUEST,
    HTML_INSPECT
}

data class AutoProtectedSiteEvent(
    val domain: String,
    val type: AutoProtectedSiteType,
    val actionDetail: String = "",
    val appName: String? = null,
    val packageName: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val hitCount: Int = 1
)

/**
 * Tracks recently auto-protected Login, Shop/Checkout, and Cookie-Dialog sites in real time
 * (including which app triggered it and what SoraGuard paused/allowed) so the user can see
 * automatic protection working live without any manual configuration.
 */
object AutoProtectedSitesRegistry {
    private const val MAX_ENTRIES = 16
    private val lock = Any()
    private val ring = ArrayDeque<AutoProtectedSiteEvent>(MAX_ENTRIES + 2)
    private val counts = mutableMapOf<AutoProtectedSiteType, Int>()
    private val _events = MutableStateFlow<List<AutoProtectedSiteEvent>>(emptyList())
    val events: StateFlow<List<AutoProtectedSiteEvent>> = _events.asStateFlow()
    private val _typeCounts = MutableStateFlow<Map<AutoProtectedSiteType, Int>>(emptyMap())
    val typeCounts: StateFlow<Map<AutoProtectedSiteType, Int>> = _typeCounts.asStateFlow()

    fun record(
        rawHost: String,
        type: AutoProtectedSiteType,
        actionDetail: String = "",
        appName: String? = null,
        packageName: String? = null
    ) {
        if (type == AutoProtectedSiteType.NONE) return
        val domain = rawHost.trim().lowercase().removePrefix("www.").removePrefix("m.")
        if (domain.isEmpty() || !domain.contains('.')) return
        val cleanApp = appName?.trim()?.takeIf { it.isNotEmpty() }
        val cleanPkg = packageName?.trim()?.takeIf { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        val (snapshot, countsSnapshot) = synchronized(lock) {
            var existing: AutoProtectedSiteEvent? = null
            val iter = ring.iterator()
            while (iter.hasNext()) {
                val cur = iter.next()
                if (cur.domain == domain && cur.type == type && cur.appName == cleanApp) {
                    existing = cur
                    iter.remove()
                    break
                }
            }
            val merged = AutoProtectedSiteEvent(
                domain = domain,
                type = type,
                actionDetail = actionDetail.ifBlank { existing?.actionDetail.orEmpty() },
                appName = cleanApp ?: existing?.appName,
                packageName = cleanPkg ?: existing?.packageName,
                timestampMs = now,
                hitCount = (existing?.hitCount ?: 0) + 1
            )
            ring.addFirst(merged)
            while (ring.size > MAX_ENTRIES) {
                ring.removeLast()
            }
            counts[type] = (counts[type] ?: 0) + 1
            ArrayList(ring) to counts.toMap()
        }
        _events.value = snapshot
        _typeCounts.value = countsSnapshot
    }

    internal fun resetForTest() {
        synchronized(lock) {
            ring.clear()
            counts.clear()
        }
        _events.value = emptyList()
        _typeCounts.value = emptyMap()
    }
}

/**
 * Fast, 100% on-device automatic classifier that detects whether a web page is a
 * Login/Auth screen, Shop/Checkout flow, or mandatory Cookie-Dialog / Consent Gate.
 * Runs in <0.2 ms with zero regexes and zero manual user input.
 */
object SiteContextClassifier {

    private const val MAX_HTML_SCAN_CHARS = 65_536

    fun localizedLabel(type: AutoProtectedSiteType): String = when (type) {
        AutoProtectedSiteType.LOGIN -> tr("Login", "Login")
        AutoProtectedSiteType.SHOP -> tr("Shop & Kasse", "Shop & Checkout")
        AutoProtectedSiteType.COOKIE_DIALOG -> tr("Pflicht-Dialog", "Consent Wall")
        AutoProtectedSiteType.NONE -> ""
    }

    fun localizedActionDetail(type: AutoProtectedSiteType, stage: SiteProtectStage): String = when (stage) {
        SiteProtectStage.CONNECT -> when (type) {
            AutoProtectedSiteType.LOGIN -> tr("HTTPS-Filter pausiert (Direkt-Tunnel)", "HTTPS filter paused (direct tunnel)")
            AutoProtectedSiteType.SHOP -> tr("Kasse/Zahlung unverändert durchgelassen", "Checkout passed through untouched")
            AutoProtectedSiteType.COOKIE_DIALOG -> tr("Consent-Domain unverändert durchgelassen", "Consent domain passed through")
            AutoProtectedSiteType.NONE -> ""
        }
        SiteProtectStage.REQUEST -> when (type) {
            AutoProtectedSiteType.LOGIN -> tr("Login-Pfad erkannt · Filter pausiert", "Login path detected · filters paused")
            AutoProtectedSiteType.SHOP -> tr("Warenkorb/Kasse · Filter pausiert", "Cart/checkout · filters paused")
            AutoProtectedSiteType.COOKIE_DIALOG -> tr("Cookie-Abfrage durchgelassen", "Cookie consent allowed through")
            AutoProtectedSiteType.NONE -> ""
        }
        SiteProtectStage.HTML_INSPECT -> when (type) {
            AutoProtectedSiteType.LOGIN -> tr("Passwortfeld erkannt · Kosmetik pausiert", "Password form detected · cosmetics paused")
            AutoProtectedSiteType.SHOP -> tr("Bezahl-SDK erkannt · Kosmetik pausiert", "Payment SDK detected · cosmetics paused")
            AutoProtectedSiteType.COOKIE_DIALOG -> tr("PUR-Abo/Consent-Wand durchgelassen", "PUR/consent wall allowed through")
            AutoProtectedSiteType.NONE -> ""
        }
    }

    /**
     * Fast host + path classification before the response body is even inspected.
     */
    fun classifyRequest(host: String, path: String): AutoProtectedSiteType {
        val h = host.trim().lowercase()
        val p = path.lowercase().substringBefore('?').substringBefore('#')

        // 1. Login / Auth / Identity / Account
        if (LOGIN_HOST_PREFIXES.any { h.startsWith(it) } ||
            LOGIN_PATH_MARKERS.any { p.contains(it) }
        ) {
            return AutoProtectedSiteType.LOGIN
        }

        // 2. Shop / Cart / Checkout / Payment
        if (SHOP_HOST_PREFIXES.any { h.startsWith(it) } ||
            SHOP_PATH_MARKERS.any { p.contains(it) }
        ) {
            return AutoProtectedSiteType.SHOP
        }

        // 3. Dedicated Cookie / Consent Gate hosts & paths
        if (COOKIE_HOST_PREFIXES.any { h.startsWith(it) } ||
            COOKIE_PATH_MARKERS.any { p.contains(it) }
        ) {
            return AutoProtectedSiteType.COOKIE_DIALOG
        }

        return AutoProtectedSiteType.NONE
    }

    /**
     * Deep HTML inspection (first 64 KB) to automatically detect Login forms, Shop/Payment
     * checkouts, and strict Consent/PUR-Abo dialogs on ANY URL — even generic paths like "/".
     */
    fun classifyHtml(host: String, path: String, html: String): AutoProtectedSiteType {
        val fromReq = classifyRequest(host, path)
        if (fromReq != AutoProtectedSiteType.NONE) return fromReq

        val sample = if (html.length > MAX_HTML_SCAN_CHARS) {
            html.substring(0, MAX_HTML_SCAN_CHARS).lowercase()
        } else {
            html.lowercase()
        }

        // 1. Login / Auth / Captcha forms in HTML
        if (LOGIN_HTML_MARKERS.any { sample.contains(it) }) {
            return AutoProtectedSiteType.LOGIN
        }

        // 2. Shop Checkout / Payment SDKs / Credit Card forms in HTML
        if (SHOP_HTML_MARKERS.any { sample.contains(it) }) {
            return AutoProtectedSiteType.SHOP
        }

        // 3. Strict Consent Wall / German PUR-Abo / Contentpass / Mandatory Cookie Gate
        if (COOKIE_WALL_HTML_MARKERS.any { sample.contains(it) }) {
            return AutoProtectedSiteType.COOKIE_DIALOG
        }

        // Dedicated consent interstitial page (<title> mentions consent/cookie/zustimmung)
        val titleStart = sample.indexOf("<title")
        if (titleStart >= 0) {
            val gt = sample.indexOf('>', titleStart)
            val titleEnd = if (gt > 0) sample.indexOf("</title>", gt) else -1
            if (gt > 0 && titleEnd > gt && titleEnd - gt < 160) {
                val title = sample.substring(gt + 1, titleEnd)
                if (COOKIE_TITLE_MARKERS.any { title.contains(it) }) {
                    return AutoProtectedSiteType.COOKIE_DIALOG
                }
            }
        }

        return AutoProtectedSiteType.NONE
    }

    private val LOGIN_HOST_PREFIXES = listOf(
        "login.", "signin.", "auth.", "sso.", "oauth.", "accounts.", "account.",
        "id.", "pass.", "myaccount.", "identity.", "secure."
    )

    private val LOGIN_PATH_MARKERS = listOf(
        "/login", "/signin", "/sign-in", "/anmelden", "/einloggen", "/oauth",
        "/auth", "/sso", "/saml", "/xui", "/2fa", "/mfa", "/otp",
        "/password", "/passwort", "/register", "/registrieren", "/signup", "/sign-up",
        "/callback"
    )

    private val LOGIN_HTML_MARKERS = listOf(
        "type=\"password\"", "type='password'",
        "autocomplete=\"current-password\"", "autocomplete=\"new-password\"",
        "autocomplete=\"one-time-code\"",
        "g-recaptcha", "h-captcha", "cf-turnstile", "challenges.cloudflare.com"
    )

    private val SHOP_HOST_PREFIXES = listOf(
        "checkout.", "pay.", "payment.", "cart.", "kasse.", "bestellen.", "shop.", "store."
    )

    private val SHOP_PATH_MARKERS = listOf(
        "/checkout", "/kasse", "/cart", "/warenkorb", "/basket", "/bag",
        "/payment", "/zahlung", "/pay/", "/billing", "/order", "/bestell",
        "/shipping", "/versand"
    )

    private val SHOP_HTML_MARKERS = listOf(
        "autocomplete=\"cc-number\"", "autocomplete=\"cc-csc\"", "autocomplete=\"cc-exp\"",
        "js.stripe.com", "paypal.com/sdk", "paypalobjects.com/api/checkout",
        "x.klarnacdn.net", "checkoutshopper-live.adyen.com",
        "woocommerce-checkout", "shopify-payment-button", "data-checkout-form"
    )

    private val COOKIE_HOST_PREFIXES = listOf(
        "consent.", "cmp.", "guce."
    )

    private val COOKIE_PATH_MARKERS = listOf(
        "/consent", "/cookie-consent", "/privacy-consent", "/pur-abo", "/cmp/"
    )

    private val COOKIE_WALL_HTML_MARKERS = listOf(
        "contentpass.net", "contentpass.de",
        "pur-abo", "pur abo", "weiter mit werbung", "mit werbung lesen",
        "werbefrei lesen", "zustimmung erforderlich", "consent-wall"
    )

    private val COOKIE_TITLE_MARKERS = listOf(
        "zustimmung", "einwilligung", "cookie-einstellungen", "cookie settings",
        "privacy consent", "datenschutzeinstellungen", "before you continue",
        "bevor sie weitergehen"
    )
}
