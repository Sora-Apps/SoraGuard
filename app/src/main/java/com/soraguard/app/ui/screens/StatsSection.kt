package com.soraguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.data.DailyChartPoint
import com.soraguard.app.data.PeriodStatsSummary
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.data.TopAppRow
import com.soraguard.app.data.TopTrackerRow
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraHairline
import com.soraguard.app.ui.theme.SoraPanel
import com.soraguard.app.ui.theme.SoraProgressBar
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale
import java.text.NumberFormat

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatsAnalyticsCard(
    selectedDays: Int,
    onSelectDays: (Int) -> Unit,
    summary: PeriodStatsSummary,
    topTrackers: List<TopTrackerRow>,
    topApps: List<TopAppRow>,
    onQuickAllowDomain: (String) -> Unit
) {
    val locale = currentAppLocale()
    val numFmt = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    var activeRankTab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) } // 0 = Top Tracker, 1 = Top Apps
    var confirmAllowDomain by remember { mutableStateOf<String?>(null) }
    var selectedIndex by remember(selectedDays, summary.points.size) {
        mutableIntStateOf((summary.points.size - 1).coerceAtLeast(0))
    }

    val selectedPoint = summary.points.getOrNull(selectedIndex)

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 1. Dual-Line Area Chart + Tabular KPI Panel
        SoraPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Selected day label + 7d / 30d pill switcher
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedPoint?.fullDateLabel ?: ctr("Zeitraum", "Timeframe"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (selectedPoint != null) {
                            Text(
                                text = ctr(
                                    "${numFmt.format(selectedPoint.blocked)} blockiert · ${numFmt.format(selectedPoint.queries)} gesamt",
                                    "${numFmt.format(selectedPoint.blocked)} blocked · ${numFmt.format(selectedPoint.queries)} total"
                                ),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PeriodChip(
                            label = ctr("7 T.", "7d"),
                            selected = selectedDays == 7,
                            onClick = { onSelectDays(7) }
                        )
                        PeriodChip(
                            label = ctr("30 T.", "30d"),
                            selected = selectedDays == 30,
                            onClick = { onSelectDays(30) }
                        )
                    }
                }

                // Smooth Dual-Line Area Chart (Sora-Cyan total + Coral-Rose blocked)
                DualLineActivityChart(
                    points = summary.points,
                    selectedIndex = selectedIndex,
                    onSelectIndex = { selectedIndex = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                )

                // Day labels row (spaced cleanly for 7d or 30d)
                if (summary.points.isNotEmpty()) {
                    val labelStep = if (summary.points.size <= 7) 1 else 6
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        summary.points.forEachIndexed { idx, pt ->
                            if (idx % labelStep == 0 || idx == summary.points.lastIndex) {
                                Text(
                                    text = pt.shortLabel,
                                    fontSize = 10.sp,
                                    fontWeight = if (idx == selectedIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = if (idx == selectedIndex) SoraGuardColors.Cyan else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                SoraHairline()

                // Tabular 3-column summary (Anfragen | Blockiert | Quote)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TabularMetric(
                        value = numFmt.format(summary.totalQueries),
                        label = ctr("Anfragen", "Queries"),
                        dotColor = SoraGuardColors.Cyan,
                        modifier = Modifier.weight(1f)
                    )
                    TabularMetric(
                        value = numFmt.format(summary.totalBlocked),
                        label = ctr("Blockiert", "Blocked"),
                        dotColor = SoraGuardColors.Red,
                        modifier = Modifier.weight(1f)
                    )
                    TabularMetric(
                        value = StatsAnalytics.formatPercent(summary.blockRatioPercent, locale),
                        label = ctr("Quote", "Ratio"),
                        dotColor = SoraGuardColors.Emerald,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Calm secondary savings footnote (wraps gracefully on narrow/large-font screens)
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = ctr(
                            "Datenvolumen gespart: ${StatsAnalytics.formatBytes(summary.totalSavedBytes, locale)}",
                            "Data saved: ${StatsAnalytics.formatBytes(summary.totalSavedBytes, locale)}"
                        ),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "~${StatsAnalytics.formatSavedTime(summary.estimatedSavedSeconds, locale)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 2. Top Trackers / Top Apps Ranking Panel
        SoraPanel {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (activeRankTab == 0) {
                            ctr("Top Tracker", "Top Trackers")
                        } else {
                            "Top Apps"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PeriodChip(
                            label = ctr("Tracker (${topTrackers.size})", "Trackers (${topTrackers.size})"),
                            selected = activeRankTab == 0,
                            onClick = { activeRankTab = 0 }
                        )
                        PeriodChip(
                            label = "Apps (${topApps.size})",
                            selected = activeRankTab == 1,
                            onClick = { activeRankTab = 1 }
                        )
                    }
                }

                if (activeRankTab == 0) {
                    if (topTrackers.isEmpty()) {
                        Text(
                            text = ctr(
                                "Noch keine blockierten Tracker in diesem Zeitraum erfasst. Sobald Werbung oder Tracker blockiert werden, erscheinen hier die Top 10.",
                                "No blocked trackers recorded in this timeframe yet. Once ads or trackers are blocked, the Top 10 appear here."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val maxBlocked = topTrackers.maxOf { it.totalBlocked }.coerceAtLeast(1L)
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            topTrackers.forEachIndexed { idx, row ->
                                val frac = (row.totalBlocked.toFloat() / maxBlocked.toFloat()).coerceIn(0.06f, 1f)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = row.domain,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = numFmt.format(row.totalBlocked),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        SoraProgressBar(
                                            progress = frac,
                                            color = SoraGuardColors.Red,
                                            height = 4.dp
                                        )
                                        Text(
                                            text = row.filterName,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { confirmAllowDomain = row.domain },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MoreVert,
                                            contentDescription = ctr("Optionen für ${row.domain}", "Options for ${row.domain}"),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (topApps.isEmpty()) {
                        Text(
                            text = ctr(
                                "Noch keine App-spezifischen Tracker erfasst. Sobald Apps DNS-Anfragen senden, siehst du hier, welche Apps am häufigsten nach Hause telefonieren.",
                                "No per-app trackers recorded yet. As apps make DNS requests, you'll see which apps phone home most often."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val maxAppBlocked = topApps.maxOf { it.totalBlocked }.coerceAtLeast(1L)
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            topApps.forEach { row ->
                                val frac = (row.totalBlocked.toFloat() / maxAppBlocked.toFloat()).coerceIn(0.06f, 1f)
                                val pct = if (row.totalQueries > 0L) {
                                    ((row.totalBlocked * 100L) / row.totalQueries).toInt().coerceIn(0, 100)
                                } else 0
                                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = row.appName,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "${numFmt.format(row.totalBlocked)} ($pct%)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    SoraProgressBar(
                                        progress = frac,
                                        color = SoraGuardColors.Cyan,
                                        height = 4.dp
                                    )
                                    Text(
                                        text = ctr(
                                            "${row.packageName} · ${numFmt.format(row.totalQueries)} Anfragen",
                                            "${row.packageName} · ${numFmt.format(row.totalQueries)} queries"
                                        ),
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmAllowDomain?.let { dom ->
        AlertDialog(
            onDismissRequest = { confirmAllowDomain = null },
            title = { Text(ctr("Domain wirklich zulassen?", "Allow this domain?")) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        ctr(
                            "Möchtest du \"$dom\" zu deinen eigenen Ausnahmen (@@||$dom^) hinzufügen? " +
                                "Danach wird diese Domain nicht mehr blockiert.",
                            "Add \"$dom\" to your custom allowlist (@@||$dom^)? " +
                                "This domain will no longer be blocked."
                        )
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onQuickAllowDomain(dom)
                    confirmAllowDomain = null
                }) {
                    Text(ctr("Zulassen", "Allow"))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAllowDomain = null }) {
                    Text(ctr("Abbrechen", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun PeriodChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) SoraGuardColors.Cyan.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (selected) SoraGuardColors.Cyan.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) SoraGuardColors.Cyan else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun TabularMetric(
    value: String,
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = value,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/**
 * Calm dual-line smooth area chart (Sora-Cyan for total DNS/HTTPS queries,
 * Coral-Rose for blocked requests) with interactive day selection.
 */
@Composable
private fun DualLineActivityChart(
    points: List<DailyChartPoint>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val totalColor = SoraGuardColors.Cyan
    val blockedColor = SoraGuardColors.Red
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    Canvas(
        modifier = modifier.pointerInput(points.size) {
            detectTapGestures { offset ->
                if (points.isNotEmpty() && size.width > 0) {
                    val idx = ((offset.x / size.width.toFloat()) * points.size)
                        .toInt()
                        .coerceIn(0, points.lastIndex)
                    onSelectIndex(idx)
                }
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val padTop = 10.dp.toPx()
        val padBottom = 10.dp.toPx()
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

        // 3 calm horizontal grid hairlines
        for (g in 0..2) {
            val gy = padTop + chartH * (g / 2f)
            drawLine(
                color = gridColor,
                start = Offset(0f, gy),
                end = Offset(w, gy),
                strokeWidth = 1.dp.toPx()
            )
        }

        if (points.size < 2) return@Canvas

        val maxVal = points.maxOf { maxOf(it.queries, it.blocked) }.coerceAtLeast(1L).toFloat()
        val hasAnyData = points.any { it.queries > 0L || it.blocked > 0L }
        val stepX = w / (points.size - 1).coerceAtLeast(1)

        if (!hasAnyData) {
            // Calm resting baselines when no history exists yet
            val y = h - padBottom - 2.dp.toPx()
            drawLine(
                color = totalColor.copy(alpha = 0.45f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        fun buildCoords(selector: (DailyChartPoint) -> Long): List<Offset> =
            points.mapIndexed { idx, pt ->
                val x = idx * stepX
                val norm = (selector(pt).toFloat() / maxVal).coerceIn(0f, 1f)
                Offset(x, padTop + chartH * (1f - norm))
            }

        fun drawSmoothSeries(coords: List<Offset>, color: Color, fillAlpha: Float) {
            val linePath = Path().apply {
                moveTo(coords.first().x, coords.first().y)
                for (i in 0 until coords.lastIndex) {
                    val p0 = coords[i]
                    val p1 = coords[i + 1]
                    val cx = (p0.x + p1.x) / 2f
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }
            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(coords.last().x, h - padBottom)
                lineTo(coords.first().x, h - padBottom)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = fillAlpha), Color.Transparent),
                    startY = padTop,
                    endY = h - padBottom
                )
            )
            drawPath(
                path = linePath,
                color = color,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        val totalCoords = buildCoords { it.queries }
        val blockedCoords = buildCoords { it.blocked }

        drawSmoothSeries(totalCoords, totalColor, 0.20f)
        drawSmoothSeries(blockedCoords, blockedColor, 0.16f)

        // Selected day vertical guide & crisp data dots
        val safeIdx = selectedIndex.coerceIn(0, points.lastIndex)
        val selX = totalCoords[safeIdx].x
        drawLine(
            color = totalColor.copy(alpha = 0.30f),
            start = Offset(selX, padTop),
            end = Offset(selX, h - padBottom),
            strokeWidth = 1.dp.toPx()
        )
        drawCircle(color = totalColor, radius = 4.dp.toPx(), center = totalCoords[safeIdx])
        drawCircle(color = blockedColor, radius = 4.dp.toPx(), center = blockedCoords[safeIdx])
    }
}
