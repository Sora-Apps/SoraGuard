package com.soraguard.app.util

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.soraguard.app.SoraGuardApplication
import java.util.concurrent.TimeUnit

/**
 * Battery-friendly periodic background check (12h) that posts at most ONE Android
 * notification per newly released SoraGuard version when auto-check is enabled.
 */
class AppUpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SoraGuardApplication ?: return Result.success()
        return runCatching {
            val s = app.settingsStore.current()
            val sourceUrl = s.appUpdateUrl.trim()
            if (!s.autoCheckAppUpdates || sourceUrl.isBlank()) {
                return@runCatching Result.success()
            }

            when (val result = AppUpdateManager.checkForUpdate(sourceUrl)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val release = result.release
                    if (AppUpdateManager.shouldNotify(release, s.lastNotifiedUpdateKey, s.lastPromptedUpdateKey)) {
                        val posted = AppUpdateNotificationHelper.showUpdateAvailable(app, release)
                        if (posted) {
                            app.settingsStore.markUpdateNotified(AppUpdateManager.releaseKey(release))
                        }
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    app.settingsStore.markAppUpdateChecked()
                    AppUpdateNotificationHelper.cancel(app)
                }
                is UpdateCheckResult.NotConfigured,
                is UpdateCheckResult.Error -> Unit
            }
            Result.success()
        }.getOrDefault(Result.success())
    }

    companion object {
        private const val WORK_NAME = "soraguard_periodic_app_update_check"
        private const val CHECK_INTERVAL_HOURS = 12L

        fun schedule(context: Context, enabled: Boolean, sourceUrl: String) {
            val wm = WorkManager.getInstance(context)
            if (!enabled || sourceUrl.isBlank()) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<AppUpdateCheckWorker>(
                CHECK_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
