package com.soraguard.app.dns

/**
 * Maps major search engines and YouTube domains to their official SafeSearch / Restricted endpoints.
 */
object SafeSearchRewriter {
    private val googleDomains = setOf(
        "www.google.com", "google.com",
        "www.google.de", "google.de",
        "www.google.at", "google.at",
        "www.google.ch", "google.ch",
        "www.google.co.uk", "www.google.fr", "www.google.nl"
    )
    private val bingDomains = setOf("www.bing.com", "bing.com")
    private val ddgDomains = setOf("duckduckgo.com", "www.duckduckgo.com", "start.duckduckgo.com")
    private val youtubeDomains = setOf("www.youtube.com", "m.youtube.com", "youtube.com", "youtubei.googleapis.com")

    fun rewriteTargetFor(domain: String): String? {
        val d = domain.lowercase()
        return when {
            d in googleDomains -> "forcesafesearch.google.com"
            d in bingDomains -> "strict.bing.com"
            d in ddgDomains -> "safe.duckduckgo.com"
            d in youtubeDomains -> "restrictmoderate.youtube.com"
            else -> null
        }
    }
}
