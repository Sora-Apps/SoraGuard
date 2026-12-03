package com.soraguard.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.soraguard.app.ui.SoraGuardViewModel
import com.soraguard.app.ui.screens.AppUpdateDialog
import com.soraguard.app.ui.screens.DashboardScreen
import com.soraguard.app.ui.screens.RulesHubScreen
import com.soraguard.app.ui.screens.SelfTestDialog
import com.soraguard.app.ui.screens.SettingsScreen
import com.soraguard.app.ui.screens.SetupWizardDialog
import com.soraguard.app.ui.screens.StatsHubScreen
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraGuardTheme
import com.soraguard.app.ui.theme.SoraHairline
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.util.AppUpdateNotificationHelper
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.SelfTestFixAction
import com.soraguard.app.util.ctr
import com.soraguard.app.util.tr
import com.soraguard.app.vpn.ProtectionStatus
import com.soraguard.app.widget.SoraGuardWidgetProvider

private data class NavTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

class MainActivity : ComponentActivity() {

    private val viewModel: SoraGuardViewModel by viewModels()
    private var lastVpnConsentLaunchMs: Long = 0L
    private val showAlwaysOnConflictState = mutableStateOf(false)

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            showAlwaysOnConflictState.value = false
            viewModel.startVpn()
        } else {
            val elapsedMs = SystemClock.elapsedRealtime() - lastVpnConsentLaunchMs
            if (elapsedMs in 0..450L) {
                // Android silently cancels VpnDialogs within ~15-200ms when another app holds Always-on VPN
                showAlwaysOnConflictState.value = true
            } else {
                viewModel.showMessage(tr(this, "VPN-Berechtigung wurde nicht erteilt", "VPN permission was not granted"))
            }
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification status */ }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("auto_start_vpn", false)) {
            intent.removeExtra("auto_start_vpn")
            requestAndStartVpn()
        }
        if (intent.getBooleanExtra(AppUpdateNotificationHelper.EXTRA_OPEN_APP_UPDATE, false)) {
            intent.removeExtra(AppUpdateNotificationHelper.EXTRA_OPEN_APP_UPDATE)
            viewModel.checkForAppUpdates(manual = false, forceOpenDialog = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (intent?.getBooleanExtra("auto_start_vpn", false) == true) {
            intent?.removeExtra("auto_start_vpn")
            requestAndStartVpn()
        } else {
            requestNotificationPermissionIfNeeded()
        }
        if (intent?.getBooleanExtra(AppUpdateNotificationHelper.EXTRA_OPEN_APP_UPDATE, false) == true) {
            intent?.removeExtra(AppUpdateNotificationHelper.EXTRA_OPEN_APP_UPDATE)
            viewModel.checkForAppUpdates(manual = false, forceOpenDialog = true)
        }

        setContent {
            val shieldLabel = ctr("Schutz", "Shield")
            val activityLabel = ctr("Aktivität", "Activity")
            val rulesLabel = ctr("Regeln", "Rules")
            val tabs = remember(shieldLabel, activityLabel, rulesLabel) {
                listOf(
                    NavTab(shieldLabel, Icons.Outlined.Shield, Icons.Filled.Shield),
                    NavTab(activityLabel, Icons.AutoMirrored.Outlined.ShowChart, Icons.AutoMirrored.Filled.ShowChart),
                    NavTab(rulesLabel, Icons.AutoMirrored.Outlined.ListAlt, Icons.AutoMirrored.Filled.ListAlt),
                    NavTab("Setup", Icons.Outlined.Settings, Icons.Filled.Settings)
                )
            }
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val settingsLoaded by viewModel.settingsLoaded.collectAsStateWithLifecycle()
            val vpnState by viewModel.vpnState.collectAsStateWithLifecycle()
            val filters by viewModel.filters.collectAsStateWithLifecycle()
            val compiledStats by viewModel.compiledStats.collectAsStateWithLifecycle()
            val isLoadingFilters by viewModel.isLoadingFilters.collectAsStateWithLifecycle()
            val logs by viewModel.trafficLogs.collectAsStateWithLifecycle()
            val autoProtectedSites by viewModel.autoProtectedSites.collectAsStateWithLifecycle()
            val autoProtectedTypeCounts by viewModel.autoProtectedTypeCounts.collectAsStateWithLifecycle()
            val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
            val isLoadingApps by viewModel.isLoadingApps.collectAsStateWithLifecycle()
            val caReady by viewModel.caReady.collectAsStateWithLifecycle()
            val caInstalledInSystem by viewModel.caInstalledInSystem.collectAsStateWithLifecycle()
            val caFingerprint by viewModel.caFingerprint.collectAsStateWithLifecycle()
            val appSigningFingerprint by viewModel.appSigningFingerprint.collectAsStateWithLifecycle()
            val notificationsEnabled by viewModel.notificationsEnabled.collectAsStateWithLifecycle()
            val batteryUnrestricted by viewModel.batteryUnrestricted.collectAsStateWithLifecycle()
            val privateDnsStatus by viewModel.privateDnsStatus.collectAsStateWithLifecycle()
            val hasActiveWidget by viewModel.hasActiveWidget.collectAsStateWithLifecycle()
            val selectedStatsDays by viewModel.selectedStatsDays.collectAsStateWithLifecycle()
            val periodStats by viewModel.periodStatsSummary.collectAsStateWithLifecycle()
            val topTrackers by viewModel.topTrackers.collectAsStateWithLifecycle()
            val topApps by viewModel.topApps.collectAsStateWithLifecycle()
            val selfTestRunning by viewModel.selfTestRunning.collectAsStateWithLifecycle()
            val selfTestReport by viewModel.selfTestReport.collectAsStateWithLifecycle()
            val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
            val snackbarMsg by viewModel.snackbarMessage.collectAsStateWithLifecycle()

            var selectedTab by rememberSaveable { mutableIntStateOf(0) }
            var activitySubTab by rememberSaveable { mutableIntStateOf(0) }
            var showWizardManual by rememberSaveable { mutableStateOf(false) }
            var showSelfTestDialog by rememberSaveable { mutableStateOf(false) }
            var autoWizardShownThisSession by rememberSaveable { mutableStateOf(false) }
            var autoRestoreAttemptedThisSession by rememberSaveable { mutableStateOf(false) }
            val showAlwaysOnConflict by showAlwaysOnConflictState
            val snackbarHostState = remember { SnackbarHostState() }

            LaunchedEffect(settingsLoaded) {
                if (settingsLoaded && !autoRestoreAttemptedThisSession) {
                    autoRestoreAttemptedThisSession = true
                    val shouldAutoResume = settings.protectionWanted ||
                        com.soraguard.app.vpn.SoraGuardVpnService.queryAlwaysOnEnabled(this@MainActivity)
                    if (shouldAutoResume &&
                        vpnState.status == com.soraguard.app.vpn.ProtectionStatus.STOPPED &&
                        runCatching { VpnService.prepare(this@MainActivity) }.getOrNull() == null
                    ) {
                        viewModel.startVpn()
                    }
                }
            }

            LaunchedEffect(settingsLoaded, settings.onboardingDismissed) {
                if (settingsLoaded && !autoWizardShownThisSession && !settings.onboardingDismissed) {
                    autoWizardShownThisSession = true
                    showWizardManual = true
                }
            }

            LaunchedEffect(snackbarMsg?.id) {
                snackbarMsg?.let { ev ->
                    snackbarHostState.showSnackbar(ev.message)
                    viewModel.consumeSnackbar()
                }
            }

            LaunchedEffect(appUpdateState.pendingConfirmIntent) {
                val confirmIntent = appUpdateState.pendingConfirmIntent
                if (confirmIntent != null) {
                    viewModel.consumePendingInstallConfirmIntent()
                    runCatching { startActivity(confirmIntent) }
                }
            }

            val isTv = viewModel.isTelevision
            val hasBatterySettings = remember { OemCompatibilityHelper.hasBatteryOptimizationSettings(this@MainActivity) }
            val cfg = androidx.compose.ui.platform.LocalConfiguration.current
            val useSideRail = isTv || cfg.screenWidthDp >= 640

            SoraGuardTheme(themeMode = settings.themeMode) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    bottomBar = {
                        if (!useSideRail) {
                            SoraBottomBar(
                                tabs = tabs,
                                selectedIndex = selectedTab,
                                onSelect = { selectedTab = it }
                            )
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .displayCutoutPadding()
                            .then(
                                if (isTv) Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
                                else Modifier
                            )
                    ) {
                        if (useSideRail) {
                            SoraNavigationRail(
                                tabs = tabs,
                                selectedIndex = selectedTab,
                                onSelect = { selectedTab = it }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .widthIn(max = 760.dp)
                                    .fillMaxSize()
                            ) {
                                when (selectedTab) {
                                    0 -> DashboardScreen(
                                        settings = settings,
                                        vpnState = vpnState,
                                        compiledStats = compiledStats,
                                        filters = filters,
                                        autoProtectedSites = autoProtectedSites,
                                        autoProtectedTypeCounts = autoProtectedTypeCounts,
                                        caReady = caInstalledInSystem,
                                        notificationsEnabled = notificationsEnabled,
                                        batteryUnrestricted = batteryUnrestricted,
                                        privateDnsStatus = privateDnsStatus,
                                        hasActiveWidget = hasActiveWidget,
                                        isTv = isTv,
                                        onOpenSetupWizard = { showWizardManual = true },
                                    onToggleProtection = {
                                        if (vpnState.status.isActiveOrPaused) {
                                            viewModel.stopVpn()
                                        } else {
                                            requestAndStartVpn()
                                        }
                                    },
                                    onTogglePause = { viewModel.togglePauseVpn() },
                                    onToggleAutoProtectLogin = { enabled ->
                                        viewModel.updateSettings { it.copy(autoProtectLogin = enabled) }
                                    },
                                    onToggleAutoProtectShop = { enabled ->
                                        viewModel.updateSettings { it.copy(autoProtectShop = enabled) }
                                    },
                                    onToggleAutoProtectCookieDialog = { enabled ->
                                        viewModel.updateSettings { it.copy(autoProtectCookieDialog = enabled) }
                                    },
                                        onOpenPrivateDnsSettings = {
                                            OemCompatibilityHelper.safeOpenPrivateDnsSettings(this@MainActivity)
                                        },
                                        onEnableAutoBoot = {
                                            viewModel.updateSettings { it.copy(autoStartOnBoot = true) }
                                            viewModel.showMessage(
                                                tr(this@MainActivity, "Auto-Start nach Neustart aktiviert", "Auto-start on boot enabled")
                                            )
                                        },
                                        onEnableFilterAutoUpdate = {
                                            viewModel.updateSettings { it.copy(autoUpdateFilters = true) }
                                            viewModel.showMessage(
                                                tr(this@MainActivity, "Automatische Filter-Updates aktiviert", "Automatic filter updates enabled")
                                            )
                                        },
                                        onSwitchToEncryptedDns = {
                                            viewModel.updateSettings(reloadVpn = true) {
                                                it.copy(dnsProviderId = "adguard_unfiltered_doh")
                                            }
                                            viewModel.showMessage(
                                                tr(this@MainActivity, "Verschlüsseltes DoH aktiviert", "Encrypted DoH enabled")
                                            )
                                        },
                                        onEnableFilterById = { id -> viewModel.toggleFilter(id, true) },
                                        onDismissRecommendation = { id -> viewModel.dismissRecommendation(id) },
                                        onRunSelfTest = {
                                            showSelfTestDialog = true
                                            viewModel.runSelfTest()
                                        },
                                        onPinHomeWidget = {
                                            val pinned = SoraGuardWidgetProvider.requestPinWidget(this@MainActivity)
                                            if (!pinned) {
                                                viewModel.showMessage(
                                                    tr(
                                                        this@MainActivity,
                                                        "Tipp: Auf dem Startbildschirm lange drücken → Widgets → SoraGuard hinzufügen",
                                                        "Tip: Long-press your home screen → Widgets → add SoraGuard"
                                                    )
                                                )
                                            }
                                        },
                                        availableUpdate = appUpdateState.availableRelease,
                                        onOpenUpdateDialog = { viewModel.openUpdateDialog() }
                                    )

                                    1 -> StatsHubScreen(
                                        activeTab = activitySubTab,
                                        onSelectTab = { activitySubTab = it },
                                        selectedStatsDays = selectedStatsDays,
                                        onSelectStatsDays = { d -> viewModel.setStatsDays(d) },
                                        periodStats = periodStats,
                                        topTrackers = topTrackers,
                                        topApps = topApps,
                                        logEntries = logs,
                                        onQuickAllowDomain = { d -> viewModel.quickAllowDomain(d) },
                                        onQuickBlockDomain = { d -> viewModel.quickBlockDomain(d) },
                                        onAddHttpsExclusion = { d -> viewModel.addHttpsExclusion(d) },
                                        onSetAppMode = { pkg, mode -> viewModel.setAppFirewallMode(pkg, mode) },
                                        onCopiedNotice = { msg -> viewModel.showMessage(msg) },
                                        onClearLogs = { viewModel.clearLogs() }
                                    )

                                    2 -> RulesHubScreen(
                                        settings = settings,
                                        caInstalledInSystem = caInstalledInSystem,
                                        filters = filters,
                                        compiledStats = compiledStats,
                                        isLoadingFilters = isLoadingFilters,
                                        installedApps = installedApps,
                                        isLoadingApps = isLoadingApps,
                                        isTv = isTv,
                                        onEnsureAppsLoaded = { viewModel.loadInstalledAppsIfNeeded() },
                                        onSetAppMode = { pkg, mode -> viewModel.setAppFirewallMode(pkg, mode) },
                                        onToggleCname = { v ->
                                            viewModel.updateSettings { it.copy(cnameCloakingProtection = v) }
                                        },
                                        onToggleHttpsProxy = { v ->
                                            viewModel.updateSettings(reloadVpn = true) { it.copy(httpsProxyEnabled = v) }
                                        },
                                        onToggleStealth = { v ->
                                            viewModel.updateSettings { it.copy(stealthRemoveTrackingParams = v) }
                                        },
                                        onToggleSafeSearch = { v ->
                                            viewModel.updateSettings(reloadVpn = true) { it.copy(safeSearchEnabled = v) }
                                        },
                                        onOpenHttpsSetup = { selectedTab = 3 },
                                        onToggleFilter = { id, en -> viewModel.toggleFilter(id, en) },
                                        onUpdateAllNow = { viewModel.updateAllFiltersNow() },
                                        onAddCustomFilter = { name, url -> viewModel.addCustomFilter(name, url) },
                                        onDeleteCustomFilter = { id -> viewModel.deleteCustomFilter(id) },
                                        onSaveCustomRules = { rules -> viewModel.saveCustomRules(rules) },
                                        onTestRule = { input -> viewModel.testFilterInput(input) }
                                    )

                                    3 -> SettingsScreen(
                                        settings = settings,
                                        caReady = caReady,
                                        caInstalledInSystem = caInstalledInSystem,
                                        caFingerprint = caFingerprint,
                                        notificationsEnabled = notificationsEnabled,
                                        batteryUnrestricted = batteryUnrestricted,
                                        alwaysOnEnabled = vpnState.alwaysOnEnabled,
                                        isTv = isTv,
                                        onOpenSetupWizard = { showWizardManual = true },
                                        onUpdateSettings = { reload, fn -> viewModel.updateSettings(reload, fn) },
                                        onSaveCaToDownloads = { onDone ->
                                            viewModel.saveCaToDownloads { res ->
                                                res.onFailure {
                                                    viewModel.showMessage(tr(this@MainActivity, "Fehler beim Speichern: ${it.message}", "Save failed: ${it.message}"))
                                                }
                                                onDone(res)
                                            }
                                        },
                                        onOpenSecuritySettings = {
                                            OemCompatibilityHelper.safeOpenSecuritySettings(this@MainActivity)
                                        },
                                        onInstallCaLegacy = {
                                            viewModel.createInstallCaIntent { intent ->
                                                runCatching { startActivity(intent) }
                                                    .onFailure {
                                                        viewModel.showMessage(
                                                            tr(
                                                                this@MainActivity,
                                                                "Bitte .crt-Datei exportieren und über Einstellungen → Sicherheit installieren",
                                                                "Please export the .crt file and install via Settings → Security"
                                                            )
                                                        )
                                                    }
                                            }
                                        },
                                        onShareCaCert = {
                                            viewModel.createShareCaCertIntent { intent ->
                                                runCatching {
                                                    startActivity(
                                                        Intent.createChooser(
                                                            intent,
                                                            tr(this@MainActivity, "CA-Zertifikat speichern/teilen", "Save/share CA certificate")
                                                        )
                                                    )
                                                }.onFailure { err ->
                                                    viewModel.showMessage(tr(this@MainActivity, "Teilen fehlgeschlagen: ${err.message}", "Share failed: ${err.message}"))
                                                }
                                            }
                                        },
                                        onRegenerateCa = { viewModel.regenerateCa() },
                                        onResetHttpsExclusions = { viewModel.resetHttpsExclusions() },
                                        onExportBackup = {
                                            viewModel.createShareBackupIntent { intent ->
                                                runCatching {
                                                    startActivity(
                                                        Intent.createChooser(
                                                            intent,
                                                            tr(this@MainActivity, "SoraGuard Backup speichern", "Save SoraGuard backup")
                                                        )
                                                    )
                                                }.onFailure { err ->
                                                    viewModel.showMessage(tr(this@MainActivity, "Teilen fehlgeschlagen: ${err.message}", "Share failed: ${err.message}"))
                                                }
                                            }
                                        },
                                        onImportBackupJson = { json -> viewModel.importBackupJson(json) },
                                        onResetStats = { viewModel.resetStats() },
                                        appUpdateState = appUpdateState,
                                        appSigningFingerprint = appSigningFingerprint,
                                        onCheckAppUpdateNow = {
                                            viewModel.checkForAppUpdates(manual = true)
                                        },
                                        onOpenAppUpdateDialog = { viewModel.openUpdateDialog() }
                                    )
                                }
                            }
                        }

                        if (showWizardManual) {
                            val oemAutoStartIntent = remember {
                                OemCompatibilityHelper.resolveOemAutoStartIntent(this@MainActivity)
                            }
                            SetupWizardDialog(
                                notificationsEnabled = notificationsEnabled,
                                batteryUnrestricted = batteryUnrestricted,
                                vpnRunning = vpnState.status.isActiveOrPaused,
                                alwaysOnEnabled = vpnState.alwaysOnEnabled,
                                caInstalledInSystem = caInstalledInSystem,
                                httpsMitmEnabled = settings.httpsMitmEnabled,
                                hasOemAutoStart = oemAutoStartIntent != null,
                                isTv = isTv,
                                autoStartOnBoot = settings.autoStartOnBoot,
                                hasBatterySettings = hasBatterySettings,
                                onEnableAutoStartOnBoot = {
                                    viewModel.updateSettings { it.copy(autoStartOnBoot = true) }
                                    viewModel.showMessage(
                                        tr(this@MainActivity, "Auto-Start nach Neustart aktiviert", "Auto-start on boot enabled")
                                    )
                                },
                                onRequestNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(
                                            this@MainActivity,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        runCatching {
                                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }.onFailure { openAppNotificationSettings() }
                                    } else {
                                        openAppNotificationSettings()
                                    }
                                },
                                onRequestBatteryExemption = { requestIgnoreBatteryOptimizations() },
                                onOpenOemAutoStart = {
                                    oemAutoStartIntent?.let { runCatching { startActivity(it) } }
                                },
                                onStartVpn = { requestAndStartVpn() },
                                onOpenVpnSettings = {
                                    OemCompatibilityHelper.safeOpenVpnSettings(this@MainActivity)
                                },
                                onStartCaSetup = { onDone ->
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                        viewModel.saveCaToDownloads { res ->
                                            res.onSuccess { p ->
                                                viewModel.showMessage(tr(this@MainActivity, "Zertifikat gespeichert unter $p", "Certificate saved to $p"))
                                            }.onFailure { err ->
                                                viewModel.showMessage(tr(this@MainActivity, "Fehler: ${err.message}", "Error: ${err.message}"))
                                            }
                                            onDone(res)
                                        }
                                    } else {
                                        viewModel.createInstallCaIntent { intent ->
                                            val launched = runCatching {
                                                startActivity(intent)
                                                "KeyChain"
                                            }
                                            onDone(launched)
                                        }
                                    }
                                },
                                onOpenSecuritySettings = {
                                    OemCompatibilityHelper.safeOpenSecuritySettings(this@MainActivity)
                                },
                                onEnableHttpsMitm = {
                                    viewModel.updateSettings(reloadVpn = true) {
                                        it.copy(httpsProxyEnabled = true, httpsMitmEnabled = true)
                                    }
                                    viewModel.showMessage(tr(this@MainActivity, "HTTPS-Proxy & Kosmetikfilter aktiviert", "HTTPS proxy & cosmetic filter enabled"))
                                },
                                onDismiss = {
                                    showWizardManual = false
                                    viewModel.updateSettings { it.copy(onboardingDismissed = true) }
                                }
                            )
                        }

                        if (showAlwaysOnConflict) {
                            AlertDialog(
                                onDismissRequest = { showAlwaysOnConflictState.value = false },
                                title = {
                                    Text(
                                        text = ctr("Anderes VPN blockiert den Start", "Another VPN is blocking startup"),
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                text = {
                                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                        Text(
                                            text = ctr(
                                                "Auf deinem Gerät hat eine andere App aktuell „Dauerhaft aktives VPN“ eingeschaltet. Android erlaubt immer nur ein VPN gleichzeitig.\n\nÖffne die VPN-Einstellungen, deaktiviere dort beim Zahnrad der anderen App „Dauerhaft aktives VPN“ und starte SoraGuard danach erneut.",
                                                "Another app currently has \"Always-on VPN\" enabled on this device. Android only allows one active VPN at a time.\n\nOpen VPN settings, disable \"Always-on VPN\" on the other app, then start SoraGuard again."
                                            ),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                },
                                confirmButton = {
                                    Button(onClick = {
                                        showAlwaysOnConflictState.value = false
                                        OemCompatibilityHelper.safeOpenVpnSettings(this@MainActivity)
                                    }) {
                                        Text(ctr("VPN-Einstellungen öffnen", "Open VPN settings"))
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showAlwaysOnConflictState.value = false }) {
                                        Text(ctr("Schließen", "Close"))
                                    }
                                }
                            )
                        }

                        if (!showWizardManual && !showSelfTestDialog && appUpdateState.showDialog && appUpdateState.availableRelease != null) {
                            AppUpdateDialog(
                                state = appUpdateState,
                                onStartDownload = { viewModel.downloadAvailableUpdate() },
                                onCancelDownload = { viewModel.cancelUpdateDownload() },
                                onInstallReadyApk = { viewModel.installReadyUpdate() },
                                onOpenUnknownSourcesSettings = {
                                    runCatching { startActivity(viewModel.createUnknownSourcesIntent()) }
                                        .onFailure {
                                            runCatching {
                                                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                                            }.onFailure {
                                                OemCompatibilityHelper.safeOpenAppDetailsSettings(this@MainActivity)
                                                viewModel.showMessage(
                                                    tr(
                                                        this@MainActivity,
                                                        "Bitte in den Geräte-Einstellungen „Unbekannte Apps installieren“ für SoraGuard aktivieren",
                                                        "Please enable \"Install unknown apps\" for SoraGuard in device settings"
                                                    )
                                                )
                                            }
                                        }
                                },
                                onDismiss = { viewModel.dismissUpdateDialog() }
                            )
                        }

                        if (showSelfTestDialog) {
                            SelfTestDialog(
                                isRunning = selfTestRunning,
                                report = selfTestReport,
                                onRerun = { viewModel.runSelfTest() },
                                onFixAction = { action ->
                                    when (action) {
                                        SelfTestFixAction.START_VPN -> {
                                            if (vpnState.status == ProtectionStatus.PAUSED) {
                                                viewModel.resumeVpnAndRunSelfTest()
                                            } else {
                                                requestAndStartVpn()
                                            }
                                        }
                                        SelfTestFixAction.OPEN_NOTIFICATIONS -> openAppNotificationSettings()
                                        SelfTestFixAction.REQUEST_BATTERY -> requestIgnoreBatteryOptimizations()
                                        SelfTestFixAction.OPEN_VPN_SETTINGS -> {
                                            OemCompatibilityHelper.safeOpenVpnSettings(this@MainActivity)
                                        }
                                        SelfTestFixAction.OPEN_CA_SETUP -> {
                                            showSelfTestDialog = false
                                            selectedTab = 3
                                        }
                                        SelfTestFixAction.ENABLE_CNAME -> {
                                            viewModel.enableCnameAndRunSelfTest()
                                        }
                                        SelfTestFixAction.OPEN_PRIVATE_DNS_SETTINGS -> {
                                            OemCompatibilityHelper.safeOpenPrivateDnsSettings(this@MainActivity)
                                        }
                                        SelfTestFixAction.NONE -> Unit
                                    }
                                },
                                onDismiss = { showSelfTestDialog = false }
                            )
                        }
                        }
                    }
                }
            }
        }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSystemHealth()
        viewModel.checkForAppUpdates(manual = false)
    }

    override fun onPause() {
        super.onPause()
        SoraGuardWidgetProvider.requestUpdate(this, force = true)
    }

    private fun openAppNotificationSettings() {
        OemCompatibilityHelper.safeOpenAppNotificationSettings(this)
    }

    @android.annotation.SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(
            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                OemCompatibilityHelper.safeOpenAppDetailsSettings(this)
            }
        }
    }

    private fun requestAndStartVpn() {
        val prepareResult = runCatching { VpnService.prepare(this) }
        if (prepareResult.isFailure) {
            viewModel.showMessage(
                tr(
                    this,
                    "VPN-Dienst wird von diesem Gerät oder Profil blockiert.",
                    "VPN service is restricted on this device or profile."
                )
            )
            return
        }
        val prepareIntent = prepareResult.getOrNull()
        if (prepareIntent != null) {
            lastVpnConsentLaunchMs = SystemClock.elapsedRealtime()
            runCatching {
                vpnConsentLauncher.launch(prepareIntent)
            }.onFailure {
                viewModel.showMessage(
                    tr(
                        this,
                        "VPN-Bestätigungsdialog konnte auf diesem Gerät nicht geöffnet werden.",
                        "Could not open VPN confirmation dialog on this device."
                    )
                )
            }
        } else {
            viewModel.startVpn()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }
}

