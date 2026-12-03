package com.soraguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.data.TrafficAction
import com.soraguard.app.data.TrafficLogEntry
import com.soraguard.app.data.TrafficProtocol
import com.soraguard.app.ui.AppFirewallMode
import com.soraguard.app.ui.theme.SoraBadge
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraHairline
import com.soraguard.app.ui.theme.soraFocusRing
import com.soraguard.app.ui.theme.soraHairlineBorder
import com.soraguard.app.util.L10n
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale
import java.text.SimpleDateFormat
import java.util.Date

private data class GroupedLogEntry(
    val latest: TrafficLogEntry,
    val totalCount: Int
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogScreen(
    entries: List<TrafficLogEntry>,
    onQuickAllow: (String) -> Unit,
    onQuickBlock: (String) -> Unit,
    onAddHttpsExclusion: (String) -> Unit,
    onSetAppMode: (String, AppFirewallMode) -> Unit,
    onCopiedNotice: (String) -> Unit,
    onClearLogs: () -> Unit
) {
    var search by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var filterTab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Blocked, 2=Allowed, 3=CNAME, 4=HTTPS/Proxy, 5=CSS/Stealth
    var selectedEntry by remember { mutableStateOf<TrafficLogEntry?>(null) }
    val locale = currentAppLocale()
    val timeFmt = remember(locale) { SimpleDateFormat("HH:mm", locale) }
    val fullTimeFmt = remember(locale) {
        SimpleDateFormat(if (L10n.isGerman(locale)) "dd.MM.yyyy HH:mm:ss.SSS" else "yyyy-MM-dd HH:mm:ss.SSS", locale)
    }
    val clipboard = LocalClipboardManager.current

    val groupedFiltered = remember(entries, search, filterTab) {
        val grouped = LinkedHashMap<String, GroupedLogEntry>(64)
        val q = search.trim()
        for (e in entries) {
            val tabMatch = when (filterTab) {
                1 -> e.isBlocked
                2 -> e.action == TrafficAction.ALLOWED
                3 -> e.action == TrafficAction.BLOCKED_CNAME || e.cnameChain.isNotEmpty()
                4 -> e.protocol == TrafficProtocol.HTTPS || e.protocol == TrafficProtocol.HTTP
                5 -> e.action == TrafficAction.MODIFIED_COSMETIC || e.action == TrafficAction.MODIFIED_PARAMS ||
                    e.cosmeticRuleCount > 0 || e.strippedParams.isNotEmpty()
                else -> true
            }
            if (!tabMatch) continue
            val textMatch = q.isEmpty() ||
                e.domain.contains(q, ignoreCase = true) ||
                e.detail.contains(q, ignoreCase = true) ||
                (e.fullUrl?.contains(q, ignoreCase = true) == true) ||
                (e.appName?.contains(q, ignoreCase = true) == true) ||
                (e.filterName?.contains(q, ignoreCase = true) == true) ||
                e.resolvedIps.any { it.contains(q, ignoreCase = true) } ||
                e.cnameChain.any { it.contains(q, ignoreCase = true) }
            if (!textMatch) continue

            val key = "${e.domain.lowercase()}|${e.action.name}|${e.packageName.orEmpty()}"
            val existing = grouped[key]
            val hits = e.repeatCount.coerceAtLeast(1)
            if (existing == null) {
                grouped[key] = GroupedLogEntry(latest = e, totalCount = hits)
            } else {
                grouped[key] = existing.copy(totalCount = existing.totalCount + hits)
            }
        }
        grouped.values.toList()
    }

    val blockedCount = remember(entries) { entries.count { it.isBlocked } }
    val cssParamsCount = remember(entries) {
        entries.count {
            it.action == TrafficAction.MODIFIED_COSMETIC ||
                it.action == TrafficAction.MODIFIED_PARAMS ||
                it.cosmeticRuleCount > 0 ||
                it.strippedParams.isNotEmpty()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
    ) {
        item(key = "log_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = {
                            Text(
                                text = ctr("Domain, IP, CNAME, App oder Filter …", "Domain, IP, CNAME, app or filter …"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClearLogs, enabled = entries.isNotEmpty()) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = ctr("Protokoll leeren", "Clear log"))
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = filterTab == 0, onClick = { filterTab = 0 }, label = { Text(ctr("Alle (${entries.size})", "All (${entries.size})"), maxLines = 1, softWrap = false) })
                    FilterChip(
                        selected = filterTab == 1,
                        onClick = { filterTab = 1 },
                        label = { Text(ctr("Blockiert ($blockedCount)", "Blocked ($blockedCount)"), maxLines = 1, softWrap = false) }
                    )
                    FilterChip(selected = filterTab == 2, onClick = { filterTab = 2 }, label = { Text(ctr("Erlaubt", "Allowed"), maxLines = 1, softWrap = false) })
                    FilterChip(
                        selected = filterTab == 5,
                        onClick = { filterTab = 5 },
                        label = { Text(ctr("CSS / Params ($cssParamsCount)", "CSS / Params ($cssParamsCount)"), maxLines = 1, softWrap = false) }
                    )
                    FilterChip(selected = filterTab == 3, onClick = { filterTab = 3 }, label = { Text("CNAME", maxLines = 1, softWrap = false) })
                    FilterChip(selected = filterTab == 4, onClick = { filterTab = 4 }, label = { Text("HTTPS / Proxy", maxLines = 1, softWrap = false) })
                }
            }
        }

        if (groupedFiltered.isEmpty()) {
            item(key = "log_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = if (entries.isEmpty()) {
                            ctr(
                                "Noch keine Anfragen protokolliert.\nAktiviere den Schutz im Tab „Schutz“, um DNS- und HTTPS-Anfragen live zu sehen.",
                                "No queries logged yet.\nEnable protection in the Shield tab to inspect DNS and HTTPS traffic live."
                            )
                        } else {
                            ctr("Keine Einträge für diesen Filter.", "No entries match this filter.")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            itemsIndexed(
                items = groupedFiltered,
                key = { _, g -> "${g.latest.domain.lowercase()}|${g.latest.action.name}|${g.latest.packageName.orEmpty()}" }
            ) { idx, groupedItem ->
                GroupedLogRow(
                    entry = groupedItem.latest,
                    totalCount = groupedItem.totalCount,
                    timeText = timeFmt.format(Date(groupedItem.latest.timestampMs)),
                    isFirst = idx == 0,
                    isLast = idx == groupedFiltered.lastIndex,
                    onClick = { selectedEntry = groupedItem.latest.copy(repeatCount = groupedItem.totalCount) }
                )
            }
            item(key = "log_bottom_spacer") {
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    selectedEntry?.let { entry ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedEntry = null },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Status + Domain + Copy button
                val badgeColor = actionColor(entry.action)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = badgeColor.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = actionBadge(entry.action),
                                color = badgeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = entry.protocol.name,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        if (entry.repeatCount > 1) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SoraGuardColors.Amber.copy(alpha = 0.2f)
                            ) {
                                Text(
                                    text = "×${entry.repeatCount}",
                                    color = SoraGuardColors.Amber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = {
                        val copyText = entry.fullUrl ?: entry.domain
                        clipboard.setText(AnnotatedString(copyText))
                        onCopiedNotice(if (L10n.isGerman(locale)) "Kopiert: $copyText" else "Copied: $copyText")
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = ctr("Kopieren", "Copy"), modifier = Modifier.size(20.dp))
                    }
                }

                Text(
                    text = entry.domain,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = actionDescription(entry.action),
                    style = MaterialTheme.typography.bodySmall,
                    color = badgeColor
                )

                // Section 1: Request & Connection
                DetailSectionCard(title = ctr("Anfrage & Verbindung", "Request & Connection")) {
                    entry.appName?.let {
                        DetailKeyValue(
                            label = ctr("Ausgelöst von (App)", "Source app"),
                            value = "$it (${entry.packageName.orEmpty()})",
                            valueColor = SoraGuardColors.Cyan
                        )
                    }
                    DetailKeyValue(ctr("Zeitpunkt", "Timestamp"), fullTimeFmt.format(Date(entry.timestampMs)))
                    DetailKeyValue(
                        ctr("Latenz / Quelle", "Latency / Source"),
                        "${entry.latencyMs} ms" + if (entry.fromCache) {
                            ctr(" (aus lokalem DNS-Cache)", " (local DNS cache)")
                        } else {
                            " (Live)"
                        }
                    )
                    entry.resourceType?.let { DetailKeyValue(ctr("Typ", "Type"), it) }
                    entry.httpMethod?.let { m ->
                        val status = entry.httpStatus?.let { " · Status $it" }.orEmpty()
                        DetailKeyValue("HTTP", "$m$status")
                    }
                    entry.contentType?.let { DetailKeyValue(ctr("Inhaltstyp", "Content-Type"), it) }
                    entry.responseSizeBytes?.let { sz ->
                        DetailKeyValue(ctr("Antwortgröße", "Response size"), com.soraguard.app.data.StatsAnalytics.formatBytes(sz, locale))
                    }
                    entry.upstreamServer?.let { DetailKeyValue("Upstream", it) }
                    entry.tlsMode?.let { DetailKeyValue(ctr("Verbindungsmodus", "Connection mode"), it) }
                    entry.fullUrl?.let { url ->
                        DetailMonoBlock(ctr("Vollständige URL", "Full URL"), url)
                    }
                    entry.referer?.let { ref ->
                        DetailMonoBlock(ctr("Herkunft (Referer)", "Referer"), ref)
                    }
                }

                // Section 2: DNS Resolution
                if (entry.dnsQueryType != null || entry.resolvedIps.isNotEmpty() || entry.cnameChain.isNotEmpty()) {
                    DetailSectionCard(title = ctr("DNS-Auflösung", "DNS Resolution")) {
                        entry.dnsQueryType?.let { DetailKeyValue(ctr("Abfragetyp", "Query type"), it) }
                        entry.dnsRcode?.let { DetailKeyValue(ctr("Antwortcode", "Response code"), it) }
                        entry.dnsTtl?.let { DetailKeyValue("TTL", ctr("$it Sekunden", "$it seconds")) }
                        if (entry.resolvedIps.isNotEmpty()) {
                            DetailMonoBlock(
                                ctr("Aufgelöste IP-Adressen (${entry.resolvedIps.size})", "Resolved IP addresses (${entry.resolvedIps.size})"),
                                entry.resolvedIps.joinToString("\n")
                            )
                        }
                        if (entry.cnameChain.isNotEmpty()) {
                            val chainText = (listOf(entry.domain) + entry.cnameChain).joinToString("\n→ ")
                            DetailMonoBlock(ctr("CNAME-Kette (${entry.cnameChain.size})", "CNAME chain (${entry.cnameChain.size})"), chainText)
                        }
                    }
                }

                // Section 3: Filtering, Cosmetics & Stealth
                val hasFilterInfo = entry.filterName != null || entry.matchedRule != null ||
                    entry.strippedParams.isNotEmpty() || entry.cosmeticRuleCount > 0 || entry.stealthNotes.isNotEmpty()
                if (hasFilterInfo) {
                    DetailSectionCard(title = ctr("Filterung, Kosmetik & Datenschutz", "Filtering, Cosmetics & Privacy")) {
                        entry.filterName?.let { DetailKeyValue(ctr("Filterliste", "Filter list"), it, valueColor = SoraGuardColors.Emerald) }
                        entry.matchedRule?.let { DetailMonoBlock(ctr("Ausgelöste Regel", "Matched rule"), it) }
                        if (entry.cosmeticRuleCount > 0) {
                            DetailKeyValue(
                                ctr("Kosmetik-CSS", "Cosmetic CSS"),
                                ctr(
                                    "${entry.cosmeticRuleCount} AdGuard-Selektoren in HTML injiziert",
                                    "${entry.cosmeticRuleCount} AdGuard selectors injected into HTML"
                                ),
                                valueColor = SoraGuardColors.Purple
                            )
                        }
                        if (entry.strippedParams.isNotEmpty()) {
                            DetailMonoBlock(
                                ctr(
                                    "Entfernte Tracking-Parameter (${entry.strippedParams.size})",
                                    "Stripped tracking parameters (${entry.strippedParams.size})"
                                ),
                                entry.strippedParams.joinToString(", ")
                            )
                        }
                        if (entry.stealthNotes.isNotEmpty()) {
                            DetailMonoBlock(ctr("Aktiver Stealth-Mode", "Active Stealth Mode"), entry.stealthNotes.joinToString("\n• ", prefix = "• "))
                        }
                    }
                }

                // Section 4: 1-Click Actions (stack cleanly on narrow or large-font screens)
                val fontScale = LocalDensity.current.fontScale
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackActions = maxWidth < 310.dp || fontScale >= 1.3f
                    if (stackActions) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onQuickAllow(entry.domain)
                                    selectedEntry = null
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(ctr("Erlauben", "Allow"), textAlign = TextAlign.Center)
                            }
                            Button(
                                onClick = {
                                    onQuickBlock(entry.domain)
                                    selectedEntry = null
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(ctr("Blockieren", "Block"), textAlign = TextAlign.Center)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    onQuickAllow(entry.domain)
                                    selectedEntry = null
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(ctr("Erlauben", "Allow"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Button(
                                onClick = {
                                    onQuickBlock(entry.domain)
                                    selectedEntry = null
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(ctr("Blockieren", "Block"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        onAddHttpsExclusion(entry.domain)
                        selectedEntry = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        ctr("Domain von HTTPS-Tiefenfilter ausnehmen", "Exclude domain from HTTPS deep filter"),
                        textAlign = TextAlign.Center
                    )
                }

                entry.packageName?.let { pkg ->
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackAppBtns = maxWidth < 310.dp || fontScale >= 1.35f
                        if (stackAppBtns) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        onSetAppMode(pkg, AppFirewallMode.BYPASSED)
                                        selectedEntry = null
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(ctr("App ausnehmen", "Bypass app"), fontSize = 12.sp, textAlign = TextAlign.Center)
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSetAppMode(pkg, AppFirewallMode.BLOCKED)
                                        selectedEntry = null
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(ctr("App sperren", "Block app"), fontSize = 12.sp, color = SoraGuardColors.Red, textAlign = TextAlign.Center)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        onSetAppMode(pkg, AppFirewallMode.BYPASSED)
                                        selectedEntry = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                ) {
                                    Text(ctr("App ausnehmen", "Bypass app"), fontSize = 12.sp, textAlign = TextAlign.Center)
                                }
                                OutlinedButton(
                                    onClick = {
                                        onSetAppMode(pkg, AppFirewallMode.BLOCKED)
                                        selectedEntry = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                ) {
                                    Text(ctr("App sperren", "Block app"), fontSize = 12.sp, color = SoraGuardColors.Red, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun DetailSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = soraHairlineBorder(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            content()
        }
    }
}

@Composable
private fun DetailKeyValue(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    if (LocalDensity.current.fontScale >= 1.35f) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = valueColor
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(0.42f)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = valueColor,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.58f)
            )
        }
    }
}

@Composable
private fun DetailMonoBlock(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = value,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}

/**
 * Clean Swiss-Japanese hairline-grouped live log row:
 * status dot + domain + ×N count pill + App · HH:mm right metadata + quiet protocol/filter subline.
 */
@Composable
private fun GroupedLogRow(
    entry: TrafficLogEntry,
    totalCount: Int,
    timeText: String,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit
) {
    val dotColor = actionColor(entry.action)
    val shape = RoundedCornerShape(
        topStart = if (isFirst) 16.dp else 0.dp,
        topEnd = if (isFirst) 16.dp else 0.dp,
        bottomStart = if (isLast) 16.dp else 0.dp,
        bottomEnd = if (isLast) 16.dp else 0.dp
    )
    val outlineColor = MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.dp, outlineColor), shape)
            .soraFocusRing(shape)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = entry.domain,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (totalCount > 1) {
                    Spacer(Modifier.width(6.dp))
                    SoraBadge(
                        text = "×$totalCount",
                        color = dotColor
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timeText,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // Clean secondary line: App name on the left (full breathing room), Protocol & Filter on the right
            val protoLabel = when (entry.protocol) {
                TrafficProtocol.DOH -> "DoH"
                TrafficProtocol.DOT -> "DoT"
                TrafficProtocol.DNS -> "DNS"
                TrafficProtocol.HTTPS -> "HTTPS"
                TrafficProtocol.HTTP -> "HTTP"
            }
            val techMeta = buildString {
                append(protoLabel)
                if (entry.cosmeticRuleCount > 0) {
                    append(" · ${entry.cosmeticRuleCount} CSS")
                } else if (entry.strippedParams.isNotEmpty()) {
                    append(" · -${entry.strippedParams.size} Params")
                } else if (entry.cnameChain.isNotEmpty()) {
                    append(" · CNAME")
                }
                entry.filterName?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
            }
            val appLabel = entry.appName?.takeIf { it.isNotBlank() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 19.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (appLabel != null) {
                    Text(
                        text = appLabel,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = techMeta,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 176.dp)
                    )
                } else {
                    Text(
                        text = techMeta,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (!isLast) {
            SoraHairline(startIndent = 35.dp)
        }
    }
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun actionColor(action: TrafficAction): Color = when (action) {
    TrafficAction.ALLOWED -> SoraGuardColors.Emerald
    TrafficAction.BLOCKED_DNS, TrafficAction.BLOCKED_HTTPS, TrafficAction.BLOCKED_FIREWALL -> SoraGuardColors.Red
    TrafficAction.BLOCKED_CNAME -> SoraGuardColors.Amber
    TrafficAction.MODIFIED_PARAMS, TrafficAction.MODIFIED_COSMETIC -> SoraGuardColors.Purple
    TrafficAction.SAFESEARCH -> SoraGuardColors.Cyan
}

@Composable
private fun actionBadge(action: TrafficAction): String = when (action) {
    TrafficAction.ALLOWED -> ctr("ERLAUBT", "ALLOWED")
    TrafficAction.BLOCKED_DNS -> ctr("BLOCKIERT", "BLOCKED")
    TrafficAction.BLOCKED_CNAME -> "CNAME"
    TrafficAction.BLOCKED_FIREWALL -> "FIREWALL"
    TrafficAction.BLOCKED_HTTPS -> "HTTPS-BLK"
    TrafficAction.MODIFIED_PARAMS -> "PARAMS"
    TrafficAction.MODIFIED_COSMETIC -> "CSS"
    TrafficAction.SAFESEARCH -> "SAFESEARCH"
}

@Composable
private fun actionDescription(action: TrafficAction): String = when (action) {
    TrafficAction.ALLOWED -> ctr("Anfrage erlaubt – keine Blockierregel hat gegriffen", "Request allowed – no blocking rule matched")
    TrafficAction.BLOCKED_DNS -> ctr("Auf DNS-Ebene lokal blockiert – keine Verbindung zum Werbe-/Trackerserver aufgebaut", "Blocked locally at DNS level – no connection to ad/tracker server")
    TrafficAction.BLOCKED_CNAME -> ctr("CNAME-Cloaking erkannt – hinter dieser First-Party-Domain versteckte sich ein Tracker-CNAME", "CNAME cloaking detected – first-party domain pointed to a tracker CNAME")
    TrafficAction.BLOCKED_FIREWALL -> ctr("Durch deine App-Firewall komplett gesperrt", "Blocked completely by your per-app firewall")
    TrafficAction.BLOCKED_HTTPS -> ctr("Im lokalen HTTP/HTTPS-Proxy blockiert (Werbe-/Tracker-URL)", "Blocked by local HTTP/HTTPS proxy (ad/tracker URL)")
    TrafficAction.MODIFIED_PARAMS -> ctr("URL-Tracking-Parameter automatisch durch Stealth-Mode bereinigt", "URL tracking parameters stripped automatically by Stealth Mode")
    TrafficAction.MODIFIED_COSMETIC -> ctr("HTML-Seite geladen & AdGuard-Kosmetik-CSS zum Ausblenden von Werbung injiziert", "HTML page loaded & AdGuard cosmetic CSS injected to hide ads")
    TrafficAction.SAFESEARCH -> ctr("Über SafeSearch auf sicheren Jugendschutz-Endpunkt umgeleitet", "Redirected via SafeSearch to family-safe search endpoint")
}
