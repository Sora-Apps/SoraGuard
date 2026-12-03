package com.soraguard.app.util

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import com.soraguard.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class AppUpdateRelease(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String? = null,
    val changelog: String = "",
    val publishedAt: String = "",
    val sizeBytes: Long = 0L,
    val releasePageUrl: String? = null,
    val sourceLabel: String = tr("Update-Server", "Update Server")
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: AppUpdateRelease) : UpdateCheckResult
    data class UpToDate(val currentVersionName: String, val remoteVersionName: String) : UpdateCheckResult
    data class NotConfigured(val message: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
}

data class VerifiedUpdateApk(
    val file: File,
    val sha256: String,
    val sha256MatchedExpected: Boolean,
    val packageVersionName: String,
    val packageVersionCode: Long
)

sealed interface AppInstallSessionEvent {
    val sessionId: Int
    data class AwaitingUserConfirmation(
        override val sessionId: Int,
        val confirmIntent: Intent? = null
    ) : AppInstallSessionEvent
    data class Succeeded(override val sessionId: Int) : AppInstallSessionEvent
    data class Cancelled(override val sessionId: Int) : AppInstallSessionEvent
    data class Failed(
        override val sessionId: Int,
        val status: Int,
        val message: String
    ) : AppInstallSessionEvent
}

object AppUpdateManager {

    const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    const val ACTION_INSTALL_COMMIT_RESULT = "com.soraguard.app.action.INSTALL_COMMIT_RESULT"
    private const val MIN_APK_BYTES = 512L * 1024L          // 512 KB sanity floor

    private val _installEvents = MutableSharedFlow<AppInstallSessionEvent>(extraBufferCapacity = 8)
    val installEvents: SharedFlow<AppInstallSessionEvent> = _installEvents.asSharedFlow()

    fun emitInstallEvent(event: AppInstallSessionEvent) {
        _installEvents.tryEmit(event)
    }

    /**
     * Canonical release identifier used to ensure each new version triggers
     * at most one automatic in-app pop-out and one background notification.
     */
    fun releaseKey(release: AppUpdateRelease): String {
        val normVersion = release.versionName.trim().removePrefix("v").removePrefix("V").lowercase()
        return "${release.versionCode}:$normVersion"
    }

    fun shouldAutoPrompt(release: AppUpdateRelease, lastPromptedKey: String): Boolean {
        val key = releaseKey(release)
        return key.isNotBlank() && key != lastPromptedKey.trim()
    }

    fun shouldNotify(
        release: AppUpdateRelease,
        lastNotifiedKey: String,
        lastPromptedKey: String = ""
    ): Boolean {
        val key = releaseKey(release)
        return key.isNotBlank() &&
            key != lastNotifiedKey.trim() &&
            key != lastPromptedKey.trim()
    }
    private const val MAX_APK_BYTES = 200L * 1024L * 1024L  // 200 MB sanity ceiling
    private const val MAX_JSON_BYTES = 512L * 1024L         // 512 KB max manifest size

