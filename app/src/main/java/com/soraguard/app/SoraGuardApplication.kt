package com.soraguard.app

import android.app.Application
import com.soraguard.app.data.SoraGuardDatabase
import com.soraguard.app.data.QueryLogBus
import com.soraguard.app.data.SettingsStore
import com.soraguard.app.filter.FilterEngine
import com.soraguard.app.filter.FilterRepository
import com.soraguard.app.filter.FilterUpdateWorker
import com.soraguard.app.proxy.CertificateAuthorityManager
import com.soraguard.app.util.AppUpdateCheckWorker
import com.soraguard.app.util.AppUpdateNotificationHelper
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SoraGuardApplication : Application() {

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    lateinit var settingsStore: SettingsStore
        private set
    lateinit var database: SoraGuardDatabase
        private set
    lateinit var queryLogBus: QueryLogBus
        private set
    lateinit var filterEngine: FilterEngine
        private set
    lateinit var filterRepository: FilterRepository
        private set
    lateinit var caManager: CertificateAuthorityManager
        private set

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        database = SoraGuardDatabase.getInstance(this)
        queryLogBus = QueryLogBus(
            settingsStore = settingsStore,
            statsDao = database.statsDao(),
            onStatsFlushed = { com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, skipFlush = true) }
        )
        filterEngine = FilterEngine()
        filterRepository = FilterRepository(this, database, settingsStore, filterEngine)
        caManager = CertificateAuthorityManager(this)

        appScope.launch {
            runCatching { com.soraguard.app.util.AppUpdateManager.cleanupStaleApks(this@SoraGuardApplication) }
            val s = settingsStore.current()
            FilterUpdateWorker.schedule(
                context = this@SoraGuardApplication,
                enabled = s.autoUpdateFilters,
                intervalHours = s.autoUpdateIntervalHours,
                wifiOnly = s.updateOnlyOnWifi
            )
            AppUpdateNotificationHelper.ensureChannel(this@SoraGuardApplication)
            AppUpdateCheckWorker.schedule(
                context = this@SoraGuardApplication,
                enabled = s.autoCheckAppUpdates,
                sourceUrl = s.appUpdateUrl
            )
        }
    }
}
