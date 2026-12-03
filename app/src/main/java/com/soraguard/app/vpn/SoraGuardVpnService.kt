package com.soraguard.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.ProxyInfo
import android.net.VpnService
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.tr
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.core.app.NotificationCompat
import com.soraguard.app.SoraGuardApplication
import com.soraguard.app.MainActivity
import com.soraguard.app.R
import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.DnsProtocol
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.data.TrafficAction
import com.soraguard.app.data.TrafficProtocol
import com.soraguard.app.dns.DnsMessage
import com.soraguard.app.dns.PacketCodec
import com.soraguard.app.dns.ParsedUdpPacket
import com.soraguard.app.dns.SafeSearchRewriter
import com.soraguard.app.dns.UpstreamDnsResolver
import com.soraguard.app.proxy.LocalHttpProxyServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SoraGuardVpnService : VpnService() {

    private val dnsThreadCounter = AtomicInteger(1)
    private val tunReaderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoraGuard-TUN-Reader").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY - 1
        }
    }
    private val dnsExecutor = ThreadPoolExecutor(
        24,
        64,
        25L,
        TimeUnit.SECONDS,
        java.util.concurrent.ArrayBlockingQueue(256),
        ThreadFactory { r ->
            Thread(r, "SoraGuard-DNS-Worker-${dnsThreadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    ).apply {
        allowCoreThreadTimeOut(true)
    }
    private val tunReaderDispatcher = tunReaderExecutor.asCoroutineDispatcher()
    private val dnsDispatcher = dnsExecutor.asCoroutineDispatcher()
    private val dnsScope = CoroutineScope(
        SupervisorJob() + dnsDispatcher + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
    )
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
    )
    private val vpnMutex = Mutex()
    @Volatile
    private var vpnInterface: ParcelFileDescriptor? = null
    private var wakePipeRead: ParcelFileDescriptor? = null
    private var wakePipeWrite: ParcelFileDescriptor? = null
    private var packetLoopJob: Job? = null
    private var proxyServer: LocalHttpProxyServer? = null
    private val paused = AtomicBoolean(false)
    private val writeLock = Any()

    @Volatile
    private var latestSettings: SoraGuardSettings = SoraGuardSettings()

    @Volatile
    private var cachedDnsProvider: com.soraguard.app.data.DnsProvider =
        DnsProviders.resolve(latestSettings.dnsProviderId, latestSettings.customDnsUrl)

    @Volatile
    private var physicalDnsServers: List<InetAddress> = emptyList()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val connectivityManager: ConnectivityManager? by lazy {
        getSystemService(ConnectivityManager::class.java)
    }
    private val uidAppCache = ConcurrentHashMap<Int, Pair<String, String>>()
    private val recentDomainAppCache = ConcurrentHashMap<String, Triple<String, String, Long>>()

    private val app: SoraGuardApplication
        get() = application as SoraGuardApplication

    private lateinit var upstreamResolver: UpstreamDnsResolver

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        upstreamResolver = UpstreamDnsResolver(
            protectSocket = { protect(it) },
            protectDatagram = { protect(it) }
        )
        createNotificationChannel()
        registerNetworkMonitor()
        serviceScope.launch {
            app.settingsStore.settingsFlow.collect { s ->
                latestSettings = s
                cachedDnsProvider = DnsProviders.resolve(s.dnsProviderId, s.customDnsUrl)
            }
        }
    }

    private fun registerNetworkMonitor() {
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshPhysicalDns(cm, network)
                    upstreamResolver.onNetworkChanged()
                    proxyServer?.onNetworkChanged()
                    runCatching { setUnderlyingNetworks(null) }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    updatePhysicalDnsFrom(linkProperties)
                }

                override fun onLost(network: Network) {
                    val active = runCatching { cm.activeNetwork }.getOrNull()
                    if (active == null || active == network) {
                        physicalDnsServers = emptyList()
                    } else {
                        refreshPhysicalDns(cm, active)
                    }
                    upstreamResolver.onNetworkChanged()
                    proxyServer?.onNetworkChanged()
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
            cm.activeNetwork?.let { refreshPhysicalDns(cm, it) }
        }
    }

    private fun refreshPhysicalDns(cm: ConnectivityManager, network: Network) {
        val lp = runCatching { cm.getLinkProperties(network) }.getOrNull() ?: return
        updatePhysicalDnsFrom(lp)
    }

    private fun updatePhysicalDnsFrom(linkProperties: LinkProperties) {
        val servers = linkProperties.dnsServers.filter { addr ->
            val h = addr.hostAddress.orEmpty()
            h.isNotEmpty() && !UpstreamDnsResolver.isVirtualVpnDns(h)
        }
        if (servers.isNotEmpty()) {
            physicalDnsServers = servers
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                requestStopVpn(clearProtectionWanted = true)
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                if (vpnInterface == null && VpnStateHolder.state.value.status == ProtectionStatus.STOPPED) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (!promoteToForeground(latestSettings)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                paused.set(true)
                VpnStateHolder.update { it.copy(status = ProtectionStatus.PAUSED) }
                updateNotification()
                SoraGuardTileService.requestUpdate(this)
                com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)
                return START_STICKY
            }
            ACTION_RESUME -> {
                if (vpnInterface == null && VpnStateHolder.state.value.status == ProtectionStatus.STOPPED) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (!promoteToForeground(latestSettings)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                paused.set(false)
                VpnStateHolder.update { it.copy(status = ProtectionStatus.RUNNING) }
                updateNotification()
                SoraGuardTileService.requestUpdate(this)
                com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)
                return START_STICKY
            }
            ACTION_RELOAD -> {
                if (!promoteToForeground(latestSettings)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                upstreamResolver.clearCache()
                serviceScope.launch { startOrRestartVpn() }
                return START_STICKY
            }
            ACTION_RESTORE_NOTIFICATION -> {
                val status = VpnStateHolder.state.value.status
                if (vpnInterface != null && (status == ProtectionStatus.RUNNING || status == ProtectionStatus.PAUSED)) {
                    // Android 14/15 allows swiping away ongoing FGS notifications. Wait briefly for the
                    // dismiss animation to settle, then silently re-post so Pause/Status remains accessible.
                    serviceScope.launch {
                        kotlinx.coroutines.delay(150L)
                        val cur = VpnStateHolder.state.value.status
                        if (vpnInterface != null && (cur == ProtectionStatus.RUNNING || cur == ProtectionStatus.PAUSED)) {
                            promoteToForeground(latestSettings)
                            updateNotification()
                        }
                    }
                    return START_STICKY
                }
                if (status == ProtectionStatus.STOPPED) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            null -> {
                // System restarted STICKY service after background kill / OEM cleanup
                if (!promoteToForeground(latestSettings)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    val s = app.settingsStore.current()
                    if (s.protectionWanted && runCatching { prepare(this@SoraGuardVpnService) }.getOrNull() == null) {
                        startOrRestartVpn()
                    } else {
                        stopVpnLocked(clearProtectionWanted = false)
                    }
                }
                return START_STICKY
            }
            else -> {
                // ACTION_START: immediately promote to foreground synchronously (<10ms)
                if (!promoteToForeground(latestSettings)) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                paused.set(false)
                serviceScope.launch {
                    app.settingsStore.update { it.copy(protectionWanted = true) }
                    startOrRestartVpn()
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep VPN alive when user swipes SoraGuard out of Recent Apps on Samsung One UI
        val status = VpnStateHolder.state.value.status
        if (status == ProtectionStatus.RUNNING || status == ProtectionStatus.PAUSED) {
            promoteToForeground(latestSettings)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun promoteToForeground(settings: SoraGuardSettings): Boolean {
        return runCatching {
            val notif = buildNotification(settings)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
            true
        }.getOrDefault(false)
    }

    private suspend fun startOrRestartVpn() = vpnMutex.withLock {
        VpnStateHolder.update { it.copy(status = ProtectionStatus.STARTING, lastError = null) }
        SoraGuardTileService.requestUpdate(this)

        val settings = app.settingsStore.current()
        latestSettings = settings

        // Ensure filter rules are loaded before accepting packets
        app.filterRepository.initializeAndCompile()

        // Refresh foreground notification with up-to-date settings
        promoteToForeground(settings)

        // Tear down any previous interface/proxy cleanly (wait for TUN reader to exit before closing FD)
        tearDownTunnelAndProxy()

        // Start local HTTP/HTTPS filtering proxy only on Android 10+ non-TV devices where Builder.setHttpProxy exists
        var proxyStarted = false
        var activeProxyPort = settings.proxyPort
        val isTv = OemCompatibilityHelper.isTelevision(this)
        val isLowRam = runCatching {
            getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
        }.getOrDefault(false)
        if (!isTv && settings.httpsProxyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var createdProxy: LocalHttpProxyServer? = null
            runCatching {
                val proxy = LocalHttpProxyServer(
                    filterEngine = app.filterEngine,
                    caManager = app.caManager,
                    logBus = app.queryLogBus,
                    settingsProvider = { latestSettings },
                    isPausedProvider = { paused.get() },
                    protectSocket = { protect(it) },
                    onAutoBypassDomain = { domain ->
                        serviceScope.launch { app.settingsStore.addHttpsExcludedDomain(domain) }
                    },
                    resolveAppForClient = { clientSocket, hostHint ->
                        resolveOwningAppForTcpSocket(clientSocket, hostHint)
                    },
                    dnsResolveHost = { host ->
                        upstreamResolver.resolveHostAddresses(
                            host = host,
                            provider = cachedDnsProvider
                        )
                    },
                    isLowRamDevice = isLowRam
                )
                createdProxy = proxy
                proxy.start(settings.proxyPort)
                proxyServer = proxy
                proxyStarted = true
                activeProxyPort = proxy.activePort
            }.onFailure {
                runCatching { createdProxy?.stop() }
            }
        }

        val builder = Builder()
            .setSession(tr(this, "SoraGuard Schutz", "SoraGuard Shield"))
            .setMtu(1500)
            .setBlocking(false)
            .addAddress(VPN_ADDR_V4, 32)
            .addDnsServer(VPN_DNS_V4)
            .addRoute(VPN_DNS_V4, 32)

        if (settings.ipv6Enabled) {
            runCatching {
                builder.addAddress(VPN_ADDR_V6, 128)
                builder.addDnsServer(VPN_DNS_V6)
                builder.addRoute(VPN_DNS_V6, 128)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
            if (proxyStarted) {
                runCatching {
                    builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", activeProxyPort))
                }
            }
        }

        // Dynamically discover and exclude ALL Telephony, SMS, MMS, RCS, IMS, VoWiFi (EPDG),
        // Carrier & eSIM packages on ANY Android OEM plus our own app.
        val systemBypass = OemCompatibilityHelper.discoverSystemBypassPackages(this)
        for (sysPkg in systemBypass) {
            runCatching { builder.addDisallowedApplication(sysPkg) }
        }

        // Apply per-app user bypass list
        for (pkg in settings.bypassedApps) {
            runCatching { builder.addDisallowedApplication(pkg) }
        }

        val pfd = runCatching { builder.establish() }.getOrNull()
        if (pfd == null) {
            runCatching { proxyServer?.stop() }
            proxyServer = null
            VpnStateHolder.update {
                it.copy(
                    status = ProtectionStatus.STOPPED,
                    proxyRunning = false,
                    startedAtMs = 0L,
                    lastError = tr(
                        this,
                        "VPN-Tunnel konnte nicht aufgebaut werden (Berechtigung erforderlich)",
                        "Could not establish VPN tunnel (permission required)"
                    )
                )
            }
            SoraGuardTileService.requestUpdate(this)
            com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        vpnInterface = pfd
        val alwaysOn = queryAlwaysOnEnabled(this)
        VpnStateHolder.update {
            it.copy(
                status = if (paused.get()) ProtectionStatus.PAUSED else ProtectionStatus.RUNNING,
                proxyRunning = proxyStarted,
                proxyPort = activeProxyPort,
                alwaysOnEnabled = alwaysOn,
                startedAtMs = if (it.startedAtMs > 0L) it.startedAtMs else System.currentTimeMillis(),
                lastError = null
            )
        }
        updateNotification()
        SoraGuardTileService.requestUpdate(this)
        com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)

        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
        val stopPipeRead = pipe?.get(0)
        wakePipeRead = stopPipeRead
        wakePipeWrite = pipe?.get(1)

        packetLoopJob = dnsScope.launch(tunReaderDispatcher) {
            runPacketLoop(pfd, stopPipeRead)
        }
    }

    private suspend fun tearDownTunnelAndProxy() {
        signalWakePipe()
        val loop = packetLoopJob
        packetLoopJob = null
        loop?.cancel()
        if (loop != null) {
            withTimeoutOrNull(800L) { loop.join() }
        }
        runCatching { wakePipeRead?.close() }
        wakePipeRead = null
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        runCatching { proxyServer?.stop() }
        proxyServer = null
    }

    private fun signalWakePipe() {
        val writeEnd = wakePipeWrite
        wakePipeWrite = null
        if (writeEnd != null) {
            runCatching { Os.write(writeEnd.fileDescriptor, byteArrayOf(1), 0, 1) }
            runCatching { writeEnd.close() }
        }
    }

    private fun runPacketLoop(pfd: ParcelFileDescriptor, stopPipeRead: ParcelFileDescriptor?) {
        val tunFd = pfd.fileDescriptor
        val output = FileOutputStream(tunFd)
        val readBuf = ByteArray(4096)

        val tunPoll = StructPollfd().apply {
            fd = tunFd
            events = OsConstants.POLLIN.toShort()
        }
        val pollFds = if (stopPipeRead != null) {
            val stopPoll = StructPollfd().apply {
                fd = stopPipeRead.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            }
            arrayOf(tunPoll, stopPoll)
        } else {
            arrayOf(tunPoll)
        }
        val pollTimeoutMs = if (stopPipeRead != null) -1 else 250
        val errMask = OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL

        try {
            while (dnsScope.isActive && vpnInterface === pfd) {
                tunPoll.revents = 0
                if (pollFds.size > 1) pollFds[1].revents = 0

                val ready = try {
                    Os.poll(pollFds, pollTimeoutMs)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EINTR) continue
                    break
                } catch (_: Throwable) {
                    break
                }

                if (ready <= 0) continue

                if (pollFds.size > 1 && pollFds[1].revents.toInt() != 0) {
                    break
                }

                val tunRevents = tunPoll.revents.toInt()
                if ((tunRevents and errMask) != 0) break
                if ((tunRevents and OsConstants.POLLIN) == 0) continue

                val len = try {
                    Os.read(tunFd, readBuf, 0, readBuf.size)
                } catch (e: ErrnoException) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue
                    break
                } catch (_: Throwable) {
                    break
                }

                if (len < 0) break
                if (len == 0) continue

                val packet = PacketCodec.parseUdpPacket(readBuf, len) ?: continue
                if (packet.dstPort != 53) continue

                try {
                    dnsExecutor.execute {
                        runCatching { handleDnsPacket(packet, output) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    // Queue saturated during extreme burst: return fast SERVFAIL instead of silently stalling apps
                    DnsMessage.parseQuery(packet.payload)?.let { q ->
                        writeToTun(output, PacketCodec.buildUdpResponse(packet, DnsMessage.buildServfailResponse(q)))
                    }
                }
            }
        } finally {
            runCatching { stopPipeRead?.close() }
            // If TUN exited unexpectedly on POLLERR/POLLHUP while still active, clean up so DNS never black-holes
            if (vpnInterface === pfd && dnsScope.isActive) {
                serviceScope.launch { stopVpnLocked(clearProtectionWanted = false) }
            }
        }
    }

    private fun handleDnsPacket(packet: ParsedUdpPacket, tunOutput: FileOutputStream) {
        val startNs = System.nanoTime()
        val query = DnsMessage.parseQuery(packet.payload) ?: return
        val settings = latestSettings
        val provider = cachedDnsProvider
        val proto = when (provider.protocol) {
            DnsProtocol.DOH -> TrafficProtocol.DOH
            DnsProtocol.DOT -> TrafficProtocol.DOT
            DnsProtocol.UDP -> TrafficProtocol.DNS
        }

        val (appName, pkgName) = resolveOwningApp(packet)
        if (appName != null && pkgName != null) {
            if (recentDomainAppCache.size > 512) recentDomainAppCache.clear()
            recentDomainAppCache[query.domain] = Triple(appName, pkgName, System.currentTimeMillis())
        }
        val qTypeStr = qTypeLabel(query.qType)
        val blockedRcodeStr = if (settings.blockMode == com.soraguard.app.data.BlockResponseMode.NXDOMAIN) {
            "NXDOMAIN (3)"
        } else {
            "NOERROR · 0.0.0.0 / ::"
        }
        val blockedLabel = tr(this, "Blockiert", "Blocked")
        val blockedIps = if (settings.blockMode == com.soraguard.app.data.BlockResponseMode.ZERO_IP) {
            when (query.qType) {
                DnsMessage.TYPE_A -> listOf("0.0.0.0 ($blockedLabel)")
                DnsMessage.TYPE_AAAA -> listOf(":: ($blockedLabel)")
                else -> emptyList()
            }
        } else {
            emptyList()
        }

        // 1. Per-App Firewall: completely block DNS if app is in blockedApps
        if (!paused.get() && pkgName != null && pkgName in settings.blockedApps) {
            val blockedDns = DnsMessage.buildBlockedResponse(query, settings.blockMode)
            writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, blockedDns))
            logDns(
                domain = query.domain,
                detail = tr(this, "App-Firewall blockiert ($qTypeStr)", "App Firewall blocked ($qTypeStr)"),
                proto = proto,
                action = TrafficAction.BLOCKED_FIREWALL,
                filterName = tr(this, "App-Firewall", "App Firewall"),
                matchedRule = pkgName,
                appName = appName,
                pkgName = pkgName,
                startNs = startNs,
                upstreamServer = tr(this, "Lokal blockiert", "Blocked locally"),
                dnsQueryType = qTypeStr,
                dnsRcode = blockedRcodeStr,
                resolvedIps = blockedIps
            )
            return
        }

        // 2. Domain Filter Engine check (unless paused)
        var domainWhitelisted = false
        if (!paused.get()) {
            val decision = app.filterEngine.checkDomain(query.domain)
            domainWhitelisted = decision.whitelisted
            if (decision.blocked) {
                val blockedDns = DnsMessage.buildBlockedResponse(query, settings.blockMode)
                writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, blockedDns))
                logDns(
                    domain = query.domain,
                    detail = "$qTypeStr · ${tr(this, "blockiert", "blocked")}",
                    proto = proto,
                    action = TrafficAction.BLOCKED_DNS,
                    filterName = decision.filterName,
                    matchedRule = decision.matchedRule,
                    appName = appName,
                    pkgName = pkgName,
                    startNs = startNs,
                    upstreamServer = tr(this, "Lokal blockiert (kein Upstream)", "Blocked locally (no upstream)"),
                    dnsQueryType = qTypeStr,
                    dnsRcode = blockedRcodeStr,
                    resolvedIps = blockedIps
                )
                return
            }

            // 3. SafeSearch Enforcement (also return NODATA for HTTPS/SVCB so ipv4hint cannot bypass)
            if (settings.safeSearchEnabled) {
                val safeTarget = SafeSearchRewriter.rewriteTargetFor(query.domain)
                if (safeTarget != null && (query.qType == DnsMessage.TYPE_HTTPS || query.qType == DnsMessage.TYPE_SVCB)) {
                    val nodata = DnsMessage.buildIpAnswerResponse(query, emptyList(), emptyList(), ttl = 120)
                    writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, nodata))
                    return
                }
                if (safeTarget != null && (query.qType == DnsMessage.TYPE_A || query.qType == DnsMessage.TYPE_AAAA)) {
                    val safeRaw = DnsMessage.buildQueryForDomain(query.txId, safeTarget, query.qType)
                    val safeQuery = DnsMessage.parseQuery(safeRaw)
                    val safeRes = safeQuery?.let { upstreamResolver.resolveWithMeta(it, provider) }
                    val safeInfo = safeRes?.bytes?.let { DnsMessage.inspectResponse(it) }
                    if (safeInfo != null && safeInfo.rcode == 0) {
                        val rewritten = DnsMessage.buildIpAnswerResponse(
                            originalQuery = query,
                            aRecords = safeInfo.aRecords,
                            aaaaRecords = safeInfo.aaaaRecords
                        )
                        val ips = formatResolvedIps(safeInfo)
                        writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, rewritten))
                        logDns(
                            domain = query.domain,
                            detail = "SafeSearch → $safeTarget",
                            proto = proto,
                            action = TrafficAction.SAFESEARCH,
                            filterName = "SafeSearch",
                            matchedRule = safeTarget,
                            appName = appName,
                            pkgName = pkgName,
                            startNs = startNs,
                            upstreamServer = provider.name,
                            dnsQueryType = qTypeStr,
                            dnsRcode = rcodeLabel(safeInfo.rcode),
                            resolvedIps = ips,
                            cnameChain = listOf(safeTarget) + safeInfo.cnames,
                            dnsTtl = 120,
                            fromCache = safeRes.fromCache
                        )
                        return
                    }
                }
            }
        }

        // 3b. Local LAN / Router domains (fritz.box, speedport.ip, *.local, *.lan, *.home.arpa)
        val maxUdpPayload = if (packet.isIpv6) 1452 else 1472
        if (isLocalLanDomain(query.domain) && physicalDnsServers.isNotEmpty()) {
            val lanResp = upstreamResolver.resolveViaLocalDns(query, physicalDnsServers)
            if (lanResp != null) {
                val lanInfo = DnsMessage.inspectResponse(lanResp)
                val lanIps = lanInfo?.let { formatResolvedIps(it) } ?: emptyList()
                val safeLanResp = if (lanResp.size > maxUdpPayload) DnsMessage.buildTruncatedResponse(query) else lanResp
                writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, safeLanResp))
                logDns(
                    domain = query.domain,
                    detail = "$qTypeStr · ${tr(this, "Lokales Netzwerk (Router-DNS)", "Local network (Router DNS)")}",
                    proto = TrafficProtocol.DNS,
                    action = TrafficAction.ALLOWED,
                    filterName = null,
                    matchedRule = null,
                    appName = appName,
                    pkgName = pkgName,
                    startNs = startNs,
                    upstreamServer = tr(this, "Lokales Router-DNS", "Local Router DNS"),
                    dnsQueryType = qTypeStr,
                    dnsRcode = lanInfo?.let { rcodeLabel(it.rcode) } ?: "NOERROR (0)",
                    resolvedIps = lanIps,
                    dnsTtl = lanInfo?.minTtl
                )
                return
            }
        }

        // 4. Resolve upstream via DoH / DoT / UDP
        val resolveRes = upstreamResolver.resolveWithMeta(query, provider)
        if (resolveRes == null) {
            writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, DnsMessage.buildServfailResponse(query)))
            return
        }
        val upstreamResp = if (resolveRes.bytes.size > maxUdpPayload) {
            DnsMessage.buildTruncatedResponse(query)
        } else {
            resolveRes.bytes
        }
        val effectiveProto = if (!resolveRes.usedEncrypted && proto != TrafficProtocol.DNS) {
            TrafficProtocol.DNS
        } else {
            proto
        }
        val effectiveUpstreamLabel = if (!resolveRes.usedEncrypted && proto != TrafficProtocol.DNS) {
            "${provider.name} (UDP-Fallback)"
        } else {
            provider.name
        }
        val answerInfo = DnsMessage.inspectResponse(resolveRes.bytes)
        val resolvedIps = answerInfo?.let { formatResolvedIps(it) } ?: emptyList()
        val cnames = answerInfo?.cnames ?: emptyList()
        val rcodeStr = answerInfo?.let { rcodeLabel(it.rcode) } ?: "NOERROR (0)"
        val ttl = answerInfo?.minTtl

        // 5. CNAME-Cloaking Detection on upstream answer (respect explicit @@||domain^ whitelist!)
        if (!paused.get() && !domainWhitelisted && settings.cnameCloakingProtection && cnames.isNotEmpty()) {
            for (cname in cnames) {
                val cnameDecision = app.filterEngine.checkDomain(cname)
                if (cnameDecision.blocked) {
                    val blockedDns = DnsMessage.buildBlockedResponse(query, settings.blockMode)
                    writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, blockedDns))
                    logDns(
                        domain = query.domain,
                        detail = "CNAME-Cloaking → $cname",
                        proto = effectiveProto,
                        action = TrafficAction.BLOCKED_CNAME,
                        filterName = cnameDecision.filterName ?: "CNAME-Cloaking",
                        matchedRule = cnameDecision.matchedRule,
                        appName = appName,
                        pkgName = pkgName,
                        startNs = startNs,
                        upstreamServer = effectiveUpstreamLabel,
                        dnsQueryType = qTypeStr,
                        dnsRcode = blockedRcodeStr,
                        resolvedIps = blockedIps,
                        cnameChain = cnames,
                        dnsTtl = ttl,
                        fromCache = resolveRes.fromCache
                    )
                    return
                }
            }
        }

        // 6. Forward clean upstream response back into TUN
        writeToTun(tunOutput, PacketCodec.buildUdpResponse(packet, upstreamResp))
        val previewDetail = buildString {
            append(qTypeStr)
            if (resolvedIps.isNotEmpty()) append(" → ${resolvedIps.first()}")
            else if (cnames.isNotEmpty()) append(" → ${cnames.first()}")
            if (resolveRes.fromCache) append(" · Cache")
        }
        logDns(
            domain = query.domain,
            detail = previewDetail,
            proto = effectiveProto,
            action = TrafficAction.ALLOWED,
            filterName = null,
            matchedRule = null,
            appName = appName,
            pkgName = pkgName,
            startNs = startNs,
            upstreamServer = effectiveUpstreamLabel,
            dnsQueryType = qTypeStr,
            dnsRcode = rcodeStr,
            resolvedIps = resolvedIps,
            cnameChain = cnames,
            dnsTtl = ttl,
            fromCache = resolveRes.fromCache
        )
    }

    private fun formatResolvedIps(info: com.soraguard.app.dns.ParsedDnsAnswerInfo): List<String> {
        val out = mutableListOf<String>()
        info.aRecords.forEach { bytes ->
            runCatching { InetAddress.getByAddress(bytes).hostAddress }.getOrNull()?.let { out.add(it) }
        }
        info.aaaaRecords.forEach { bytes ->
            runCatching { InetAddress.getByAddress(bytes).hostAddress }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    private fun rcodeLabel(rcode: Int): String = when (rcode) {
        0 -> "NOERROR (0)"
        1 -> "FORMERR (1)"
        2 -> "SERVFAIL (2)"
        3 -> "NXDOMAIN (3)"
        5 -> "REFUSED (5)"
        else -> "RCODE ($rcode)"
    }

    private fun writeToTun(tunOutput: FileOutputStream, packet: ByteArray) {
        synchronized(writeLock) {
            runCatching { tunOutput.write(packet) }
        }
    }

    private fun resolveUidToApp(uid: Int): Pair<String?, String?> {
        if (uid <= 0) return null to null
        uidAppCache[uid]?.let { (lbl, pkg) ->
            return if (pkg.isEmpty()) null to null else lbl to pkg
        }
        return runCatching {
            val pkgs = packageManager.getPackagesForUid(uid)
            val pkg = pkgs?.firstOrNull()
            if (pkg == null) {
                // Negatively cache system UIDs (e.g. AID_DNS) to avoid repeated PackageManager IPCs
                if (uidAppCache.size >= 256) uidAppCache.clear()
                uidAppCache[uid] = "" to ""
                return null to null
            }
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            val label = packageManager.getApplicationLabel(appInfo).toString()
            val pair = label to pkg
            if (uidAppCache.size >= 256) uidAppCache.clear()
            uidAppCache[uid] = pair
            pair
        }.getOrDefault(null to null)
    }

    private fun resolveOwningApp(packet: ParsedUdpPacket): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null to null
        return runCatching {
            val cm = connectivityManager ?: return null to null
            val local = InetSocketAddress(InetAddress.getByAddress(packet.srcIp), packet.srcPort)
            val remote = InetSocketAddress(InetAddress.getByAddress(packet.dstIp), packet.dstPort)
            val uid = cm.getConnectionOwnerUid(OsConstants.IPPROTO_UDP, local, remote)
            resolveUidToApp(uid)
        }.getOrDefault(null to null)
    }

    /**
     * Identifies the exact Android app connecting to our local HTTP/HTTPS proxy on 127.0.0.1:<port>
     * using ConnectivityManager.getConnectionOwnerUid(IPPROTO_TCP) (Android 10+) with a recent-DNS fallback.
     */
    private fun resolveOwningAppForTcpSocket(clientSocket: java.net.Socket, hostHint: String?): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolved = runCatching {
                val cm = connectivityManager ?: return@runCatching null
                val clientPort = clientSocket.port
                val proxyPort = clientSocket.localPort
                if (clientPort <= 0 || proxyPort <= 0) return@runCatching null

                var uid = cm.getConnectionOwnerUid(
                    OsConstants.IPPROTO_TCP,
                    InetSocketAddress(clientSocket.inetAddress, clientPort),
                    InetSocketAddress(clientSocket.localAddress, proxyPort)
                )
                if (uid <= 0) {
                    val v4Loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
                    uid = cm.getConnectionOwnerUid(
                        OsConstants.IPPROTO_TCP,
                        InetSocketAddress(v4Loop, clientPort),
                        InetSocketAddress(v4Loop, proxyPort)
                    )
                }
                if (uid <= 0) {
                    val v6Mapped = InetAddress.getByAddress(
                        byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1)
                    )
                    uid = cm.getConnectionOwnerUid(
                        OsConstants.IPPROTO_TCP,
                        InetSocketAddress(v6Mapped, clientPort),
                        InetSocketAddress(v6Mapped, proxyPort)
                    )
                }
                val pair = resolveUidToApp(uid)
                if (pair.first != null) pair else null
            }.getOrNull()
            if (resolved != null) return resolved
        }

        // Fallback (Android 8-9 or edge case): match recent DNS query for this host within 15s
        if (!hostHint.isNullOrBlank()) {
            val hit = recentDomainAppCache[hostHint.lowercase()]
            if (hit != null && (System.currentTimeMillis() - hit.third) <= 15_000L) {
                return hit.first to hit.second
            }
        }
        return null to null
    }

    private fun logDns(
        domain: String,
        detail: String,
        proto: TrafficProtocol,
        action: TrafficAction,
        filterName: String?,
        matchedRule: String?,
        appName: String?,
        pkgName: String?,
        startNs: Long,
        upstreamServer: String? = null,
        dnsQueryType: String? = null,
        dnsRcode: String? = null,
        resolvedIps: List<String> = emptyList(),
        cnameChain: List<String> = emptyList(),
        dnsTtl: Int? = null,
        fromCache: Boolean = false
    ) {
        val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0)
        app.queryLogBus.record(
            domain = domain,
            detail = detail,
            protocol = proto,
            action = action,
            filterName = filterName,
            matchedRule = matchedRule,
            appName = appName,
            packageName = pkgName,
            latencyMs = latencyMs,
            resourceType = tr(this, "DNS-Anfrage", "DNS Query"),
            upstreamServer = upstreamServer,
            tlsMode = when (proto) {
                TrafficProtocol.DOH -> tr(this, "Verschlüsselt (DNS-over-HTTPS)", "Encrypted (DNS-over-HTTPS)")
                TrafficProtocol.DOT -> tr(this, "Verschlüsselt (DNS-over-TLS)", "Encrypted (DNS-over-TLS)")
                else -> tr(this, "Unverschlüsselt (UDP DNS)", "Unencrypted (UDP DNS)")
            },
            dnsQueryType = dnsQueryType,
            dnsRcode = dnsRcode,
            resolvedIps = resolvedIps,
            cnameChain = cnameChain,
            dnsTtl = dnsTtl,
            fromCache = fromCache
        )
    }

    private fun qTypeLabel(qType: Int): String = when (qType) {
        DnsMessage.TYPE_A -> "A (IPv4)"
        DnsMessage.TYPE_AAAA -> "AAAA (IPv6)"
        DnsMessage.TYPE_HTTPS -> "HTTPS"
        DnsMessage.TYPE_SVCB -> "SVCB"
        DnsMessage.TYPE_CNAME -> "CNAME"
        16 -> "TXT"
        else -> "TYPE $qType"
    }

    private fun requestStopVpn(clearProtectionWanted: Boolean) {
        // Persist on appScope so serviceScope cancellation in onDestroy() cannot abort persistence
        app.appScope.launch {
            stopVpnLocked(clearProtectionWanted)
        }
    }

    private suspend fun stopVpnLocked(clearProtectionWanted: Boolean) = vpnMutex.withLock {
        if (clearProtectionWanted) {
            runCatching { app.settingsStore.update { it.copy(protectionWanted = false) } }
        }
        tearDownTunnelAndProxy()
        runCatching { app.queryLogBus.flushCounters() }
        paused.set(false)
        VpnStateHolder.update {
            it.copy(
                status = ProtectionStatus.STOPPED,
                proxyRunning = false,
                startedAtMs = 0L
            )
        }
        SoraGuardTileService.requestUpdate(this)
        com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onRevoke() {
        // Do NOT clear protectionWanted here: Android invokes onRevoke() right before killing
        // the old process during in-place APK updates or system VPN handoffs. If another VPN
        // actually took over, VpnService.prepare() becomes non-null so BootReceiver/MainActivity
        // will still never steal the VPN back.
        requestStopVpn(clearProtectionWanted = false)
        super.onRevoke()
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        signalWakePipe()
        runCatching { wakePipeRead?.close() }
        wakePipeRead = null
        networkCallback?.let { cb ->
            runCatching {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
        app.appScope.launch { runCatching { app.queryLogBus.flushCounters() } }
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        runCatching { proxyServer?.stop() }
        proxyServer = null
        runCatching { upstreamResolver.close() }
        dnsScope.cancel()
        serviceScope.cancel()
        runCatching { tunReaderDispatcher.close() }
        runCatching { dnsDispatcher.close() }
        runCatching { tunReaderExecutor.shutdownNow() }
        runCatching { dnsExecutor.shutdownNow() }
        VpnStateHolder.update {
            it.copy(status = ProtectionStatus.STOPPED, proxyRunning = false, startedAtMs = 0L)
        }
        SoraGuardTileService.requestUpdate(this)
        com.soraguard.app.widget.SoraGuardWidgetProvider.requestUpdate(this, force = true)
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val ch = NotificationChannel(
                CHANNEL_ID,
                tr(this, "SoraGuard Schutzstatus", "SoraGuard Protection Status"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = tr(
                    this@SoraGuardVpnService,
                    "Zeigt an, ob der lokale VPN- & Filterdienst aktiv ist",
                    "Shows whether the local VPN & filter service is active"
                )
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun updateNotification() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(latestSettings))
        }
    }

    private fun buildNotification(settings: SoraGuardSettings): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val isPaused = paused.get()
        val toggleAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = if (isPaused) tr(this, "Fortsetzen", "Resume") else tr(this, "Pausieren", "Pause")
        val togglePi = PendingIntent.getService(
            this,
            1,
            Intent(this, SoraGuardVpnService::class.java).setAction(toggleAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this,
            2,
            Intent(this, SoraGuardVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val restorePi = PendingIntent.getService(
            this,
            3,
            Intent(this, SoraGuardVpnService::class.java).setAction(ACTION_RESTORE_NOTIFICATION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val provider = DnsProviders.resolve(settings.dnsProviderId, settings.customDnsUrl)
        val title = if (isPaused) tr(this, "SoraGuard pausiert", "SoraGuard paused") else tr(this, "SoraGuard Schutz aktiv", "SoraGuard active")
        val text = provider.name
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield_tile)
            .setColor(if (isPaused) 0xFFFBBF24.toInt() else 0xFF34D399.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .setDeleteIntent(restorePi)
            .addAction(0, toggleLabel, togglePi)
            .addAction(0, tr(this, "Stoppen", "Stop"), stopPi)
            .build()
    }

    companion object {
        const val ACTION_START = "com.soraguard.action.START"
        const val ACTION_STOP = "com.soraguard.action.STOP"
        const val ACTION_PAUSE = "com.soraguard.action.PAUSE"
        const val ACTION_RESUME = "com.soraguard.action.RESUME"
        const val ACTION_RELOAD = "com.soraguard.action.RELOAD"
        const val ACTION_RESTORE_NOTIFICATION = "com.soraguard.action.RESTORE_NOTIFICATION"

        private const val CHANNEL_ID = "soraguard_vpn_channel"
        private const val NOTIFICATION_ID = 1001

        private const val VPN_ADDR_V4 = "10.120.0.1"
        private const val VPN_DNS_V4 = "10.120.0.2"
        private const val VPN_ADDR_V6 = "fd00:50a1::1"
        private const val VPN_DNS_V6 = "fd00:50a1::2"

        @Volatile
        private var activeInstance: SoraGuardVpnService? = null

        /**
         * Live Always-On VPN check usable on every onResume() (Setup Wizard, Settings, Self-Test).
         * Combines VpnService.isAlwaysOn (Android 10+) with Settings.Secure fallback so toggling
         * Always-On in Android VPN settings is reflected immediately without restarting the VPN.
         */
        fun queryAlwaysOnEnabled(context: Context): Boolean {
            val secureValue = runCatching {
                Settings.Secure.getString(context.contentResolver, "always_on_vpn_app")
            }.getOrNull()
            if (!secureValue.isNullOrBlank()) {
                return secureValue == context.packageName
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return runCatching { activeInstance?.isAlwaysOn == true }.getOrDefault(false)
            }
            return false
        }

        fun isLocalLanDomain(domain: String): Boolean {
            val d = domain.lowercase().trimEnd('.')
            if (!d.contains('.')) return true
            return d == "fritz.box" || d.endsWith(".fritz.box") ||
                d == "speedport.ip" || d == "easy.box" || d == "router.asus.com" ||
                d.endsWith(".local") || d.endsWith(".lan") ||
                d.endsWith(".home.arpa") || d.endsWith(".internal") ||
                d.endsWith(".home") || d.endsWith(".3gppnetwork.org")
        }

        fun sendCommand(context: Context, action: String): Boolean {
            val intent = Intent(context, SoraGuardVpnService::class.java).setAction(action)
            return runCatching {
                when (action) {
                    ACTION_STOP -> {
                        if (VpnStateHolder.state.value.status == ProtectionStatus.STOPPED) {
                            context.stopService(intent)
                        } else {
                            context.startService(intent)
                        }
                    }
                    ACTION_PAUSE, ACTION_RESUME -> {
                        // Only deliver to an already-running foreground service to avoid FGS-not-started crash
                        if (VpnStateHolder.state.value.status != ProtectionStatus.STOPPED) {
                            context.startService(intent)
                        }
                    }
                    else -> {
                        context.startForegroundService(intent)
                    }
                }
                true
            }.onFailure {
                if (action == ACTION_STOP) {
                    runCatching { context.stopService(intent) }
                }
            }.getOrDefault(false)
        }
    }
}
