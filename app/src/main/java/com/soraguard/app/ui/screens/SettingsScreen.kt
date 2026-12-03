package com.soraguard.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.BuildConfig
import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.AppThemeMode
import com.soraguard.app.data.BlockResponseMode
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.ui.AppUpdateUiState
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraPanel
import com.soraguard.app.ui.theme.SoraScreenHeader
import com.soraguard.app.ui.theme.SoraToggleRow
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.ctr

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: SoraGuardSettings,
    caReady: Boolean,
    caInstalledInSystem: Boolean,
    caFingerprint: String,
    notificationsEnabled: Boolean,
    batteryUnrestricted: Boolean,
    alwaysOnEnabled: Boolean,
    isTv: Boolean = false,
    onOpenSetupWizard: () -> Unit,
    onUpdateSettings: (reloadVpn: Boolean, (SoraGuardSettings) -> SoraGuardSettings) -> Unit,
    onSaveCaToDownloads: ((Result<String>) -> Unit) -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onInstallCaLegacy: () -> Unit,
    onShareCaCert: () -> Unit,
    onRegenerateCa: () -> Unit,
    onResetHttpsExclusions: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackupJson: (String) -> Unit,
    onResetStats: () -> Unit,
    appUpdateState: AppUpdateUiState,
    appSigningFingerprint: String,
    onCheckAppUpdateNow: () -> Unit,
    onOpenAppUpdateDialog: () -> Unit
) {
    var customDnsDraft by remember(settings.customDnsUrl) { mutableStateOf(settings.customDnsUrl) }
    var proxyPortDraft by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    var showImportDialog by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var savedCaPathForGuide by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var confirmAction by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        SoraScreenHeader(title = "Setup")

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        // 0. Guided Device Setup & Background Stability
        item {
            SettingsCard(title = ctr("Geräte-Einrichtung & Dauerbetrieb", "Device Setup & Background Stability")) {
                val allStable = notificationsEnabled && batteryUnrestricted && alwaysOnEnabled
                val setupStepsTotal = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) 5 else 4
                Text(
                    text = ctr(
                        "Benachrichtigungen: ${if (notificationsEnabled) "Aktiv ✓" else "Deaktiviert"} · " +
                            "Akku: ${if (batteryUnrestricted) "Nicht eingeschränkt ✓" else "Optimiert"} · " +
                            "Dauerhaftes VPN: ${if (alwaysOnEnabled) "Aktiv ✓" else "Optional"}",
                        "Notifications: ${if (notificationsEnabled) "Active ✓" else "Disabled"} · " +
                            "Battery: ${if (batteryUnrestricted) "Unrestricted ✓" else "Optimized"} · " +
                            "Always-on VPN: ${if (alwaysOnEnabled) "Active ✓" else "Optional"}"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (allStable) SoraGuardColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = onOpenSetupWizard,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (allStable) {
                            ctr("Einrichtungs-Assistent erneut öffnen", "Re-open Setup Wizard")
                        } else {
                            ctr("Einrichtungs-Assistent starten (alle $setupStepsTotal Schritte)", "Start Setup Wizard (all $setupStepsTotal steps)")
                        }
                    )
                }
            }
        }

        // 1. DNS Server & Protocol
        item {
            SettingsCard(title = ctr("Verschlüsseltes DNS (DoH / DoT)", "Encrypted DNS (DoH / DoT)")) {
                DnsProviders.all.forEach { provider ->
                    val isSelected = settings.dnsProviderId == provider.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .soraFocusRing()
                            .selectable(
                                selected = isSelected,
                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { onUpdateSettings(true) { it.copy(dnsProviderId = provider.id) } }
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(provider.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                provider.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (settings.dnsProviderId == "custom") {
                    OutlinedTextField(
                        value = customDnsDraft,
                        onValueChange = { customDnsDraft = it },
                        label = {
                            Text(
                                ctr("Eigener Server (https://…, tls://… oder IP)", "Custom server (https://…, tls://… or IP)"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(
                        onClick = { onUpdateSettings(true) { it.copy(customDnsUrl = customDnsDraft.trim()) } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(ctr("DNS-Server übernehmen", "Apply DNS server"))
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                Text(ctr("Blockiermodus", "Blocking mode"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = settings.blockMode == BlockResponseMode.ZERO_IP,
                        onClick = { onUpdateSettings(false) { it.copy(blockMode = BlockResponseMode.ZERO_IP) } },
                        label = { Text(ctr("0.0.0.0 / :: (Empfohlen)", "0.0.0.0 / :: (Recommended)"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    )
                    FilterChip(
                        selected = settings.blockMode == BlockResponseMode.NXDOMAIN,
                        onClick = { onUpdateSettings(false) { it.copy(blockMode = BlockResponseMode.NXDOMAIN) } },
                        label = { Text("NXDOMAIN", maxLines = 1, softWrap = false) }
                    )
                }

                SettingSwitch(
                    title = ctr("IPv6-DNS filtern", "Filter IPv6 DNS"),
                    subtitle = ctr("Schützt auch IPv6-Netze (Mobilfunk & Dual-Stack WLAN)", "Protects IPv6 networks too (cellular & dual-stack Wi-Fi)"),
                    checked = settings.ipv6Enabled,
                    onCheckedChange = { v -> onUpdateSettings(true) { it.copy(ipv6Enabled = v) } }
                )
            }
        }

        // 2. Local HTTPS Filter Proxy & Root CA Certificate (Android 10+ VpnService.Builder.setHttpProxy)
        item {
            SettingsCard(title = ctr("HTTPS-Filterung & Lokales CA-Zertifikat", "HTTPS Filtering & Local CA Certificate")) {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                    Text(
                        text = ctr(
                            "Hinweis: Android unterstützt einen lokalen VPN-HTTP/HTTPS-Proxy erst ab Android 10 (API 29). Auf diesem Gerät schützt SoraGuard vollständig über den systemweiten DNS- & CNAME-Filter.",
                            "Note: Android supports a local VPN HTTP/HTTPS proxy starting with Android 10 (API 29). On this device, SoraGuard protects you via system-wide DNS & CNAME filtering."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                SettingSwitch(
                    title = ctr("Lokaler HTTP/HTTPS-Proxy", "Local HTTP/HTTPS Proxy"),
                    subtitle = ctr(
                        "Bindet 127.0.0.1:${settings.proxyPort} ans VPN (ab Android 10) und filtert URLs/CONNECT",
                        "Binds 127.0.0.1:${settings.proxyPort} to the VPN (Android 10+) and filters URLs/CONNECT"
                    ),
                    checked = settings.httpsProxyEnabled,
                    onCheckedChange = { v -> onUpdateSettings(true) { it.copy(httpsProxyEnabled = v) } }
                )

                SettingSwitch(
                    title = ctr("HTTPS-Tiefenfilterung (Kosmetik-CSS & URL-Regeln)", "HTTPS Deep Filtering (Cosmetic CSS & URL Rules)"),
                    subtitle = ctr(
                        "Erfordert installiertes CA-Zertifikat. Injiziert AdGuard-CSS & bereinigt Tracking-URLs in Browsern.",
                        "Requires installed CA certificate. Injects AdGuard CSS & strips tracking URLs in browsers."
                    ),
                    checked = settings.httpsMitmEnabled,
                    onCheckedChange = { v ->
                        onUpdateSettings(true) {
                            it.copy(
                                httpsMitmEnabled = v,
                                httpsProxyEnabled = if (v) true else it.httpsProxyEnabled
                            )
                        }
                    }
                )

                SettingSwitch(
                    title = ctr("Auto-Bypass bei Certificate Pinning", "Auto-bypass on Certificate Pinning"),
                    subtitle = ctr(
                        "Erkennt Banking-/System-Apps bei TLS-Ablehnung automatisch und lässt sie direkt durch",
                        "Automatically detects banking/system apps rejecting TLS and passes them through"
                    ),
                    checked = settings.autoBypassPinnedHttps,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(autoBypassPinnedHttps = v) } }
                )

                if (LocalDensity.current.fontScale >= 1.3f) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = proxyPortDraft,
                            onValueChange = { proxyPortDraft = it.filter { c -> c.isDigit() }.take(5) },
                            label = { Text(ctr("Proxy-Port", "Proxy port"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FilledTonalButton(
                            onClick = {
                                val p = proxyPortDraft.toIntOrNull()?.coerceIn(1024, 65535) ?: 8080
                                proxyPortDraft = p.toString()
                                onUpdateSettings(true) { it.copy(proxyPort = p) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(ctr("Port setzen", "Set port"))
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = proxyPortDraft,
                            onValueChange = { proxyPortDraft = it.filter { c -> c.isDigit() }.take(5) },
                            label = { Text(ctr("Proxy-Port", "Proxy port"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(onClick = {
                            val p = proxyPortDraft.toIntOrNull()?.coerceIn(1024, 65535) ?: 8080
                            proxyPortDraft = p.toString()
                            onUpdateSettings(true) { it.copy(proxyPort = p) }
                        }) {
                            Text(ctr("Port setzen", "Set port"), maxLines = 1, softWrap = false)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = SoraGuardColors.Cyan)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = when {
                                caInstalledInSystem -> ctr("CA-Zertifikat im System installiert ✓", "CA certificate installed in system ✓")
                                caReady -> ctr("CA erzeugt · noch nicht in Android installiert", "CA generated · not yet installed in Android")
                                else -> ctr("Noch keine CA erzeugt", "No CA generated yet")
                            },
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                caInstalledInSystem -> SoraGuardColors.Emerald
                                else -> SoraGuardColors.Amber
                            }
                        )
                        Text(
                            text = "SHA-256: $caFingerprint",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = ctr(
                        "Hinweis ab Android 11 / Samsung: Android erlaubt keine Direktinstallation mehr aus Apps. " +
                            "Tippe unten auf „CA speichern & installieren“ – SoraGuard legt SoraGuard_Root_CA.crt in deinen Downloads-Ordner und führt dich direkt zu den Sicherheitseinstellungen.",
                        "Note on Android 11+ / Samsung: Android no longer allows direct CA installs from apps. " +
                            "Tap \"Save & install CA\" below – SoraGuard saves SoraGuard_Root_CA.crt to Downloads and guides you to Security settings."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                onSaveCaToDownloads { res ->
                                    res.onSuccess { path ->
                                        savedCaPathForGuide = path
                                    }
                                }
                            } else {
                                onInstallCaLegacy()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.EnhancedEncryption, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (caInstalledInSystem) {
                                ctr("CA erneut speichern", "Save CA again")
                            } else {
                                ctr("CA speichern & installieren", "Save & install CA")
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = onShareCaCert,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(".crt", maxLines = 1, softWrap = false)
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(onClick = { confirmAction = "regen_ca" }) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(ctr("CA neu erzeugen", "Regenerate CA"))
                    }
                    TextButton(onClick = { confirmAction = "reset_https" }) {
                        Text(ctr("HTTPS-Ausnahmen (${settings.httpsExcludedDomains.size}) zurücksetzen", "Reset HTTPS exclusions (${settings.httpsExcludedDomains.size})"))
                    }
                }
                }
            }
        }

        // 3. Stealth Mode
        item {
            SettingsCard(title = ctr("Stealth-Mode (Datenschutz)", "Stealth Mode (Privacy)")) {
                SettingSwitch(
                    title = ctr("URL-Tracking-Parameter entfernen", "Strip URL tracking parameters"),
                    subtitle = ctr(
                        "Bereinigt utm_*, fbclid, gclid, si, igshid und AdGuard \$removeparam-Regeln",
                        "Strips utm_*, fbclid, gclid, si, igshid and AdGuard \$removeparam rules"
                    ),
                    checked = settings.stealthRemoveTrackingParams,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(stealthRemoveTrackingParams = v) } }
                )
                SettingSwitch(
                    title = ctr("Referer kürzen", "Trim Referer header"),
                    subtitle = ctr(
                        "Überträgt nur die Haupt-Domain statt der kompletten vorherigen URL",
                        "Sends only the root domain instead of the full previous URL"
                    ),
                    checked = settings.stealthHideReferer,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(stealthHideReferer = v) } }
                )
                SettingSwitch(
                    title = ctr("DNT & Sec-GPC senden", "Send DNT & Sec-GPC"),
                    subtitle = ctr(
                        "Signalisiert Websites „Do Not Track“ & Global Privacy Control",
                        "Signals \"Do Not Track\" & Global Privacy Control to websites"
                    ),
                    checked = settings.stealthSendDntGpc,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(stealthSendDntGpc = v) } }
                )
                SettingSwitch(
                    title = ctr("X-Client-Data entfernen", "Remove X-Client-Data"),
                    subtitle = ctr(
                        "Entfernt Chrome-Telemetrie-Header aus HTTP/HTTPS-Anfragen",
                        "Strips Chrome telemetry headers from HTTP/HTTPS requests"
                    ),
                    checked = settings.stealthStripXClientData,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(stealthStripXClientData = v) } }
                )
            }
        }

        // 4. Filter Auto-Updates, Boot & Appearance
        item {
            SettingsCard(title = ctr("Updates, System & Design", "Updates, System & Appearance")) {
                SettingSwitch(
                    title = ctr("Automatische Filter-Updates", "Automatic filter updates"),
                    subtitle = ctr("Hält AdGuard- & HaGeZi-Listen automatisch aktuell", "Keeps AdGuard & HaGeZi lists up to date automatically"),
                    checked = settings.autoUpdateFilters,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(autoUpdateFilters = v) } }
                )
                if (settings.autoUpdateFilters) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            12 to ctr("Alle 12 Std.", "Every 12h"),
                            24 to ctr("Täglich", "Daily"),
                            48 to ctr("Alle 2 Tage", "Every 2d")
                        ).forEach { (h, lbl) ->
                            FilterChip(
                                selected = settings.autoUpdateIntervalHours == h,
                                onClick = { onUpdateSettings(false) { it.copy(autoUpdateIntervalHours = h) } },
                                label = { Text(lbl, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    SettingSwitch(
                        title = ctr("Updates nur im WLAN", "Update on Wi-Fi only"),
                        subtitle = ctr("Spart mobiles Datenvolumen beim Laden großer Listen", "Saves mobile data when downloading large lists"),
                        checked = settings.updateOnlyOnWifi,
                        onCheckedChange = { v -> onUpdateSettings(false) { it.copy(updateOnlyOnWifi = v) } }
                    )
                }

                SettingSwitch(
                    title = ctr("Auto-Start nach Neustart", "Auto-start on boot"),
                    subtitle = ctr("Startet den VPN-Schutz nach einem Geräte-Neustart automatisch", "Starts VPN protection automatically after reboot"),
                    checked = settings.autoStartOnBoot,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(autoStartOnBoot = v) } }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(ctr("Design", "Theme"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        AppThemeMode.DARK to ctr("Dunkel", "Dark"),
                        AppThemeMode.LIGHT to ctr("Hell", "Light"),
                        AppThemeMode.SYSTEM to "System"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onUpdateSettings(false) { it.copy(themeMode = mode) } },
                            label = { Text(label, maxLines = 1, softWrap = false) }
                        )
                    }
                }

                if (!isTv) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        ctr("Homescreen-Widget Transparenz", "Home Screen Widget Opacity"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            35 to ctr("Leicht", "Light"),
                            55 to ctr("Transluzent", "Translucent"),
                            75 to ctr("Mittel", "Medium"),
                            92 to ctr("Deckend", "Solid")
                        ).forEach { (op, lbl) ->
                            FilterChip(
                                selected = settings.widgetOpacity == op,
                                onClick = { onUpdateSettings(false) { it.copy(widgetOpacity = op) } },
                                label = { Text(lbl, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }
        }

        // 5. App Updates (Official GitHub Releases with SHA-256 & signature verification)
        item {
            SettingsCard(title = ctr("App-Updates", "App Updates")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = null,
                        tint = if (appUpdateState.availableRelease != null) SoraGuardColors.Emerald else SoraGuardColors.Cyan
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ctr(
                                "Installiert: SoraGuard v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                "Installed: SoraGuard v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})"
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val statusLine = appUpdateState.statusText
                            ?: if (settings.autoCheckAppUpdates) {
                                ctr("Automatische Prüfung aktiv", "Automatic check enabled")
                            } else {
                                ctr("Manuelle Prüfung", "Manual check only")
                            }
                        Text(
                            text = statusLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                appUpdateState.availableRelease != null -> SoraGuardColors.Emerald
                                appUpdateState.errorMessage != null -> SoraGuardColors.Red
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                SettingSwitch(
                    title = ctr("Automatisch nach App-Updates suchen", "Automatically check for app updates"),
                    subtitle = ctr(
                        "Prüft per HTTPS & meldet neue Versionen einmalig per Pop-up und Benachrichtigung",
                        "Checks over HTTPS & notifies once per new version via pop-up and notification"
                    ),
                    checked = settings.autoCheckAppUpdates,
                    onCheckedChange = { v -> onUpdateSettings(false) { it.copy(autoCheckAppUpdates = v) } }
                )

                FilledTonalButton(
                    onClick = onCheckAppUpdateNow,
                    enabled = !appUpdateState.isChecking,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (appUpdateState.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(ctr("Prüfe …", "Checking …"))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Nach Updates suchen", "Check for updates"))
                    }
                }

                appUpdateState.availableRelease?.let { rel ->
                    Button(
                        onClick = onOpenAppUpdateDialog,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Update v${rel.versionName} anzeigen & laden", "View & download v${rel.versionName}"))
                    }
                }

                val officialRepo = BuildConfig.DEFAULT_UPDATE_URL
                    .removePrefix("https://github.com/")
                    .removeSuffix("/releases")
                    .ifBlank { "Sora-Apps/SoraGuard" }
                Text(
                    text = ctr(
                        "Offizielle GitHub-Releases ($officialRepo) · mit SHA-256- & Signaturprüfung.",
                        "Official GitHub Releases ($officialRepo) · with SHA-256 & signature verification."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 6. Backup & Reset
        item {
            SettingsCard(title = ctr("Backup & Statistiken", "Backup & Statistics")) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onExportBackup,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Exportieren (JSON)", "Export (JSON)"), maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { showImportDialog = true },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Importieren", "Import"), maxLines = 1, softWrap = false)
                    }
                }
                TextButton(onClick = { confirmAction = "reset_stats" }) {
                    Text(ctr("Blockier-Statistiken zurücksetzen", "Reset blocking statistics"), color = SoraGuardColors.Red)
                }
            }
        }

        // 7. About SoraGuard & Privacy Pledge
        item {
            SettingsCard(title = ctr("Über SoraGuard & Datenschutz", "About SoraGuard & Privacy")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = SoraGuardColors.Emerald
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SoraGuard v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${BuildConfig.APPLICATION_ID} · ${ctr("Systemsprache (DE / EN)", "System language (DE / EN)")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = ctr(
                        "100 % lokal auf deinem Gerät: Keine Cloud, kein Benutzerkonto, keine Werbung und keine Telemetrie. Alle Filterlisten, Statistiken und das Root-CA-Zertifikat verbleiben ausschließlich auf deinem Gerät.",
                        "100% local on your device: No cloud, no account, no ads, and zero telemetry. All filter lists, statistics, and your Root CA certificate stay strictly on your device."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = ctr("App-Signatur (SHA-256): $appSigningFingerprint", "App Signature (SHA-256): $appSigningFingerprint"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        }
    }

    savedCaPathForGuide?.let { savedPath ->
        AlertDialog(
            onDismissRequest = { savedCaPathForGuide = null },
            title = { Text(ctr("CA-Zertifikat in Einstellungen installieren", "Install CA Certificate in Settings")) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = ctr("Gespeichert unter: $savedPath", "Saved to: $savedPath"),
                        fontWeight = FontWeight.Bold,
                        color = SoraGuardColors.Emerald
                    )
                    Text(
                        text = ctr(
                            "So installierst du es auf ${OemCompatibilityHelper.friendlyOemName()}:\n\n" +
                                OemCompatibilityHelper.caInstallInstructionsForDevice() + "\n\n" +
                                "Danach erkennst du hier automatisch den grünen Status „Im System installiert“.",
                            "How to install on ${OemCompatibilityHelper.friendlyOemName()}:\n\n" +
                                OemCompatibilityHelper.caInstallInstructionsForDevice() + "\n\n" +
                                "Afterward you will automatically see the green \"Installed in system\" status here."
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    savedCaPathForGuide = null
                    onOpenSecuritySettings()
                }) {
                    Text(ctr("Sicherheitseinstellungen öffnen", "Open security settings"))
                }
            },
            dismissButton = {
                TextButton(onClick = { savedCaPathForGuide = null }) { Text(ctr("Schließen", "Close")) }
            }
        )
    }

    confirmAction?.let { action ->
        val (title, body, confirmLabel) = when (action) {
            "regen_ca" -> Triple(
                ctr("Root-CA wirklich neu erzeugen?", "Regenerate Root CA?"),
                ctr(
                    "Das alte CA-Zertifikat wird ungültig und du musst die neue SoraGuard_Root_CA.crt erneut in den Android-Sicherheitseinstellungen installieren.",
                    "The old CA certificate will become invalid and you will need to install the new SoraGuard_Root_CA.crt in Android security settings."
                ),
                ctr("Neu erzeugen", "Regenerate")
            )
            "reset_https" -> Triple(
                ctr("HTTPS-Ausnahmen zurücksetzen?", "Reset HTTPS exclusions?"),
                ctr(
                    "Alle selbst hinzugefügten HTTPS-Ausnahmen werden entfernt und auf die Standardliste zurückgesetzt.",
                    "All custom HTTPS exclusions will be removed and reset to the default list."
                ),
                ctr("Zurücksetzen", "Reset")
            )
            else -> Triple(
                ctr("Statistiken wirklich löschen?", "Clear all statistics?"),
                ctr(
                    "Alle Tages-, 7-/30-Tage-, Top-Tracker- und Top-App-Statistiken werden dauerhaft auf 0 zurückgesetzt.",
                    "All daily, 7/30-day, top tracker and top app statistics will be permanently reset to 0."
                ),
                ctr("Löschen", "Clear")
            )
        }
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(title) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(body)
                }
            },
            confirmButton = {
                Button(onClick = {
                    when (action) {
                        "regen_ca" -> onRegenerateCa()
                        "reset_https" -> onResetHttpsExclusions()
                        "reset_stats" -> onResetStats()
                    }
                    confirmAction = null
                }) {
                    Text(confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text(ctr("Abbrechen", "Cancel")) }
            }
        )
    }

    if (showImportDialog) {
        var jsonDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text(ctr("Backup-JSON importieren", "Import Backup JSON")) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = jsonDraft,
                        onValueChange = { jsonDraft = it },
                        placeholder = { Text(ctr("Exportiertes SoraGuard-JSON einfügen …", "Paste exported SoraGuard JSON …")) },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = jsonDraft.isNotBlank(),
                    onClick = {
                        if (jsonDraft.isNotBlank()) {
                            onImportBackupJson(jsonDraft)
                            showImportDialog = false
                        }
                    }
                ) { Text(ctr("Wiederherstellen", "Restore")) }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text(ctr("Abbrechen", "Cancel")) }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    SoraPanel {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    SoraToggleRow(
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
        horizontalPadding = 0.dp,
        verticalPadding = 4.dp
    )
}
