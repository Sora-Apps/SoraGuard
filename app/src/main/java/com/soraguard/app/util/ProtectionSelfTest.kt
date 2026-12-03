package com.soraguard.app.util

import android.content.Context
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.soraguard.app.SoraGuardApplication
import com.soraguard.app.data.DnsProtocol
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.dns.DnsMessage
import com.soraguard.app.dns.UpstreamDnsResolver
import com.soraguard.app.vpn.ProtectionStatus
import com.soraguard.app.vpn.VpnStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

enum class SelfTestStatus {
    PASS,
    WARN,
    FAIL
}

enum class SelfTestFixAction {
    NONE,
    START_VPN,
    OPEN_NOTIFICATIONS,
    REQUEST_BATTERY,
    OPEN_VPN_SETTINGS,
    OPEN_CA_SETUP,
    ENABLE_CNAME,
    OPEN_PRIVATE_DNS_SETTINGS
}

data class SelfTestCheckItem(
    val id: String,
    val title: String,
    val status: SelfTestStatus,
    val detail: String,
    val latencyMs: Int? = null,
    val fixLabel: String? = null,
    val fixAction: SelfTestFixAction = SelfTestFixAction.NONE
)

data class SelfTestReport(
    val scorePercent: Int,
    val checks: List<SelfTestCheckItem>,
    val timestampMs: Long = System.currentTimeMillis()
)

object ProtectionSelfTest {

