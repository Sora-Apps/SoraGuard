package com.soraguard.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.ui.AppFirewallMode
import com.soraguard.app.ui.InstalledAppInfo
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.ui.theme.SoraPanel
import com.soraguard.app.ui.theme.SoraSwitch
import com.soraguard.app.util.ctr

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsScreen(
    apps: List<InstalledAppInfo>,
    isLoading: Boolean,
    bypassedApps: Set<String>,
    blockedApps: Set<String>,
    onEnsureLoaded: () -> Unit,
    onSetMode: (String, AppFirewallMode) -> Unit
) {
    LaunchedEffect(Unit) { onEnsureLoaded() }

    var search by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var showSystemApps by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    val filtered = remember(apps, search, showSystemApps, bypassedApps, blockedApps) {
        val q = search.trim()
        apps.filter { app ->
            val sysOk = showSystemApps || !app.isSystem || app.packageName in bypassedApps || app.packageName in blockedApps
            val qOk = q.isEmpty() || app.label.contains(q, true) || app.packageName.contains(q, true)
            sysOk && qOk
        }.sortedWith(
            compareByDescending<InstalledAppInfo> { it.packageName in blockedApps || it.packageName in bypassedApps }
                .thenBy { it.label.lowercase() }
        )
    }

    if (isLoading && apps.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "apps_header") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = {
                            Text(
                                text = ctr("App suchen (z. B. Banking, Browser …)", "Search app (e.g. Banking, Browser …)"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = ctr(
                                "Ausgenommen: ${bypassedApps.size} · Gesperrt: ${blockedApps.size}",
                                "Bypassed: ${bypassedApps.size} · Blocked: ${blockedApps.size}"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .padding(end = 8.dp)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        ) {
                            Text(
                                text = ctr("System-Apps", "System apps"),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                softWrap = false
                            )
                            Spacer(Modifier.width(6.dp))
                            SoraSwitch(checked = showSystemApps, onCheckedChange = { showSystemApps = it })
                        }
                    }
                }
            }

            items(filtered, key = { it.packageName }) { app ->
                val mode = when {
                    app.packageName in blockedApps -> AppFirewallMode.BLOCKED
                    app.packageName in bypassedApps -> AppFirewallMode.BYPASSED
                    else -> AppFirewallMode.FILTERED
                }
                AppFirewallCard(app = app, mode = mode) { nextMode ->
                    onSetMode(app.packageName, nextMode)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppFirewallCard(
    app: InstalledAppInfo,
    mode: AppFirewallMode,
    onSelectMode: (AppFirewallMode) -> Unit
) {
    SoraPanel(shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (app.icon != null) {
                    Image(
                        bitmap = app.icon,
                        contentDescription = app.label,
                        modifier = Modifier.size(36.dp)
                    )
                } else {
                    Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val useFlowPills = maxWidth < 310.dp || LocalDensity.current.fontScale >= 1.15f
                if (useFlowPills) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModePill(
                            label = ctr("Gefiltert", "Filtered"),
                            selected = mode == AppFirewallMode.FILTERED,
                            activeColor = SoraGuardColors.Emerald,
                            compactWrap = true,
                            onClick = { onSelectMode(AppFirewallMode.FILTERED) }
                        )
                        ModePill(
                            label = ctr("Ausgenommen", "Bypassed"),
                            selected = mode == AppFirewallMode.BYPASSED,
                            activeColor = SoraGuardColors.Amber,
                            compactWrap = true,
                            onClick = { onSelectMode(AppFirewallMode.BYPASSED) }
                        )
                        ModePill(
                            label = ctr("Gesperrt", "Blocked"),
                            selected = mode == AppFirewallMode.BLOCKED,
                            activeColor = SoraGuardColors.Red,
                            compactWrap = true,
                            onClick = { onSelectMode(AppFirewallMode.BLOCKED) }
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModePill(
                            label = ctr("Gefiltert", "Filtered"),
                            selected = mode == AppFirewallMode.FILTERED,
                            activeColor = SoraGuardColors.Emerald,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onSelectMode(AppFirewallMode.FILTERED) }
                        )
                        ModePill(
                            label = ctr("Ausgenommen", "Bypassed"),
                            selected = mode == AppFirewallMode.BYPASSED,
                            activeColor = SoraGuardColors.Amber,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onSelectMode(AppFirewallMode.BYPASSED) }
                        )
                        ModePill(
                            label = ctr("Gesperrt", "Blocked"),
                            selected = mode == AppFirewallMode.BLOCKED,
                            activeColor = SoraGuardColors.Red,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onSelectMode(AppFirewallMode.BLOCKED) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    compactWrap: Boolean = false,
    onClick: () -> Unit
) {
    val pillAlpha = if (SoraGuardColors.IsDark) 0.20f else 0.12f
    val pillShape = RoundedCornerShape(10.dp)
    Surface(
        shape = pillShape,
        color = if (selected) activeColor.copy(alpha = pillAlpha) else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .clip(pillShape)
            .soraFocusRing(pillShape)
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(
                vertical = 7.dp,
                horizontal = if (compactWrap) 12.dp else 6.dp
            )
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
