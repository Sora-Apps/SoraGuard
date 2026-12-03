package com.soraguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.soraguard.app.BuildConfig
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.ui.AppUpdateUiState
import com.soraguard.app.ui.theme.SoraGuardColors
import com.soraguard.app.ui.theme.SoraProgressBar
import com.soraguard.app.util.ctr
import com.soraguard.app.util.currentAppLocale

@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallReadyApk: () -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val release = state.availableRelease ?: return
    val locale = currentAppLocale()

    AlertDialog(
        onDismissRequest = {
            if (!state.isDownloading) onDismiss()
        },
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = SoraGuardColors.Emerald,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = ctr("SoraGuard v${release.versionName} verfügbar", "SoraGuard v${release.versionName} available"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // Version & metadata summary
                val metaParts = buildList {
                    add(ctr("Installiert: v${BuildConfig.VERSION_NAME}", "Installed: v${BuildConfig.VERSION_NAME}"))
                    if (release.publishedAt.isNotBlank()) add(release.publishedAt)
                    if (release.sizeBytes > 0L) add(StatsAnalytics.formatBytes(release.sizeBytes, locale))
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Security / SHA-256 badge
                val verified = state.verifiedApk
                val badgeColor = when {
                    verified != null && verified.sha256MatchedExpected -> SoraGuardColors.Emerald
                    release.sha256 != null -> SoraGuardColors.Cyan
                    else -> SoraGuardColors.Amber
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (verified != null) Icons.Default.VerifiedUser else Icons.Default.Security,
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    verified != null && verified.sha256MatchedExpected ->
                                        ctr("HTTPS + SHA-256 + Paket-ID verifiziert ✓", "HTTPS + SHA-256 + Package ID verified ✓")
                                    verified != null ->
                                        ctr("HTTPS + Paket-ID verifiziert ✓ (Android prüft Signatur)", "HTTPS + Package ID verified ✓ (Android verifies signature)")
                                    release.sha256 != null ->
                                        ctr("HTTPS-Download mit SHA-256-Prüfung · Quelle: ${release.sourceLabel}", "HTTPS download with SHA-256 check · Source: ${release.sourceLabel}")
                                    else ->
                                        ctr("HTTPS-Download · Quelle: ${release.sourceLabel} (Signatur prüft Android)", "HTTPS download · Source: ${release.sourceLabel} (Android verifies signature)")
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = badgeColor
                            )
                            val shownSha = verified?.sha256 ?: release.sha256
                            if (shownSha != null) {
                                Text(
                                    text = "SHA-256: ${shownSha.take(16)}…${shownSha.takeLast(8)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Changelog box (scrolls smoothly as part of the unified dialog body)
                if (release.changelog.isNotBlank()) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = ctr("Neuerungen", "What's new"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = release.changelog,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Download progress
                if (state.isDownloading) {
                    val prog = state.downloadProgress
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (prog != null && prog.fraction >= 0f) {
                            SoraProgressBar(
                                progress = prog.fraction,
                                color = SoraGuardColors.Emerald,
                                height = 6.dp
                            )
                            val pct = (prog.fraction * 100f).toInt()
                            Text(
                                text = ctr(
                                    "Lade Update … $pct % (${StatsAnalytics.formatBytes(prog.downloadedBytes, locale)} / ${StatsAnalytics.formatBytes(prog.totalBytes, locale)})",
                                    "Downloading update … $pct% (${StatsAnalytics.formatBytes(prog.downloadedBytes, locale)} / ${StatsAnalytics.formatBytes(prog.totalBytes, locale)})"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = SoraGuardColors.Cyan
                            )
                        } else {
                            LinearProgressIndicator(
                                color = SoraGuardColors.Emerald,
                                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                strokeCap = StrokeCap.Round,
                                gapSize = 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            )
                            val dl = prog?.downloadedBytes ?: 0L
                            Text(
                                text = if (dl > 0L) {
                                    ctr(
                                        "Lade Update … ${StatsAnalytics.formatBytes(dl, locale)}",
                                        "Downloading update … ${StatsAnalytics.formatBytes(dl, locale)}"
                                    )
                                } else {
                                    ctr("Verbinde …", "Connecting …")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = SoraGuardColors.Cyan
                            )
                        }
                    }
                }

                // Installing progress (PackageInstaller.Session)
                if (state.isInstalling) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            color = SoraGuardColors.Emerald,
                            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                        Text(
                            text = state.installStatusText ?: ctr("Update wird installiert …", "Installing update …"),
                            style = MaterialTheme.typography.bodySmall,
                            color = SoraGuardColors.Emerald
                        )
                    }
                }

                // Ready-to-install unknown-sources helper
                if (verified != null && !state.canInstallUnknownApps) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SoraGuardColors.Amber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SoraGuardColors.Amber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = ctr(
                                "Einmalig nötig: Erlaube Android für SoraGuard „Apps aus dieser Quelle installieren“. Danach kannst du hier direkt auf „Jetzt installieren“ tippen.",
                                "One-time step: Allow Android to \"Install unknown apps\" for SoraGuard, then tap \"Install now\" below."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = SoraGuardColors.Amber,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Error feedback
                state.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = SoraGuardColors.Red
                    )
                }

                Text(
                    text = ctr(
                        "Alle Filter, Ausnahmen, Statistiken und dein CA-Zertifikat bleiben beim Update erhalten.",
                        "All filters, exclusions, statistics and your local CA certificate are preserved."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = ctr(
                        "Hinweis zu Play Protect: Tippe auf „App scannen“ (ca. 1–2 Sek.) oder wähle unter „Weitere Details“ → „Ohne Scan installieren“ (bzw. „Trotzdem installieren“).",
                        "Play Protect tip: Tap \"Scan app\" (~1–2s), or expand \"More details\" → \"Install without scanning\" (or \"Install anyway\")."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            when {
                state.isDownloading -> {
                    TextButton(onClick = onCancelDownload) {
                        Text(ctr("Abbrechen", "Cancel"))
                    }
                }
                state.isInstalling -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(ctr("Wird installiert …", "Installing …"), textAlign = TextAlign.Center)
                    }
                }
                state.verifiedApk != null && !state.canInstallUnknownApps -> {
                    Button(
                        onClick = onOpenUnknownSourcesSettings,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(ctr("Berechtigung erlauben", "Grant permission"), textAlign = TextAlign.Center)
                    }
                }
                state.verifiedApk != null -> {
                    Button(
                        onClick = onInstallReadyApk,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Jetzt installieren", "Install now"), textAlign = TextAlign.Center)
                    }
                }
                else -> {
                    Button(
                        onClick = onStartDownload,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ctr("Herunterladen", "Download"), textAlign = TextAlign.Center)
                    }
                }
            }
        },
        dismissButton = {
            if (!state.isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text(if (state.isInstalling) ctr("Schließen", "Close") else ctr("Später", "Later"))
                }
            }
        }
    )
}
