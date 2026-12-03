package com.soraguard.app.ui

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.soraguard.app.SoraGuardApplication
import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.BackupManager
import com.soraguard.app.data.FilterSubscriptionEntity
import com.soraguard.app.data.PeriodStatsSummary
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.data.TopAppRow
import com.soraguard.app.data.TopTrackerRow
import com.soraguard.app.data.TrafficLogEntry
import com.soraguard.app.filter.CompiledFilterStats
import com.soraguard.app.filter.FilterDecision
import com.soraguard.app.filter.FilterUpdateWorker
import com.soraguard.app.util.AppInstallSessionEvent
import com.soraguard.app.util.AppUpdateCheckWorker
import com.soraguard.app.util.AppUpdateManager
import com.soraguard.app.util.AppUpdateNotificationHelper
import com.soraguard.app.util.AppUpdateRelease
import com.soraguard.app.util.DownloadProgress
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.PrivateDnsStatus
import com.soraguard.app.util.ProtectionSelfTest
import com.soraguard.app.util.SelfTestReport
import com.soraguard.app.util.UpdateCheckResult
import com.soraguard.app.util.VerifiedUpdateApk
import com.soraguard.app.util.tr
import com.soraguard.app.vpn.SoraGuardVpnService
import com.soraguard.app.vpn.ProtectionStatus
import com.soraguard.app.vpn.VpnRuntimeState
import com.soraguard.app.vpn.VpnStateHolder
import com.soraguard.app.widget.SoraGuardWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

enum class AppFirewallMode {
    FILTERED,
    BYPASSED,
    BLOCKED
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val icon: ImageBitmap?
)

data class SnackbarEvent(
    val id: Long,
    val message: String
)

data class AppUpdateUiState(
    val isChecking: Boolean = false,
    val availableRelease: AppUpdateRelease? = null,
    val showDialog: Boolean = false,
    val statusText: String? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: DownloadProgress? = null,
    val isInstalling: Boolean = false,
    val installStatusText: String? = null,
    val pendingConfirmIntent: Intent? = null,
    val verifiedApk: VerifiedUpdateApk? = null,
    val errorMessage: String? = null,
    val canInstallUnknownApps: Boolean = true
)

class SoraGuardViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SoraGuardApplication

    private val _settingsLoaded = MutableStateFlow(false)
    val settingsLoaded: StateFlow<Boolean> = _settingsLoaded.asStateFlow()

    val settings: StateFlow<SoraGuardSettings> = kotlinx.coroutines.flow.flow {
        app.settingsStore.settingsFlow.collect { s ->
            emit(s)
            _settingsLoaded.value = true
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SoraGuardSettings())

    val vpnState: StateFlow<VpnRuntimeState> = VpnStateHolder.state

    val filters: StateFlow<List<FilterSubscriptionEntity>> = app.filterRepository.subscriptionsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val compiledStats: StateFlow<CompiledFilterStats> = app.filterRepository.compiledStats
    val isLoadingFilters: StateFlow<Boolean> = app.filterRepository.isLoading
    val trafficLogs: StateFlow<List<TrafficLogEntry>> = app.queryLogBus.entries
    val autoProtectedSites: StateFlow<List<com.soraguard.app.proxy.AutoProtectedSiteEvent>> =
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.events
    val autoProtectedTypeCounts: StateFlow<Map<com.soraguard.app.proxy.AutoProtectedSiteType, Int>> =
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.typeCounts

    private val _selectedStatsDays = MutableStateFlow(7)
    val selectedStatsDays: StateFlow<Int> = _selectedStatsDays.asStateFlow()

    private val _todayKey = MutableStateFlow(LocalDate.now().toString())

    @OptIn(ExperimentalCoroutinesApi::class)
    val periodStatsSummary: StateFlow<PeriodStatsSummary> = combine(_selectedStatsDays, _todayKey) { days, todayStr ->
        days to LocalDate.parse(todayStr)
    }.flatMapLatest { (days, today) ->
        val sinceIso = today.minusDays((days - 1).toLong()).toString()
        val locale = com.soraguard.app.util.L10n.activeLocale(app)
        app.database.statsDao().observeDailySince(sinceIso).map { rows ->
            StatsAnalytics.buildPeriodSummary(rows, days, today, locale)
        }
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        StatsAnalytics.buildPeriodSummary(emptyList(), 7, locale = com.soraguard.app.util.L10n.activeLocale(app))
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val topTrackers: StateFlow<List<TopTrackerRow>> = combine(_selectedStatsDays, _todayKey) { days, todayStr ->
        days to LocalDate.parse(todayStr)
    }.flatMapLatest { (days, today) ->
        val sinceIso = today.minusDays((days - 1).toLong()).toString()
        app.database.statsDao().observeTopTrackersSince(sinceIso, 10)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val topApps: StateFlow<List<TopAppRow>> = combine(_selectedStatsDays, _todayKey) { days, todayStr ->
        days to LocalDate.parse(todayStr)
    }.flatMapLatest { (days, today) ->
        val sinceIso = today.minusDays((days - 1).toLong()).toString()
        app.database.statsDao().observeTopAppsSince(sinceIso, 10)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selfTestRunning = MutableStateFlow(false)
    val selfTestRunning: StateFlow<Boolean> = _selfTestRunning.asStateFlow()

    private val _selfTestReport = MutableStateFlow<SelfTestReport?>(null)
    val selfTestReport: StateFlow<SelfTestReport?> = _selfTestReport.asStateFlow()

    fun setStatsDays(days: Int) {
        _selectedStatsDays.value = if (days >= 30) 30 else 7
    }

    fun runSelfTest() {
        if (_selfTestRunning.value) return
        viewModelScope.launch {
            _selfTestRunning.value = true
            refreshSystemHealth()
            _selfTestReport.value = ProtectionSelfTest.runFullSelfTest(app)
            _selfTestRunning.value = false
        }
    }

    fun enableCnameAndRunSelfTest() {
        viewModelScope.launch {
            app.settingsStore.update { it.copy(cnameCloakingProtection = true) }
            if (!_selfTestRunning.value) {
                _selfTestRunning.value = true
                refreshSystemHealth()
                _selfTestReport.value = ProtectionSelfTest.runFullSelfTest(app)
                _selfTestRunning.value = false
            }
        }
    }

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _caFingerprint = MutableStateFlow("…")
    val caFingerprint: StateFlow<String> = _caFingerprint.asStateFlow()

    private val _caReady = MutableStateFlow(app.caManager.isCaGenerated)
    val caReady: StateFlow<Boolean> = _caReady.asStateFlow()

    private val _caInstalledInSystem = MutableStateFlow(false)
    val caInstalledInSystem: StateFlow<Boolean> = _caInstalledInSystem.asStateFlow()

    private val _notificationsEnabled = MutableStateFlow(true)
    val notificationsEnabled: StateFlow<Boolean> = _notificationsEnabled.asStateFlow()

    private val _batteryUnrestricted = MutableStateFlow(false)
    val batteryUnrestricted: StateFlow<Boolean> = _batteryUnrestricted.asStateFlow()

    val isTelevision: Boolean = OemCompatibilityHelper.isTelevision(app)
    private val _privateDnsStatus = MutableStateFlow(PrivateDnsStatus(hostname = null, isStrictHostnameConflict = false))
    val privateDnsStatus: StateFlow<PrivateDnsStatus> = _privateDnsStatus.asStateFlow()

    private val _hasActiveWidget = MutableStateFlow(false)
    val hasActiveWidget: StateFlow<Boolean> = _hasActiveWidget.asStateFlow()

    private val _appSigningFingerprint = MutableStateFlow("…")
    val appSigningFingerprint: StateFlow<String> = _appSigningFingerprint.asStateFlow()

    private val snackbarSeq = java.util.concurrent.atomic.AtomicLong(1L)
    private val _snackbarMessage = MutableStateFlow<SnackbarEvent?>(null)
    val snackbarMessage: StateFlow<SnackbarEvent?> = _snackbarMessage.asStateFlow()

    private val _appUpdateState = MutableStateFlow(AppUpdateUiState())
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState.asStateFlow()
    private var updateCheckJob: Job? = null
    @Volatile
    private var pendingForceOpenUpdateDialog = false
    private var updateDownloadJob: Job? = null
    private var updateInstallJob: Job? = null
    private var installWatchdogJob: Job? = null
    @Volatile
    private var activeInstallSessionId: Int = -1
    @Volatile
    private var activeSessionReceivedEvent: Boolean = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { app.filterRepository.initializeAndCompile() }
            _appSigningFingerprint.value = OemCompatibilityHelper.getAppSigningFingerprintShort(app)
        }
        viewModelScope.launch {
            AppUpdateManager.installEvents.collect { event ->
                handleInstallSessionEvent(event)
            }
        }
        refreshSystemHealth()
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = app.getSystemService(android.os.PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(app.packageName) == true
    }

    private fun checkHasActiveWidget(): Boolean = SoraGuardWidgetProvider.hasActiveWidgets(app)

    fun refreshSystemHealth() {
        val currentDay = LocalDate.now().toString()
        if (_todayKey.value != currentDay) {
            _todayKey.value = currentDay
        }
        viewModelScope.launch(Dispatchers.IO) {
            _caReady.value = app.caManager.isCaGenerated
            _caFingerprint.value = app.caManager.getCaFingerprintShort()
            _caInstalledInSystem.value = app.caManager.isCaInstalledInSystem()
            _notificationsEnabled.value =
                androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled()
            _batteryUnrestricted.value = isBatteryOptimizationIgnored()
            _privateDnsStatus.value = OemCompatibilityHelper.detectPrivateDnsStatus(app)
            _hasActiveWidget.value = checkHasActiveWidget()
            val alwaysOn = SoraGuardVpnService.queryAlwaysOnEnabled(app)
            if (VpnStateHolder.state.value.alwaysOnEnabled != alwaysOn) {
                VpnStateHolder.update { it.copy(alwaysOnEnabled = alwaysOn) }
            }
            val canInstall = AppUpdateManager.canRequestPackageInstalls(app)
            if (_appUpdateState.value.canInstallUnknownApps != canInstall) {
                _appUpdateState.update { it.copy(canInstallUnknownApps = canInstall) }
            }
        }
    }

    fun dismissRecommendation(id: String) {
        updateSettings { it.copy(dismissedRecommendations = it.dismissedRecommendations + id) }
    }

    fun checkForAppUpdates(
        manual: Boolean,
        overrideSourceUrl: String? = null,
        forceOpenDialog: Boolean = false
    ) {
        if (forceOpenDialog && _appUpdateState.value.availableRelease != null && !_appUpdateState.value.isChecking) {
            openUpdateDialog()
            return
        }
        if (forceOpenDialog) {
            pendingForceOpenUpdateDialog = true
        }
        if (updateCheckJob?.isActive == true || _appUpdateState.value.isChecking) return

        updateCheckJob = viewModelScope.launch {
            val forceOpen = forceOpenDialog || pendingForceOpenUpdateDialog
            pendingForceOpenUpdateDialog = false

            val s = app.settingsStore.current()
            val sourceUrl = (overrideSourceUrl ?: s.appUpdateUrl).trim()
            if (!manual && !forceOpen) {
                if (!s.autoCheckAppUpdates || sourceUrl.isBlank()) return@launch
                val elapsed = System.currentTimeMillis() - s.lastAppUpdateCheckMs
                if (elapsed < AppUpdateManager.AUTO_CHECK_INTERVAL_MS) return@launch
            }

            _appUpdateState.update {
                it.copy(
                    isChecking = true,
                    errorMessage = null,
                    statusText = if (manual || forceOpen) tr(app, "Prüfe Update-Quelle …", "Checking update source …") else it.statusText
                )
            }

            val result = AppUpdateManager.checkForUpdate(sourceUrl)
            if (result is UpdateCheckResult.UpdateAvailable || result is UpdateCheckResult.UpToDate) {
                app.settingsStore.markAppUpdateChecked()
            }
            val effectiveForceOpen = forceOpen || pendingForceOpenUpdateDialog
            pendingForceOpenUpdateDialog = false

            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val canInstall = AppUpdateManager.canRequestPackageInstalls(app)
                    val release = result.release
                    val key = AppUpdateManager.releaseKey(release)
                    val autoPop = !manual && !effectiveForceOpen &&
                        s.onboardingDismissed &&
                        AppUpdateManager.shouldAutoPrompt(release, s.lastPromptedUpdateKey)
                    val openNow = manual || effectiveForceOpen || autoPop
                    if (openNow) {
                        app.settingsStore.markUpdatePrompted(key)
                        AppUpdateNotificationHelper.cancel(app)
                    }
                    _appUpdateState.update { cur ->
                        val prevApk = cur.verifiedApk?.takeIf {
                            it.file.exists() && if (release.versionCode > 0) {
                                it.packageVersionCode == release.versionCode.toLong()
                            } else {
                                AppUpdateManager.compareSemVer(it.packageVersionName, release.versionName) == 0
                            }
                        }
                        cur.copy(
                            isChecking = false,
                            availableRelease = release,
                            showDialog = openNow,
                            verifiedApk = prevApk,
                            statusText = tr(app, "Neue Version v${release.versionName} verfügbar", "New version v${release.versionName} available"),
                            errorMessage = null,
                            canInstallUnknownApps = canInstall
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    AppUpdateNotificationHelper.cancel(app)
                    _appUpdateState.update {
                        it.copy(
                            isChecking = false,
                            availableRelease = null,
                            showDialog = false,
                            statusText = tr(app, "Aktuell (v${result.currentVersionName}) ✓", "Up to date (v${result.currentVersionName}) ✓"),
                            errorMessage = null
                        )
                    }
                    if (manual || effectiveForceOpen) {
                        showMessage(tr(app, "Du nutzt bereits die neueste Version (v${result.currentVersionName})", "You are already on the latest version (v${result.currentVersionName})"))
                    }
                }
                is UpdateCheckResult.NotConfigured -> {
                    _appUpdateState.update {
                        it.copy(
                            isChecking = false,
                            statusText = tr(app, "Keine Update-Quelle eingetragen", "No update source configured"),
                            errorMessage = null
                        )
                    }
                    if (manual || effectiveForceOpen) showMessage(result.message)
                }
                is UpdateCheckResult.Error -> {
                    _appUpdateState.update {
                        it.copy(
                            isChecking = false,
                            statusText = result.message,
                            errorMessage = if (manual || effectiveForceOpen) result.message else null
                        )
                    }
                    if (manual || effectiveForceOpen) showMessage(result.message)
                }
            }
        }
    }

    fun openUpdateDialog() {
        val release = _appUpdateState.value.availableRelease ?: return
        AppUpdateNotificationHelper.cancel(app)
        viewModelScope.launch {
            app.settingsStore.markUpdatePrompted(AppUpdateManager.releaseKey(release))
        }
        val canInstall = AppUpdateManager.canRequestPackageInstalls(app)
        _appUpdateState.update {
            it.copy(
                showDialog = true,
                canInstallUnknownApps = canInstall
            )
        }
    }

    fun dismissUpdateDialog() {
        val release = _appUpdateState.value.availableRelease
        if (release != null) {
            AppUpdateNotificationHelper.cancel(app)
            viewModelScope.launch {
                app.settingsStore.markUpdatePrompted(AppUpdateManager.releaseKey(release))
            }
        }
        _appUpdateState.update { it.copy(showDialog = false) }
    }

    fun downloadAvailableUpdate() {
        val release = _appUpdateState.value.availableRelease ?: return
        if (_appUpdateState.value.isDownloading || _appUpdateState.value.isInstalling) return

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _appUpdateState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = DownloadProgress(0L, release.sizeBytes),
                    errorMessage = null
                )
            }

            val res = try {
                AppUpdateManager.downloadAndVerifyApk(app, release) { progress ->
                    _appUpdateState.update { it.copy(downloadProgress = progress) }
                }
            } catch (ce: CancellationException) {
                _appUpdateState.update { it.copy(isDownloading = false, downloadProgress = null) }
                throw ce
            }

            res.onSuccess { verified ->
                val canInstall = AppUpdateManager.canRequestPackageInstalls(app)
                _appUpdateState.update {
                    it.copy(
                        isDownloading = false,
                        verifiedApk = verified,
                        canInstallUnknownApps = canInstall,
                        errorMessage = null
                    )
                }
                if (canInstall) {
                    installReadyUpdate()
                }
            }.onFailure { err ->
                _appUpdateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = null,
                        errorMessage = err.message ?: tr(app, "Download fehlgeschlagen", "Download failed")
                    )
                }
            }
        }
    }

    fun installReadyUpdate() {
        if (_appUpdateState.value.isInstalling) return
        val apk = _appUpdateState.value.verifiedApk ?: return
        if (!apk.file.exists()) {
            _appUpdateState.update {
                it.copy(
                    verifiedApk = null,
                    isInstalling = false,
                    installStatusText = null,
                    errorMessage = tr(
                        app,
                        "Zwischengespeicherte APK nicht mehr vorhanden – bitte erneut laden.",
                        "Cached APK no longer found – please download again."
                    )
                )
            }
            return
        }
        if (!AppUpdateManager.canRequestPackageInstalls(app)) {
            _appUpdateState.update { it.copy(canInstallUnknownApps = false) }
            return
        }

        updateInstallJob?.cancel()
        updateInstallJob = viewModelScope.launch {
            activeInstallSessionId = -1
            activeSessionReceivedEvent = false
            _appUpdateState.update {
                it.copy(
                    isInstalling = true,
                    installStatusText = tr(
                        app,
                        "Update wird an Android übergeben …",
                        "Handing update to Android …"
                    ),
                    pendingConfirmIntent = null,
                    errorMessage = null
                )
            }

            val res = AppUpdateManager.installApkViaSession(
                context = app,
                apkFile = apk.file,
                onSessionCreated = { sid ->
                    activeInstallSessionId = sid
                }
            )
            res.onSuccess {
                if (!activeSessionReceivedEvent) {
                    _appUpdateState.update {
                        it.copy(
                            installStatusText = tr(
                                app,
                                "Warte auf Android-Systeminstaller …",
                                "Waiting for Android system installer …"
                            )
                        )
                    }
                    armInstallWatchdog(timeoutMs = 35_000L)
                }
            }.onFailure { err ->
                installWatchdogJob?.cancel()
                activeInstallSessionId = -1
                _appUpdateState.update {
                    it.copy(
                        isInstalling = false,
                        installStatusText = null,
                        pendingConfirmIntent = null,
                        errorMessage = tr(
                            app,
                            "Installation konnte nicht gestartet werden: ${err.message}",
                            "Could not start installation: ${err.message}"
                        )
                    )
                }
            }
        }
    }

    fun consumePendingInstallConfirmIntent() {
        _appUpdateState.update { it.copy(pendingConfirmIntent = null) }
    }

    private fun handleInstallSessionEvent(event: AppInstallSessionEvent) {
        val currentSession = activeInstallSessionId
        if (currentSession >= 0 && event.sessionId >= 0 && event.sessionId != currentSession) {
            // Ignore asynchronous broadcasts from abandoned stale sessions
            return
        }
        activeSessionReceivedEvent = true
        when (event) {
            is AppInstallSessionEvent.AwaitingUserConfirmation -> {
                _appUpdateState.update {
                    it.copy(
                        isInstalling = true,
                        installStatusText = tr(
                            app,
                            "Bitte Update im Android-Dialog bestätigen …",
                            "Please confirm the update in the Android dialog …"
                        ),
                        pendingConfirmIntent = event.confirmIntent,
                        errorMessage = null
                    )
                }
                armInstallWatchdog(timeoutMs = 60_000L)
            }
            is AppInstallSessionEvent.Succeeded -> {
                installWatchdogJob?.cancel()
                activeInstallSessionId = -1
                _appUpdateState.update {
                    it.copy(
                        isInstalling = false,
                        installStatusText = tr(app, "Update installiert ✓", "Update installed ✓"),
                        pendingConfirmIntent = null,
                        errorMessage = null
                    )
                }
            }
            is AppInstallSessionEvent.Cancelled -> {
                installWatchdogJob?.cancel()
                activeInstallSessionId = -1
                _appUpdateState.update {
                    it.copy(
                        isInstalling = false,
                        installStatusText = null,
                        pendingConfirmIntent = null,
                        errorMessage = null
                    )
                }
            }
            is AppInstallSessionEvent.Failed -> {
                installWatchdogJob?.cancel()
                activeInstallSessionId = -1
                _appUpdateState.update {
                    it.copy(
                        isInstalling = false,
                        installStatusText = null,
                        pendingConfirmIntent = null,
                        errorMessage = event.message
                    )
                }
            }
        }
    }

    private fun armInstallWatchdog(timeoutMs: Long) {
        installWatchdogJob?.cancel()
        val watchedSessionId = activeInstallSessionId
        installWatchdogJob = viewModelScope.launch {
            delay(timeoutMs)
            if (_appUpdateState.value.isInstalling && activeInstallSessionId == watchedSessionId) {
                if (watchedSessionId >= 0) {
                    withContext(Dispatchers.IO) {
                        AppUpdateManager.abandonInstallSession(app, watchedSessionId)
                    }
                }
                activeInstallSessionId = -1
                _appUpdateState.update {
                    it.copy(
                        isInstalling = false,
                        installStatusText = null,
                        pendingConfirmIntent = null,
                        errorMessage = tr(
                            app,
                            "Android hat die Installation nicht rechtzeitig abgeschlossen (z. B. Play Protect: tippe auf „App scannen“ oder „Weitere Details“ → „Ohne Scan installieren“). Bitte erneut tippen.",
                            "Android did not finish the installation in time (e.g. Play Protect: tap \"Scan app\" or \"More details\" → \"Install without scanning\"). Tap again to retry."
                        )
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _appUpdateState.update {
            it.copy(
                isDownloading = false,
                downloadProgress = null
            )
        }
    }

    fun createUnknownSourcesIntent(): Intent = AppUpdateManager.createUnknownSourcesSettingsIntent(app)

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = SnackbarEvent(snackbarSeq.getAndIncrement(), msg)
    }

    fun startVpn() {
        SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_START)
    }

    fun stopVpn() {
        SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_STOP)
    }

    fun togglePauseVpn() {
        val status = vpnState.value.status
        if (status == ProtectionStatus.RUNNING) {
            SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_PAUSE)
        } else if (status == ProtectionStatus.PAUSED) {
            SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_RESUME)
        }
    }

    fun resumeVpnAndRunSelfTest() {
        viewModelScope.launch {
            if (vpnState.value.status == ProtectionStatus.PAUSED) {
                SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_RESUME)
                val deadline = System.currentTimeMillis() + 2_000L
                while (vpnState.value.status != ProtectionStatus.RUNNING && System.currentTimeMillis() < deadline) {
                    delay(100L)
                }
            }
            runSelfTest()
        }
    }

    private fun reloadVpnIfActive() {
        if (vpnState.value.status.isActiveOrPaused) {
            SoraGuardVpnService.sendCommand(app, SoraGuardVpnService.ACTION_RELOAD)
        }
    }

    fun updateSettings(reloadVpn: Boolean = false, transform: (SoraGuardSettings) -> SoraGuardSettings) {
        viewModelScope.launch {
            val before = app.settingsStore.current()
            app.settingsStore.update(transform)
            val after = app.settingsStore.current()
            val workChanged = before.autoUpdateFilters != after.autoUpdateFilters ||
                before.autoUpdateIntervalHours != after.autoUpdateIntervalHours ||
                before.updateOnlyOnWifi != after.updateOnlyOnWifi
            if (workChanged) {
                FilterUpdateWorker.schedule(app, after.autoUpdateFilters, after.autoUpdateIntervalHours, after.updateOnlyOnWifi)
            }
            val appUpdateWorkChanged = before.autoCheckAppUpdates != after.autoCheckAppUpdates ||
                before.appUpdateUrl != after.appUpdateUrl
            if (appUpdateWorkChanged) {
                AppUpdateCheckWorker.schedule(app, after.autoCheckAppUpdates, after.appUpdateUrl)
            }
            val widgetChanged = before.widgetOpacity != after.widgetOpacity ||
                before.dnsProviderId != after.dnsProviderId ||
                before.cnameCloakingProtection != after.cnameCloakingProtection ||
                before.httpsProxyEnabled != after.httpsProxyEnabled
            if (widgetChanged) {
                SoraGuardWidgetProvider.requestUpdate(app, force = true)
            }
            if (reloadVpn) reloadVpnIfActive()
        }
    }

    fun toggleFilter(id: String, enabled: Boolean) {
        viewModelScope.launch {
            app.filterRepository.setFilterEnabled(id, enabled)
            showMessage(
                if (enabled) tr(app, "Filter aktiviert und geladen", "Filter enabled and loaded")
                else tr(app, "Filter deaktiviert", "Filter disabled")
            )
        }
    }

    fun updateAllFiltersNow() {
        viewModelScope.launch {
            val report = app.filterRepository.updateAllEnabledFilters()
            val msg = buildString {
                append(
                    tr(
                        app,
                        "Filter aktualisiert: ${report.updatedCount} neu, ${report.unchangedCount} aktuell",
                        "Filters updated: ${report.updatedCount} updated, ${report.unchangedCount} up to date"
                    )
                )
                if (report.failedNames.isNotEmpty()) {
                    append(tr(app, " (${report.failedNames.size} fehlgeschlagen)", " (${report.failedNames.size} failed)"))
                }
            }
            showMessage(msg)
        }
    }

    fun addCustomFilter(name: String, url: String) {
        viewModelScope.launch {
            val res = app.filterRepository.addCustomFilter(name, url)
            res.onSuccess {
                showMessage(
                    tr(
                        app,
                        "Filterliste \"${it.name}\" hinzugefügt (${it.ruleCount} Regeln)",
                        "Filter list \"${it.name}\" added (${it.ruleCount} rules)"
                    )
                )
            }.onFailure {
                showMessage(tr(app, "Fehler beim Laden: ${it.message ?: "Unbekannt"}", "Download failed: ${it.message ?: "Unknown"}"))
            }
        }
    }

    fun deleteCustomFilter(id: String) {
        viewModelScope.launch {
            app.filterRepository.deleteCustomFilter(id)
            showMessage(tr(app, "Eigene Filterliste entfernt", "Custom filter list removed"))
        }
    }

    fun saveCustomRules(rules: String) {
        viewModelScope.launch {
            app.settingsStore.update { it.copy(customRules = rules) }
            app.filterRepository.recompileAll()
            showMessage(tr(app, "Eigene Regeln gespeichert & kompiliert", "Custom rules saved & compiled"))
        }
    }

    fun quickAllowDomain(domain: String) {
        viewModelScope.launch {
            val clean = domain.trim().lowercase()
            app.settingsStore.appendCustomRule("@@||$clean^")
            app.filterRepository.recompileAll()
            showMessage(tr(app, "Zugelassen: $clean", "Allowed: $clean"))
        }
    }

    fun quickBlockDomain(domain: String) {
        viewModelScope.launch {
            val clean = domain.trim().lowercase()
            app.settingsStore.appendCustomRule("||$clean^")
            app.filterRepository.recompileAll()
            showMessage(tr(app, "Blockiert: $clean", "Blocked: $clean"))
        }
    }

    fun addHttpsExclusion(domain: String) {
        viewModelScope.launch {
            app.settingsStore.addHttpsExcludedDomain(domain)
            showMessage(tr(app, "HTTPS-Ausnahme hinzugefügt: $domain", "HTTPS exclusion added: $domain"))
        }
    }

    fun resetHttpsExclusions() {
        updateSettings { it.copy(httpsExcludedDomains = SoraGuardSettings.DEFAULT_HTTPS_EXCLUSIONS) }
        showMessage(tr(app, "HTTPS-Ausnahmeliste auf Standard zurückgesetzt", "HTTPS exclusions reset to defaults"))
    }

    fun testFilterInput(input: String): Pair<FilterDecision, Pair<String, List<String>>> {
        val trimmed = input.trim()
        val decision = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            app.filterEngine.checkUrl(trimmed)
        } else {
            app.filterEngine.checkDomain(trimmed)
        }
        val stripped = if (trimmed.contains("?")) {
            app.filterEngine.stripTrackingParams(trimmed)
        } else {
            trimmed to emptyList()
        }
        return decision to stripped
    }

    fun loadInstalledAppsIfNeeded() {
        if (_installedApps.value.isNotEmpty() || _isLoadingApps.value) return
        viewModelScope.launch {
            _isLoadingApps.value = true
            val list = withContext(Dispatchers.IO) {
                runCatching {
                    val pm = app.packageManager
                    val apps = pm.getInstalledApplications(0)
                    apps.filter { it.packageName != app.packageName }
                        .map { info ->
                            val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                            val label = runCatching { pm.getApplicationLabel(info).toString() }
                                .getOrDefault(info.packageName)
                            val icon = if (!isSys) {
                                runCatching { drawableToImageBitmap(pm.getApplicationIcon(info)) }.getOrNull()
                            } else {
                                null
                            }
                            InstalledAppInfo(info.packageName, label, isSys, icon)
                        }
                        .sortedBy { it.label.lowercase() }
                }.getOrDefault(emptyList())
            }
            _installedApps.value = list
            _isLoadingApps.value = false
        }
    }

    fun setAppFirewallMode(packageName: String, mode: AppFirewallMode) {
        updateSettings(reloadVpn = true) { s ->
            when (mode) {
                AppFirewallMode.FILTERED -> s.copy(
                    bypassedApps = s.bypassedApps - packageName,
                    blockedApps = s.blockedApps - packageName
                )
                AppFirewallMode.BYPASSED -> s.copy(
                    bypassedApps = s.bypassedApps + packageName,
                    blockedApps = s.blockedApps - packageName
                )
                AppFirewallMode.BLOCKED -> s.copy(
                    bypassedApps = s.bypassedApps - packageName,
                    blockedApps = s.blockedApps + packageName
                )
            }
        }
    }

    fun saveCaToDownloads(onResult: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val res = app.caManager.saveCaToDownloads()
                _caReady.value = app.caManager.isCaGenerated
                _caFingerprint.value = app.caManager.getCaFingerprintShort()
                _caInstalledInSystem.value = app.caManager.isCaInstalledInSystem()
                res
            }
            onResult(result)
        }
    }

    fun createInstallCaIntent(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val intent = app.caManager.createInstallCertificateIntent()
                    _caReady.value = app.caManager.isCaGenerated
                    _caFingerprint.value = app.caManager.getCaFingerprintShort()
                    intent
                }
            }.onSuccess(onReady)
                .onFailure { err ->
                    showMessage(tr(app, "CA-Zertifikat konnte nicht vorbereitet werden: ${err.message}", "Could not prepare CA certificate: ${err.message}"))
                }
        }
    }

    fun createShareCaCertIntent(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    app.caManager.ensureRootCa()
                    _caReady.value = app.caManager.isCaGenerated
                    _caFingerprint.value = app.caManager.getCaFingerprintShort()
                    val uri = FileProvider.getUriForFile(
                        app,
                        "${app.packageName}.fileprovider",
                        app.caManager.publicCertFile
                    )
                    Intent(Intent.ACTION_SEND).apply {
                        type = "application/x-x509-ca-cert"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "SoraGuard_Root_CA.crt")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
            }.onSuccess(onReady)
                .onFailure { err ->
                    showMessage(tr(app, "CA-Export fehlgeschlagen: ${err.message}", "CA export failed: ${err.message}"))
                }
        }
    }

    fun regenerateCa() {
        viewModelScope.launch(Dispatchers.IO) {
            app.caManager.regenerateRootCa()
            _caReady.value = app.caManager.isCaGenerated
            _caFingerprint.value = app.caManager.getCaFingerprintShort()
            _caInstalledInSystem.value = false
            showMessage(
                tr(
                    app,
                    "Neues lokales Root-CA-Zertifikat erzeugt – bitte neu in Downloads speichern & installieren",
                    "New local Root CA generated – please save to Downloads & install again"
                )
            )
        }
    }

    fun createShareBackupIntent(onReady: (Intent) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val s = app.settingsStore.current()
                val f = app.database.filterDao().getAll()
                val json = BackupManager.exportJson(s, f)
                val file = withContext(Dispatchers.IO) {
                    val exportDir = File(app.cacheDir, "exports").apply { mkdirs() }
                    File(exportDir, "SoraGuard_Backup.json").also { it.writeText(json, Charsets.UTF_8) }
                }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "SoraGuard Backup")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }.onSuccess(onReady)
                .onFailure { err ->
                    showMessage(tr(app, "Backup-Export fehlgeschlagen: ${err.message}", "Backup export failed: ${err.message}"))
                }
        }
    }

    fun importBackupJson(json: String) {
        viewModelScope.launch {
            runCatching {
                val base = app.settingsStore.current()
                val imported = BackupManager.parseJson(json, base)
                app.settingsStore.update { imported.settings }
                FilterUpdateWorker.schedule(
                    app,
                    imported.settings.autoUpdateFilters,
                    imported.settings.autoUpdateIntervalHours,
                    imported.settings.updateOnlyOnWifi
                )
                AppUpdateCheckWorker.schedule(
                    app,
                    imported.settings.autoCheckAppUpdates,
                    imported.settings.appUpdateUrl
                )
                val dao = app.database.filterDao()
                for ((id, enabled) in imported.filterEnabledStates) {
                    dao.setEnabled(id, enabled)
                }
                for (custom in imported.customFilters) {
                    dao.upsert(custom)
                }
                if (imported.customFilters.any { it.enabled }) {
                    app.filterRepository.updateAllEnabledFilters()
                } else {
                    app.filterRepository.recompileAll()
                }
                reloadVpnIfActive()
            }.onSuccess {
                showMessage(tr(app, "Backup erfolgreich wiederhergestellt", "Backup restored successfully"))
            }.onFailure {
                showMessage(tr(app, "Ungültiges Backup-JSON: ${it.message}", "Invalid backup JSON: ${it.message}"))
            }
        }
    }

    fun clearLogs() {
        app.queryLogBus.clear()
        showMessage(tr(app, "Filterprotokoll geleert", "Traffic log cleared"))
    }

    fun resetStats() {
        viewModelScope.launch {
            app.queryLogBus.clearPendingDeltas()
            app.settingsStore.resetStats()
            app.database.statsDao().clearAllStats()
            SoraGuardWidgetProvider.requestUpdate(app, force = true)
            showMessage(tr(app, "Statistiken zurückgesetzt", "Statistics reset"))
        }
    }

    private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, 72, 72, true).asImageBitmap()
        }
        val bmp = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bmp.asImageBitmap()
    }
}
