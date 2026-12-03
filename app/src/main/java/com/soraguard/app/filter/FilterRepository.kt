package com.soraguard.app.filter

import android.content.Context
import com.soraguard.app.data.SoraGuardDatabase
import com.soraguard.app.data.FilterSubscriptionEntity
import com.soraguard.app.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class FilterUpdateReport(
    val updatedCount: Int,
    val unchangedCount: Int,
    val failedNames: List<String>,
    val totalRulesLoaded: Int
)

class FilterRepository(
    private val context: Context,
    private val database: SoraGuardDatabase,
    private val settingsStore: SettingsStore,
    val engine: FilterEngine
) {
    private val dao = database.filterDao()
    private val filterDir = File(context.filesDir, "filters")
    private val compileMutex = Mutex()
    private val updateMutex = Mutex()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val activeLoadingOps = java.util.concurrent.atomic.AtomicInteger(0)
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private inline fun <T> withLoadingState(block: () -> T): T {
        if (activeLoadingOps.incrementAndGet() > 0) _isLoading.value = true
        return try {
            block()
        } finally {
            if (activeLoadingOps.decrementAndGet() <= 0) {
                activeLoadingOps.set(0)
                _isLoading.value = false
            }
        }
    }

    private val _compiledStats = MutableStateFlow(CompiledFilterStats())
    val compiledStats: StateFlow<CompiledFilterStats> = _compiledStats.asStateFlow()

    val subscriptionsFlow: Flow<List<FilterSubscriptionEntity>> = dao.observeAll()

    @Volatile
    private var initialCompileDone = false

    suspend fun initializeAndCompile() = withContext(Dispatchers.IO) {
        if (initialCompileDone) return@withContext
        compileMutex.withLock {
            if (initialCompileDone) return@withLock
            if (!filterDir.exists()) filterDir.mkdirs()
            // Remove any orphaned temp files left behind by interrupted filter downloads
            filterDir.listFiles { f -> f.name.endsWith(".tmp.gz") }?.forEach { runCatching { it.delete() } }
            ensureSeeded()
            recompileAllLocked()
            initialCompileDone = true
        }
    }

    suspend fun ensureSeeded() = withContext(Dispatchers.IO) {
        val existing = dao.getAll()
        if (existing.isEmpty()) {
            dao.upsertAll(FilterCatalog.defaultSubscriptions())
        } else {
            // Ensure any new built-in filters added in app updates are present and migrated
            val defaults = FilterCatalog.defaultSubscriptions()
            val existingById = existing.associateBy { it.id }
            val toUpsert = mutableListOf<FilterSubscriptionEntity>()
            for (def in defaults) {
                val cur = existingById[def.id]
                if (cur == null) {
                    toUpsert.add(def)
                } else if (cur.url != def.url || cur.assetFileName != def.assetFileName) {
                    // Built-in filter source upgraded (e.g. 14_optimized -> non-overlapping 19_optimized Popups)
                    cachedFile(cur.id).delete()
                    toUpsert.add(
                        cur.copy(
                            name = def.name,
                            description = def.description,
                            url = def.url,
                            assetFileName = def.assetFileName,
                            ruleCount = 0,
                            etag = null,
                            versionTag = null
                        )
                    )
                } else if (cur.id == "adguard_tracking" && cachedFile(cur.id).length() > 1_000_000L) {
                    // Migrate legacy untrimmed 17 MB tracking cache to lean pre-filtered format
                    cachedFile(cur.id).delete()
                    toUpsert.add(cur.copy(ruleCount = 0, etag = null))
                }
            }
            if (toUpsert.isNotEmpty()) {
                dao.upsertAll(toUpsert)
            }
        }
    }

    suspend fun setFilterEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        dao.setEnabled(id, enabled)
        val sub = dao.getById(id)
        if (enabled && sub != null && !cachedFile(sub.id).exists() && sub.assetFileName == null) {
            runCatching { downloadSingle(sub) }
        }
        recompileAll()
    }

    suspend fun addCustomFilter(name: String, url: String): Result<FilterSubscriptionEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanUrl = url.trim()
                require(cleanUrl.startsWith("https://", ignoreCase = true) && cleanUrl.length > 10) {
                    com.soraguard.app.util.tr(
                        context,
                        "Filter-URL muss mit https:// beginnen",
                        "Filter URL must start with https://"
                    )
                }
                val id = "custom_${System.currentTimeMillis()}"
                val entity = FilterSubscriptionEntity(
                    id = id,
                    name = name.trim().ifEmpty { cleanUrl.substringAfter("://").substringBefore('/') },
                    description = cleanUrl,
                    category = FilterCatalog.CAT_CUSTOM,
                    url = cleanUrl,
                    assetFileName = null,
                    enabled = true,
                    isBuiltIn = false
                )
                // Download and validate before persisting to DB so broken URLs never leave orphaned rows
                val meta = downloadSingle(entity, updateDbMetadata = false)
                val persisted = entity.copy(
                    ruleCount = meta.ruleCount,
                    lastUpdatedMs = System.currentTimeMillis(),
                    etag = meta.etag,
                    versionTag = meta.versionTag
                )
                dao.upsert(persisted)
                recompileAll()
                dao.getById(id) ?: persisted
            }
        }

    suspend fun deleteCustomFilter(id: String) = withContext(Dispatchers.IO) {
        val safeId = com.soraguard.app.data.BackupManager.sanitizeFilterId(id) ?: return@withContext
        dao.deleteCustom(safeId)
        cachedFile(safeId).delete()
        recompileAll()
    }

    private data class DownloadOutcome(
        val modified: Boolean,
        val ruleCount: Int = 0,
        val etag: String? = null,
        val versionTag: String? = null
    )

    suspend fun updateAllEnabledFilters(): FilterUpdateReport = updateMutex.withLock {
        withContext(Dispatchers.IO) {
            ensureSeeded()
            var updated = 0
            var unchanged = 0
            val failed = mutableListOf<String>()
            withLoadingState {
                val enabled = dao.getAll().filter { it.enabled }
                for (sub in enabled) {
                    runCatching { downloadSingle(sub) }
                        .onSuccess { outcome ->
                            if (outcome.modified) updated++ else unchanged++
                        }
                        .onFailure {
                            failed.add(FilterCatalog.localizedName(sub))
                        }
                }
                if (updated > 0 || !initialCompileDone) {
                    recompileAll()
                    initialCompileDone = true
                }
            }
            val stats = engine.stats
            FilterUpdateReport(
                updatedCount = updated,
                unchangedCount = unchanged,
                failedNames = failed,
                totalRulesLoaded = stats.totalActiveRules
            )
        }
    }

    private suspend fun downloadSingle(sub: FilterSubscriptionEntity, updateDbMetadata: Boolean = true): DownloadOutcome {
        if (!filterDir.exists()) filterDir.mkdirs()
        val allowDns = isDnsLayerFilter(sub)
        val reqBuilder = Request.Builder()
            .url(sub.url)
            .header("User-Agent", "SoraGuard/1.0 (Android)")
        if (!sub.etag.isNullOrBlank() && cachedFile(sub.id).exists()) {
            reqBuilder.header("If-None-Match", sub.etag)
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 304) {
                if (updateDbMetadata) {
                    dao.updateMetadata(
                        id = sub.id,
                        ruleCount = sub.ruleCount,
                        updatedMs = System.currentTimeMillis(),
                        etag = sub.etag,
                        versionTag = sub.versionTag
                    )
                }
                return DownloadOutcome(
                    modified = false,
                    ruleCount = sub.ruleCount,
                    etag = sub.etag,
                    versionTag = sub.versionTag
                )
            }
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}")
            }
            val tmp = File(filterDir, "${safeFileId(sub.id)}.${System.nanoTime()}.tmp.gz")
            var rules = 0
            var versionTag: String? = null
            var lineIdx = 0
            var totalCharsRead = 0L
            val bodyStream = resp.body?.byteStream()
                ?: error(com.soraguard.app.util.tr(context, "Leere Antwort", "Empty response"))
            try {
                GZIPOutputStream(FileOutputStream(tmp)).use { gzOut ->
                    BufferedReader(InputStreamReader(bodyStream, Charsets.UTF_8), 32_768).use { reader ->
                        val writer = gzOut.bufferedWriter(Charsets.UTF_8)
                        var line = reader.readLine()
                        while (line != null) {
                            totalCharsRead += line.length + 1
                            if (totalCharsRead > MAX_FILTER_DOWNLOAD_BYTES) {
                                error(com.soraguard.app.util.tr(context, "Filterliste zu groß (> 25 MB)", "Filter list too large (> 25 MB)"))
                            }
                            val t = line.trim()
                            if (lineIdx < 25 && t.startsWith("!")) {
                                if (versionTag == null && (t.startsWith("! Version:") || t.startsWith("! Last modified:"))) {
                                    versionTag = t.removePrefix("!").trim()
                                }
                                writer.write(line)
                                writer.newLine()
                            } else if (FilterEngine.isPotentiallySupportedLine(t, allowDns)) {
                                writer.write(line)
                                writer.newLine()
                                rules++
                            }
                            lineIdx++
                            line = reader.readLine()
                        }
                        writer.flush()
                    }
                }
                val target = cachedFile(sub.id)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                throw t
            }

            val etag = resp.header("ETag")
            if (updateDbMetadata) {
                dao.updateMetadata(
                    id = sub.id,
                    ruleCount = rules,
                    updatedMs = System.currentTimeMillis(),
                    etag = etag,
                    versionTag = versionTag
                )
            }
            return DownloadOutcome(
                modified = true,
                ruleCount = rules,
                etag = etag,
                versionTag = versionTag
            )
        }
    }

    suspend fun recompileAll() = compileMutex.withLock {
        recompileAllLocked()
    }

    private suspend fun recompileAllLocked() {
        withContext(Dispatchers.IO) {
            withLoadingState {
                val allSubs = dao.getAll()
                val settings = settingsStore.current()
                val enabledDnsCount = allSubs.count { it.enabled && isDnsLayerFilter(it) }
                val builder = FilterEngine.SnapshotBuilder(
                    initialDomainCapacity = if (enabledDnsCount >= 2) (1 shl 20) else (1 shl 19)
                )

                for (sub in allSubs) {
                    if (!sub.enabled) continue
                    val reader = openFilterReader(sub) ?: continue
                    val allowDnsBlocking = isDnsLayerFilter(sub)
                    val allowGenericCosmetic = sub.category != FilterCatalog.CAT_ANNOYANCES &&
                        sub.id != "adguard_cookies" &&
                        sub.id != "adguard_annoyances"
                    val parsedCount = reader.use { r ->
                        builder.addFilterStream(
                            filterName = FilterCatalog.localizedName(sub),
                            reader = r,
                            allowDnsDomainBlocking = allowDnsBlocking,
                            allowGenericCosmeticOverride = allowGenericCosmetic
                        )
                    }
                    // Always keep displayed ruleCount honest & synced with actually compiled active rules
                    if (parsedCount > 0 && sub.ruleCount != parsedCount) {
                        dao.updateMetadata(
                            id = sub.id,
                            ruleCount = parsedCount,
                            updatedMs = if (sub.lastUpdatedMs == 0L) System.currentTimeMillis() else sub.lastUpdatedMs,
                            etag = sub.etag,
                            versionTag = sub.versionTag ?: com.soraguard.app.util.tr(context, "Eingebettet (Aktuell)", "Bundled (Current)")
                        )
                    }
                }

                builder.addCustomRules(settings.customRules)
                val compiled = builder.build()
                engine.swapSnapshot(compiled)
                _compiledStats.value = compiled.stats
            }
        }
    }

    private fun isDnsLayerFilter(sub: FilterSubscriptionEntity): Boolean {
        if (!sub.isBuiltIn) return true
        return sub.id in DNS_LAYER_BUILTIN_IDS
    }

    /**
     * Opens a filter list as a UTF-8 BufferedReader from either the downloaded local gzip cache
     * or the APK's bundled assets. Handles Android AAPT2 stripping ".gz" and storing bundled
     * .txt.gz assets uncompressed as ".txt" inside the packaged APK, and auto-recovers from corrupt cache files.
     */
    private fun openFilterReader(sub: FilterSubscriptionEntity): BufferedReader? {
        val cached = cachedFile(sub.id)
        if (cached.exists()) {
            val fromCache = openGzipFileSafe(cached)
            if (fromCache != null) return fromCache
            // Corrupt cache file: delete so we cleanly fall back to the bundled APK asset
            runCatching { cached.delete() }
        }
        val assetName = sub.assetFileName?.takeIf { it.isNotBlank() } ?: return null
        val exact = openAssetSafe("filters/$assetName", gzip = assetName.endsWith(".gz", ignoreCase = true))
        if (exact != null) return exact

        if (assetName.endsWith(".gz", ignoreCase = true)) {
            val stripped = assetName.removeSuffix(".gz")
            return openAssetSafe("filters/$stripped", gzip = false)
        }
        return null
    }

    private fun openGzipFileSafe(file: File): BufferedReader? {
        var fis: FileInputStream? = null
        return try {
            fis = FileInputStream(file)
            val gz = GZIPInputStream(fis)
            BufferedReader(InputStreamReader(gz, Charsets.UTF_8), 32_768)
        } catch (_: Exception) {
            runCatching { fis?.close() }
            null
        }
    }

    private fun openAssetSafe(path: String, gzip: Boolean): BufferedReader? {
        var raw: java.io.InputStream? = null
        return try {
            raw = context.assets.open(path)
            val stream = if (gzip) GZIPInputStream(raw) else raw
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 32_768)
        } catch (_: Exception) {
            runCatching { raw?.close() }
            null
        }
    }

    private fun safeFileId(id: String): String =
        com.soraguard.app.data.BackupManager.sanitizeFilterId(id) ?: "custom_safe"

    private fun cachedFile(id: String): File = File(filterDir, "${safeFileId(id)}.txt.gz")

    companion object {
        private const val MAX_FILTER_DOWNLOAD_BYTES = 25L * 1024L * 1024L
        val DNS_LAYER_BUILTIN_IDS = setOf(
            "adguard_dns",
            "hagezi_tif_mini",
            "hagezi_pro",
            "oisd_small",
            "hagezi_samsung_xiaomi"
        )
    }
}
