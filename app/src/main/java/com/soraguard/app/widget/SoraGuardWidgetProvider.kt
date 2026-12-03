package com.soraguard.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.PowerManager
import android.widget.RemoteViews
import com.soraguard.app.MainActivity
import com.soraguard.app.R
import com.soraguard.app.SoraGuardApplication
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.util.L10n
import com.soraguard.app.util.tr
import com.soraguard.app.vpn.ProtectionStatus
import com.soraguard.app.vpn.VpnStateHolder
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.NumberFormat
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Single adaptive Swiss-Japanese SoraGuard homescreen widget:
 * - Default wide (3×1 / 4×1): Flagship status bar with Kumiko shield, active modules,
 *   3 labeled semantic-dot KPI columns, precision ratio gauge & saved load time
 * - Resized compact (2×1): Minimal tile with Kumiko shield, status dot, today's blocked count & saved data
 */
class SoraGuardWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        triggerAsyncUpdate(context, force = true) {
            pendingResult.finish()
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val pendingResult = goAsync()
        triggerAsyncUpdate(context, force = true) {
            pendingResult.finish()
        }
    }

    companion object {
        private const val WIDGET_THROTTLE_MS = 30_000L
        private const val SLIM_BAR_MIN_WIDTH_DP = 210

        private val COLOR_TEXT_LIGHT = Color.parseColor("#E2E8F0")
        private val COLOR_TEXT_SECONDARY = Color.parseColor("#BAC5DA")
        private val COLOR_TEXT_MUTED = Color.parseColor("#94A3B8")
        private val COLOR_CYAN = Color.parseColor("#38BDF8")
        private val COLOR_AMBER = Color.parseColor("#FBBF24")

        private val updateMutex = Mutex()
        private val lastUpdateMs = AtomicLong(0L)
        private val deferredScheduled = AtomicBoolean(false)
        @Volatile
        private var lastRenderedFingerprint: String = ""
        @Volatile
        private var deferredJob: Job? = null
        private val widgetScope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
        )

        fun hasActiveWidgets(context: Context): Boolean {
            if (com.soraguard.app.util.OemCompatibilityHelper.isTelevision(context)) return false
            return runCatching {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx) ?: return@runCatching false
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, SoraGuardWidgetProvider::class.java))
                ids != null && ids.isNotEmpty()
            }.getOrDefault(false)
        }

        fun triggerAsyncUpdate(
            context: Context,
            force: Boolean = false,
            skipFlush: Boolean = false,
            onFinished: () -> Unit = {}
        ) {
            if (com.soraguard.app.util.OemCompatibilityHelper.isTelevision(context)) {
                onFinished()
                return
            }
            val appCtx = context.applicationContext
            widgetScope.launch {
                try {
                    val mgr = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return@launch
                    runCatching { pushAllUpdates(appCtx, mgr, force = force, skipFlush = skipFlush) }
                } finally {
                    onFinished()
                }
            }
        }

        fun requestUpdate(context: Context, force: Boolean = false, skipFlush: Boolean = false) {
            if (com.soraguard.app.util.OemCompatibilityHelper.isTelevision(context)) return
            val appCtx = context.applicationContext
            if (!force) {
                val pm = appCtx.getSystemService(PowerManager::class.java)
                if (pm != null && !pm.isInteractive) return
            }

            val now = System.nanoTime() / 1_000_000L
            if (force) {
                deferredJob?.cancel()
                deferredScheduled.set(false)
                lastUpdateMs.set(now)
                widgetScope.launch {
                    val mgr = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return@launch
                    runCatching { pushAllUpdates(appCtx, mgr, force = true, skipFlush = skipFlush) }
                }
                return
            }

            val elapsed = now - lastUpdateMs.get()
            if (elapsed >= WIDGET_THROTTLE_MS || elapsed < 0L) {
                deferredJob?.cancel()
                deferredScheduled.set(false)
                lastUpdateMs.set(now)
                widgetScope.launch {
                    val mgr = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return@launch
                    runCatching { pushAllUpdates(appCtx, mgr, force = false, skipFlush = skipFlush) }
                }
            } else if (deferredScheduled.compareAndSet(false, true)) {
                val waitMs = (WIDGET_THROTTLE_MS - elapsed).coerceIn(1_000L, WIDGET_THROTTLE_MS)
                deferredJob = widgetScope.launch {
                    delay(waitMs)
                    deferredScheduled.set(false)
                    val pm = appCtx.getSystemService(PowerManager::class.java)
                    if (pm != null && !pm.isInteractive) return@launch
                    lastUpdateMs.set(System.nanoTime() / 1_000_000L)
                    val mgr = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return@launch
                    runCatching { pushAllUpdates(appCtx, mgr, force = false, skipFlush = skipFlush) }
                }
            }
        }

        fun requestPinWidget(context: Context): Boolean {
            if (com.soraguard.app.util.OemCompatibilityHelper.isTelevision(context)) return false
            return runCatching {
                val mgr = AppWidgetManager.getInstance(context) ?: return@runCatching false
                if (!mgr.isRequestPinAppWidgetSupported) return@runCatching false
                val provider = ComponentName(context, SoraGuardWidgetProvider::class.java)
                mgr.requestPinAppWidget(provider, null, null)
            }.getOrDefault(false)
        }

        private fun backgroundDrawableForOpacity(opacity: Int): Int = when {
            opacity <= 40 -> R.drawable.widget_bg_35
            opacity <= 65 -> R.drawable.widget_bg_55
            opacity <= 85 -> R.drawable.widget_bg_75
            else -> R.drawable.widget_bg_92
        }

        private suspend fun pushAllUpdates(
            context: Context,
            appWidgetManager: AppWidgetManager,
            force: Boolean,
            skipFlush: Boolean
        ) = updateMutex.withLock {
            val widgetIds = appWidgetManager.getAppWidgetIds(
                ComponentName(context, SoraGuardWidgetProvider::class.java)
            ) ?: IntArray(0)
            if (widgetIds.isEmpty()) return@withLock

            val app = context.applicationContext as? SoraGuardApplication ?: return@withLock
            if (!skipFlush) {
                runCatching { app.queryLogBus.flushCounters(notifyWidget = false) }
            }
            val settings = runCatching { app.settingsStore.current() }.getOrNull() ?: return@withLock
            val todayIso = LocalDate.now().toString()
            val todayRow = runCatching { app.database.statsDao().getDailySince(todayIso) }
                .getOrDefault(emptyList())
                .firstOrNull { it.dateIso == todayIso }

            val vpnState = VpnStateHolder.state.value
            val locale = L10n.activeLocale(context)
            val numFmt = NumberFormat.getIntegerInstance(locale)
            val settingsTodayBlocked = if (settings.todayDate == todayIso) settings.todayBlocked else 0L

            val todayKpi = StatsAnalytics.computeTodayKpi(
                todayRowBlocked = todayRow?.blocked ?: 0L,
                todayRowQueries = todayRow?.queries ?: 0L,
                todayRowSavedBytes = todayRow?.savedBytes ?: 0L,
                settingsTodayBlocked = settingsTodayBlocked
            )

            val provider = DnsProviders.resolve(settings.dnsProviderId, settings.customDnsUrl)
            val protoShort = provider.protocol.shortLabel()
            val isActive = vpnState.status == ProtectionStatus.RUNNING
            val cnameActive = isActive && settings.cnameCloakingProtection
            val proxyActive = isActive && vpnState.proxyRunning
            val bgRes = backgroundDrawableForOpacity(settings.widgetOpacity)

            val widthsKey = widgetIds.joinToString(",") { id ->
                val minW = appWidgetManager.getAppWidgetOptions(id)
                    .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                "$id:${if (minW >= SLIM_BAR_MIN_WIDTH_DP) 'W' else 'C'}"
            }
            val fingerprint = buildString {
                append(todayIso).append('|')
                append(todayKpi.blocked).append('|')
                append(todayKpi.queries).append('|')
                append(todayKpi.savedBytes).append('|')
                append(vpnState.status.name).append('|')
                append(protoShort).append('|')
                append(cnameActive).append('|')
                append(proxyActive).append('|')
                append(settings.widgetOpacity).append('|')
                append(locale.toLanguageTag()).append('|')
                append(widthsKey)
            }
            if (!force && fingerprint == lastRenderedFingerprint) return@withLock
            lastRenderedFingerprint = fingerprint

            val savedText = StatsAnalytics.formatBytes(todayKpi.savedBytes, locale)
            val blockedFormatted = numFmt.format(todayKpi.blocked)
            val ratioFormatted = StatsAnalytics.formatPercent(todayKpi.blockRatioPercent, locale)

            val (badgeText, badgeDotRes, badgeTextColor) = when (vpnState.status) {
                ProtectionStatus.RUNNING -> Triple(
                    tr(context, "Aktiv", "Active"),
                    R.drawable.widget_dot_active,
                    COLOR_TEXT_LIGHT
                )
                ProtectionStatus.PAUSED -> Triple(
                    tr(context, "Pausiert", "Paused"),
                    R.drawable.widget_dot_paused,
                    COLOR_AMBER
                )
                ProtectionStatus.STARTING -> Triple(
                    tr(context, "Startet…", "Starting…"),
                    R.drawable.widget_dot_active,
                    COLOR_CYAN
                )
                ProtectionStatus.STOPPED -> Triple(
                    tr(context, "Aus", "Off"),
                    R.drawable.widget_dot_off,
                    COLOR_TEXT_MUTED
                )
            }

            val activeModules = buildList {
                add(protoShort)
                if (cnameActive) add("CNAME")
                if (proxyActive) add("HTTPS")
            }
            val (modulesLine, modulesColor) = when (vpnState.status) {
                ProtectionStatus.RUNNING -> activeModules.joinToString(" · ") to COLOR_CYAN
                ProtectionStatus.PAUSED -> tr(context, "Schutz pausiert", "Protection paused") to COLOR_AMBER
                ProtectionStatus.STARTING -> tr(context, "Schutz startet…", "Starting protection…") to COLOR_CYAN
                ProtectionStatus.STOPPED -> tr(context, "Schutz gestoppt", "Protection off") to COLOR_TEXT_MUTED
            }

            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openPi = PendingIntent.getActivity(
                context,
                301,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val labelBlocked = tr(context, "Heute blockiert", "Blocked today")
            val labelSaved = tr(context, "Gespart", "Saved")
            val labelFiltered = tr(context, "Gefiltert", "Filtered")
            val savedTimeStr = tr(
                context,
                "~${StatsAnalytics.formatSavedTime(todayKpi.savedSeconds, locale)} gespart",
                "~${StatsAnalytics.formatSavedTime(todayKpi.savedSeconds, locale)} saved"
            )
            val compactSub = when (vpnState.status) {
                ProtectionStatus.RUNNING -> tr(context, "Blockiert · $savedText", "Blocked · $savedText")
                ProtectionStatus.PAUSED -> tr(context, "Pausiert · $savedText", "Paused · $savedText")
                ProtectionStatus.STARTING -> tr(context, "Startet…", "Starting…")
                ProtectionStatus.STOPPED -> tr(context, "Schutz aus", "Protection off")
            }
            val compactSubColor = when (vpnState.status) {
                ProtectionStatus.PAUSED -> COLOR_AMBER
                else -> COLOR_TEXT_SECONDARY
            }

            val hasWideSlim = widgetIds.any { id ->
                appWidgetManager.getAppWidgetOptions(id)
                    .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250) >= SLIM_BAR_MIN_WIDTH_DP
            }
            val ratioBarBitmap = if (hasWideSlim) {
                WidgetChartRenderer.renderSlimRatioBar(
                    ratioPercent = todayKpi.blockRatioPercent,
                    isPausedOrStopped = !isActive
                )
            } else null

            try {
                for (id in widgetIds) {
                    val minW = appWidgetManager.getAppWidgetOptions(id)
                        .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                    val isWideSlimBar = minW >= SLIM_BAR_MIN_WIDTH_DP

                    val views = if (isWideSlimBar) {
                        RemoteViews(context.packageName, R.layout.widget_soraguard_slim_bar).apply {
                            setInt(R.id.widget_compact_root, "setBackgroundResource", bgRes)
                            setTextViewText(R.id.widget_slim_modules, "·  $modulesLine")
                            setTextColor(R.id.widget_slim_modules, modulesColor)
                            setTextViewText(R.id.widget_slim_blocked, blockedFormatted)
                            setTextViewText(R.id.widget_slim_label_blocked, labelBlocked)
                            setTextViewText(R.id.widget_slim_saved, savedText)
                            setTextViewText(R.id.widget_slim_label_saved, labelSaved)
                            setTextViewText(R.id.widget_slim_ratio, ratioFormatted)
                            setTextViewText(R.id.widget_slim_label_filtered, labelFiltered)
                            if (ratioBarBitmap != null) {
                                setImageViewBitmap(R.id.widget_slim_ratio_bar, ratioBarBitmap)
                            }
                            setTextViewText(R.id.widget_slim_saved_time, savedTimeStr)
                            setImageViewResource(R.id.widget_compact_dot, badgeDotRes)
                            setTextViewText(R.id.widget_compact_badge, badgeText)
                            setTextColor(R.id.widget_compact_badge, badgeTextColor)
                            setOnClickPendingIntent(R.id.widget_compact_root, openPi)
                        }
                    } else {
                        RemoteViews(context.packageName, R.layout.widget_soraguard_compact).apply {
                            setInt(R.id.widget_compact_root, "setBackgroundResource", bgRes)
                            setTextViewText(R.id.widget_compact_blocked, blockedFormatted)
                            setImageViewResource(R.id.widget_compact_dot, badgeDotRes)
                            setTextViewText(R.id.widget_compact_sub, compactSub)
                            setTextColor(R.id.widget_compact_sub, compactSubColor)
                            setOnClickPendingIntent(R.id.widget_compact_root, openPi)
                        }
                    }
                    appWidgetManager.updateAppWidget(id, views)
                }
            } finally {
                ratioBarBitmap?.recycle()
            }
        }
    }
}
