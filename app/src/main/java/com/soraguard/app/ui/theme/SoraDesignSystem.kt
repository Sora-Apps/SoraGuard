package com.soraguard.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Crisp 1dp hairline border using the active Swiss-Japanese theme outline token.
 */
@Composable
fun soraHairlineBorder(color: Color = MaterialTheme.colorScheme.outline): BorderStroke =
    BorderStroke(1.dp, color)

/**
 * High-contrast D-Pad / TV-remote / keyboard focus indicator (2dp Sora-Cyan frame + subtle tint).
 * Completely invisible during normal touch usage on smartphones, ensuring zero visual clutter on touch UI
 * while giving razor-sharp remote navigation on Google TV (TCL 55C7L) and Amazon Fire TV Sticks.
 */
fun Modifier.soraFocusRing(
    shape: Shape = RoundedCornerShape(12.dp),
    focusedColor: Color = Color.Unspecified
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val ringColor = if (focusedColor == Color.Unspecified) SoraGuardColors.Cyan else focusedColor
    this
        .onFocusChanged { focused = it.isFocused }
        .then(
            if (focused) {
                Modifier
                    .background(ringColor.copy(alpha = 0.10f), shape)
                    .border(BorderStroke(2.dp, ringColor), shape)
            } else {
                Modifier
            }
        )
}

/**
 * Allows D-Pad Up/Down on TV remotes to smoothly scroll overflowing dialog/body containers
 * even when no focusable buttons exist inside the scrollable region.
 */
fun Modifier.soraDpadScroll(scrollState: ScrollState): Modifier = composed {
    val scope = rememberCoroutineScope()
    this
        .focusable()
        .onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) {
                when (ev.key) {
                    Key.DirectionDown -> {
                        if (scrollState.value < scrollState.maxValue) {
                            scope.launch { scrollState.animateScrollTo((scrollState.value + 160).coerceAtMost(scrollState.maxValue)) }
                            true
                        } else false
                    }
                    Key.DirectionUp -> {
                        if (scrollState.value > 0) {
                            scope.launch { scrollState.animateScrollTo((scrollState.value - 160).coerceAtLeast(0)) }
                            true
                        } else false
                    }
                    else -> false
                }
            } else false
        }
}

/**
 * Calm, matte Obsidian-Slate / Swiss-Porcelain container with crisp 1dp hairline border.
 * Optionally renders a whisper-thin banknote-grade Kumiko/Asanoha security watermark
 * echoing the SoraGuard shield icon without any loud neon gimmicks.
 */
@Composable
fun SoraPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    containerColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    kumikoWatermark: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = SoraGuardColors.IsDark
    val watermarkTint = if (isDark) {
        Color(0xFF93C5FD).copy(alpha = 0.045f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.035f)
    }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .background(containerColor)
                .then(
                    if (kumikoWatermark) {
                        Modifier.drawWithCache {
                            val strokeW = 1.dp.toPx()
                            val path = buildKumikoLatticePath(
                                width = size.width,
                                height = size.height,
                                radius = 34.dp.toPx()
                            )
                            val stroke = Stroke(width = strokeW)
                            onDrawBehind {
                                drawPath(path = path, color = watermarkTint, style = stroke)
                            }
                        }
                    } else {
                        Modifier
                    }
                )
                .border(BorderStroke(1.dp, borderColor), shape),
            content = content
        )
    }
}

/**
 * Shared responsive dialog surface matching SoraGuard's matte hairline visual language.
 * Explicitly enforces Android 15+ edge-to-edge safe-drawing insets (status bar, 3-button nav bar,
 * gesture bar, display cutouts & IME) using both the dialog's own insets and the host Activity's
 * insets as fallback so dialog buttons never collide with system navigation bars on any OEM.
 */
@Composable
fun SoraDialogSurface(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val layoutDirection = LocalLayoutDirection.current
    val hostSafe = WindowInsets.safeDrawing.asPaddingValues()
    val hostTop = hostSafe.calculateTopPadding()
    val hostBottom = hostSafe.calculateBottomPadding()
    val hostStart = hostSafe.calculateStartPadding(layoutDirection)
    val hostEnd = hostSafe.calculateEndPadding(layoutDirection)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val dialogSafe = WindowInsets.safeDrawing.asPaddingValues()
        val padTop = maxOf(dialogSafe.calculateTopPadding(), hostTop) + 16.dp
        val padBottom = maxOf(dialogSafe.calculateBottomPadding(), hostBottom) + 16.dp
        val padStart = maxOf(dialogSafe.calculateStartPadding(layoutDirection), hostStart) + 16.dp
        val padEnd = maxOf(dialogSafe.calculateEndPadding(layoutDirection), hostEnd) + 16.dp

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = soraHairlineBorder(),
            tonalElevation = 0.dp,
            modifier = modifier
                .padding(start = padStart, top = padTop, end = padEnd, bottom = padBottom)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

/**
 * Compact tinted status/label pill with WCAG-AA contrast in both Dark and Light Mode.
 */
@Composable
fun SoraBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val bgAlpha = if (SoraGuardColors.IsDark) 0.16f else 0.11f
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = bgAlpha),
        modifier = modifier
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/**
 * Clean rounded horizontal progress bar without Material3 stop dots or gaps.
 */
