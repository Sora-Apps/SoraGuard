package com.soraguard.app.data

import com.soraguard.app.util.L10n
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class DailyChartPoint(
    val dateIso: String,
    val shortLabel: String,
    val fullDateLabel: String,
    val queries: Long,
    val blocked: Long,
    val savedBytes: Long
)

data class PeriodStatsSummary(
    val days: Int,
    val points: List<DailyChartPoint>,
    val totalQueries: Long,
    val totalBlocked: Long,
    val totalSavedBytes: Long,
    val blockRatioPercent: Int,
    val estimatedSavedSeconds: Long
)

data class TodayKpiSnapshot(
    val blocked: Long,
    val queries: Long,
    val savedBytes: Long,
    val blockRatioPercent: Int,
    val savedSeconds: Long
)

object StatsAnalytics {
    /**
     * Single source of truth for Today's KPI numbers across both the App UI and Homescreen Widgets.
     * Prevents drift between DataStore counters, Room daily rows, and byte estimation constants.
     */
    fun computeTodayKpi(
        todayRowBlocked: Long,
        todayRowQueries: Long,
        todayRowSavedBytes: Long,
        settingsTodayBlocked: Long,
        fallbackRatioPercent: Int = 0
    ): TodayKpiSnapshot {
        val blocked = maxOf(settingsTodayBlocked, todayRowBlocked).coerceAtLeast(0L)
        val queries = maxOf(todayRowQueries, blocked).coerceAtLeast(0L)
        val estSaved = blocked * QueryLogBus.EST_SAVED_BYTES_DNS_BLOCK
        val savedBytes = maxOf(todayRowSavedBytes, estSaved).coerceAtLeast(0L)
        val ratio = if (queries > 0L) {
            ((blocked * 100L) / queries).toInt().coerceIn(0, 100)
        } else {
            fallbackRatioPercent.coerceIn(0, 100)
        }
        return TodayKpiSnapshot(
            blocked = blocked,
            queries = queries,
            savedBytes = savedBytes,
            blockRatioPercent = ratio,
            savedSeconds = estimateSavedSeconds(blocked)
        )
    }

    /**
     * Pads the last [days] calendar dates (inclusive of [today]) so charts always render
     * an unbroken timeline even on days with zero traffic.
     */
    fun buildPeriodSummary(
        rawDaily: List<DailyStatsEntity>,
        days: Int,
        today: LocalDate = LocalDate.now(),
        locale: Locale = Locale.getDefault()
    ): PeriodStatsSummary {
        val safeDays = days.coerceIn(1, 30)
        val isDe = L10n.isGerman(locale)
        val weekdayFmt = DateTimeFormatter.ofPattern("EE", locale)
        val dayMonthFmt = DateTimeFormatter.ofPattern(if (isDe) "dd.MM." else "MM/dd", locale)
        val fullDateFmt = DateTimeFormatter.ofPattern(if (isDe) "EE, dd.MM.yyyy" else "EE, MMM dd, yyyy", locale)
        val byDate = rawDaily.associateBy { it.dateIso }
        val points = ArrayList<DailyChartPoint>(safeDays)

        var totalQ = 0L
        var totalB = 0L
        var totalSaved = 0L

        for (offset in (safeDays - 1) downTo 0) {
            val d = today.minusDays(offset.toLong())
            val iso = d.toString()
            val row = byDate[iso]
            val q = row?.queries ?: 0L
            val b = row?.blocked ?: 0L
            val s = row?.savedBytes ?: 0L
            totalQ += q
            totalB += b
            totalSaved += s

            val shortLabel = if (safeDays <= 7) {
                d.format(weekdayFmt).trimEnd('.')
            } else {
                d.format(dayMonthFmt)
            }
            points.add(
                DailyChartPoint(
                    dateIso = iso,
                    shortLabel = shortLabel,
                    fullDateLabel = d.format(fullDateFmt),
                    queries = q,
                    blocked = b,
                    savedBytes = s
                )
            )
        }

        val pct = if (totalQ > 0L) ((totalB * 100L) / totalQ).toInt().coerceIn(0, 100) else 0
        val savedSec = estimateSavedSeconds(totalB)

        return PeriodStatsSummary(
            days = safeDays,
            points = points,
            totalQueries = totalQ,
            totalBlocked = totalB,
            totalSavedBytes = totalSaved,
            blockRatioPercent = pct,
            estimatedSavedSeconds = savedSec
        )
    }

    // Conservative ~120 ms avoided network/render wait per blocked ad/tracker request
    fun estimateSavedSeconds(blockedCount: Long): Long = (blockedCount.coerceAtLeast(0L) * 120L) / 1000L

    fun formatBytes(bytes: Long, locale: Locale = Locale.getDefault()): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1_073_741_824L -> String.format(locale, "%.2f GB", b / 1_073_741_824.0)
            b >= 1_048_576L -> String.format(locale, "%.1f MB", b / 1_048_576.0)
            b >= 1024L -> String.format(locale, "%.0f KB", b / 1024.0)
            else -> "$b B"
        }
    }

    fun formatSavedTime(seconds: Long, locale: Locale = Locale.getDefault()): String {
        val s = seconds.coerceAtLeast(0L)
        val isDe = L10n.isGerman(locale)
        return when {
            s >= 3600L -> {
                val h = s / 3600L
                val m = (s % 3600L) / 60L
                if (isDe) "$h Std. $m Min." else "${h}h ${m}m"
            }
            s >= 60L -> {
                val m = s / 60L
                val rem = s % 60L
                if (isDe) {
                    if (rem > 0) "$m Min. $rem s" else "$m Min."
                } else {
                    if (rem > 0) "${m}m ${rem}s" else "$m min"
                }
            }
            else -> if (isDe) "$s Sek." else "$s sec"
        }
    }

    fun formatSessionUptime(durationMs: Long, locale: Locale = Locale.getDefault()): String {
        val totalMin = (durationMs.coerceAtLeast(0L) / 60_000L)
        val isDe = L10n.isGerman(locale)
        return when {
            totalMin >= 1440L -> {
                val days = totalMin / 1440L
                val hrs = (totalMin % 1440L) / 60L
                if (isDe) "${days} T. ${hrs} Std." else "${days}d ${hrs}h"
            }
            totalMin >= 60L -> {
                val hrs = totalMin / 60L
                val mins = totalMin % 60L
                if (isDe) {
                    if (mins > 0) "$hrs Std. $mins Min." else "$hrs Std."
                } else {
                    if (mins > 0) "${hrs}h ${mins}m" else "${hrs}h"
                }
            }
            totalMin >= 1L -> if (isDe) "$totalMin Min." else "${totalMin}m"
            else -> if (isDe) "< 1 Min." else "< 1m"
        }
    }

    fun formatPercent(pct: Int, locale: Locale = Locale.getDefault()): String {
        val safe = pct.coerceIn(0, 100)
        return if (L10n.isGerman(locale)) "$safe %" else "$safe%"
    }
}
