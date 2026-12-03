package com.soraguard.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class TrafficAction {
    ALLOWED,
    BLOCKED_DNS,
    BLOCKED_CNAME,
    BLOCKED_FIREWALL,
    BLOCKED_HTTPS,
    MODIFIED_PARAMS,
    MODIFIED_COSMETIC,
    SAFESEARCH
}

enum class TrafficProtocol {
    DNS,
    DOH,
    DOT,
    HTTP,
    HTTPS
}

data class TrafficLogEntry(
    val id: Long,
    val timestampMs: Long,
    val domain: String,
    val detail: String,
    val protocol: TrafficProtocol,
    val action: TrafficAction,
    val filterName: String? = null,
    val matchedRule: String? = null,
    val appName: String? = null,
    val packageName: String? = null,
    val latencyMs: Int = 0,
    // Rich inspection details
    val fullUrl: String? = null,
    val httpMethod: String? = null,
    val httpStatus: String? = null,
    val contentType: String? = null,
    val resourceType: String? = null,
    val responseSizeBytes: Long? = null,
    val upstreamServer: String? = null,
    val tlsMode: String? = null,
    val dnsQueryType: String? = null,
    val dnsRcode: String? = null,
    val resolvedIps: List<String> = emptyList(),
    val cnameChain: List<String> = emptyList(),
    val dnsTtl: Int? = null,
    val fromCache: Boolean = false,
    val referer: String? = null,
    val strippedParams: List<String> = emptyList(),
    val cosmeticRuleCount: Int = 0,
    val stealthNotes: List<String> = emptyList(),
    val repeatCount: Int = 1
) {
    val isBlocked: Boolean
        get() = action == TrafficAction.BLOCKED_DNS ||
            action == TrafficAction.BLOCKED_CNAME ||
            action == TrafficAction.BLOCKED_FIREWALL ||
            action == TrafficAction.BLOCKED_HTTPS
}