    private val GITHUB_SHORTHAND_REGEX = Regex("""^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$""")
    private val GITHUB_WEB_REGEX = Regex(
        """^https://(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?(?:/.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val SHA256_HEX_REGEX = Regex("""\b([a-fA-F0-9]{64})\b""")
    private val VERSION_CODE_TEXT_REGEX = Regex(
        """(?:versionCode|build)\s*[:=#]\s*(\d{1,9})""",
        RegexOption.IGNORE_CASE
    )

    private val metadataClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    /**
     * Resolves a user-entered update source into a strict HTTPS feed URL.
     * Supports:
     * - "owner/repo" -> GitHub Releases API latest
     * - "https://github.com/owner/repo" -> GitHub Releases API latest
     * - "https://api.github.com/repos/owner/repo/releases/latest" -> GitHub Releases API
     * - "https://example.com/update.json" -> direct JSON manifest
     */
    fun resolveFeedUrl(rawInput: String): Result<Pair<String, String>> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException(tr("Keine Update-Quelle hinterlegt.", "No update source configured.")))
        }

        val shortMatch = GITHUB_SHORTHAND_REGEX.matchEntire(trimmed)
        if (shortMatch != null) {
            val owner = shortMatch.groupValues[1]
            val repo = shortMatch.groupValues[2].removeSuffix(".git")
            return Result.success(
                "https://api.github.com/repos/$owner/$repo/releases/latest" to "GitHub ($owner/$repo)"
            )
        }

        val ghWebMatch = GITHUB_WEB_REGEX.matchEntire(trimmed)
        if (ghWebMatch != null) {
            val owner = ghWebMatch.groupValues[1]
            val repo = ghWebMatch.groupValues[2]
            return Result.success(
                "https://api.github.com/repos/$owner/$repo/releases/latest" to "GitHub ($owner/$repo)"
            )
        }

        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException(
                    tr(
                        "Aus Sicherheitsgründen sind nur verschlüsselte HTTPS-Update-Quellen erlaubt.",
                        "For security, only encrypted HTTPS update sources are allowed."
                    )
                )
            )
        }

        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException(
                    tr(
                        "Ungültige Quelle. Nutze „benutzer/repo“ oder eine https://…/update.json-URL.",
                        "Invalid source. Use \"owner/repo\" or an https://…/update.json URL."
                    )
                )
            )
        }

        val defaultSource = tr("Update-Server", "Update Server")
        val label = if (trimmed.contains("api.github.com/repos/", ignoreCase = true)) {
            "GitHub Releases"
        } else {
            runCatching { java.net.URI(trimmed).host ?: defaultSource }.getOrDefault(defaultSource)
        }
        return Result.success(trimmed to label)
    }

    /**
     * Parses either a direct SoraGuard `update.json` manifest OR a GitHub Releases API JSON payload.
     */
    fun parseUpdateManifest(
        jsonBody: String,
        sourceLabel: String = tr("Update-Server", "Update Server"),
        extraSidecarSha256: String? = null
    ): Result<AppUpdateRelease> {
        return runCatching {
            val obj = JSONObject(jsonBody)

            // Format 1: Custom update.json manifest
            if (obj.has("apkUrl") || obj.has("apk_url") || obj.has("downloadUrl")) {
                val apkUrl = obj.optString("apkUrl")
                    .ifBlank { obj.optString("apk_url") }
                    .ifBlank { obj.optString("downloadUrl") }
                    .trim()
                require(apkUrl.startsWith("https://", ignoreCase = true)) {
                    tr("APK-Download-Link im Manifest muss per HTTPS erfolgen.", "APK download link in manifest must use HTTPS.")
                }
                val versionCode = obj.optInt("versionCode", obj.optInt("version_code", 0))
                val versionName = normalizeVersionName(
                    obj.optString("versionName", obj.optString("version_name", obj.optString("version", "")))
                )
                require(versionCode > 0 || versionName.isNotBlank()) {
                    tr("Manifest enthält weder versionCode noch versionName.", "Manifest contains neither versionCode nor versionName.")
                }
                val rawSha = obj.optString("sha256", obj.optString("sha256sum", "")).trim()
                if (rawSha.isNotBlank()) {
                    require(normalizeSha256(rawSha) != null) {
                        tr("Ungültige SHA-256-Prüfsumme im Update-Manifest.", "Invalid SHA-256 checksum in update manifest.")
                    }
                }
                val apkFileName = apkUrl.substringAfterLast('/').substringBefore('?')
                val sha = normalizeSha256(rawSha) ?: extractShaForAsset(extraSidecarSha256, apkFileName)
                val changelogDe = obj.optString("changelogDe", obj.optString("changelog_de", "")).trim()
                val changelogEn = obj.optString("changelogEn", obj.optString("changelog_en", "")).trim()
                val rawChangelog = when {
                    L10n.isGerman() && changelogDe.isNotBlank() -> changelogDe
                    !L10n.isGerman() && changelogEn.isNotBlank() -> changelogEn
                    else -> obj.optString("changelog", obj.optString("notes", "")).trim()
                }
                val changelog = formatChangelogForDisplay(rawChangelog)
                val publishedAt = obj.optString("publishedAt", obj.optString("published_at", "")).trim()
                val sizeBytes = obj.optLong("sizeBytes", obj.optLong("size", 0L)).coerceAtLeast(0L)
                val releasePage = obj.optString("releasePageUrl", obj.optString("html_url", ""))
                    .trim()
                    .takeIf { it.startsWith("https://", ignoreCase = true) }

                return@runCatching AppUpdateRelease(
                    versionCode = versionCode,
                    versionName = versionName.ifBlank { "Build $versionCode" },
                    apkUrl = apkUrl,
                    sha256 = sha,
                    changelog = changelog,
                    publishedAt = formatDateShort(publishedAt),
                    sizeBytes = sizeBytes,
                    releasePageUrl = releasePage,
                    sourceLabel = sourceLabel
                )
            }

            // Format 2: GitHub Releases API JSON
            if (obj.has("tag_name") && obj.has("assets")) {
                val tag = obj.optString("tag_name", "").trim()
                val title = obj.optString("name", "").trim()
                val body = obj.optString("body", "").trim()
                val publishedAt = obj.optString("published_at", "").trim()
                val htmlUrl = obj.optString("html_url", "")
                    .trim()
                    .takeIf { it.startsWith("https://", ignoreCase = true) }

                val assets = obj.optJSONArray("assets")
                var chosenApkUrl = ""
                var chosenApkName = ""
                var chosenApkSize = 0L
                if (assets != null) {
                    var fallbackApkUrl = ""
                    var fallbackApkName = ""
                    var fallbackApkSize = 0L
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "").trim()
                        val dl = asset.optString("browser_download_url", "").trim()
                        val sz = asset.optLong("size", 0L).coerceAtLeast(0L)
                        if (name.endsWith(".apk", ignoreCase = true) && dl.startsWith("https://", ignoreCase = true)) {
                            if (name.contains("soraguard", ignoreCase = true) && chosenApkUrl.isEmpty()) {
                                chosenApkUrl = dl
                                chosenApkName = name
                                chosenApkSize = sz
                            } else if (fallbackApkUrl.isEmpty()) {
                                fallbackApkUrl = dl
                                fallbackApkName = name
                                fallbackApkSize = sz
                            }
                        }
                    }
                    if (chosenApkUrl.isEmpty()) {
                        chosenApkUrl = fallbackApkUrl
                        chosenApkName = fallbackApkName
                        chosenApkSize = fallbackApkSize
                    }
                }
                require(chosenApkUrl.isNotEmpty()) {
                    tr("Im GitHub-Release ($tag) wurde keine .apk-Datei gefunden.", "No .apk asset found in GitHub release ($tag).")
                }

                val versionName = normalizeVersionName(tag.ifBlank { title })
                val parsedCode = VERSION_CODE_TEXT_REGEX.find(body)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val parsedSha = extractShaForAsset(extraSidecarSha256, chosenApkName)
                    ?: extractShaForAsset(body, chosenApkName)

                return@runCatching AppUpdateRelease(
                    versionCode = parsedCode,
                    versionName = versionName.ifBlank { tag },
                    apkUrl = chosenApkUrl,
                    sha256 = parsedSha,
                    changelog = formatChangelogForDisplay(body),
                    publishedAt = formatDateShort(publishedAt),
                    sizeBytes = chosenApkSize,
                    releasePageUrl = htmlUrl,
                    sourceLabel = sourceLabel
                )
            }

            throw IllegalArgumentException(tr("Unbekanntes Update-JSON-Format.", "Unknown update JSON format."))
        }
    }

    /**
     * Determines whether [remote] is strictly newer than the installed [currentVersionCode] / [currentVersionName].
     */
    fun isNewerVersion(
        remote: AppUpdateRelease,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): Boolean {
        if (remote.versionCode > 0) {
            return remote.versionCode > currentVersionCode
        }
        return compareSemVer(remote.versionName, currentVersionName) > 0
    }

    fun compareSemVer(a: String, b: String): Int {
        val partsA = normalizeVersionName(a).split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val partsB = normalizeVersionName(b).split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun normalizeVersionName(raw: String): String {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val match = Regex("""\d+(?:\.\d+){1,3}""").find(cleaned)
        return match?.value ?: cleaned
    }

    fun normalizeSha256(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return SHA256_HEX_REGEX.find(raw.trim())?.groupValues?.getOrNull(1)?.lowercase()
    }

    private fun extractShaForAsset(text: String?, assetName: String): String? {
        if (text.isNullOrBlank()) return null
        if (assetName.isNotBlank()) {
            for (line in text.lines()) {
                if (line.contains(assetName, ignoreCase = true)) {
                    val found = normalizeSha256(line)
                    if (found != null) return found
                }
            }
        }
        // Prefer lines labeled SHA-256 (avoid grabbing Signing Cert SHA-256)
        for (line in text.lines()) {
            if (line.contains("SHA-256", ignoreCase = true) && !line.contains("Signing", ignoreCase = true)) {
                val found = normalizeSha256(line)
                if (found != null) return found
            }
        }
        return normalizeSha256(text)
    }

    private fun formatChangelogForDisplay(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        // If already plain bullet lines (update.json), return cleanly
        if (!text.contains("###") && !text.contains("## ")) return text
        val deLines = mutableListOf<String>()
        val enLines = mutableListOf<String>()
        val otherLines = mutableListOf<String>()
        var section = "other"
        for (line in text.lines()) {
            val t = line.trim()
            if (t.startsWith("##")) {
                section = when {
                    t.contains("Verification", true) || t.contains("Verifizierung", true) || t.contains("Installation", true) -> "skip"
                    t.contains("Deutsch", true) || t.contains("Änderungen", true) || t.contains("Neuerungen", true) -> "de"
                    t.contains("English", true) -> "en"
                    !t.startsWith("####") && (t.contains("Changes", true) || t.contains("Highlights", true)) -> "en"
                    else -> section
                }
                continue
            }
            if (section == "skip") continue
            if (t.startsWith("- ") || t.startsWith("* ")) {
                val clean = "- " + t.substring(2).replace("**", "").replace("`", "").trim()
                when (section) {
                    "de" -> deLines.add(clean)
                    "en" -> enLines.add(clean)
                    else -> otherLines.add(clean)
                }
            }
        }
        val chosen = if (L10n.isGerman()) {
            deLines.ifEmpty { otherLines.ifEmpty { enLines } }
        } else {
            enLines.ifEmpty { otherLines.ifEmpty { deLines } }
        }
        return chosen.ifEmpty { listOf(text) }.joinToString("\n")
    }

    private fun formatDateShort(raw: String): String {
        val t = raw.trim()
        return if (t.length >= 10 && t[4] == '-' && t[7] == '-') {
            val y = t.substring(0, 4)
            val m = t.substring(5, 7)
            val d = t.substring(8, 10)
            if (L10n.isGerman()) "$d.$m.$y" else "$y-$m-$d"
        } else {
            t
        }
    }

    /**
     * Checks the configured update source over HTTPS for a newer SoraGuard release.
     */
    suspend fun checkForUpdate(
        rawSourceUrl: String,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (rawSourceUrl.isBlank()) {
            return@withContext UpdateCheckResult.NotConfigured(
                tr(
                    "In diesem Build ist keine Update-Quelle hinterlegt.",
                    "No update source is configured in this build."
                )
            )
        }

        val resolved = resolveFeedUrl(rawSourceUrl).getOrElse { err ->
            return@withContext UpdateCheckResult.Error(err.message ?: tr("Ungültige Update-Quelle", "Invalid update source"))
        }
        val (feedUrl, sourceLabel) = resolved

        try {
            val bodyStr = fetchSmallHttpsText(feedUrl, MAX_JSON_BYTES)
            var sidecarSha: String? = null
            var mergedManifestJson: String? = null

            // If this is a GitHub release, inspect if an update.json or *.sha256 asset is attached
            runCatching {
                val root = JSONObject(bodyStr)
                val assets = root.optJSONArray("assets")
                if (assets != null) {
                    var updateJsonAssetUrl: String? = null
                    var shaAssetUrl: String? = null
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "").trim()
                        val dl = a.optString("browser_download_url", "").trim()
                        if (!dl.startsWith("https://", ignoreCase = true)) continue
                        when {
                            name.equals("update.json", ignoreCase = true) -> updateJsonAssetUrl = dl
                            name.endsWith(".sha256", ignoreCase = true) ||
                                name.equals("SHA256SUMS", ignoreCase = true) -> shaAssetUrl = dl
                        }
                    }
                    if (updateJsonAssetUrl != null) {
                        mergedManifestJson = runCatching { fetchSmallHttpsText(updateJsonAssetUrl, 64L * 1024L) }.getOrNull()
                    }
                    if (shaAssetUrl != null) {
                        sidecarSha = runCatching { fetchSmallHttpsText(shaAssetUrl, 8L * 1024L) }.getOrNull()
                    }
                }
            }

            val parsedFromSidecar = mergedManifestJson?.let {
                parseUpdateManifest(it, sourceLabel, sidecarSha).getOrNull()
            }
            val release = parsedFromSidecar
                ?: parseUpdateManifest(bodyStr, sourceLabel, sidecarSha).getOrElse { err ->
                    return@withContext UpdateCheckResult.Error(
                        err.message ?: tr("Update-Antwort konnte nicht gelesen werden", "Could not read update response")
                    )
                }

            if (isNewerVersion(release, currentVersionCode, currentVersionName)) {
                UpdateCheckResult.UpdateAvailable(release)
            } else {
                UpdateCheckResult.UpToDate(
                    currentVersionName = currentVersionName,
                    remoteVersionName = release.versionName
                )
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(
                tr(
                    "Update-Prüfung fehlgeschlagen: ${e.message ?: "Netzwerkfehler"}",
                    "Update check failed: ${e.message ?: "Network error"}"
                )
            )
        }
    }

    private fun fetchSmallHttpsText(url: String, maxBytes: Long): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SoraGuard/${BuildConfig.VERSION_NAME} (Android)")
            .header("Accept", "application/vnd.github+json, application/json, text/plain")
            .build()
        metadataClient.newCall(req).execute().use { resp ->
            if (!resp.request.url.isHttps) {
                throw SecurityException(
                    tr("Unsichere Weiterleitung auf unverschlüsseltes HTTP blockiert.", "Insecure redirect to unencrypted HTTP blocked.")
                )
            }
            if (!resp.isSuccessful) {
                val hint = when (resp.code) {
                    404 -> tr("Update-Quelle oder Release nicht gefunden (HTTP 404)", "Update source or release not found (HTTP 404)")
                    403 -> tr("Zugriff verweigert oder GitHub-Rate-Limit erreicht (HTTP 403)", "Access denied or GitHub rate limit reached (HTTP 403)")
                    else -> "HTTP ${resp.code}"
                }
                throw IllegalStateException(hint)
            }
            val body = resp.body ?: throw IllegalStateException(tr("Leere Server-Antwort", "Empty server response"))
            val bytes = body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IllegalStateException(
                            tr("Update-Manifest zu groß (> ${maxBytes / 1024} KB)", "Update manifest too large (> ${maxBytes / 1024} KB)")
                        )
                    }
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    /**
     * Downloads the release APK over HTTPS into `cacheDir/updates/`, streams its SHA-256 hash,
     * verifies SHA-256 (if provided in manifest/release) AND verifies Android packageName/versionCode.
     */
    suspend fun downloadAndVerifyApk(
        context: Context,
        release: AppUpdateRelease,
        onProgress: (DownloadProgress) -> Unit
    ): Result<VerifiedUpdateApk> = withContext(Dispatchers.IO) {
        if (!release.apkUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(
                SecurityException(tr("APK-Download erfordert HTTPS.", "APK download requires HTTPS."))
            )
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val partFile = File(updatesDir, "SoraGuard-update-${System.nanoTime()}.apk.part")
        val finalFile = File(updatesDir, "SoraGuard-v${release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")}.apk")

        val req = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "SoraGuard/${BuildConfig.VERSION_NAME} (Android)")
            .build()

        val call = downloadClient.newCall(req)
        val cancelHook = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause is kotlinx.coroutines.CancellationException) {
                call.cancel()
            }
        }
        try {
            call.execute().use { resp ->
                if (!resp.request.url.isHttps) {
                    return@withContext Result.failure(
                        SecurityException(tr("Download-Weiterleitung auf unsicheres HTTP blockiert.", "Redirect to insecure HTTP blocked."))
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(tr("Download fehlgeschlagen (HTTP ${resp.code})", "Download failed (HTTP ${resp.code})"))
                    )
                }
                val body = resp.body ?: return@withContext Result.failure(
                    IllegalStateException(tr("Leere APK-Antwort", "Empty APK response"))
                )
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
                if (totalBytes > MAX_APK_BYTES) {
                    return@withContext Result.failure(
                        IllegalStateException(tr("APK überschreitet maximale Dateigröße (200 MB).", "APK exceeds maximum file size (200 MB)."))
                    )
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastReportMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                throw IllegalStateException(
                                    tr("APK überschreitet maximale Dateigröße (200 MB).", "APK exceeds maximum file size (200 MB).")
                                )
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 100L) {
                                lastReportMs = now
                                onProgress(DownloadProgress(downloaded, totalBytes))
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(DownloadProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded))

                if (downloaded < MIN_APK_BYTES) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException(tr("Heruntergeladene Datei ist zu klein oder beschädigt.", "Downloaded file is too small or corrupted."))
                    )
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha = normalizeSha256(release.sha256)
                if (expectedSha != null && !actualSha.equals(expectedSha, ignoreCase = true)) {
                    partFile.delete()
                    return@withContext Result.failure(
                        SecurityException(
                            tr(
                                "SHA-256-Prüfsumme stimmt nicht überein! Datei wurde aus Sicherheitsgründen gelöscht.",
                                "SHA-256 checksum mismatch! File was deleted for security."
                            )
                        )
                    )
                }

                // Verify APK integrity & package identity via Android PackageManager before promoting
                val pkgInfo = readArchivePackageInfo(context.packageManager, partFile.absolutePath)
                if (pkgInfo == null) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException(
                            tr("Heruntergeladene Datei ist keine gültige Android-APK.", "Downloaded file is not a valid Android APK.")
                        )
                    )
                }
                if (pkgInfo.packageName != context.packageName) {
                    partFile.delete()
                    return@withContext Result.failure(
                        SecurityException(
                            tr(
                                "Fremdes App-Paket erkannt (${pkgInfo.packageName}) – Installation abgebrochen.",
                                "Foreign app package detected (${pkgInfo.packageName}) – installation aborted."
                            )
                        )
                    )
                }
                val archiveCode = PackageInfoCompat.getLongVersionCode(pkgInfo)
                if (archiveCode < BuildConfig.VERSION_CODE.toLong()) {
                    partFile.delete()
                    return@withContext Result.failure(
                        IllegalStateException(
                            tr(
                                "Downgrade blockiert (APK Build $archiveCode < installiert ${BuildConfig.VERSION_CODE}).",
                                "Downgrade blocked (APK build $archiveCode < installed ${BuildConfig.VERSION_CODE})."
                            )
                        )
                    )
                }

                // Remove any older cached APKs and move verified file into place
                updatesDir.listFiles()?.forEach { f ->
                    if (f != partFile && f.name.endsWith(".apk")) f.delete()
                }
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                Result.success(
                    VerifiedUpdateApk(
                        file = finalFile,
                        sha256 = actualSha,
                        sha256MatchedExpected = expectedSha != null,
                        packageVersionName = pkgInfo.versionName ?: release.versionName,
                        packageVersionCode = archiveCode
                    )
                )
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            call.cancel()
            if (partFile.exists()) partFile.delete()
            throw ce
        } catch (e: Exception) {
            call.cancel()
            if (partFile.exists()) partFile.delete()
            Result.failure(e)
        } finally {
            cancelHook?.dispose()
        }
    }

    @Suppress("DEPRECATION")
    private fun readArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.PackageInfoFlags.of(0))
            } else {
                pm.getPackageArchiveInfo(apkPath, 0)
            }
        }.getOrNull()
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
    }

    fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun abandonInstallSession(context: Context, sessionId: Int) {
        if (sessionId < 0) return
        runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
    }

    /**
     * Installs [apkFile] using Android's modern [PackageInstaller.Session] API instead of
     * legacy `ACTION_VIEW` (`com.google.android.packageinstaller.InstallInstalling`), which
     * avoids self-update UI hangs and delivers structured status callbacks via
     * [AppUpdateInstallReceiver].
     */
    suspend fun installApkViaSession(
        context: Context,
        apkFile: File,
        onSessionCreated: (Int) -> Unit = {}
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkFile.exists() && apkFile.length() >= MIN_APK_BYTES) {
                tr(
                    context,
                    "Heruntergeladene APK nicht mehr vorhanden oder unvollständig.",
                    "Downloaded APK is missing or incomplete."
                )
            }
            val installer = context.packageManager.packageInstaller

            // Abandon any leftover unfinalized sessions previously created by SoraGuard
            runCatching {
                installer.mySessions.forEach { info ->
                    runCatching { installer.abandonSession(info.sessionId) }
                }
            }

            val apkSize = apkFile.length()
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL
            ).apply {
                setAppPackageName(context.packageName)
                setSize(apkSize)
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_OTHER)
                }
            }

            val sessionId = installer.createSession(params)
            onSessionCreated(sessionId)
            val session = installer.openSession(sessionId)
            try {
                apkFile.inputStream().use { input ->
                    session.openWrite("base.apk", 0L, apkSize).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                        session.fsync(output)
                    }
                }

                // Explicit BroadcastReceiver Intent is required with FLAG_MUTABLE on Android 14+ (targetSdk 35)
                val callbackIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                    action = ACTION_INSTALL_COMMIT_RESULT
                }
                val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    piFlags
                )
                session.commit(pendingIntent.intentSender)
                sessionId
            } catch (t: Throwable) {
                runCatching { session.abandon() }
                throw t
            } finally {
                runCatching { session.close() }
            }
        }
    }

    /**
     * Maps [PackageInstaller] failure status codes to clear German/English user messages.
     */
    fun classifyInstallFailure(status: Int): Pair<String, String> = when (status) {
        PackageInstaller.STATUS_FAILURE_STORAGE ->
            "Zu wenig Speicherplatz für das Update." to
                "Not enough free storage space for the update."
        PackageInstaller.STATUS_FAILURE_CONFLICT ->
            "Signatur- oder Paketkonflikt mit der installierten Version." to
                "Signature or package conflict with the installed version."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            "Dieses Update ist mit diesem Gerät nicht kompatibel." to
                "This update is not compatible with this device."
        PackageInstaller.STATUS_FAILURE_INVALID ->
            "APK-Paket ist ungültig oder beschädigt – bitte erneut laden." to
                "APK package is invalid or corrupted – please download again."
        PackageInstaller.STATUS_FAILURE_BLOCKED ->
            "Installation wurde von Android oder Play Protect blockiert." to
                "Installation was blocked by Android or Play Protect."
        else ->
            "Installation fehlgeschlagen (Code $status)." to
                "Installation failed (code $status)."
    }

    fun formatInstallFailureMessage(
        context: Context,
        status: Int,
        rawMessage: String?
    ): String {
        val (de, en) = classifyInstallFailure(status)
        val base = tr(context, de, en)
        val detail = rawMessage?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 }
        return if (detail != null && status !in setOf(
                PackageInstaller.STATUS_FAILURE_STORAGE,
                PackageInstaller.STATUS_FAILURE_CONFLICT,
                PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
                PackageInstaller.STATUS_FAILURE_INVALID,
                PackageInstaller.STATUS_FAILURE_BLOCKED
            )
        ) {
            "$base ($detail)"
        } else {
            base
        }
    }

    /**
     * Deletes leftover `.apk` / `.part` files in `cacheDir/updates/` that are no longer needed
     * (for example right after an update completed).
     */
    fun cleanupStaleApks(context: Context) {
        val updatesDir = File(context.cacheDir, "updates")
        if (updatesDir.exists()) {
            val pm = context.packageManager
            updatesDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part")) {
                    file.delete()
                } else if (file.name.endsWith(".apk")) {
                    val info = readArchivePackageInfo(pm, file.absolutePath)
                    val code = info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L
                    if (code <= BuildConfig.VERSION_CODE.toLong()) {
                        file.delete()
                    }
                }
            }
        }
        // Clean up temporary exported backups in cacheDir/exports
        val exportsDir = File(context.cacheDir, "exports")
        if (exportsDir.exists()) {
            exportsDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }
}
