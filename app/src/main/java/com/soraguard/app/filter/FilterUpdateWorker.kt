package com.soraguard.app.filter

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

class FilterUpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SoraGuardApplication ?: return Result.failure()
        return runCatching {
            val report = app.filterRepository.updateAllEnabledFilters()
            if (report.updatedCount == 0 && report.unchangedCount == 0 && report.failedNames.isNotEmpty()) {
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            } else {
                Result.success()
            }
        }.getOrElse {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val WORK_NAME = "soraguard_periodic_filter_update"

        fun schedule(context: Context, enabled: Boolean, intervalHours: Int, wifiOnly: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<FilterUpdateWorker>(
                intervalHours.coerceAtLeast(6).toLong(),
                TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
