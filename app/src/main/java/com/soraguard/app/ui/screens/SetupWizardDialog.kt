package com.soraguard.app.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.ui.theme.SoraBadge
import com.soraguard.app.ui.theme.SoraDialogSurface
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraProgressBar
import com.soraguard.app.ui.theme.soraDpadScroll
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SetupWizardDialog(
    notificationsEnabled: Boolean,
    batteryUnrestricted: Boolean,
    vpnRunning: Boolean,
    alwaysOnEnabled: Boolean,
    caInstalledInSystem: Boolean,
    httpsMitmEnabled: Boolean,
    hasOemAutoStart: Boolean,
    isTv: Boolean = false,
    autoStartOnBoot: Boolean = false,
    hasBatterySettings: Boolean = true,
    onEnableAutoStartOnBoot: () -> Unit = {},
    onRequestNotifications: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenOemAutoStart: () -> Unit,
    onStartVpn: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    onStartCaSetup: ((Result<String>) -> Unit) -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onEnableHttpsMitm: () -> Unit,
    onDismiss: () -> Unit
) {
    var savedCaPath by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val proxySupported = !isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val totalSteps = when {
        isTv -> 2
        proxySupported -> 5
        else -> 4
    }
    val httpsDone = caInstalledInSystem && httpsMitmEnabled
    val locale = currentAppLocale()
    val oemName = remember { OemCompatibilityHelper.friendlyOemName() }
    val caSteps = remember(locale) { OemCompatibilityHelper.caInstallInstructionsForDevice() }

    val completedCount = if (isTv) {
        listOf(vpnRunning, autoStartOnBoot).count { it }
    } else {
        buildList {
            add(notificationsEnabled)
            add(batteryUnrestricted)
            add(vpnRunning)
            add(alwaysOnEnabled)
            if (proxySupported) add(httpsDone)
        }.count { it }
    }

    SoraDialogSurface(onDismissRequest = onDismiss) {
                val wizardScroll = rememberScrollState()
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(wizardScroll)
                        .soraDpadScroll(wizardScroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = ctr("SoraGuard Einrichtung", "SoraGuard Setup"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ctr("$oemName · $completedCount von $totalSteps Schritten aktiv", "$oemName · $completedCount of $totalSteps steps active"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    SoraProgressBar(
                        progress = completedCount / totalSteps.toFloat(),
                        color = SoraGuardColors.Emerald,
                        height = 6.dp
                    )

                    if (isTv) {
                        // TV / Google TV (TCL) / Amazon Fire TV streamlined 2-step DNS-VPN Wizard
                        WizardStepCard(
                            stepNumber = 1,
                            optional = false,
                            done = vpnRunning,
                            icon = Icons.Default.Shield,
                            title = ctr("TV-Schutz (DNS & CNAME) starten", "Start TV Protection (DNS & CNAME)"),
                            description = ctr(
                                "Filtert TV-Telemetrie, Tracker und Werbung systemweit über verschlüsseltes DoH/DoT – ideal für Google TV & Fire TV.",
                                "Filters TV telemetry, trackers & ads system-wide over encrypted DoH/DoT – ideal for Google TV & Fire TV."
                            ),
                            actionLabel = if (vpnRunning) ctr("Schutz läuft", "Protection active") else ctr("VPN starten", "Start VPN"),
                            onAction = onStartVpn
                        )
                        WizardStepCard(
                            stepNumber = 2,
                            optional = false,
                            done = autoStartOnBoot,
                            icon = Icons.Default.VpnLock,
                            title = ctr("Auto-Start nach TV-Neustart", "Auto-start after TV reboot"),
                            description = ctr(
                                "Aktiviert den Hintergrund-Schutz nach jedem Neustart automatisch. Bei TCL-Fernsehern zusätzlich in „Safety Guard“ freigeben.",
                                "Automatically resumes protection after every TV restart. On TCL TVs, also allow SoraGuard in \"Safety Guard\"."
                            ),
                            actionLabel = if (autoStartOnBoot) ctr("Aktiv", "Active") else ctr("Auto-Start aktivieren", "Enable auto-start"),
                            onAction = onEnableAutoStartOnBoot
                        )
                        if (hasOemAutoStart) {
                            FilledTonalButton(
                                onClick = onOpenOemAutoStart,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    ctr("$oemName Hintergrund-/Autostart öffnen", "Open $oemName background/autostart"),
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                    // Step 1: Notifications
                    WizardStepCard(
                        stepNumber = 1,
                        optional = false,
                        done = notificationsEnabled,
                        icon = Icons.Default.NotificationsActive,
                        title = ctr("Benachrichtigungen zulassen", "Allow notifications"),
                        description = ctr(
                            "Zeigt den Schutzstatus & Pause-Button in der Statusleiste und schützt das VPN vor dem Beenden.",
                            "Shows protection status & pause button in the status bar and keeps the VPN alive."
                        ),
                        actionLabel = if (notificationsEnabled) ctr("Aktiv", "Active") else ctr("Jetzt zulassen", "Allow now"),
                        onAction = onRequestNotifications
                    )

                    // Step 2: Battery optimization (+ OEM Autostart for Xiaomi/Huawei/Oppo/Vivo)
                    WizardStepCard(
                        stepNumber = 2,
                        optional = false,
                        done = batteryUnrestricted,
                        icon = Icons.Default.BatteryChargingFull,
                        title = ctr("Akku auf „Nicht eingeschränkt“", "Set battery to \"Unrestricted\""),
                        description = ctr(
                            "Verhindert, dass $oemName den VPN-Schutz im Hintergrund abschaltet.",
                            "Prevents $oemName from stopping VPN protection in the background."
                        ),
                        actionLabel = if (batteryUnrestricted) ctr("Nicht eingeschränkt", "Unrestricted") else ctr("Ausnahme anfragen", "Request exemption"),
                        onAction = onRequestBatteryExemption
                    )

                    if (hasOemAutoStart) {
                        FilledTonalButton(
                            onClick = onOpenOemAutoStart,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                ctr("Zusätzlich für $oemName: Autostart erlauben", "Extra for $oemName: Allow autostart"),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    // Step 3: Local VPN permission & start
                    WizardStepCard(
                        stepNumber = 3,
                        optional = false,
                        done = vpnRunning,
                        icon = Icons.Default.Shield,
                        title = ctr("Systemweiten VPN-Schutz starten", "Start system-wide VPN protection"),
                        description = ctr(
                            "Filtert Werbung, Tracker, Malware & CNAME-Cloaking systemweit mit verschlüsseltem DoH.",
                            "Filters ads, trackers, malware & CNAME cloaking system-wide with encrypted DoH."
                        ),
                        actionLabel = if (vpnRunning) ctr("Schutz läuft", "Protection active") else ctr("VPN starten", "Start VPN"),
                        onAction = onStartVpn
                    )

                    // Step 4 (Optional): Always-on VPN
                    WizardStepCard(
                        stepNumber = 4,
                        optional = true,
                        done = alwaysOnEnabled,
                        icon = Icons.Default.VpnLock,
                        title = ctr("Dauerhaft aktives VPN", "Always-on VPN"),
                        description = ctr(
                            "In Androids VPN-Liste beim Zahnrad neben SoraGuard „Dauerhaft aktives VPN“ einschalten (ohne „Verbindungen ohne VPN blockieren“).",
                            "In Android VPN settings, tap the gear icon next to SoraGuard and enable \"Always-on VPN\" (leave \"Block connections without VPN\" off)."
                        ),
                        actionLabel = if (alwaysOnEnabled) ctr("Dauerhaft aktiv", "Always-on active") else ctr("VPN-Einstellungen öffnen", "Open VPN settings"),
                        onAction = onOpenVpnSettings
                    )

                    // Step 5 (Optional, Android 10+): HTTPS Deep Filtering & Root CA
                    if (proxySupported) {
                    WizardStepCard(
                        stepNumber = 5,
                        optional = true,
                        done = httpsDone,
                        icon = Icons.Default.EnhancedEncryption,
                        title = ctr("HTTPS-Kosmetikfilter & CA-Zertifikat", "HTTPS Cosmetic Filter & CA Certificate"),
                        description = when {
                            httpsDone -> ctr(
                                "CA-Zertifikat ist im System vertraut und Kosmetik-/URL-Filter sind aktiv.",
                                "CA certificate is trusted by Android and cosmetic/URL filters are active."
                            )
                            caInstalledInSystem -> ctr(
                                "CA-Zertifikat erkannt! Tippe unten, um Proxy & HTTPS-Tiefenfilter direkt einzuschalten.",
                                "CA certificate detected! Tap below to enable proxy & HTTPS deep filtering."
                            )
                            savedCaPath != null && savedCaPath != "KeyChain" -> ctr(
                                "Gespeichert unter $savedCaPath.\n$caSteps",
                                "Saved to $savedCaPath.\n$caSteps"
                            )
                            savedCaPath == "KeyChain" -> ctr(
                                "Zertifikat-Installer geöffnet – bitte mit einem Namen bestätigen und anschließend HTTPS-Filter aktivieren.",
                                "Certificate installer opened – confirm a name, then enable the HTTPS filter below."
                            )
                            else -> ctr(
                                "Entfernt Werbeboxen, Cookie-Banner & Tracking-Parameter direkt in Browsern (Chrome, Edge, Samsung Internet).",
                                "Removes ad boxes, cookie banners & tracking parameters directly inside browsers (Chrome, Edge, Samsung Internet)."
                            )
                        },
                        actionLabel = when {
                            httpsDone -> ctr("Voll aktiv", "Fully active")
                            caInstalledInSystem -> ctr("HTTPS-Filter aktivieren", "Enable HTTPS filter")
                            savedCaPath != null -> ctr("Sicherheitseinstellungen öffnen", "Open security settings")
                            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                ctr("CA in Downloads speichern", "Save CA to Downloads")
                            } else {
                                ctr("CA-Zertifikat installieren", "Install CA certificate")
                            }
                        },
                        onAction = {
                            when {
                                httpsDone -> Unit
                                caInstalledInSystem -> onEnableHttpsMitm()
                                savedCaPath != null -> onOpenSecuritySettings()
                                else -> {
                                    onStartCaSetup { res ->
                                        res.onSuccess { path ->
                                            savedCaPath = path
                                        }
                                    }
                                }
                            }
                        }
                    )
                    }
                    } // end !isTv
                }

                val mandatoryDone = if (isTv) {
                    vpnRunning && autoStartOnBoot
                } else {
                    notificationsEnabled && (!hasBatterySettings || batteryUnrestricted) && vpnRunning
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(if (mandatoryDone) ctr("Fertig", "Done") else ctr("Später", "Later"), maxLines = 1, softWrap = false)
                    }
                    if (!mandatoryDone) {
                        Button(onClick = {
                            if (isTv) {
                                when {
                                    !vpnRunning -> onStartVpn()
                                    !autoStartOnBoot -> onEnableAutoStartOnBoot()
                                    else -> onDismiss()
                                }
                            } else {
                                when {
                                    !notificationsEnabled -> onRequestNotifications()
                                    hasBatterySettings && !batteryUnrestricted -> onRequestBatteryExemption()
                                    !vpnRunning -> onStartVpn()
                                    else -> onDismiss()
                                }
                            }
                        }) {
                            Text(ctr("Nächster Schritt", "Next step"), textAlign = TextAlign.Center)
                        }
                    }
                }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardStepCard(
    stepNumber: Int,
    optional: Boolean,
    done: Boolean,
    icon: ImageVector,
    title: String,
    description: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val borderColor = if (done) SoraGuardColors.Emerald.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (done) SoraGuardColors.Emerald else SoraGuardColors.Cyan,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "$stepNumber. $title",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (optional) {
                            SoraBadge(
                                text = "Optional",
                                color = SoraGuardColors.Cyan,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (done) SoraGuardColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!done) {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(actionLabel, textAlign = TextAlign.Center)
                }
            } else {
                Text(
                    text = "✓ $actionLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SoraGuardColors.Emerald
                )
            }
        }
    }
}
