package com.soraguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.ui.theme.SoraBadge
import com.soraguard.app.ui.theme.SoraDialogSurface
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.soraDpadScroll
import com.soraguard.app.util.SelfTestFixAction
import com.soraguard.app.util.SelfTestReport
import com.soraguard.app.util.SelfTestStatus
import com.soraguard.app.util.ctr

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SelfTestDialog(
    isRunning: Boolean,
    report: SelfTestReport?,
    onRerun: () -> Unit,
    onFixAction: (SelfTestFixAction) -> Unit,
    onDismiss: () -> Unit
) {
    SoraDialogSurface(onDismissRequest = onDismiss) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = SoraGuardColors.Emerald,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ctr("Schutz-Selbsttest", "Protection Self-Test"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = ctr(
                                "Live-Prüfung von VPN, DoH, Filtern, Proxy & System",
                                "Live probe of VPN, DoH, filters, proxy & system"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (isRunning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = SoraGuardColors.Emerald)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = ctr(
                                    "Prüfe DNS-Verschlüsselung, Werbefilter & lokalen Proxy …",
                                    "Testing DNS encryption, ad filters & local proxy …"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else if (report != null) {
                    val scoreColor = when {
                        report.scorePercent >= 80 -> SoraGuardColors.Emerald
                        report.scorePercent >= 60 -> SoraGuardColors.Amber
                        else -> SoraGuardColors.Red
                    }
                    val scoreLabel = when {
                        report.scorePercent >= 95 -> ctr("Optimal geschützt", "Optimally protected")
                        report.scorePercent >= 80 -> ctr("Sehr guter Schutz", "Very strong protection")
                        report.scorePercent >= 60 -> ctr("Teilweise geschützt", "Partially protected")
                        else -> ctr("Handlungsbedarf", "Action needed")
                    }

                    // Unified scrollable body (score banner + checks) so bottom buttons ALWAYS remain visible
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(scrollState)
                            .soraDpadScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Score Summary Banner
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = scoreColor.copy(alpha = 0.13f),
                            border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .padding(end = 10.dp)
                                ) {
                                    Text(
                                        text = scoreLabel,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = scoreColor
                                    )
                                    val passCount = report.checks.count { it.status == SelfTestStatus.PASS }
                                    Text(
                                        text = ctr(
                                            "$passCount von ${report.checks.size} Prüfungen optimal",
                                            "$passCount of ${report.checks.size} checks optimal"
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = "${report.scorePercent}%",
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = scoreColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.align(Alignment.CenterVertically)
                                )
                            }
                        }

                        for (item in report.checks) {
                            val tint = when (item.status) {
                                SelfTestStatus.PASS -> SoraGuardColors.Emerald
                                SelfTestStatus.WARN -> SoraGuardColors.Amber
                                SelfTestStatus.FAIL -> SoraGuardColors.Red
                            }
                            val icon = when (item.status) {
                                SelfTestStatus.PASS -> Icons.Default.CheckCircle
                                SelfTestStatus.WARN -> Icons.Default.Warning
                                SelfTestStatus.FAIL -> Icons.Default.Error
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        item.latencyMs?.let { ms ->
                                            Spacer(Modifier.width(8.dp))
                                            SoraBadge(text = "$ms ms", color = tint)
                                        }
                                    }
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (item.fixLabel != null && item.fixAction != SelfTestFixAction.NONE) {
                                        Spacer(Modifier.height(2.dp))
                                        FilledTonalButton(
                                            onClick = { onFixAction(item.fixAction) },
                                            modifier = Modifier.align(Alignment.End)
                                        ) {
                                            Text(item.fixLabel, fontSize = 12.sp, textAlign = TextAlign.Center)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom actions (auto-wrap cleanly on narrow or 200% font screens)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(ctr("Schließen", "Close"), maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = onRerun,
                        enabled = !isRunning
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Erneut testen", "Run again"), maxLines = 1, softWrap = false)
                    }
                }
    }
}