@Composable
fun SoraProgressBar(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 5.dp,
    trackColor: Color = MaterialTheme.colorScheme.outlineVariant
) {
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        color = color,
        trackColor = trackColor,
        strokeCap = StrokeCap.Round,
        gapSize = 0.dp,
        drawStopIndicator = {},
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(999.dp))
    )
}

/**
 * Builds a cached geometric Asanoha/Kumiko 6-pointed star lattice Path once per card size
 * (zero per-frame trig recomputation for optimal GPU/thermal efficiency).
 */
private fun buildKumikoLatticePath(
    width: Float,
    height: Float,
    radius: Float
): Path {
    val path = Path()
    val dx = radius * 1.73205f // sqrt(3) * r
    val dy = radius * 1.5f
    val cols = (width / dx).toInt() + 2
    val rows = (height / dy).toInt() + 2

    val cosTable = FloatArray(7) { i -> (radius * cos(Math.toRadians((i * 60 - 30).toDouble()))).toFloat() }
    val sinTable = FloatArray(7) { i -> (radius * sin(Math.toRadians((i * 60 - 30).toDouble()))).toFloat() }

    for (row in -1..rows) {
        val offsetX = if (row % 2 != 0) dx / 2f else 0f
        val cy = row * dy
        for (col in -1..cols) {
            val cx = col * dx + offsetX
            for (i in 0 until 6) {
                val x1 = cx + cosTable[i]
                val y1 = cy + sinTable[i]
                val x2 = cx + cosTable[i + 1]
                val y2 = cy + sinTable[i + 1]
                path.moveTo(cx, cy)
                path.lineTo(x1, y1)
                path.lineTo(x2, y2)
            }
        }
    }
    return path
}

@Composable
fun SoraHairline(
    modifier: Modifier = Modifier,
    startIndent: Dp = 0.dp
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
fun SoraScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 24.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.4).sp,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
fun SoraSectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Calm iOS/Linear-style segmented control (pill inside matte track) for sub-views such as
 * "Übersicht | Live-Protokoll" and "Filterlisten | Apps | Eigene".
 */
@Composable
fun SoraSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = SoraGuardColors.IsDark
    val trackColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh
    val selectedBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surface
    val selectedBorder = if (isDark) Color(0xFF313D56) else MaterialTheme.colorScheme.outline

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(trackColor)
            .border(soraHairlineBorder(), RoundedCornerShape(12.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val segShape = RoundedCornerShape(9.dp)
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            val bg by animateColorAsState(
                targetValue = if (selected) selectedBg else Color.Transparent,
                animationSpec = tween(180),
                label = "seg_bg"
            )
            val txt by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(180),
                label = "seg_txt"
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(segShape)
                    .background(bg)
                    .then(
                        when {
                            focused -> Modifier.border(BorderStroke(2.dp, SoraGuardColors.Cyan), segShape)
                            selected -> Modifier.border(BorderStroke(1.dp, selectedBorder), segShape)
                            else -> Modifier
                        }
                    )
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(index) }
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = txt,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Calm, authoritative Sora-Cyan switch matching the serene Swiss-Japanese visual tone.
 * Accepts nullable [onCheckedChange] so parent rows using `Modifier.toggleable` stay single-focus for D-Pad/TV.
 */
@Composable
fun SoraSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val isDark = SoraGuardColors.IsDark
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            checkedTrackColor = SoraGuardColors.Cyan,
            checkedBorderColor = SoraGuardColors.Cyan,
            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedTrackColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else Color(0xFFE2E8F0),
            uncheckedBorderColor = if (isDark) Color(0xFF2B354A) else Color(0xFFCBD5E1)
        )
    )
}

/**
 * Clean hairline-grouped toggle row used for protection modules, filter lists, and settings.
 * Uses single-stop `Modifier.toggleable` + `SoraSwitch(onCheckedChange = null)` for effortless 1-press D-Pad navigation.
 */
@Composable
fun SoraToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = SoraGuardColors.Cyan,
    horizontalPadding: Dp = 16.dp,
    verticalPadding: Dp = 12.dp
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .soraFocusRing(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!badge.isNullOrBlank()) {
                    SoraBadge(text = badge, color = badgeColor)
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        SoraSwitch(checked = checked, onCheckedChange = null)
    }
}