/**
 * Responsive left-side Navigation Rail for Android TV / Google TV (TCL 55C7L), Fire TV Sticks,
 * Tablets & Landscape mode — makes D-Pad Left reach tabs effortlessly from any list row.
 */
@Composable
private fun SoraNavigationRail(
    tabs: List<NavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.onSurface
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant

    Row(modifier = Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(96.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.surface)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = index == selectedIndex
                val tabShape = RoundedCornerShape(12.dp)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(tabShape)
                        .soraFocusRing(tabShape)
                        .background(
                            if (selected) SoraGuardColors.Cyan.copy(alpha = 0.12f)
                            else androidx.compose.ui.graphics.Color.Transparent
                        )
                        .clickable(role = Role.Tab, onClick = { onSelect(index) })
                        .padding(vertical = 10.dp, horizontal = 4.dp)
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) SoraGuardColors.Cyan else inactiveColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) activeColor else inactiveColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        androidx.compose.material3.VerticalDivider(
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
    }
}

/**
 * Calm, flat 4-tab Swiss-Japanese navigation bar with 1dp top hairline
 * and minimalist Sora-Cyan active dot below the active label.
 */
@Composable
private fun SoraBottomBar(
    tabs: List<NavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.onSurface
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
    ) {
        SoraHairline()
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = index == selectedIndex
                    val interaction = remember { MutableInteractionSource() }
                    val tabShape = RoundedCornerShape(10.dp)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(tabShape)
                            .soraFocusRing(tabShape)
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(index) }
                            )
                            .padding(vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.icon,
                            contentDescription = tab.label,
                            tint = if (selected) activeColor else inactiveColor,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = tab.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) activeColor else inactiveColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) SoraGuardColors.Cyan else androidx.compose.ui.graphics.Color.Transparent
                                )
                        )
                    }
                }
            }
        }
    }
}
