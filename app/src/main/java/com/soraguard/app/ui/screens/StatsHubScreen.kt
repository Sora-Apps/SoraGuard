package com.soraguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.soraguard.app.data.PeriodStatsSummary
import com.soraguard.app.data.TopAppRow
import com.soraguard.app.data.TopTrackerRow
import com.soraguard.app.data.TrafficLogEntry
import com.soraguard.app.ui.AppFirewallMode
import com.soraguard.app.ui.theme.SoraScreenHeader
import com.soraguard.app.ui.theme.SoraSegmentedControl
import com.soraguard.app.util.ctr

@Composable
fun StatsHubScreen(
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    selectedStatsDays: Int,
    onSelectStatsDays: (Int) -> Unit,
    periodStats: PeriodStatsSummary,
    topTrackers: List<TopTrackerRow>,
    topApps: List<TopAppRow>,
    logEntries: List<TrafficLogEntry>,
    onQuickAllowDomain: (String) -> Unit,
    onQuickBlockDomain: (String) -> Unit,
    onAddHttpsExclusion: (String) -> Unit,
    onSetAppMode: (String, AppFirewallMode) -> Unit,
    onCopiedNotice: (String) -> Unit,
    onClearLogs: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        SoraScreenHeader(title = ctr("Aktivität", "Activity"))

        SoraSegmentedControl(
            options = listOf(
                ctr("Übersicht", "Overview"),
                ctr("Live-Protokoll", "Live Log")
            ),
            selectedIndex = activeTab.coerceIn(0, 1),
            onSelect = onSelectTab,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp)
        )

        Spacer(Modifier.height(10.dp))

        if (activeTab == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "analytics_overview") {
                    StatsAnalyticsCard(
                        selectedDays = selectedStatsDays,
                        onSelectDays = onSelectStatsDays,
                        summary = periodStats,
                        topTrackers = topTrackers,
                        topApps = topApps,
                        onQuickAllowDomain = onQuickAllowDomain
                    )
                }
                item(key = "stats_spacer") { Spacer(Modifier.height(12.dp)) }
            }
        } else {
            LogScreen(
                entries = logEntries,
                onQuickAllow = onQuickAllowDomain,
                onQuickBlock = onQuickBlockDomain,
                onAddHttpsExclusion = onAddHttpsExclusion,
                onSetAppMode = onSetAppMode,
                onCopiedNotice = onCopiedNotice,
                onClearLogs = onClearLogs
            )
        }
    }
}
