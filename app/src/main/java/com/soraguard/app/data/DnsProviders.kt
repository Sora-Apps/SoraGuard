package com.soraguard.app.data

import com.soraguard.app.util.L10n
import com.soraguard.app.util.tr

enum class DnsProtocol {
    DOH,
    DOT,
    UDP;

    fun shortLabel(): String = when (this) {
        DOH -> "DoH"
        DOT -> "DoT"
        UDP -> "UDP"
    }
}

data class DnsProvider(
    val id: String,
    val name: String,
    val subtitle: String,
    val protocol: DnsProtocol,
    val endpoint: String,
    val bootstrapIps: List<String>,
    val port: Int = 443
)

object DnsProviders {
    private val presetsDe: List<DnsProvider> = buildPresets(german = true)
    private val presetsEn: List<DnsProvider> = buildPresets(german = false)

    val all: List<DnsProvider>
        get() = if (L10n.isGerman()) presetsDe else presetsEn

    private fun buildPresets(german: Boolean): List<DnsProvider> {
        fun t(de: String, en: String) = if (german) de else en
        return listOf(
            DnsProvider(
                id = "adguard_unfiltered_doh",
                name = t("AdGuard DNS (Ungefiltert · DoH)", "AdGuard DNS (Unfiltered · DoH)"),
                subtitle = t(
                    "Empfohlen – lokale Filter steuern alles, IPv4 & IPv6 verschlüsselt",
                    "Recommended – local filters control everything, encrypted IPv4 & IPv6"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://unfiltered.adguard-dns.com/dns-query",
                bootstrapIps = listOf("94.140.14.140", "94.140.14.141", "2a10:50c0::1:ff", "2a10:50c0::2:ff")
            ),
            DnsProvider(
                id = "adguard_default_doh",
                name = t("AdGuard DNS (Standard · DoH)", "AdGuard DNS (Default · DoH)"),
                subtitle = t(
                    "Doppelter Schutz (AdGuard Server + lokale Filter)",
                    "Double protection (AdGuard server + local filters)"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://dns.adguard-dns.com/dns-query",
                bootstrapIps = listOf("94.140.14.14", "94.140.15.15", "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff")
            ),
            DnsProvider(
                id = "adguard_dot",
                name = t("AdGuard DNS (Ungefiltert · DoT)", "AdGuard DNS (Unfiltered · DoT)"),
                subtitle = t(
                    "DNS-over-TLS auf Port 853 (IPv4 & IPv6)",
                    "DNS-over-TLS on port 853 (IPv4 & IPv6)"
                ),
                protocol = DnsProtocol.DOT,
                endpoint = "unfiltered.adguard-dns.com",
                bootstrapIps = listOf("94.140.14.140", "94.140.14.141", "2a10:50c0::1:ff", "2a10:50c0::2:ff"),
                port = 853
            ),
            DnsProvider(
                id = "cloudflare_doh",
                name = "Cloudflare (1.1.1.1 · DoH)",
                subtitle = t(
                    "Extrem schnelles DNS-over-HTTPS (IPv4 & IPv6)",
                    "Ultra-fast DNS-over-HTTPS (IPv4 & IPv6)"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://cloudflare-dns.com/dns-query",
                bootstrapIps = listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
            ),
            DnsProvider(
                id = "quad9_doh",
                name = t("Quad9 (Malware-Schutz · DoH)", "Quad9 (Malware Protection · DoH)"),
                subtitle = t(
                    "Schweizer Non-Profit mit Bedrohungsschutz",
                    "Swiss non-profit with threat blocking"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://dns.quad9.net/dns-query",
                bootstrapIps = listOf("9.9.9.9", "149.112.112.112", "2620:fe::fe", "2620:fe::9")
            ),
            DnsProvider(
                id = "mullvad_doh",
                name = "Mullvad DNS (No-Logs · DoH)",
                subtitle = t(
                    "Datenschutzfokus ohne Protokollierung",
                    "Privacy-focused with zero logging"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://dns.mullvad.net/dns-query",
                bootstrapIps = listOf("194.242.2.2", "194.242.2.3", "2a07:e340::2")
            ),
            DnsProvider(
                id = "custom",
                name = t("Benutzerdefiniert (DoH / DoT / IP)", "Custom (DoH / DoT / IP)"),
                subtitle = t(
                    "Eigener https://, tls:// oder IP-Server",
                    "Custom https://, tls:// or IP server"
                ),
                protocol = DnsProtocol.DOH,
                endpoint = "https://unfiltered.adguard-dns.com/dns-query",
                bootstrapIps = listOf("94.140.14.140", "94.140.14.141", "2a10:50c0::1:ff", "2a10:50c0::2:ff")
            )
        )
    }

    fun resolve(providerId: String, customEndpoint: String): DnsProvider {
        if (providerId == "custom" && customEndpoint.isNotBlank()) {
            val trimmed = customEndpoint.trim()
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> DnsProvider(
                    id = "custom",
                    name = tr("Benutzerdefiniert (DoH)", "Custom (DoH)"),
                    subtitle = trimmed,
                    protocol = DnsProtocol.DOH,
                    endpoint = trimmed,
                    // Empty bootstrapIps so OkHttp resolves the custom server's real IP via system DNS
                    bootstrapIps = emptyList()
                )
                trimmed.startsWith("tls://", ignoreCase = true) -> {
                    val hostPort = trimmed.substring(6).substringBefore("/")
                    val (host, port) = parseHostAndPort(hostPort, defaultPort = 853)
                    DnsProvider(
                        id = "custom",
                        name = tr("Benutzerdefiniert (DoT)", "Custom (DoT)"),
                        subtitle = trimmed,
                        protocol = DnsProtocol.DOT,
                        endpoint = host,
                        bootstrapIps = emptyList(),
                        port = port
                    )
                }
                else -> {
                    val (host, port) = parseHostAndPort(trimmed, defaultPort = 53)
                    DnsProvider(
                        id = "custom",
                        name = tr("Benutzerdefiniert (UDP)", "Custom (UDP)"),
                        subtitle = if (host.contains(':')) "[$host]:$port" else "$host:$port",
                        protocol = DnsProtocol.UDP,
                        endpoint = host,
                        bootstrapIps = listOf(host),
                        port = port
                    )
                }
            }
        }
        val list = all
        return list.firstOrNull { it.id == providerId } ?: list.first()
    }

    internal fun parseHostAndPort(raw: String, defaultPort: Int): Pair<String, Int> {
        val s = raw.trim()
        if (s.startsWith("[")) {
            val closeIdx = s.indexOf(']')
            if (closeIdx > 1) {
                val host = s.substring(1, closeIdx)
                val rest = s.substring(closeIdx + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
                return host to port
            }
        }
        // Bare IPv6 address (multiple colons, no brackets)
        val firstColon = s.indexOf(':')
        val lastColon = s.lastIndexOf(':')
        if (firstColon >= 0 && firstColon != lastColon) {
            return s to defaultPort
        }
        if (firstColon > 0) {
            val host = s.substring(0, firstColon)
            val port = s.substring(firstColon + 1).toIntOrNull() ?: defaultPort
            return host to port
        }
        return s to defaultPort
    }
}
