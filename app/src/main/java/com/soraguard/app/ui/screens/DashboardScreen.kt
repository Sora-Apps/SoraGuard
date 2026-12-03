package com.soraguard.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.R
import com.soraguard.app.data.DnsProtocol
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.data.FilterSubscriptionEntity
import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.filter.CompiledFilterStats
import com.soraguard.app.proxy.AutoProtectedSiteEvent
import com.soraguard.app.proxy.AutoProtectedSiteType
import com.soraguard.app.proxy.SiteContextClassifier
import com.soraguard.app.ui.theme.SoraBadge
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraHairline
import com.soraguard.app.ui.theme.SoraPanel
import com.soraguard.app.ui.theme.SoraSectionHeader
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.util.AppUpdateRelease
import com.soraguard.app.util.DeviceOem
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.PrivateDnsStatus
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale
import com.soraguard.app.vpn.ProtectionStatus
import com.soraguard.app.vpn.VpnRuntimeState
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.cos
import kotlin.math.sin

private data class SmartRecommendation(
    val id: String,
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val onApply: () -> Unit
)

private data class TechniqueStatCell(
    val title: String,
    val subtitle: String,
    val count: Long,
    val dotColor: Color
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    settings: SoraGuardSettings,
    vpnState: VpnRuntimeState,
    compiledStats: CompiledFilterStats,
    filters: List<FilterSubscriptionEntity>,
    autoProtectedSites: List<AutoProtectedSiteEvent>,
    autoProtectedTypeCounts: Map<AutoProtectedSiteType, Int>,
    caReady: Boolean,
    notificationsEnabled: Boolean,
    batteryUnrestricted: Boolean,
    privateDnsStatus: PrivateDnsStatus,
    hasActiveWidget: Boolean,
    isTv: Boolean = false,
    onOpenSetupWizard: () -> Unit,
    onToggleProtection: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleAutoProtectLogin: (Boolean) -> Unit,
    onToggleAutoProtectShop: (Boolean) -> Unit,
    onToggleAutoProtectCookieDialog: (Boolean) -> Unit,
    onOpenPrivateDnsSettings: () -> Unit,
    onEnableAutoBoot: () -> Unit,
    onEnableFilterAutoUpdate: () -> Unit,
    onSwitchToEncryptedDns: () -> Unit,
    onEnableFilterById: (String) -> Unit,
    onDismissRecommendation: (String) -> Unit,
    onRunSelfTest: () -> Unit,
    onPinHomeWidget: () -> Unit,
    availableUpdate: AppUpdateRelease? = null,
    onOpenUpdateDialog: () -> Unit = {}
) {
    val locale = currentAppLocale()
    val numFmt = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val timeFmt = remember(locale) { SimpleDateFormat("HH:mm", locale) }

    val isRunning = vpnState.status == ProtectionStatus.RUNNING
    val isPaused = vpnState.status == ProtectionStatus.PAUSED
    val isStarting = vpnState.status == ProtectionStatus.STARTING
    val isActiveOrPaused = vpnState.status.isActiveOrPaused

    // Gentle 60s ticker solely for live session uptime display while VPN is active
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isRunning, vpnState.startedAtMs) {
        if (isRunning && vpnState.startedAtMs > 0L) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(60_000L)
            }
        }
    }

    val statusDotColor by animateColorAsState(
        targetValue = when {
            isRunning -> SoraGuardColors.Emerald
            isPaused -> SoraGuardColors.Amber
            isStarting -> SoraGuardColors.Cyan
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        },
        animationSpec = tween(250),
        label = "status_dot"
    )

    val provider = remember(settings.dnsProviderId, settings.customDnsUrl) {
        DnsProviders.resolve(settings.dnsProviderId, settings.customDnsUrl)
    }
    val providerShortName = remember(provider.id, provider.name) {
        provider.name.substringBefore(" (").trim()
    }
    val protoShort = provider.protocol.shortLabel()
    val totalRuleCount = compiledStats.totalActiveRules

    // Live 4-Layer Defense state (elegantly represented as cardinal markers on the Shield Dial)
    val dnsLayerActive = isRunning
    val cnameLayerActive = isRunning && settings.cnameCloakingProtection
    val httpsMitmReady = isRunning && vpnState.proxyRunning && caReady && settings.httpsMitmEnabled
    val httpsLayerActive = httpsMitmReady || (isRunning && vpnState.proxyRunning)
    val stealthLayerActive = isRunning && (settings.stealthRemoveTrackingParams || settings.stealthSendDntGpc)
    val layerStates = listOf(dnsLayerActive, cnameLayerActive, httpsLayerActive, stealthLayerActive)
    val activeLayersCount = layerStates.count { it }

    val activeStackLine = buildList {
        add("$providerShortName $protoShort")
        if (cnameLayerActive) add("CNAME")
        if (httpsMitmReady) add("HTTPS")
        else if (httpsLayerActive) add("Proxy")
        if (stealthLayerActive) add("Stealth")
    }.joinToString(" · ")

    val heroTitle = when {
        isRunning && activeLayersCount >= 3 -> ctr("Vollständig geschützt", "Fully protected")
        isRunning -> ctr("Schutz aktiv", "Protection active")
        isPaused -> ctr("Schutz pausiert", "Protection paused")
        isStarting -> ctr("Schutz startet…", "Starting protection…")
        else -> ctr("Schutz inaktiv", "Protection off")
    }

    val heroPrimaryMeta = when {
        isRunning -> activeStackLine
        isPaused -> ctr("Filter vorübergehend angehalten", "Filtering temporarily paused")
        else -> ctr(
            "Tippe auf das Schild, um den Schutz zu starten",
            "Tap the shield to activate local protection"
        )
    }
    val heroUptimeMeta = if (isRunning && vpnState.startedAtMs > 0L) {
        val elapsed = (nowMs - vpnState.startedAtMs).coerceAtLeast(0L)
        ctr(
            "Aktiv seit ${StatsAnalytics.formatSessionUptime(elapsed, locale)}",
            "Active for ${StatsAnalytics.formatSessionUptime(elapsed, locale)}"
        )
    } else null

    // Unique per-technique real engine breakdown (not duplicated in Aktivität, Live-Protokoll, or Widgets!)
    val totalBlockedConsistent = maxOf(settings.totalBlocked, settings.todayBlocked)
    val dnsDirectBlocked = (totalBlockedConsistent - settings.cnameBlocked).coerceAtLeast(0L)
    val techniqueCells = listOf(
        TechniqueStatCell(
            title = ctr("DNS & Werbung", "DNS & Ads"),
            subtitle = ctr("Tracker-Domains blockiert", "Tracker domains blocked"),
            count = dnsDirectBlocked,
            dotColor = SoraGuardColors.Red
        ),
        TechniqueStatCell(
            title = ctr("CNAME enttarnt", "CNAME unmasked"),
            subtitle = ctr("Getarnte First-Party", "Disguised first-party"),
            count = settings.cnameBlocked,
            dotColor = SoraGuardColors.Cyan
        ),
        TechniqueStatCell(
            title = ctr("URLs bereinigt", "URLs cleaned"),
            subtitle = ctr("utm, fbclid & gclid entfernt", "utm, fbclid & gclid stripped"),
            count = settings.paramsStripped,
            dotColor = SoraGuardColors.Purple
        ),
        TechniqueStatCell(
            title = ctr("Kosmetik-Filter", "Cosmetic filters"),
            subtitle = ctr("Werbeboxen & Banner", "Ad boxes & cookie banners"),
            count = settings.cosmeticInjected,
            dotColor = SoraGuardColors.Emerald
        )
    )

    // System durability / integrity completeness (5 steps on Android 10+ phones, 4 on Android 8-9, 2 on TV)
    val proxySupported = !isTv && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
    val httpsReady = caReady && settings.httpsMitmEnabled
    val setupStepsDone = if (isTv) {
        listOf(isActiveOrPaused, settings.autoStartOnBoot).count { it }
    } else {
        buildList {
            add(notificationsEnabled)
            add(batteryUnrestricted)
            add(isActiveOrPaused)
            add(vpnState.alwaysOnEnabled)
            if (proxySupported) add(httpsReady)
        }.count { it }
    }
    val setupStepsTotal = when {
        isTv -> 2
        proxySupported -> 5
        else -> 4
    }
    val allIntegrityOk = setupStepsDone == setupStepsTotal && !privateDnsStatus.isStrictHostnameConflict

    // Smart context recommendations (rendered quietly as hairline rows)
    val oem = remember { OemCompatibilityHelper.detectOem() }
    val recommendations = buildList {
        if (!allIntegrityOk && "setup_wizard" !in settings.dismissedRecommendations) {
            add(
                SmartRecommendation(
                    id = "setup_wizard",
                    title = ctr(
                        "Geräte-Einrichtung ($setupStepsDone/$setupStepsTotal)",
                        "Device setup ($setupStepsDone/$setupStepsTotal)"
                    ),
                    subtitle = ctr(
                        "Für stabilen Dauerbetrieb & HTTPS-Schutz abschließen.",
                        "Finish setup for uninterrupted background & HTTPS protection."
                    ),
                    actionLabel = ctr("Öffnen", "Open"),
                    onApply = onOpenSetupWizard
                )
            )
        }
        if (!settings.autoStartOnBoot && "auto_boot" !in settings.dismissedRecommendations) {
            add(
                SmartRecommendation(
                    id = "auto_boot",
                    title = ctr("Auto-Start nach Neustart", "Auto-start on boot"),
                    subtitle = ctr(
                        "Schutz nach Geräte-Neustart automatisch wieder aktivieren.",
                        "Automatically resume protection after restarting your device."
                    ),
                    actionLabel = ctr("Aktivieren", "Enable"),
                    onApply = onEnableAutoBoot
                )
            )
        }
        if (provider.protocol == DnsProtocol.UDP && "enc_dns" !in settings.dismissedRecommendations) {
            add(
                SmartRecommendation(
                    id = "enc_dns",
                    title = ctr("Verschlüsseltes DNS (DoH)", "Encrypted DNS (DoH)"),
                    subtitle = ctr(
                        "Schützt DNS-Anfragen vor Mitlesen im WLAN & Mobilfunk.",
                        "Encrypts DNS queries on Wi-Fi and mobile networks."
                    ),
                    actionLabel = ctr("Wechseln", "Switch"),
                    onApply = onSwitchToEncryptedDns
                )
            )
        }
        if (oem == DeviceOem.SAMSUNG && "hagezi_samsung_xiaomi" !in settings.dismissedRecommendations) {
            val samsungFilter = filters.find { it.id == "hagezi_samsung_xiaomi" }
            if (samsungFilter != null && !samsungFilter.enabled) {
                add(
                    SmartRecommendation(
                        id = "hagezi_samsung_xiaomi",
                        title = ctr("Samsung-Telemetrie filtern", "Block Samsung telemetry"),
                        subtitle = ctr(
                            "Aktiviert den passenden HaGeZi-Filter gegen Galaxy-System-Tracker.",
                            "Enables the matching HaGeZi list against Galaxy system trackers."
                        ),
                        actionLabel = ctr("Aktivieren", "Enable"),
                        onApply = { onEnableFilterById("hagezi_samsung_xiaomi") }
                    )
                )
            }
        }
        if (!settings.autoUpdateFilters && "auto_upd" !in settings.dismissedRecommendations) {
            add(
                SmartRecommendation(
                    id = "auto_upd",
                    title = ctr("Automatische Filter-Updates", "Automatic filter updates"),
                    subtitle = ctr(
                        "Hält alle Filterlisten leise im WLAN aktuell.",
                        "Silently keeps all filter lists fresh on Wi-Fi."
                    ),
                    actionLabel = ctr("Aktivieren", "Enable"),
                    onApply = onEnableFilterAutoUpdate
                )
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Minimal Editorial Header (NO redundant power switch here — Shield Core is the single ON/OFF!)
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SoraGuard",
                        fontSize = 24.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = ctr(
                            "${numFmt.format(totalRuleCount)} Regeln · ${filters.count { it.enabled }} Listen",
                            "${numFmt.format(totalRuleCount)} rules · ${filters.count { it.enabled }} lists"
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                HeroUtilityChip(
                    icon = Icons.Default.VerifiedUser,
                    label = ctr("Selbsttest", "Self-test"),
                    accent = SoraGuardColors.Cyan,
                    onClick = onRunSelfTest
                )
            }
        }

        // Optional VPN error banner
        if (!vpnState.lastError.isNullOrBlank()) {
            item(key = "vpn_error") {
                SoraPanel(borderColor = SoraGuardColors.Red.copy(alpha = 0.45f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = SoraGuardColors.Red,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = vpnState.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Optional App Update Banner
        if (availableUpdate != null) {
            item(key = "update_banner") {
                SoraPanel(borderColor = SoraGuardColors.Cyan.copy(alpha = 0.4f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenUpdateDialog)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = SoraGuardColors.Cyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ctr(
                                    "SoraGuard v${availableUpdate.versionName} verfügbar",
                                    "SoraGuard v${availableUpdate.versionName} available"
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = ctr("Tippen für Details & sicheres Update", "Tap for details & verified update"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Optional Private DNS Conflict Warning
        if (privateDnsStatus.isStrictHostnameConflict) {
            item(key = "private_dns_warn") {
                SoraPanel(borderColor = SoraGuardColors.Amber.copy(alpha = 0.45f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPrivateDnsSettings)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = SoraGuardColors.Amber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = ctr(
                                    "Privates DNS aktiv (${privateDnsStatus.hostname ?: "Benutzerdefiniert"})",
                                    "Private DNS active (${privateDnsStatus.hostname ?: "Custom"})"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SoraGuardColors.Amber
                            )
                            Text(
                                text = ctr(
                                    "Umgeht lokale DNS-Filter. In Android-Einstellungen auf „Aus“ stellen.",
                                    "Bypasses local DNS filters. Set to \"Off\" in Android settings."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 2. Iconic Centerpiece Hero: Sculptural Sora Kumiko Shield Monolith
        //    - Single unambiguous ON/OFF control: tapping the Shield turns protection ON or OFF
        //    - Single unambiguous Pause pill below: temporarily pauses/resumes without confusion
        item(key = "shield_monolith_hero") {
            SoraPanel(kumikoWatermark = true) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SoraShieldMonolith(
                        layerStates = layerStates,
                        status = vpnState.status,
                        onClick = { onToggleProtection() }
                    )

                    // Centered Status Title & Active Stack Line
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = heroTitle,
                                fontSize = 20.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.3).sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = heroPrimaryMeta,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isRunning) SoraGuardColors.Cyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (heroUptimeMeta != null) {
                            Text(
                                text = heroUptimeMeta,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Single Unambiguous Secondary Action Strip (Pause/Resume or Enable + optional Widget)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isActiveOrPaused) {
                            HeroUtilityChip(
                                icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                label = if (isPaused) ctr("Fortsetzen", "Resume") else ctr("Kurz pausieren", "Pause briefly"),
                                accent = if (isPaused) SoraGuardColors.Emerald else SoraGuardColors.Amber,
                                onClick = onTogglePause
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SoraGuardColors.Cyan,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onToggleProtection)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PowerSettingsNew,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = ctr("Schutz aktivieren", "Enable protection"),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        if (!isTv && !hasActiveWidget) {
                            HeroUtilityChip(
                                icon = Icons.Default.Widgets,
                                label = "Widget",
                                onClick = onPinHomeWidget
                            )
                        }
                    }
                }
            }
        }

        // 3. Unique Card: „Abwehr nach Technik“ (2×2 Swiss metric grid — zero duplication with Live-Protokoll!)
        item(key = "defense_by_technique") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = ctr("Abwehr nach Technik", "Defense by Technique"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = ctr("Gesamt", "Total"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SoraPanel {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        TechniqueMetricTile(
                            cell = techniqueCells[0],
                            formattedCount = numFmt.format(techniqueCells[0].count),
                            modifier = Modifier.weight(1f)
                        )
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        TechniqueMetricTile(
                            cell = techniqueCells[1],
                            formattedCount = numFmt.format(techniqueCells[1].count),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    SoraHairline()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        TechniqueMetricTile(
                            cell = techniqueCells[2],
                            formattedCount = numFmt.format(techniqueCells[2].count),
                            modifier = Modifier.weight(1f)
                        )
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        TechniqueMetricTile(
                            cell = techniqueCells[3],
                            formattedCount = numFmt.format(techniqueCells[3].count),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 4. Live Automatic Site Protection (hidden on TV where local HTTPS browser proxy isn't used)
        if (!isTv) {
            item(key = "auto_site_protection") {
                AutoSiteProtectionLiveCard(
                    vpnStatus = vpnState.status,
                    proxyRunning = vpnState.proxyRunning,
                    autoProtectLogin = settings.autoProtectLogin,
                    autoProtectShop = settings.autoProtectShop,
                    autoProtectCookieDialog = settings.autoProtectCookieDialog,
                    autoProtectedSites = autoProtectedSites,
                    autoProtectedTypeCounts = autoProtectedTypeCounts,
                    numFmt = numFmt,
                    timeFmt = timeFmt,
                    onToggleLogin = { onToggleAutoProtectLogin(!settings.autoProtectLogin) },
                    onToggleShop = { onToggleAutoProtectShop(!settings.autoProtectShop) },
                    onToggleCookieDialog = { onToggleAutoProtectCookieDialog(!settings.autoProtectCookieDialog) }
                )
            }
        }

        // 5. Quiet Recommendations (ONLY when unapplied & undismissed)
        if (recommendations.isNotEmpty()) {
            item(key = "recommendations") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoraSectionHeader(title = ctr("Empfehlungen", "Recommendations"))
                    SoraPanel {
                        recommendations.forEachIndexed { idx, rec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = rec.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = rec.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = SoraGuardColors.Cyan.copy(alpha = if (SoraGuardColors.IsDark) 0.16f else 0.11f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(onClick = rec.onApply)
                                ) {
                                    Text(
                                        text = rec.actionLabel,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = SoraGuardColors.Cyan,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDismissRecommendation(rec.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = ctr("Ausblenden", "Dismiss"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            if (idx < recommendations.lastIndex) {
                                SoraHairline(startIndent = 16.dp)
                            }
                        }
                    }
                }
            }
        }

        item(key = "bottom_spacer") {
            Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * Iconic SoraGuard Centerpiece Monolith:
 * Grand-Seiko-inspired precision 60-tick horology bezel + 4 cardinal defense-layer jewels
 * (DNS / CNAME / HTTPS / Stealth) + whisper-soft Sora optical halo framing the M2 Kumiko shield.
 * Unmistakable hero centerpiece that acts as the single ON/OFF power control.
 */
@Composable
private fun SoraShieldMonolith(
    layerStates: List<Boolean>,
    status: ProtectionStatus,
    onClick: () -> Unit
) {
    val activeLayers = layerStates.count { it }
    val targetSweep = when (status) {
        ProtectionStatus.RUNNING -> (activeLayers.toFloat() / layerStates.size.coerceAtLeast(1).toFloat()) * 360f
        ProtectionStatus.PAUSED -> 360f
        ProtectionStatus.STARTING -> 180f
        ProtectionStatus.STOPPED -> 0f
    }
    val animatedSweep by animateFloatAsState(
        targetValue = targetSweep,
        animationSpec = tween(480),
        label = "monolith_sweep"
    )
    val primaryArcColor by animateColorAsState(
        targetValue = when (status) {
            ProtectionStatus.RUNNING -> SoraGuardColors.Emerald
            ProtectionStatus.PAUSED -> SoraGuardColors.Amber
            ProtectionStatus.STARTING -> SoraGuardColors.Cyan
            ProtectionStatus.STOPPED -> MaterialTheme.colorScheme.outline
        },
        animationSpec = tween(320),
        label = "monolith_arc_color"
    )
    val haloTint by animateColorAsState(
        targetValue = when (status) {
            ProtectionStatus.RUNNING -> SoraGuardColors.Cyan
            ProtectionStatus.PAUSED -> SoraGuardColors.Amber
            ProtectionStatus.STARTING -> SoraGuardColors.Cyan
            ProtectionStatus.STOPPED -> Color.Transparent
        },
        animationSpec = tween(350),
        label = "monolith_halo"
    )
    val isDark = SoraGuardColors.IsDark
    val cyan = SoraGuardColors.Cyan
    val emerald = SoraGuardColors.Emerald
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val tickBaseColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.24f else 0.28f)
    val innerDiscColor = if (isDark) Color(0xFF0E131E) else Color(0xFFF8FAFC)
    val innerBorderColor = MaterialTheme.colorScheme.outline

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(164.dp)
            .clip(CircleShape)
            .soraFocusRing(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Canvas(modifier = Modifier.size(164.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension / 2f

            // 1. Whisper-soft optical Sora halo (refined depth, zero loud neon)
            if (haloTint != Color.Transparent) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            haloTint.copy(alpha = if (isDark) 0.20f else 0.13f),
                            haloTint.copy(alpha = if (isDark) 0.06f else 0.04f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    ),
                    radius = maxR,
                    center = center
                )
            }

            // 2. Swiss horology precision bezel: 60 micro-ticks
            val outerTickR = maxR - 3.dp.toPx()
            for (i in 0 until 60) {
                val isCardinal = i % 15 == 0
                val isMajor = i % 5 == 0
                if (isCardinal) continue // Reserved for 4 cardinal defense-layer jewels
                val angle = Math.toRadians((i * 6 - 90).toDouble())
                val len = if (isMajor) 5.5.dp.toPx() else 2.8.dp.toPx()
                val strokeW = if (isMajor) 1.2.dp.toPx() else 0.8.dp.toPx()
                drawLine(
                    color = if (isMajor) tickBaseColor.copy(alpha = tickBaseColor.alpha * 1.45f) else tickBaseColor,
                    start = Offset(
                        center.x + ((outerTickR - len) * cos(angle)).toFloat(),
                        center.y + ((outerTickR - len) * sin(angle)).toFloat()
                    ),
                    end = Offset(
                        center.x + (outerTickR * cos(angle)).toFloat(),
                        center.y + (outerTickR * sin(angle)).toFloat()
                    ),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }

            // 3. 4 Cardinal Defense-Layer Jewels (12=DNS, 3=CNAME, 6=HTTPS, 9=Stealth)
            val jewelR = outerTickR - 2.5.dp.toPx()
            for (idx in 0 until 4) {
                val lit = layerStates.getOrElse(idx) { false }
                val angle = Math.toRadians((idx * 90 - 90).toDouble())
                val jCenter = Offset(
                    center.x + (jewelR * cos(angle)).toFloat(),
                    center.y + (jewelR * sin(angle)).toFloat()
                )
                drawCircle(
                    color = when {
                        status == ProtectionStatus.PAUSED -> primaryArcColor.copy(alpha = 0.85f)
                        lit -> emerald
                        else -> tickBaseColor
                    },
                    radius = if (lit) 3.dp.toPx() else 2.2.dp.toPx(),
                    center = jCenter
                )
            }

            // 4. Precision Status Ring + Inner Smoked Glass Disc
            val ringR = maxR - 15.dp.toPx()
            val strokePx = 3.dp.toPx()
            val arcTopLeft = Offset(center.x - ringR, center.y - ringR)
            val arcSize = Size(ringR * 2f, ringR * 2f)

            // Matte inner disc
            drawCircle(
                color = innerDiscColor,
                radius = ringR - 5.dp.toPx(),
                center = center
            )
            drawCircle(
                color = innerBorderColor.copy(alpha = 0.65f),
                radius = ringR - 5.dp.toPx(),
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Ring track
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Active status ring sweep (Sora-Cyan → Emerald gradient when running)
            if (animatedSweep > 1f) {
                val ringBrush = if (status == ProtectionStatus.RUNNING) {
                    Brush.sweepGradient(
                        0.0f to cyan,
                        0.5f to emerald,
                        1.0f to cyan,
                        center = center
                    )
                } else {
                    Brush.linearGradient(listOf(primaryArcColor, primaryArcColor))
                }
                drawArc(
                    brush = ringBrush,
                    startAngle = -90f,
                    sweepAngle = animatedSweep,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        // Large Iconic M2 Kumiko Shield Emblem at the heart of the dial
        Image(
            painter = painterResource(id = R.drawable.ic_soraguard_emblem),
            contentDescription = "SoraGuard",
            modifier = Modifier.size(92.dp)
        )
    }
}

@Composable
private fun TechniqueMetricTile(
    cell: TechniqueStatCell,
    formattedCount: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(cell.dotColor)
            )
            Text(
                text = cell.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = formattedCount,
            fontSize = 21.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = cell.subtitle,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AutoSiteProtectionLiveCard(
    vpnStatus: ProtectionStatus,
    proxyRunning: Boolean,
    autoProtectLogin: Boolean,
    autoProtectShop: Boolean,
    autoProtectCookieDialog: Boolean,
    autoProtectedSites: List<AutoProtectedSiteEvent>,
    autoProtectedTypeCounts: Map<AutoProtectedSiteType, Int>,
    numFmt: NumberFormat,
    timeFmt: SimpleDateFormat,
    onToggleLogin: () -> Unit,
    onToggleShop: () -> Unit,
    onToggleCookieDialog: () -> Unit
) {
    val anyActive = autoProtectLogin || autoProtectShop || autoProtectCookieDialog
    val isLive = vpnStatus == ProtectionStatus.RUNNING && proxyRunning && anyActive
    val isPaused = vpnStatus == ProtectionStatus.PAUSED && anyActive
    val loginHits = autoProtectedTypeCounts[AutoProtectedSiteType.LOGIN] ?: 0
    val shopHits = autoProtectedTypeCounts[AutoProtectedSiteType.SHOP] ?: 0
    val cookieHits = autoProtectedTypeCounts[AutoProtectedSiteType.COOKIE_DIALOG] ?: 0
    val totalHits = loginHits + shopHits + cookieHits

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = ctr("Automatischer Seitenschutz", "Automatic Site Protection"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val statusColor = when {
                isLive -> SoraGuardColors.Emerald
                isPaused -> SoraGuardColors.Amber
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val statusText = when {
                isLive -> ctr("● Echtzeit", "● Live")
                isPaused -> ctr("Pausiert", "Paused")
                anyActive -> ctr("Bereit", "Ready")
                else -> ctr("Aus", "Off")
            }
            SoraBadge(text = statusText, color = statusColor)
        }

        SoraPanel {
            Column(modifier = Modifier.fillMaxWidth()) {
                AutoProtectToggleRow(
                    title = ctr("Login-Seiten", "Login pages"),
                    subtitle = ctr("Anmelden, Passwortfelder & Weiterleitungen", "Sign-ins, password fields & redirects"),
                    selected = autoProtectLogin,
                    hitCount = loginHits,
                    onClick = onToggleLogin
                )
                SoraHairline(startIndent = 16.dp)
                AutoProtectToggleRow(
                    title = ctr("Shop & Kasse", "Shop & Checkout"),
                    subtitle = ctr("Warenkorb, Bestell-Buttons & Bezahlfenster", "Cart, checkout & payment dialogs"),
                    selected = autoProtectShop,
                    hitCount = shopHits,
                    onClick = onToggleShop
                )
                SoraHairline(startIndent = 16.dp)
                AutoProtectToggleRow(
                    title = ctr("Pflicht-Cookie-Wände", "Mandatory cookie walls"),
                    subtitle = ctr("Lässt PUR-Abo-Abfragen durch, verhindert Einfrieren", "Allows consent walls so pages never freeze"),
                    selected = autoProtectCookieDialog,
                    hitCount = cookieHits,
                    onClick = onToggleCookieDialog
                )

                SoraHairline()

                // Real-time activity stream ("wer was gemacht hat in Echtzeit")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isLive -> SoraGuardColors.Emerald
                                        isPaused -> SoraGuardColors.Amber
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    }
                                )
                        )
                        Text(
                            text = ctr("ECHTZEIT-AKTIVITÄT", "REAL-TIME ACTIVITY"),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (totalHits > 0) {
                            ctr("${numFmt.format(totalHits)} geschützt", "${numFmt.format(totalHits)} protected")
                        } else if (isLive) {
                            ctr("Überwacht aktiv", "Monitoring live")
                        } else {
                            ctr("Inaktiv", "Idle")
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (totalHits > 0) SoraGuardColors.Cyan else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (autoProtectedSites.isEmpty()) {
                    Text(
                        text = if (isLive) {
                            ctr(
                                "Sobald eine App oder Website einen Login, eine Kasse oder eine Pflicht-Cookie-Wand öffnet, erscheint hier live, wer was geschützt hat.",
                                "As soon as an app or site opens a login, checkout, or consent wall, live activity appears here."
                            )
                        } else {
                            ctr(
                                "Schutz aktivieren, um Logins, Kassen & Cookie-Wände in Echtzeit zu überwachen.",
                                "Enable protection to monitor logins, checkouts & consent walls in real time."
                            )
                        },
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 13.dp)
                    )
                } else {
                    val recent = autoProtectedSites.take(5)
                    recent.forEachIndexed { idx, ev ->
                        val typeColor = when (ev.type) {
                            AutoProtectedSiteType.LOGIN -> SoraGuardColors.Cyan
                            AutoProtectedSiteType.SHOP -> SoraGuardColors.Emerald
                            AutoProtectedSiteType.COOKIE_DIALOG -> SoraGuardColors.Amber
                            AutoProtectedSiteType.NONE -> SoraGuardColors.Cyan
                        }
                        val timeStr = remember(ev.timestampMs, timeFmt) {
                            timeFmt.format(Date(ev.timestampMs))
                        }
                        val categoryLabel = SiteContextClassifier.localizedLabel(ev.type)
                        val actionLine = buildAnnotatedString {
                            if (!ev.appName.isNullOrBlank()) {
                                withStyle(
                                    SpanStyle(
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                                        fontWeight = FontWeight.Medium
                                    )
                                ) {
                                    append(ev.appName)
                                }
                                append(" · ")
                            }
                            withStyle(SpanStyle(color = typeColor, fontWeight = FontWeight.SemiBold)) {
                                append(categoryLabel)
                            }
                            if (ev.actionDetail.isNotBlank()) {
                                append(" · ")
                                append(ev.actionDetail)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 5.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(typeColor)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = ev.domain,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (ev.hitCount > 1) {
                                        SoraBadge(text = "×${ev.hitCount}", color = typeColor)
                                    }
                                    Text(
                                        text = timeStr,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = actionLine,
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (idx < recent.lastIndex) {
                            SoraHairline(startIndent = 33.dp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun AutoProtectToggleRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    hitCount: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .soraFocusRing(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) SoraGuardColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                !selected -> ctr("Aus", "Off")
                hitCount > 0 -> ctr("Aktiv · ${hitCount}×", "On · ${hitCount}×")
                else -> ctr("Aktiv", "On")
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) SoraGuardColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun HeroUtilityChip(
    icon: ImageVector,
    label: String,
    accent: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .soraFocusRing(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