class QueryLogBus(
    private val settingsStore: SettingsStore,
    private val statsDao: StatsDao? = null,
    private val onStatsFlushed: (() -> Unit)? = null
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
    )
    private val nextId = AtomicLong(1L)
    private val lock = Any()
    private val ring = ArrayDeque<TrafficLogEntry>(MAX_LOG_ENTRIES + 8)
    private val entriesDirty = AtomicBoolean(false)

    private val _entries = MutableStateFlow<List<TrafficLogEntry>>(emptyList())
    val entries: StateFlow<List<TrafficLogEntry>> = _entries.asStateFlow()

    private val pendingQueries = AtomicLong(0L)
    private val pendingBlocked = AtomicLong(0L)
    private val pendingCname = AtomicLong(0L)
    private val pendingParams = AtomicLong(0L)
    private val pendingCosmetic = AtomicLong(0L)
    private val pendingSavedBytes = AtomicLong(0L)

    private val statsDeltaLock = Any()
    private val flushMutex = Mutex()
    private val pendingDomains = HashMap<String, Pair<String, Long>>()
    private val pendingApps = HashMap<String, Triple<String, Long, Long>>()
    private var lastPrunedDate: String = ""
    private val activitySignal = Channel<Unit>(Channel.CONFLATED)

    init {
        // Sync ring snapshot immediately whenever the UI subscribes after being in the background
        scope.launch {
            _entries.subscriptionCount.collect { count ->
                if (count > 0 && entriesDirty.getAndSet(false)) {
                    _entries.value = synchronized(lock) { ArrayList(ring) }
                }
            }
        }
        // Fully event-driven: 0 wakeups when idle, zero ArrayList copies when UI is closed,
        // instant 250ms UI batching when visible, and at most 1 Room/DataStore flush every 15s.
        scope.launch {
            while (true) {
                activitySignal.receive()
                var flushDeadlineMs = monotonicMs() + DISK_FLUSH_INTERVAL_MS
                while (true) {
                    if (entriesDirty.get()) {
                        if (_entries.subscriptionCount.value > 0) {
                            delay(UI_BATCH_DELAY_MS)
                            if (entriesDirty.getAndSet(false)) {
                                _entries.value = synchronized(lock) { ArrayList(ring) }
                            }
                        }
                    }
                    val now = monotonicMs()
                    val pending = hasPendingStats()
                    val uiNeedsUpdate = entriesDirty.get() && _entries.subscriptionCount.value > 0
                    if (!pending && !uiNeedsUpdate) {
                        break
                    }
                    if (pending && now >= flushDeadlineMs) {
                        flushCounters()
                        flushDeadlineMs = monotonicMs() + DISK_FLUSH_INTERVAL_MS
                        if (!hasPendingStats() && !(entriesDirty.get() && _entries.subscriptionCount.value > 0)) {
                            break
                        }
                    } else if (!uiNeedsUpdate) {
                        val waitMs = (flushDeadlineMs - now).coerceAtLeast(100L)
                        val gotMore = withTimeoutOrNull(waitMs) { activitySignal.receive() }
                        if (gotMore == null && hasPendingStats()) {
                            flushCounters()
                            flushDeadlineMs = monotonicMs() + DISK_FLUSH_INTERVAL_MS
                            if (!hasPendingStats() && !(entriesDirty.get() && _entries.subscriptionCount.value > 0)) {
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    private fun hasPendingStats(): Boolean {
        if (pendingQueries.get() != 0L ||
            pendingBlocked.get() != 0L ||
            pendingCname.get() != 0L ||
            pendingParams.get() != 0L ||
            pendingCosmetic.get() != 0L ||
            pendingSavedBytes.get() != 0L
        ) {
            return true
        }
        return synchronized(statsDeltaLock) {
            pendingDomains.isNotEmpty() || pendingApps.isNotEmpty()
        }
    }

    fun record(
        domain: String,
        detail: String,
        protocol: TrafficProtocol,
        action: TrafficAction,
        filterName: String? = null,
        matchedRule: String? = null,
        appName: String? = null,
        packageName: String? = null,
        latencyMs: Int = 0,
        fullUrl: String? = null,
        httpMethod: String? = null,
        httpStatus: String? = null,
        contentType: String? = null,
        resourceType: String? = null,
        responseSizeBytes: Long? = null,
        upstreamServer: String? = null,
        tlsMode: String? = null,
        dnsQueryType: String? = null,
        dnsRcode: String? = null,
        resolvedIps: List<String> = emptyList(),
        cnameChain: List<String> = emptyList(),
        dnsTtl: Int? = null,
        fromCache: Boolean = false,
        referer: String? = null,
        strippedParams: List<String> = emptyList(),
        cosmeticRuleCount: Int = 0,
        stealthNotes: List<String> = emptyList()
    ) {
        val nowMs = System.currentTimeMillis()
        val entry = TrafficLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = nowMs,
            domain = domain,
            detail = detail,
            protocol = protocol,
            action = action,
            filterName = filterName,
            matchedRule = matchedRule,
            appName = appName,
            packageName = packageName,
            latencyMs = latencyMs,
            fullUrl = fullUrl,
            httpMethod = httpMethod,
            httpStatus = httpStatus,
            contentType = contentType,
            resourceType = resourceType,
            responseSizeBytes = responseSizeBytes,
            upstreamServer = upstreamServer,
            tlsMode = tlsMode,
            dnsQueryType = dnsQueryType,
            dnsRcode = dnsRcode,
            resolvedIps = resolvedIps,
            cnameChain = cnameChain,
            dnsTtl = dnsTtl,
            fromCache = fromCache,
            referer = referer,
            strippedParams = strippedParams,
            cosmeticRuleCount = cosmeticRuleCount,
            stealthNotes = stealthNotes
        )
        pendingQueries.incrementAndGet()
        val isBlockedAction = when (action) {
            TrafficAction.BLOCKED_DNS,
            TrafficAction.BLOCKED_FIREWALL -> {
                pendingBlocked.incrementAndGet()
                pendingSavedBytes.addAndGet(EST_SAVED_BYTES_DNS_BLOCK)
                true
            }
            TrafficAction.BLOCKED_HTTPS -> {
                pendingBlocked.incrementAndGet()
                pendingSavedBytes.addAndGet(EST_SAVED_BYTES_HTTPS_BLOCK)
                true
            }
            TrafficAction.BLOCKED_CNAME -> {
                pendingBlocked.incrementAndGet()
                pendingCname.incrementAndGet()
                pendingSavedBytes.addAndGet(EST_SAVED_BYTES_DNS_BLOCK)
                true
            }
            TrafficAction.MODIFIED_PARAMS -> {
                pendingParams.incrementAndGet()
                false
            }
            TrafficAction.MODIFIED_COSMETIC -> {
                pendingCosmetic.incrementAndGet()
                pendingSavedBytes.addAndGet(EST_SAVED_BYTES_COSMETIC)
                false
            }
            else -> false
        }

        if (isBlockedAction || !packageName.isNullOrBlank()) {
            val cleanDom = domain.lowercase().trim()
            synchronized(statsDeltaLock) {
                if (isBlockedAction && cleanDom.isNotEmpty() && (pendingDomains.size < 2000 || cleanDom in pendingDomains)) {
                    val prev = pendingDomains[cleanDom]
                    val fName = filterName ?: prev?.first ?: com.soraguard.app.util.tr("Filterliste", "Filter list")
                    pendingDomains[cleanDom] = fName to ((prev?.second ?: 0L) + 1L)
                }
                if (!packageName.isNullOrBlank()) {
                    val prevApp = pendingApps[packageName]
                    val label = appName?.takeIf { it.isNotBlank() } ?: prevApp?.first ?: packageName
                    val nextTotal = (prevApp?.second ?: 0L) + 1L
                    val nextBlocked = (prevApp?.third ?: 0L) + if (isBlockedAction) 1L else 0L
                    pendingApps[packageName] = Triple(label, nextTotal, nextBlocked)
                }
            }
        }

        synchronized(lock) {
            // Coalesce rapid retry bursts (e.g. aggressive SDKs retrying 50x/sec) into one clean row with ×N badge
            var merged: TrafficLogEntry? = null
            val iter = ring.iterator()
            var checked = 0
            while (iter.hasNext() && checked < BURST_COALESCE_LOOKBACK) {
                val prev = iter.next()
                checked++
                if (nowMs - prev.timestampMs > BURST_COALESCE_WINDOW_MS) break
                if (prev.action == entry.action &&
                    prev.protocol == entry.protocol &&
                    prev.packageName == entry.packageName &&
                    prev.domain.equals(entry.domain, ignoreCase = true)
                ) {
                    iter.remove()
                    merged = entry.copy(
                        id = prev.id,
                        repeatCount = prev.repeatCount + 1
                    )
                    break
                }
            }
            ring.addFirst(merged ?: entry)
            while (ring.size > MAX_LOG_ENTRIES) {
                ring.removeLast()
            }
        }
        entriesDirty.set(true)
        activitySignal.trySend(Unit)
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
        }
        entriesDirty.set(false)
        _entries.value = emptyList()
    }

    suspend fun clearPendingDeltas() = flushMutex.withLock {
        pendingQueries.set(0L)
        pendingBlocked.set(0L)
        pendingCname.set(0L)
        pendingParams.set(0L)
        pendingCosmetic.set(0L)
        pendingSavedBytes.set(0L)
        synchronized(statsDeltaLock) {
            pendingDomains.clear()
            pendingApps.clear()
        }
    }

    suspend fun flushCounters(notifyWidget: Boolean = true) = flushMutex.withLock {
        val q = pendingQueries.getAndSet(0L)
        val b = pendingBlocked.getAndSet(0L)
        val c = pendingCname.getAndSet(0L)
        val p = pendingParams.getAndSet(0L)
        val m = pendingCosmetic.getAndSet(0L)
        val saved = pendingSavedBytes.getAndSet(0L)

        val domainBatch: Map<String, Pair<String, Long>>
        val appBatch: Map<String, Triple<String, Long, Long>>
        synchronized(statsDeltaLock) {
            domainBatch = if (pendingDomains.isEmpty()) emptyMap() else HashMap(pendingDomains).also { pendingDomains.clear() }
            appBatch = if (pendingApps.isEmpty()) emptyMap() else HashMap(pendingApps).also { pendingApps.clear() }
        }

        if (q == 0L && b == 0L && c == 0L && p == 0L && m == 0L && saved == 0L &&
            domainBatch.isEmpty() && appBatch.isEmpty()
        ) {
            return@withLock
        }

        val settingsOk = runCatching { settingsStore.persistStatsDelta(q, b, c, p, m) }.isSuccess

        var daoOk = true
        val dao = statsDao
        if (dao != null) {
            val today = LocalDate.now()
            val todayIso = today.toString()
            val pruneCutoff = if (lastPrunedDate != todayIso) {
                lastPrunedDate = todayIso
                today.minusDays(35).toString()
            } else {
                null
            }
            daoOk = runCatching {
                dao.recordBatch(
                    dateIso = todayIso,
                    queriesDelta = q,
                    blockedDelta = b,
                    cnameDelta = c,
                    paramsDelta = p,
                    cosmeticDelta = m,
                    savedBytesDelta = saved,
                    domainDeltas = domainBatch,
                    appDeltas = appBatch,
                    pruneCutoffIso = pruneCutoff
                )
            }.isSuccess
        }

        // Restore unpersisted deltas on transient storage failure so stats are never silently lost
        if (!settingsOk && !daoOk) {
            pendingQueries.addAndGet(q)
            pendingBlocked.addAndGet(b)
            pendingCname.addAndGet(c)
            pendingParams.addAndGet(p)
            pendingCosmetic.addAndGet(m)
            pendingSavedBytes.addAndGet(saved)
        }
        if (!daoOk && (domainBatch.isNotEmpty() || appBatch.isNotEmpty())) {
            synchronized(statsDeltaLock) {
                for ((dom, pair) in domainBatch) {
                    val cur = pendingDomains[dom]
                    if (cur != null || pendingDomains.size < 2_000) {
                        pendingDomains[dom] = (cur?.first ?: pair.first) to ((cur?.second ?: 0L) + pair.second)
                    }
                }
                for ((pkg, triple) in appBatch) {
                    val cur = pendingApps[pkg]
                    pendingApps[pkg] = Triple(
                        cur?.first ?: triple.first,
                        (cur?.second ?: 0L) + triple.second,
                        (cur?.third ?: 0L) + triple.third
                    )
                }
            }
        }

        if (notifyWidget && b > 0L) {
            runCatching { onStatsFlushed?.invoke() }
        }
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 600
        private const val BURST_COALESCE_LOOKBACK = 8
        private const val BURST_COALESCE_WINDOW_MS = 15_000L
        private const val UI_BATCH_DELAY_MS = 250L
        private const val DISK_FLUSH_INTERVAL_MS = 15_000L
        // Conservative average avoided ad/tracker payload sizes
        const val EST_SAVED_BYTES_DNS_BLOCK = 32L * 1024L      // 32 KB per blocked ad/tracker request
        const val EST_SAVED_BYTES_HTTPS_BLOCK = 48L * 1024L    // 48 KB per blocked ad script/banner
        const val EST_SAVED_BYTES_COSMETIC = 12L * 1024L       // 12 KB avoided ad layout/assets
    }
}
