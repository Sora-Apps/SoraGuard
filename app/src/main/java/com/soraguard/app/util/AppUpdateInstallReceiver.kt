package com.soraguard.app.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives commit status broadcasts from Android's native [PackageInstaller.Session] API
 * during in-app self-updates. Registered with `android:exported="false"` so only the system
 * PackageInstaller via our explicit PendingIntent can invoke it.
 */
class AppUpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppUpdateManager.ACTION_INSTALL_COMMIT_RESULT) return

        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(
            PackageInstaller.EXTRA_STATUS,
            PackageInstaller.STATUS_FAILURE
        )
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = extractConfirmationIntent(intent)
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    // Launch directly when permitted; only forward confirmIntent to MainActivity as fallback
                    // if Android 10–15 BAL blocked direct launch, avoiding double-launched PackageInstaller dialogs.
                    val launchedDirectly = runCatching { context.startActivity(confirmIntent) }.isSuccess
                    AppUpdateManager.emitInstallEvent(
                        AppInstallSessionEvent.AwaitingUserConfirmation(
                            sessionId = sessionId,
                            confirmIntent = if (launchedDirectly) null else confirmIntent
                        )
                    )
                } else {
                    AppUpdateManager.emitInstallEvent(
                        AppInstallSessionEvent.Failed(
                            sessionId = sessionId,
                            status = status,
                            message = tr(
                                context,
                                "Android hat keinen Bestätigungsdialog für das Update geliefert.",
                                "Android did not provide a confirmation dialog for the update."
                            )
                        )
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                AppUpdateManager.emitInstallEvent(AppInstallSessionEvent.Succeeded(sessionId))
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                AppUpdateManager.emitInstallEvent(AppInstallSessionEvent.Cancelled(sessionId))
            }

            else -> {
                AppUpdateManager.emitInstallEvent(
                    AppInstallSessionEvent.Failed(
                        sessionId = sessionId,
                        status = status,
                        message = AppUpdateManager.formatInstallFailureMessage(
                            context = context,
                            status = status,
                            rawMessage = rawMessage
                        )
                    )
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractConfirmationIntent(intent: Intent): Intent? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
        }.getOrNull()
    }
}