    suspend fun runFullSelfTest(context: Context): SelfTestReport = withContext(Dispatchers.IO) {
        val app = context.applicationContext as SoraGuardApplication
        val settings = app.settingsStore.current()
        val vpnState = VpnStateHolder.state.value
        val checks = mutableListOf<SelfTestCheckItem>()

        // 1. VPN Tunnel Active
        val vpnOk = vpnState.status == ProtectionStatus.RUNNING
        val vpnPaused = vpnState.status == ProtectionStatus.PAUSED
        val totalRules = app.filterEngine.stats.totalActiveRules
        val formattedRules = java.text.NumberFormat.getIntegerInstance(L10n.activeLocale(context)).format(totalRules)
        checks += SelfTestCheckItem(
            id = "vpn",
            title = tr(context, "Systemweiter VPN-Schutz", "System-wide VPN Protection"),
            status = when {
                vpnOk -> SelfTestStatus.PASS
                vpnPaused -> SelfTestStatus.WARN
                else -> SelfTestStatus.FAIL
            },
            detail = when {
                vpnOk -> tr(context, "Aktiv · $formattedRules Filterregeln im Speicher", "Active · $formattedRules filter rules loaded")
                vpnPaused -> tr(context, "Schutz ist pausiert – Werbung wird aktuell nicht gefiltert", "Protection is paused – ads are currently not filtered")
                else -> tr(context, "VPN-Dienst ist gestoppt", "VPN service is stopped")
            },
            fixLabel = when {
                vpnPaused -> tr(context, "Fortsetzen", "Resume")
                !vpnOk -> tr(context, "Schutz starten", "Start protection")
                else -> null
            },
            fixAction = if (!vpnOk) SelfTestFixAction.START_VPN else SelfTestFixAction.NONE
        )

        // 2. Live Filter Engine Verification (Ads blocked + Safe sites allowed)
        val adProbes = listOf(
            "doubleclick.net",
            "pagead2.googlesyndication.com",
            "criteo.com",
            "smetrics.o2online.de"
        )
        val safeProbes = listOf("www.spiegel.de", "g.whatsapp.net")
        val fStart = System.nanoTime()
        val blockedCount = adProbes.count { app.filterEngine.checkDomain(it).blocked }
        val safeAllowedCount = safeProbes.count { !app.filterEngine.checkDomain(it).blocked }
        val fMs = ((System.nanoTime() - fStart) / 1_000_000L).toInt().coerceAtLeast(1)

        checks += SelfTestCheckItem(
            id = "filter_engine",
            title = tr(context, "Werbe- & Tracker-Filterung", "Ad & Tracker Filtering"),
            status = when {
                blockedCount == adProbes.size && safeAllowedCount == safeProbes.size -> SelfTestStatus.PASS
                blockedCount > 0 -> SelfTestStatus.WARN
                else -> SelfTestStatus.FAIL
            },
            detail = tr(
                context,
                "$blockedCount/${adProbes.size} Test-Tracker blockiert · $safeAllowedCount/${safeProbes.size} sichere Seiten frei",
                "$blockedCount/${adProbes.size} test trackers blocked · $safeAllowedCount/${safeProbes.size} safe sites allowed"
            ),
            latencyMs = fMs
        )

        // 3. Live Encrypted DNS (DoH / DoT) Upstream Probe (strict: no silent plaintext fallback!)
        val provider = DnsProviders.resolve(settings.dnsProviderId, settings.customDnsUrl)
        val isEncrypted = provider.protocol == DnsProtocol.DOH || provider.protocol == DnsProtocol.DOT
        val dnsStart = System.nanoTime()
        val dnsProbeOk = runCatching {
            val resolver = UpstreamDnsResolver(
                protectSocket = { true },
                protectDatagram = { true }
            )
            try {
                val raw = DnsMessage.buildQueryForDomain(0x50A1, "example.com", DnsMessage.TYPE_A)
                val parsed = DnsMessage.parseQuery(raw) ?: return@runCatching false
                val res = resolver.resolveWithMeta(parsed, provider, allowPlaintextFallback = false)
                val info = res?.bytes?.let { DnsMessage.inspectResponse(it) }
                info != null && info.rcode == 0 && info.aRecords.isNotEmpty() && (!isEncrypted || res.usedEncrypted)
            } finally {
                resolver.close()
            }
        }.getOrDefault(false)
        val dnsMs = ((System.nanoTime() - dnsStart) / 1_000_000L).toInt().coerceAtLeast(1)

        val protoLabel = provider.protocol.shortLabel()
        checks += SelfTestCheckItem(
            id = "dns_upstream",
            title = if (isEncrypted) {
                tr(context, "Verschlüsseltes DNS ($protoLabel)", "Encrypted DNS ($protoLabel)")
            } else {
                tr(context, "DNS-Verbindung ($protoLabel)", "DNS Connection ($protoLabel)")
            },
            status = when {
                dnsProbeOk && isEncrypted -> SelfTestStatus.PASS
                dnsProbeOk -> SelfTestStatus.WARN
                else -> SelfTestStatus.FAIL
            },
            detail = when {
                dnsProbeOk && isEncrypted -> tr(context, "${provider.name} antwortet verschlüsselt", "${provider.name} responds over encrypted channel")
                dnsProbeOk -> tr(context, "${provider.name} antwortet (unverschlüsseltes UDP)", "${provider.name} responds (unencrypted UDP)")
                else -> tr(context, "${provider.name} aktuell nicht erreichbar (Internet prüfen)", "${provider.name} currently unreachable (check internet)")
            },
            latencyMs = if (dnsProbeOk) dnsMs else null
        )

        // 4. CNAME-Cloaking Protection
        val cnameEngineBlocks = app.filterEngine.checkDomain("tracker.doubleclick.net").blocked
        val cnameOk = settings.cnameCloakingProtection && cnameEngineBlocks
        checks += SelfTestCheckItem(
            id = "cname",
            title = tr(context, "CNAME-Cloaking-Schutz", "CNAME Cloaking Protection"),
            status = if (cnameOk) SelfTestStatus.PASS else SelfTestStatus.WARN,
            detail = if (cnameOk) {
                tr(
                    context,
                    "Aktiv – enttarnt versteckte First-Party-Tracker in DNS-Antworten",
                    "Active – uncovers disguised first-party trackers in DNS answers"
                )
            } else {
                tr(
                    context,
                    "Deaktiviert – getarnte CNAME-Tracker werden nicht geprüft",
                    "Disabled – disguised CNAME trackers are not inspected"
                )
            },
            fixLabel = if (!settings.cnameCloakingProtection) tr(context, "Aktivieren", "Enable") else null,
            fixAction = if (!settings.cnameCloakingProtection) SelfTestFixAction.ENABLE_CNAME else SelfTestFixAction.NONE
        )

        // 5. Local HTTPS Proxy + Root CA Live Loopback Probe (DNS+CNAME is optimal on TV / Fire TV)
        val isTv = OemCompatibilityHelper.isTelevision(context)
        val proxySupported = !isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
        val caInstalled = if (proxySupported) app.caManager.isCaInstalledInSystem() else false
        val proxyProbe = if (proxySupported && vpnOk && vpnState.proxyRunning && vpnState.proxyPort > 0) {
            probeLocalProxyBlock(vpnState.proxyPort)
        } else {
            null
        }
        val httpsTitle = tr(context, "HTTPS-Proxy & Kosmetikfilter", "HTTPS Proxy & Cosmetic Filter")
        checks += when {
            isTv -> SelfTestCheckItem(
                id = "https_proxy",
                title = tr(context, "TV-Modus (DNS & CNAME)", "TV Mode (DNS & CNAME)"),
                status = SelfTestStatus.PASS,
                detail = tr(
                    context,
                    "Optimiert für Android TV / Fire TV – systemweiter DNS- & CNAME-Schutz ohne CA-Hürde",
                    "Optimized for Android TV / Fire TV – system-wide DNS & CNAME filtering without CA hurdles"
                )
            )
            !proxySupported -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.PASS,
                detail = tr(
                    context,
                    "DNS-Filter aktiv (lokaler VPN-HTTP-Proxy erfordert Android 10+)",
                    "DNS filtering active (local VPN HTTP proxy requires Android 10+)"
                )
            )
            !settings.httpsProxyEnabled -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.WARN,
                detail = tr(context, "Optional deaktiviert (nur DNS-Filter aktiv)", "Optionally disabled (DNS filtering only)"),
                fixLabel = tr(context, "Einrichten", "Set up"),
                fixAction = SelfTestFixAction.OPEN_CA_SETUP
            )
            vpnPaused -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.WARN,
                detail = tr(context, "Schutz ist pausiert – HTTPS-Filter wartet auf Fortsetzen", "Protection is paused – HTTPS filter waiting to resume"),
                fixLabel = tr(context, "Fortsetzen", "Resume"),
                fixAction = SelfTestFixAction.START_VPN
            )
            proxyProbe != null && proxyProbe.first && settings.httpsMitmEnabled && caInstalled -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.PASS,
                detail = tr(
                    context,
                    "Proxy :${vpnState.proxyPort} blockiert (HTTP 403) · Root-CA im System vertraut",
                    "Proxy :${vpnState.proxyPort} blocking (HTTP 403) · Root CA trusted by system"
                ),
                latencyMs = proxyProbe.second
            )
            proxyProbe != null && proxyProbe.first -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.WARN,
                detail = tr(
                    context,
                    "Proxy :${vpnState.proxyPort} aktiv (HTTP 403), aber CA/Kosmetikfilter noch nicht aktiv",
                    "Proxy :${vpnState.proxyPort} active (HTTP 403), but CA/cosmetic filter not yet active"
                ),
                latencyMs = proxyProbe.second,
                fixLabel = tr(context, "CA einrichten", "Set up CA"),
                fixAction = SelfTestFixAction.OPEN_CA_SETUP
            )
            else -> SelfTestCheckItem(
                id = "https_proxy",
                title = httpsTitle,
                status = SelfTestStatus.FAIL,
                detail = tr(context, "Lokaler Proxy antwortet nicht (VPN ggf. neu starten)", "Local proxy not responding (try restarting VPN)"),
                fixLabel = tr(context, "Schutz starten", "Start protection"),
                fixAction = SelfTestFixAction.START_VPN
            )
        }

        // 6. Battery Optimization Exemption (Crucial on smartphones; TVs are wall-powered & often lack this menu)
        val pm = context.getSystemService(PowerManager::class.java)
        val batteryFree = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val hasBatteryUi = OemCompatibilityHelper.hasBatteryOptimizationSettings(context)
        checks += SelfTestCheckItem(
            id = "battery",
            title = tr(context, "Hintergrund- & Akkuschutz", "Background & Battery Protection"),
            status = if (batteryFree || (isTv && !hasBatteryUi)) SelfTestStatus.PASS else SelfTestStatus.WARN,
            detail = when {
                batteryFree -> tr(
                    context,
                    "Uneingeschränkt – System beendet SoraGuard nicht im Hintergrund",
                    "Unrestricted – system will not kill SoraGuard in the background"
                )
                isTv && !hasBatteryUi -> tr(
                    context,
                    "TV-Netzbetrieb – Hintergrund-Schutz aktiv (bei TCL ggf. in Safety Guard freigeben)",
                    "TV AC power – background protection active (whitelist in TCL Safety Guard if present)"
                )
                else -> tr(
                    context,
                    "Akku-Optimierung aktiv – Gerät kann das VPN im Standby trennen",
                    "Battery optimization active – device may disconnect VPN in standby"
                )
            },
            fixLabel = if (!batteryFree && hasBatteryUi) tr(context, "Freigeben", "Allow") else null,
            fixAction = if (!batteryFree && hasBatteryUi) SelfTestFixAction.REQUEST_BATTERY else SelfTestFixAction.NONE
        )

        // 7. Notifications & Always-On VPN Stability (Auto-Start on TV where Always-On VPN menu doesn't exist)
        val notifOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val alwaysOn = com.soraguard.app.vpn.SoraGuardVpnService.queryAlwaysOnEnabled(context) || vpnState.alwaysOnEnabled
        checks += if (isTv) {
            SelfTestCheckItem(
                id = "stability",
                title = tr(context, "TV-Autostart nach Neustart", "TV Auto-Start on Boot"),
                status = if (settings.autoStartOnBoot) SelfTestStatus.PASS else SelfTestStatus.WARN,
                detail = if (settings.autoStartOnBoot) {
                    tr(
                        context,
                        "Auto-Start nach TV-Neustart aktiv",
                        "Auto-start after TV reboot enabled"
                    )
                } else {
                    tr(
                        context,
                        "Optional: Auto-Start nach Neustart in Setup aktivieren",
                        "Optional: enable Auto-start on boot in Setup"
                    )
                }
            )
        } else {
            SelfTestCheckItem(
                id = "stability",
                title = tr(context, "Statusleiste & Dauerhaftes VPN", "Status Bar & Always-On VPN"),
                status = when {
                    notifOn && alwaysOn -> SelfTestStatus.PASS
                    notifOn -> SelfTestStatus.WARN
                    else -> SelfTestStatus.FAIL
                },
                detail = when {
                    notifOn && alwaysOn -> tr(
                        context,
                        "Benachrichtigungen an · „Dauerhaft aktives VPN“ geschützt",
                        "Notifications on · \"Always-on VPN\" enabled"
                    )
                    notifOn -> tr(
                        context,
                        "Benachrichtigungen an · Optional: „Dauerhaft aktives VPN“ in Android aktivieren",
                        "Notifications on · Optional: enable \"Always-on VPN\" in Android settings"
                    )
                    else -> tr(
                        context,
                        "Benachrichtigungen deaktiviert (erforderlich für stabilen Vordergrunddienst)",
                        "Notifications disabled (required for stable foreground service)"
                    )
                },
                fixLabel = when {
                    !notifOn -> tr(context, "Erlauben", "Allow")
                    !alwaysOn -> tr(context, "VPN-Einstellungen", "VPN Settings")
                    else -> null
                },
                fixAction = when {
                    !notifOn -> SelfTestFixAction.OPEN_NOTIFICATIONS
                    !alwaysOn -> SelfTestFixAction.OPEN_VPN_SETTINGS
                    else -> SelfTestFixAction.NONE
                }
            )
        }

        // 8. Android Private DNS Conflict Check (strict custom hostname bypasses local VPN DNS!)
        val privateDns = OemCompatibilityHelper.detectPrivateDnsStatus(context)
        checks += SelfTestCheckItem(
            id = "private_dns",
            title = tr(context, "Android „Privates DNS“", "Android Private DNS"),
            status = if (privateDns.isStrictHostnameConflict) SelfTestStatus.FAIL else SelfTestStatus.PASS,
            detail = if (privateDns.isStrictHostnameConflict) {
                tr(
                    context,
                    "Konflikt: „${privateDns.hostname}“ umgeht SoraGuards lokalen Werbefilter – bitte auf „Aus“ oder „Automatisch“ stellen",
                    "Conflict: \"${privateDns.hostname}\" bypasses SoraGuard's local ad filter – set to \"Off\" or \"Automatic\""
                )
            } else {
                tr(
                    context,
                    "Kein Konflikt – SoraGuard filtert & verschlüsselt DNS direkt",
                    "No conflict – SoraGuard filters & encrypts DNS directly"
                )
            },
            fixLabel = if (privateDns.isStrictHostnameConflict) tr(context, "Netzwerk-Einstellungen", "Network settings") else null,
            fixAction = if (privateDns.isStrictHostnameConflict) SelfTestFixAction.OPEN_PRIVATE_DNS_SETTINGS else SelfTestFixAction.NONE
        )

        val score = calculateScore(checks)
        SelfTestReport(scorePercent = score, checks = checks)
    }

    /**
     * Sends a real `CONNECT doubleclick.net:443` probe directly to our live local proxy
     * on 127.0.0.1:<port> and verifies it returns HTTP 403 Forbidden.
     */
    private fun probeLocalProxyBlock(port: Int): Pair<Boolean, Int> {
        val startNs = System.nanoTime()
        val blocked = runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", port), 1_500)
                sock.soTimeout = 2_000
                val out = sock.getOutputStream()
                out.write("CONNECT doubleclick.net:443 HTTP/1.1\r\nHost: doubleclick.net:443\r\nX-SoraGuard-SelfTest: 1\r\n\r\n".toByteArray())
                out.flush()
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                val firstLine = reader.readLine().orEmpty()
                firstLine.contains("403")
            }
        }.getOrDefault(false)
        val ms = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
        return blocked to ms
    }

    fun calculateScore(checks: List<SelfTestCheckItem>): Int {
        if (checks.isEmpty()) return 0
        var earned = 0
        for (item in checks) {
            earned += when (item.status) {
                SelfTestStatus.PASS -> 100
                SelfTestStatus.WARN -> 60
                SelfTestStatus.FAIL -> 0
            }
        }
        return (earned / checks.size).coerceIn(0, 100)
    }
}
