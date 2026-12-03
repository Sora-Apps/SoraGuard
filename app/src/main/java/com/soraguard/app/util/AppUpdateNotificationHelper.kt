package com.soraguard.app.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.soraguard.app.MainActivity
import com.soraguard.app.R

object AppUpdateNotificationHelper {

    const val CHANNEL_ID = "soraguard_app_updates"
    const val NOTIFICATION_ID = 2001
    const val EXTRA_OPEN_APP_UPDATE = "open_app_update"

    private const val ACCENT_CYAN = 0xFF38BDF8.toInt()

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            tr(context, "App-Updates", "App Updates"),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = tr(
                context,
                "Informiert einmalig, wenn eine neue SoraGuard-Version verfügbar ist.",
                "Notifies once when a new SoraGuard version is available."
            )
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
    }

    /**
     * Posts a single dismissible notification for [release].
     * Returns true if the notification was posted, false if notifications are disabled or denied.
     */
    fun showUpdateAvailable(context: Context, release: AppUpdateRelease): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val compat = NotificationManagerCompat.from(context)
        if (!compat.areNotificationsEnabled()) return false

        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_APP_UPDATE, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = tr(
            context,
            "SoraGuard v${release.versionName} verfügbar",
            "SoraGuard v${release.versionName} available"
        )
        val fallbackBody = tr(
            context,
            "Tippen, um die Neuerungen anzusehen und sicher per HTTPS zu aktualisieren.",
            "Tap to view what's new and update securely over HTTPS."
        )
        val bigBody = formatChangelogPreview(release.changelog, fallbackBody)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_tile)
            .setColor(ACCENT_CYAN)
            .setContentTitle(title)
            .setContentText(fallbackBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigBody))
            .setContentIntent(contentPendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()

        return runCatching {
            compat.notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun cancel(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    internal fun formatChangelogPreview(changelog: String, fallback: String): String {
        val cleanLines = changelog
            .lineSequence()
            .map { line ->
                line.trim()
                    .removePrefix("###")
                    .removePrefix("##")
                    .removePrefix("#")
                    .trim()
                    .replace("**", "")
                    .replace("`", "")
            }
            .filter { it.isNotBlank() && !it.startsWith("---") }
            .take(3)
            .toList()
        if (cleanLines.isEmpty()) return fallback
        val joined = cleanLines.joinToString("\n")
        return if (joined.length > 220) joined.take(217).trimEnd() + "…" else joined
    }
}
