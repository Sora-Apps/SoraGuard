package com.soraguard.app.proxy

import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.QueryLogBus
import com.soraguard.app.data.TrafficAction
import com.soraguard.app.data.TrafficProtocol
import com.soraguard.app.filter.FilterEngine
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * High-performance local HTTP/HTTPS filtering proxy bound to 127.0.0.1:<port>.
 *
 * Uses its own dedicated ThreadPoolExecutor (completely isolated from Kotlin Dispatchers.IO
 * so long-lived passthrough TLS tunnels can NEVER starve DNS or UI/DataStore operations),
 * clean bidirectional half-close teardown (zero zombie threads), upstream TLS keep-alive reuse
 * in MITM mode, IPv4-first multi-IP connect with fast fallback, scoped AdGuard URL rules,
 * $removeparam stripping, and safe HTML Cosmetic CSS injection.
 */
class LocalHttpProxyServer(
    private val filterEngine: FilterEngine,
    private val caManager: CertificateAuthorityManager,
    private val logBus: QueryLogBus,
    private val settingsProvider: () -> SoraGuardSettings,
    private val isPausedProvider: () -> Boolean = { false },
    private val protectSocket: (Socket) -> Boolean,
    private val onAutoBypassDomain: (String) -> Unit,
    private val resolveAppForClient: (Socket, String?) -> Pair<String?, String?> = { _, _ -> null to null },
    private val dnsResolveHost: ((String) -> List<InetAddress>)? = null,
    private val isLowRamDevice: Boolean = false
) {
    private val threadCounter = AtomicInteger(1)
    private val acceptExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoraGuard-Proxy-Accept").apply { isDaemon = true }
    }
    private val workerExecutor = ThreadPoolExecutor(
        4,
        if (isLowRamDevice) MAX_WORKER_THREADS_LOW_RAM else MAX_WORKER_THREADS,
        15L,
        TimeUnit.SECONDS,
        SynchronousQueue(),
        ThreadFactory { r ->
            Thread(r, "SoraGuard-Proxy-Worker-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    // Cap simultaneous client handlers so each passthrough (2 threads) stays well within worker pool limits
    private val connectionSemaphore = Semaphore(if (isLowRamDevice) MAX_CONCURRENT_CLIENTS_LOW_RAM else MAX_CONCURRENT_CLIENTS)
    // Cap concurrent HTML decompression/CSS injection to avoid heap spikes across simultaneous tabs
    private val htmlInspectSemaphore = Semaphore(if (isLowRamDevice) 2 else 4)
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val sessionAutoBypass = ConcurrentHashMap.newKeySet<String>()

    private val caCheckLock = Any()
    @Volatile
    private var caTrustedCached: Boolean = false
    @Volatile
    private var caTrustedCheckedAtMs: Long = Long.MIN_VALUE

    private fun isCaTrustedCached(): Boolean {
        if (!caManager.isCaGenerated) return false
        val now = System.nanoTime() / 1_000_000L
        if (caTrustedCheckedAtMs == Long.MIN_VALUE || now - caTrustedCheckedAtMs > CA_TRUST_CACHE_TTL_MS) {
            synchronized(caCheckLock) {
                val recheckNow = System.nanoTime() / 1_000_000L
                if (caTrustedCheckedAtMs == Long.MIN_VALUE || recheckNow - caTrustedCheckedAtMs > CA_TRUST_CACHE_TTL_MS) {
                    caTrustedCached = caManager.isCaInstalledInSystem()
                    caTrustedCheckedAtMs = recheckNow
                }
            }
        }
        return caTrustedCached
    }

    private data class CachedHostIps(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val hostDnsCache = ConcurrentHashMap<String, CachedHostIps>()
    private var serverSocket: ServerSocket? = null

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var activePort: Int = 8080
        private set

    fun start(port: Int) {
        if (isRunning) return
        val ss = ServerSocket()
        ss.reuseAddress = true
        try {
            ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 256)
        } catch (_: Exception) {
            ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 256)
        }
        serverSocket = ss
        activePort = ss.localPort
        isRunning = true

        acceptExecutor.execute {
            while (isRunning && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    if (!isRunning || ss.isClosed) break
                    continue
                }
                val acquired = try {
                    connectionSemaphore.tryAcquire(3, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    runCatching { client.close() }
                    break
                }
                if (!acquired) {
                    runCatching { client.close() }
                    continue
                }
                try {
                    workerExecutor.execute {
                        activeSockets.add(client)
                        try {
                            runCatching { handleClient(client) }
                        } finally {
                            activeSockets.remove(client)
                            runCatching { client.close() }
                            connectionSemaphore.release()
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    connectionSemaphore.release()
                    runCatching { client.close() }
                }
            }
        }
    }

    fun onNetworkChanged() {
        hostDnsCache.clear()
        if (sessionAutoBypass.size > 128) sessionAutoBypass.clear()
    }

    fun stop() {
        isRunning = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        // Close all live sockets so blocked reads wake up immediately without leaking threads
        val snapshot = activeSockets.toList()
        activeSockets.clear()
        for (sock in snapshot) {
            runCatching { sock.close() }
        }
        hostDnsCache.clear()
        runCatching { acceptExecutor.shutdownNow() }
        runCatching { workerExecutor.shutdownNow() }
    }

    private fun handleClient(clientSocket: Socket) {
        clientSocket.soTimeout = MITM_IDLE_TIMEOUT_MS
        clientSocket.tcpNoDelay = true
        val clientIn = BufferedInputStream(clientSocket.getInputStream(), 16_384)
        val clientOut = clientSocket.getOutputStream()

        val firstLine = readAsciiLine(clientIn) ?: return
        val parts = firstLine.split(' ')
        if (parts.size < 3) return
        val method = parts[0].uppercase()
        val target = parts[1]
        val version = parts[2]
        val headers = readHeaders(clientIn) ?: return

        if (method == "CONNECT") {
            val isSelfTestProbe = headers.any {
                it.first.equals("X-SoraGuard-SelfTest", ignoreCase = true) && it.second.trim() == "1"
            } && (clientSocket.inetAddress?.isLoopbackAddress == true)
            val (connectHost, _) = com.soraguard.app.data.DnsProviders.parseHostAndPort(target, 443)
            val (appName, pkgName) = resolveAppForClient(clientSocket, connectHost.lowercase())
            handleConnect(clientSocket, clientIn, clientOut, target, appName, pkgName, isSelfTestProbe)
        } else {
            val hostHeader = headers.firstOrNull { it.first.equals("Host", ignoreCase = true) }?.second
            val parsedHost = FilterEngine.extractHostTolerant(target)
                ?: hostHeader?.let { com.soraguard.app.data.DnsProviders.parseHostAndPort(it, 80).first }
            val (appName, pkgName) = resolveAppForClient(clientSocket, parsedHost?.lowercase()?.trim())
            handlePlainHttp(clientSocket, clientIn, clientOut, method, target, version, headers, appName, pkgName)
        }
    }

    private class UpstreamConnection(
        val socket: Socket,
        val input: BufferedInputStream,
        val output: OutputStream
    ) {
        fun isAlive(): Boolean = !socket.isClosed && socket.isConnected && !socket.isInputShutdown && !socket.isOutputShutdown
        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    private class UpstreamHolder(var conn: UpstreamConnection? = null) {
        fun closeAndClear() {
            conn?.closeQuietly()
            conn = null
        }
    }

    private fun handleConnect(
        clientSocket: Socket,
        clientIn: BufferedInputStream,
        clientOut: OutputStream,
        authority: String,
        appName: String?,
        pkgName: String?,
        isSelfTestProbe: Boolean = false
    ) {
        val (parsedHost, port) = com.soraguard.app.data.DnsProviders.parseHostAndPort(authority, 443)
        val host = parsedHost.lowercase().trim()
        if (host.isEmpty() || isSelfLoop(host, port)) {
            clientOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            clientOut.flush()
            return
        }
        val settings = settingsProvider()
        val paused = isPausedProvider()

        // Enforce Per-App Firewall on HTTPS Proxy connections (unless VPN is paused)
        if (!paused && !isSelfTestProbe && pkgName != null && pkgName in settings.blockedApps) {
            clientOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            clientOut.flush()
            logBus.record(
                domain = host,
                detail = com.soraguard.app.util.tr("App-Firewall blockiert (CONNECT $host:$port)", "App Firewall blocked (CONNECT $host:$port)"),
                protocol = TrafficProtocol.HTTPS,
                action = TrafficAction.BLOCKED_FIREWALL,
                filterName = com.soraguard.app.util.tr("App-Firewall", "App Firewall"),
                matchedRule = pkgName,
                appName = appName,
                packageName = pkgName,
                fullUrl = "https://$host:$port",
                httpMethod = "CONNECT",
                httpStatus = "403 Forbidden",
                resourceType = com.soraguard.app.util.tr("TLS-Verbindung", "TLS Connection"),
                upstreamServer = "Proxy :$activePort",
                tlsMode = com.soraguard.app.util.tr("Durch App-Firewall blockiert", "Blocked by App Firewall")
            )
            return
        }

        val decision = if (paused) {
            com.soraguard.app.filter.FilterDecision(false)
        } else {
            filterEngine.checkDomain(host)
        }
        if (decision.blocked) {
            clientOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            clientOut.flush()
            if (!isSelfTestProbe) {
                logBus.record(
                    domain = host,
                    detail = com.soraguard.app.util.tr("CONNECT $host:$port blockiert", "CONNECT $host:$port blocked"),
                    protocol = TrafficProtocol.HTTPS,
                    action = TrafficAction.BLOCKED_HTTPS,
                    filterName = decision.filterName,
                    matchedRule = decision.matchedRule,
                    appName = appName,
                    packageName = pkgName,
                    fullUrl = "https://$host:$port",
                    httpMethod = "CONNECT",
                    httpStatus = "403 Forbidden",
                    resourceType = com.soraguard.app.util.tr("TLS-Verbindung", "TLS Connection"),
                    upstreamServer = "Proxy :$activePort",
                    tlsMode = com.soraguard.app.util.tr("Vor Verbindungsaufbau blockiert", "Blocked before connection")
                )
            }
            return
        }

        val excluded = isHostExcludedFromMitm(host, settings)
        val rawConnectType = SiteContextClassifier.classifyRequest(host, "/")
        val connectSiteType = if (!paused && isAutoProtectEnabled(rawConnectType, settings)) {
            rawConnectType
        } else {
            AutoProtectedSiteType.NONE
        }
        if (!isSelfTestProbe && connectSiteType != AutoProtectedSiteType.NONE) {
            AutoProtectedSitesRegistry.record(
                rawHost = host,
                type = connectSiteType,
                actionDetail = SiteContextClassifier.localizedActionDetail(connectSiteType, SiteProtectStage.CONNECT),
                appName = appName,
                packageName = pkgName
            )
        }
        val caTrusted = settings.httpsMitmEnabled && isCaTrustedCached()
        val shouldMitm = !paused &&
            settings.httpsMitmEnabled &&
            port == 443 &&
            caTrusted &&
            !excluded &&
            connectSiteType == AutoProtectedSiteType.NONE

        if (!shouldMitm) {
            val startNs = System.nanoTime()
            val upstream = openProtectedSocket(host, port) ?: run {
                clientOut.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                clientOut.flush()
                return
            }
            val connectMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0)
            val reason = when {
                paused -> com.soraguard.app.util.tr("Passthrough (Pausiert)", "Passthrough (Paused)")
                !settings.httpsMitmEnabled -> com.soraguard.app.util.tr("Passthrough (HTTPS-Tiefenfilter aus)", "Passthrough (HTTPS deep filter off)")
                !caManager.isCaGenerated -> com.soraguard.app.util.tr("Passthrough (keine lokale CA)", "Passthrough (no local CA)")
                !caTrusted -> com.soraguard.app.util.tr("Passthrough (CA noch nicht im System installiert)", "Passthrough (CA not installed in system yet)")
                host in sessionAutoBypass -> com.soraguard.app.util.tr("Passthrough (Auto-Bypass nach Certificate Pinning)", "Passthrough (Auto-bypass after Certificate Pinning)")
                connectSiteType != AutoProtectedSiteType.NONE ->
                    com.soraguard.app.util.tr("Passthrough (Auto-Schutz: ${SiteContextClassifier.localizedLabel(connectSiteType)})", "Passthrough (Auto-protect: ${SiteContextClassifier.localizedLabel(connectSiteType)})")
                excluded -> com.soraguard.app.util.tr("Passthrough (HTTPS-Ausnahmeliste)", "Passthrough (HTTPS exclusion list)")
                else -> "Passthrough (Port $port)"
            }
            activeSockets.add(upstream)
            try {
                upstream.use { up ->
                    // Long idle timeout (5 min) + TCP keepalive keeps messengers/push alive while
                    // guaranteeing dead sockets after Wi-Fi/5G drops are reaped cleanly.
                    runCatching {
                        clientSocket.soTimeout = PASSTHROUGH_IDLE_TIMEOUT_MS
                        clientSocket.keepAlive = true
                        up.soTimeout = PASSTHROUGH_IDLE_TIMEOUT_MS
                        up.keepAlive = true
                    }
                    clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    clientOut.flush()
                    logBus.record(
                        domain = host,
                        detail = reason,
                        protocol = TrafficProtocol.HTTPS,
                        action = TrafficAction.ALLOWED,
                        appName = appName,
                        packageName = pkgName,
                        latencyMs = connectMs,
                        fullUrl = "https://$host:$port",
                        httpMethod = "CONNECT",
                        httpStatus = "200 Tunnel",
                        resourceType = com.soraguard.app.util.tr("TLS-Tunnel", "TLS Tunnel"),
                        upstreamServer = com.soraguard.app.util.tr("Direkt ($host:$port)", "Direct ($host:$port)"),
                        tlsMode = reason
                    )
                    relayBidirectional(
                        clientSocket = clientSocket,
                        clientIn = clientIn,
                        clientOut = clientOut,
                        upstreamSocket = up,
                        upstreamIn = up.getInputStream(),
                        upstreamOut = up.getOutputStream()
                    )
                }
            } finally {
                activeSockets.remove(upstream)
            }
            return
        }

        // MITM HTTPS filtering path
        clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
        clientOut.flush()

        var createdClientSsl: SSLSocket? = null
        val clientSsl: SSLSocket = try {
            val sslCtx = caManager.getOrCreateSslContextForHost(host)
            val s = sslCtx.socketFactory.createSocket(clientSocket, host, port, true) as SSLSocket
            createdClientSsl = s
            s.useClientMode = false
            s.soTimeout = MITM_IDLE_TIMEOUT_MS
            s.startHandshake()
            s
        } catch (e: SSLException) {
            runCatching { createdClientSsl?.close() }
            val isPinningOrHandshake = e is javax.net.ssl.SSLHandshakeException ||
                e is javax.net.ssl.SSLProtocolException ||
                e is javax.net.ssl.SSLPeerUnverifiedException
            if (isPinningOrHandshake && settings.autoBypassPinnedHttps) {
                if (sessionAutoBypass.size >= 256) sessionAutoBypass.clear()
                sessionAutoBypass.add(host)
                onAutoBypassDomain(host)
            }
            return
        } catch (_: Exception) {
            runCatching { createdClientSsl?.close() }
            return
        }

        val upstreamHolder = UpstreamHolder()
        try {
            clientSsl.use { tlsClient ->
                val tlsIn = BufferedInputStream(tlsClient.getInputStream(), 16_384)
                val tlsOut = tlsClient.getOutputStream()

                // Support HTTP/1.1 keep-alive on BOTH client and upstream sides
                var requestCount = 0
                while (isRunning && requestCount < 128) {
                    val reqLine = readAsciiLine(tlsIn) ?: break
                    if (reqLine.isEmpty()) continue
                    val reqParts = reqLine.split(' ')
                    if (reqParts.size < 3) break
                    val method = reqParts[0].uppercase()
                    val path = reqParts[1]
                    val version = reqParts[2]
                    val reqHeaders = readHeaders(tlsIn) ?: break
                    requestCount++

                    val clientWantsClose = reqHeaders.any {
                        it.first.equals("Connection", true) && it.second.contains("close", true)
                    }
                    val fullUrl = "https://$host$path"
                    val keepAlivePossible = processFilteredHttpTransaction(
                        isHttps = true,
                        host = host,
                        port = port,
                        method = method,
                        originalPath = path,
                        fullUrl = fullUrl,
                        version = version,
                        headers = reqHeaders,
                        clientSocket = tlsClient,
                        clientIn = tlsIn,
                        clientOut = tlsOut,
                        settings = settingsProvider(),
                        allowClientKeepAlive = !clientWantsClose,
                        upstreamHolder = upstreamHolder,
                        appName = appName,
                        pkgName = pkgName,
                        hostWhitelisted = decision.whitelisted
                    )
                    if (!keepAlivePossible || clientWantsClose) break
                }
            }
        } finally {
            upstreamHolder.conn?.socket?.let { activeSockets.remove(it) }
            upstreamHolder.closeAndClear()
        }
    }

    private fun handlePlainHttp(
        clientSocket: Socket,
        clientIn: BufferedInputStream,
        clientOut: OutputStream,
        method: String,
        target: String,
        version: String,
        headers: MutableList<Pair<String, String>>,
        appName: String?,
        pkgName: String?
    ) {
        val settings = settingsProvider()
        val paused = isPausedProvider()
        val hostHeader = headers.firstOrNull { it.first.equals("Host", ignoreCase = true) }?.second
        val parsedUri = runCatching { java.net.URI(target) }.getOrNull()
        val parsedHeader = hostHeader?.let { com.soraguard.app.data.DnsProviders.parseHostAndPort(it, 80) }
        val host = (FilterEngine.extractHostTolerant(target) ?: parsedHeader?.first)
            ?.lowercase()?.trim() ?: return
        val port = parsedUri?.port?.takeIf { it > 0 } ?: parsedHeader?.second ?: 80
        if (host.isEmpty() || isSelfLoop(host, port)) {
            clientOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            clientOut.flush()
            return
        }
        val path = extractRequestPathTolerant(target)
        val fullUrl = "http://$host$path"

        if (!paused && pkgName != null && pkgName in settings.blockedApps) {
            clientOut.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            clientOut.flush()
            logBus.record(
                domain = host,
                detail = com.soraguard.app.util.tr("App-Firewall blockiert ($method $path)", "App Firewall blocked ($method $path)").take(120),
                protocol = TrafficProtocol.HTTP,
                action = TrafficAction.BLOCKED_FIREWALL,
                filterName = com.soraguard.app.util.tr("App-Firewall", "App Firewall"),
                matchedRule = pkgName,
                appName = appName,
                packageName = pkgName,
                fullUrl = fullUrl,
                httpMethod = method,
                httpStatus = "403 Forbidden",
                upstreamServer = "Proxy :$activePort"
            )
            return
        }

        val holder = UpstreamHolder()
        try {
            processFilteredHttpTransaction(
                isHttps = false,
                host = host,
                port = port,
                method = method,
                originalPath = path,
                fullUrl = fullUrl,
                version = version,
                headers = headers,
                clientSocket = clientSocket,
                clientIn = clientIn,
                clientOut = clientOut,
                settings = settings,
                allowClientKeepAlive = false,
                upstreamHolder = holder,
                appName = appName,
                pkgName = pkgName,
                hostWhitelisted = false
            )
        } finally {
            holder.conn?.socket?.let { activeSockets.remove(it) }
            holder.closeAndClear()
        }
    }

    private fun extractRequestPathTolerant(target: String): String {
        val schemeIdx = target.indexOf("://")
        if (schemeIdx < 0) return if (target.startsWith("/")) target else "/$target"
        val afterScheme = target.substring(schemeIdx + 3)
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx >= 0) return afterScheme.substring(slashIdx)
        val qIdx = afterScheme.indexOf('?')
        return if (qIdx >= 0) "/" + afterScheme.substring(qIdx) else "/"
    }

    private fun openUpstreamConnection(isHttps: Boolean, host: String, port: Int): UpstreamConnection? {
        val rawUpstream = openProtectedSocket(host, port) ?: return null
        val sock: Socket = if (isHttps) {
            var createdUpSsl: SSLSocket? = null
            try {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(rawUpstream, host, port, true) as SSLSocket
                createdUpSsl = ssl
                val params = ssl.sslParameters
                if (!com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral(host)) {
                    runCatching { params.serverNames = listOf(SNIHostName(host)) }
                }
                params.endpointIdentificationAlgorithm = "HTTPS"
                ssl.sslParameters = params
                ssl.soTimeout = MITM_IDLE_TIMEOUT_MS
                ssl.startHandshake()
                ssl
            } catch (_: Exception) {
                runCatching { createdUpSsl?.close() }
                runCatching { rawUpstream.close() }
                return null
            }
        } else {
            rawUpstream
        }
        return try {
            val input = BufferedInputStream(sock.getInputStream(), 16_384)
            val output = sock.getOutputStream()
            activeSockets.add(sock)
            UpstreamConnection(socket = sock, input = input, output = output)
        } catch (_: Exception) {
            runCatching { sock.close() }
            null
        }
    }

    /**
     * Processes one HTTP/1.1 request/response transaction.
     * Reuses the upstream TLS/TCP socket across keep-alive requests on the same host tunnel.
     * Returns true if the client connection remains cleanly framed for keep-alive reuse.
     */
    private fun processFilteredHttpTransaction(
        isHttps: Boolean,
        host: String,
        port: Int,
        method: String,
        originalPath: String,
        fullUrl: String,
        version: String,
        headers: MutableList<Pair<String, String>>,
        clientSocket: Socket?,
        clientIn: BufferedInputStream,
        clientOut: OutputStream,
        settings: SoraGuardSettings,
        allowClientKeepAlive: Boolean,
        upstreamHolder: UpstreamHolder,
        appName: String?,
        pkgName: String?,
        hostWhitelisted: Boolean = false
    ): Boolean {
        val startNs = System.nanoTime()
        val proto = if (isHttps) TrafficProtocol.HTTPS else TrafficProtocol.HTTP
        val tlsModeLabel = if (isHttps) {
            com.soraguard.app.util.tr("HTTPS-Tiefenfilter (MITM aktiv)", "HTTPS Deep Filter (MITM active)")
        } else {
            com.soraguard.app.util.tr("HTTP unverschlüsselt", "HTTP unencrypted")
        }
        val refererHeader = headers.firstOrNull { it.first.equals("Referer", true) }?.second
        val secFetchDest = headers.firstOrNull { it.first.equals("Sec-Fetch-Dest", true) }?.second
        val isUpgrade = headers.any { it.first.equals("Upgrade", true) }
        val resTypeLabel = friendlyResourceType(secFetchDest, originalPath)

        val reqTransferEnc = headers.firstOrNull { it.first.equals("Transfer-Encoding", true) }?.second.orEmpty()
        val reqContentLen = headers.firstOrNull { it.first.equals("Content-Length", true) }
            ?.second?.trim()?.toLongOrNull() ?: 0L

        val paused = isPausedProvider()

        // 1. Scoped URL & Domain Rule Check (never block CORS preflight OPTIONS or while paused)
        val decision = if (paused || method == "OPTIONS" || hostWhitelisted) {
            com.soraguard.app.filter.FilterDecision(false, whitelisted = hostWhitelisted)
        } else {
            filterEngine.checkUrl(
                url = fullUrl,
                hostHeader = host,
                refererHeader = refererHeader,
                secFetchDest = secFetchDest,
                skipDomainCheck = isHttps
            )
        }
        if (decision.blocked) {
            val canDrain = reqContentLen in 1L..MAX_BLOCKED_DRAIN_BYTES && !reqTransferEnc.contains("chunked", true)
            if (canDrain) drainExact(clientIn, reqContentLen)
            val keepAliveAfterBlock = allowClientKeepAlive &&
                !reqTransferEnc.contains("chunked", true) &&
                (reqContentLen == 0L || canDrain)
            val connHdr = if (keepAliveAfterBlock) "keep-alive" else "close"
            val resp = "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nX-Blocked-By: SoraGuard\r\nConnection: $connHdr\r\n\r\n"
            clientOut.write(resp.toByteArray())
            clientOut.flush()
            logBus.record(
                domain = host,
                detail = "$method $originalPath".take(120),
                protocol = proto,
                action = TrafficAction.BLOCKED_HTTPS,
                filterName = decision.filterName,
                matchedRule = decision.matchedRule,
                appName = appName,
                packageName = pkgName,
                latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0),
                fullUrl = fullUrl,
                httpMethod = method,
                httpStatus = com.soraguard.app.util.tr("204 Blockiert", "204 Blocked"),
                resourceType = resTypeLabel,
                upstreamServer = com.soraguard.app.util.tr("Lokal blockiert (Proxy :$activePort)", "Blocked locally (Proxy :$activePort)"),
                tlsMode = tlsModeLabel,
                referer = refererHeader
            )
            return keepAliveAfterBlock
        }

        // 2. Stealth: URL Tracking Parameter Stripping ($removeparam)
        val rawReqType = SiteContextClassifier.classifyRequest(host, originalPath)
        val reqSiteType = if (!paused && isAutoProtectEnabled(rawReqType, settings)) {
            rawReqType
        } else {
            AutoProtectedSiteType.NONE
        }
        if (reqSiteType != AutoProtectedSiteType.NONE) {
            AutoProtectedSitesRegistry.record(
                rawHost = host,
                type = reqSiteType,
                actionDetail = SiteContextClassifier.localizedActionDetail(reqSiteType, SiteProtectStage.REQUEST),
                appName = appName,
                packageName = pkgName
            )
        }
        var effectivePath = originalPath
        var strippedParams: List<String> = emptyList()
        val stealthNotes = mutableListOf<String>()
        if (!paused &&
            settings.stealthRemoveTrackingParams &&
            (method == "GET" || method == "HEAD") &&
            originalPath.contains('?') &&
            reqSiteType == AutoProtectedSiteType.NONE
        ) {
            val (cleanedUrl, removed) = filterEngine.stripTrackingParams(fullUrl)
            if (removed.isNotEmpty()) {
                strippedParams = removed
                val schemePrefix = if (isHttps) "https://$host" else "http://$host"
                effectivePath = cleanedUrl.removePrefix(schemePrefix).ifEmpty { "/" }
                stealthNotes.add(com.soraguard.app.util.tr("URL-Parameter entfernt: ${removed.joinToString(", ")}", "URL params stripped: ${removed.joinToString(", ")}"))
                logBus.record(
                    domain = host,
                    detail = com.soraguard.app.util.tr("Parameter entfernt: ${removed.joinToString(", ")}", "Params stripped: ${removed.joinToString(", ")}"),
                    protocol = proto,
                    action = TrafficAction.MODIFIED_PARAMS,
                    filterName = "Stealth / URL-Tracking",
                    appName = appName,
                    packageName = pkgName,
                    latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0),
                    fullUrl = fullUrl,
                    httpMethod = method,
                    resourceType = resTypeLabel,
                    upstreamServer = "Proxy :$activePort",
                    tlsMode = tlsModeLabel,
                    referer = refererHeader,
                    strippedParams = removed,
                    stealthNotes = stealthNotes.toList()
                )
            }
        }

        // 3. Stealth Mode Header Hardening (respect paused state & never corrupt identity/Brotli on non-HTML requests)
        val acceptHeader = headers.firstOrNull { it.first.equals("Accept", ignoreCase = true) }?.second.orEmpty()
        val isLikelyHtmlDocument = secFetchDest.equals("document", true) ||
            acceptHeader.contains("text/html", ignoreCase = true)
        val wantUpstreamKeepAlive = !isUpgrade && allowClientKeepAlive
        val outHeaders = mutableListOf<Pair<String, String>>()
        for ((k, v) in headers) {
            val kl = k.lowercase()
            if (kl == "proxy-connection" || kl == "proxy-authorization") continue
            if (kl == "connection" && !isUpgrade) continue
            if (!paused && kl == "x-client-data" && settings.stealthStripXClientData) {
                stealthNotes.add(com.soraguard.app.util.tr("X-Client-Data entfernt", "X-Client-Data stripped"))
                continue
            }
            if (!paused && kl == "accept-encoding" && isLikelyHtmlDocument && v.contains("gzip", ignoreCase = true)) {
                outHeaders.add("Accept-Encoding" to "gzip, identity")
                continue
            }
            if (!paused && reqSiteType == AutoProtectedSiteType.NONE && kl == "referer" && settings.stealthHideReferer) {
                val refHost = FilterEngine.extractHostTolerant(v)
                val refScheme = v.substringBefore("://", "").lowercase().takeIf { it == "http" || it == "https" }
                if (refHost != null && !FilterEngine.areSameSite(refHost, host)) {
                    if (refScheme != null) {
                        outHeaders.add("Referer" to "$refScheme://$refHost/")
                        stealthNotes.add(com.soraguard.app.util.tr("Cross-Origin Referer gekürzt", "Cross-origin Referer trimmed"))
                    }
                    continue
                }
            }
            outHeaders.add(k to v)
        }
        if (!paused && settings.stealthSendDntGpc) {
            if (outHeaders.none { it.first.equals("DNT", true) }) outHeaders.add("DNT" to "1")
            if (outHeaders.none { it.first.equals("Sec-GPC", true) }) outHeaders.add("Sec-GPC" to "1")
            stealthNotes.add("DNT: 1 & Sec-GPC: 1")
        }
        if (!isUpgrade) {
            outHeaders.add("Connection" to if (wantUpstreamKeepAlive) "keep-alive" else "close")
        }

        val reqHeadBytes = buildString {
            append(method).append(' ').append(effectivePath).append(' ').append(version).append("\r\n")
            for ((k, v) in outHeaders) {
                append(k).append(": ").append(v).append("\r\n")
            }
            append("\r\n")
        }.toByteArray(Charsets.ISO_8859_1)

        // 4. Send request on pooled upstream TLS socket (with transparent 1x retry if idle socket closed)
        val hasReqBody = reqTransferEnc.contains("chunked", true) || reqContentLen > 0L
        val canRetryReused = !hasReqBody && (method == "GET" || method == "HEAD" || method == "OPTIONS")

        var upConn: UpstreamConnection? = null
        var statusLine: String? = null
        var respHeaders: MutableList<Pair<String, String>> = mutableListOf()
        var statusCode = 200

        for (attempt in 0..1) {
            val reused = attempt == 0 && upstreamHolder.conn?.isAlive() == true
            val current = if (reused) {
                upstreamHolder.conn!!
            } else {
                upstreamHolder.conn?.socket?.let { activeSockets.remove(it) }
                upstreamHolder.closeAndClear()
                openUpstreamConnection(isHttps, host, port)?.also { upstreamHolder.conn = it }
            }

            if (current == null) {
                clientOut.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                clientOut.flush()
                return false
            }

            val sendResult = runCatching {
                current.output.write(reqHeadBytes)
                if (reqTransferEnc.contains("chunked", true)) {
                    if (!relayChunkedStream(clientIn, current.output).completed) return@runCatching false
                } else if (reqContentLen > 0L) {
                    if (!copyExact(clientIn, current.output, reqContentLen).completed) return@runCatching false
                }
                current.output.flush()

                var sl = readAsciiLine(current.input) ?: return@runCatching false
                var rh = readHeaders(current.input) ?: return@runCatching false
                var sc = parseStatusCode(sl)
                while (sc in 100..199 && sc != 101) {
                    sl = readAsciiLine(current.input) ?: return@runCatching false
                    rh = readHeaders(current.input) ?: return@runCatching false
                    sc = parseStatusCode(sl)
                }
                statusLine = sl
                respHeaders = rh
                statusCode = sc
                true
            }.getOrDefault(false)

            if (sendResult) {
                upConn = current
                break
            }

            // Failed reading from upstream; close it and retry once if it was a stale pooled socket
            activeSockets.remove(current.socket)
            upstreamHolder.closeAndClear()
            if (!(reused && canRetryReused)) {
                runCatching {
                    clientOut.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    clientOut.flush()
                }
                return false
            }
        }

        val activeUp = upConn ?: return false
        val finalStatusLine = statusLine ?: return false
        val upIn = activeUp.input
        val upOut = activeUp.output

        // WebSocket / Protocol upgrade (101 Switching Protocols)
        if (statusCode == 101) {
            upstreamHolder.conn = null
            try {
                runCatching {
                    activeUp.socket.soTimeout = PASSTHROUGH_IDLE_TIMEOUT_MS
                    activeUp.socket.keepAlive = true
                    clientSocket?.soTimeout = PASSTHROUGH_IDLE_TIMEOUT_MS
                    clientSocket?.keepAlive = true
                }
                writeResponseHeaders(clientOut, finalStatusLine, respHeaders, forceConnectionHeader = null)
                clientOut.flush()
                if (clientSocket != null) {
                    relayBidirectional(clientSocket, clientIn, clientOut, activeUp.socket, upIn, upOut)
                }
            } finally {
                activeSockets.remove(activeUp.socket)
                activeUp.closeQuietly()
            }
            return false
        }

        val contentType = respHeaders.firstOrNull { it.first.equals("Content-Type", true) }
            ?.second?.lowercase().orEmpty()
        val contentEncoding = respHeaders.firstOrNull { it.first.equals("Content-Encoding", true) }
            ?.second?.lowercase().orEmpty()
        val transferEncoding = respHeaders.firstOrNull { it.first.equals("Transfer-Encoding", true) }
            ?.second?.lowercase().orEmpty()
        val contentLength = respHeaders.firstOrNull { it.first.equals("Content-Length", true) }
            ?.second?.trim()?.toLongOrNull()
        val upstreamWantsClose = respHeaders.any {
            it.first.equals("Connection", true) && it.second.contains("close", true)
        }

        val noBody = method == "HEAD" || statusCode == 204 || statusCode == 304 || statusCode in 100..199
        val isChunked = transferEncoding.contains("chunked")
        val hasExactFraming = noBody || isChunked || contentLength != null
        val isDocumentFetch = secFetchDest.equals("document", true) || secFetchDest == null
        val isHtml = !noBody && isDocumentFetch && contentType.contains("text/html") && statusCode == 200
        val cssResult = if (!paused && isHtml && reqSiteType == AutoProtectedSiteType.NONE) {
            filterEngine.buildCosmeticCss(host)
        } else {
            null
        }
        val shortMime = contentType.substringBefore(';').trim().ifEmpty { null }
        val htmlCharset = extractCharset(contentType)
        val statusSummary = finalStatusLine.substringAfter(' ').trim().ifEmpty { statusCode.toString() }

        val canInspectHtml = cssResult != null &&
            (contentEncoding.isEmpty() || contentEncoding.contains("gzip") || contentEncoding.contains("deflate")) &&
            (contentLength == null || contentLength <= MAX_HTML_INSPECT_BYTES)

        fun finalizeUpstream(streamCleanlyFramed: Boolean) {
            if (!wantUpstreamKeepAlive || upstreamWantsClose || !streamCleanlyFramed) {
                activeSockets.remove(activeUp.socket)
                upstreamHolder.closeAndClear()
            }
        }

        if (canInspectHtml && htmlInspectSemaphore.tryAcquire()) {
            try {
                val rawBody = if (isChunked) {
                    readChunkedBody(upIn, MAX_HTML_INSPECT_BYTES)
                } else {
                    readBoundedBody(upIn, contentLength, MAX_HTML_INSPECT_BYTES)
                }

                if (rawBody == null) {
                    finalizeUpstream(false)
                    return false
                }

                if (!rawBody.truncated) {
                    val decodedBytes = when {
                        contentEncoding.contains("gzip") -> decompressBounded(rawBody.decodedBytes, isGzip = true)
                        contentEncoding.contains("deflate") -> decompressBounded(rawBody.decodedBytes, isGzip = false)
                        else -> rawBody.decodedBytes
                    }

                    if (decodedBytes != null) {
                        finalizeUpstream(hasExactFraming)
                        val html = String(decodedBytes, htmlCharset)
                        val isFullHtmlDoc = html.contains("</head>", ignoreCase = true) ||
                            html.contains("<html", ignoreCase = true)
                        val rawHtmlType = if (isFullHtmlDoc) {
                            SiteContextClassifier.classifyHtml(host, originalPath, html)
                        } else {
                            AutoProtectedSiteType.NONE
                        }
                        val detectedPageType = if (isAutoProtectEnabled(rawHtmlType, settings)) {
                            rawHtmlType
                        } else {
                            AutoProtectedSiteType.NONE
                        }
                        if (isFullHtmlDoc && detectedPageType == AutoProtectedSiteType.NONE) {
                            val injected = injectCosmeticCss(html, cssResult.css)
                            val outBytes = injected.toByteArray(htmlCharset)
                            writeRewrittenHtmlResponse(clientOut, finalStatusLine, respHeaders, outBytes, allowClientKeepAlive)

                            logBus.record(
                                domain = host,
                                detail = com.soraguard.app.util.tr("$statusCode · ${cssResult.selectorCount} Kosmetik-CSS-Regeln injiziert", "$statusCode · ${cssResult.selectorCount} cosmetic CSS rules injected"),
                                protocol = proto,
                                action = TrafficAction.MODIFIED_COSMETIC,
                                filterName = com.soraguard.app.util.tr("AdGuard Kosmetikfilter", "AdGuard Cosmetic Filter"),
                                appName = appName,
                                packageName = pkgName,
                                latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0),
                                fullUrl = fullUrl,
                                httpMethod = method,
                                httpStatus = statusSummary,
                                contentType = shortMime,
                                resourceType = com.soraguard.app.util.tr("HTML-Dokument", "HTML Document"),
                                responseSizeBytes = outBytes.size.toLong(),
                                upstreamServer = "$host:$port",
                                tlsMode = tlsModeLabel,
                                referer = refererHeader,
                                strippedParams = strippedParams,
                                cosmeticRuleCount = cssResult.selectorCount,
                                stealthNotes = stealthNotes.toList()
                            )
                            return allowClientKeepAlive
                        } else {
                            if (detectedPageType != AutoProtectedSiteType.NONE) {
                                AutoProtectedSitesRegistry.record(
                                    rawHost = host,
                                    type = detectedPageType,
                                    actionDetail = SiteContextClassifier.localizedActionDetail(detectedPageType, SiteProtectStage.HTML_INSPECT),
                                    appName = appName,
                                    packageName = pkgName
                                )
                                val autoLabel = SiteContextClassifier.localizedLabel(detectedPageType)
                                logBus.record(
                                    domain = host,
                                    detail = com.soraguard.app.util.tr("Automatisch geschützt · $autoLabel", "Auto-protected · $autoLabel"),
                                    protocol = proto,
                                    action = TrafficAction.ALLOWED,
                                    filterName = com.soraguard.app.util.tr("Auto-Schutz ($autoLabel)", "Auto-Protect ($autoLabel)"),
                                    appName = appName,
                                    packageName = pkgName,
                                    latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0),
                                    fullUrl = fullUrl,
                                    httpMethod = method,
                                    httpStatus = statusSummary,
                                    contentType = shortMime,
                                    resourceType = com.soraguard.app.util.tr("HTML-Dokument", "HTML Document"),
                                    responseSizeBytes = decodedBytes.size.toLong(),
                                    upstreamServer = "$host:$port",
                                    tlsMode = com.soraguard.app.util.tr("Automatischer Seitenschutz ($autoLabel)", "Automatic Site Protection ($autoLabel)"),
                                    referer = refererHeader,
                                    strippedParams = strippedParams,
                                    stealthNotes = stealthNotes.toList()
                                )
                            }
                            writeRewrittenHtmlResponse(clientOut, finalStatusLine, respHeaders, decodedBytes, allowClientKeepAlive)
                            return allowClientKeepAlive
                        }
                    } else {
                        // Decompression exceeded cap or failed: forward original wire bytes cleanly without re-reading drained upIn
                        finalizeUpstream(hasExactFraming)
                        writeResponseHeaders(clientOut, finalStatusLine, respHeaders, forceConnectionHeader = "close")
                        clientOut.write(rawBody.rawWireBytes)
                        clientOut.flush()
                        return false
                    }
                } else {
                    // Body exceeded inspection limit: forward already-buffered bytes + exact remainder without 20s hang
                    writeResponseHeaders(clientOut, finalStatusLine, respHeaders, forceConnectionHeader = "close")
                    clientOut.write(rawBody.rawWireBytes)
                    when {
                        isChunked -> {
                            if (rawBody.pendingChunkBytes > 0) {
                                copyExact(upIn, clientOut, rawBody.pendingChunkBytes.toLong())
                                readAsciiLine(upIn)
                                clientOut.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                            }
                            relayChunkedStream(upIn, clientOut)
                        }
                        contentLength != null -> {
                            val rem = (contentLength - rawBody.rawWireBytes.size).coerceAtLeast(0L)
                            if (rem > 0L) copyExact(upIn, clientOut, rem)
                        }
                        else -> copyUntilEof(upIn, clientOut)
                    }
                    clientOut.flush()
                    finalizeUpstream(false)
                    return false
                }
            } finally {
                htmlInspectSemaphore.release()
            }
        }

        // Stream response with EXACT HTTP/1.1 framing
        val canKeepAlive = allowClientKeepAlive && hasExactFraming
        val connHdr = if (canKeepAlive) "keep-alive" else "close"
        writeResponseHeaders(clientOut, finalStatusLine, respHeaders, forceConnectionHeader = connHdr)

        val streamResult: StreamCopyResult = when {
            noBody -> StreamCopyResult(0L, true)
            isChunked -> relayChunkedStream(upIn, clientOut)
            contentLength != null -> copyExact(upIn, clientOut, contentLength)
            else -> StreamCopyResult(copyUntilEof(upIn, clientOut), false)
        }
        clientOut.flush()
        val cleanlyFramed = hasExactFraming && streamResult.completed
        finalizeUpstream(cleanlyFramed)

        if (strippedParams.isEmpty()) {
            logBus.record(
                domain = host,
                detail = "$method $statusCode · ${shortMime ?: resTypeLabel}",
                protocol = proto,
                action = TrafficAction.ALLOWED,
                appName = appName,
                packageName = pkgName,
                latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(0),
                fullUrl = fullUrl,
                httpMethod = method,
                httpStatus = statusSummary,
                contentType = shortMime,
                resourceType = resTypeLabel,
                responseSizeBytes = streamResult.bytes,
                upstreamServer = "$host:$port",
                tlsMode = tlsModeLabel,
                referer = refererHeader,
                stealthNotes = stealthNotes.toList()
            )
        }
        return canKeepAlive && streamResult.completed
    }

    private fun writeResponseHeaders(
        out: OutputStream,
        statusLine: String,
        headers: List<Pair<String, String>>,
        forceConnectionHeader: String?
    ) {
        val sb = StringBuilder()
        sb.append(statusLine).append("\r\n")
        for ((k, v) in headers) {
            if (forceConnectionHeader != null && (k.equals("Connection", true) || k.equals("Keep-Alive", true))) {
                continue
            }
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        if (forceConnectionHeader != null) {
            sb.append("Connection: ").append(forceConnectionHeader).append("\r\n")
        }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun parseStatusCode(statusLine: String): Int {
        val parts = statusLine.split(' ')
        return parts.getOrNull(1)?.toIntOrNull() ?: 200
    }

    private fun injectCosmeticCss(html: String, css: String): String {
        val styleTag = "<style id=\"soraguard-cosmetic\">$css</style>"
        val insertIdx = html.indexOf("</head>", ignoreCase = true)
            .takeIf { it >= 0 }
            ?: html.indexOf("</body>", ignoreCase = true)
        val sb = StringBuilder(html.length + styleTag.length)
        if (insertIdx >= 0) {
            sb.append(html, 0, insertIdx)
            sb.append(styleTag)
            sb.append(html, insertIdx, html.length)
        } else {
            sb.append(html).append(styleTag)
        }
        return sb.toString()
    }

    private fun writeRewrittenHtmlResponse(
        out: OutputStream,
        statusLine: String,
        headers: List<Pair<String, String>>,
        bodyBytes: ByteArray,
        allowClientKeepAlive: Boolean
    ) {
        val connHdr = if (allowClientKeepAlive) "keep-alive" else "close"
        val head = buildString {
            append(statusLine).append("\r\n")
            for ((k, v) in headers) {
                val kl = k.lowercase()
                if (kl == "content-length" || kl == "content-encoding" ||
                    kl == "transfer-encoding" || kl == "connection" || kl == "keep-alive"
                ) continue
                append(k).append(": ").append(v).append("\r\n")
            }
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: ").append(connHdr).append("\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(bodyBytes)
        out.flush()
    }

    private fun decompressBounded(compressed: ByteArray, isGzip: Boolean): ByteArray? {
        fun readStreamCapped(stream: InputStream): ByteArray? = stream.use { inp ->
            val out = ByteArrayOutputStream(minOf(compressed.size * 2, 65_536))
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_DECOMPRESSED_HTML_BYTES) return null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        if (isGzip) {
            return runCatching { readStreamCapped(GZIPInputStream(ByteArrayInputStream(compressed))) }.getOrNull()
        }
        // Try standard zlib deflate first, then raw RFC 1951 deflate fallback
        return runCatching { readStreamCapped(InflaterInputStream(ByteArrayInputStream(compressed))) }.getOrNull()
            ?: runCatching {
                val inf = java.util.zip.Inflater(true)
                try {
                    readStreamCapped(InflaterInputStream(ByteArrayInputStream(compressed), inf))
                } finally {
                    inf.end()
                }
            }.getOrNull()
    }

    private fun isSelfLoop(host: String, port: Int): Boolean {
        if (port != activePort) return false
        return host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "0.0.0.0"
    }

    private fun isAutoProtectEnabled(type: AutoProtectedSiteType, settings: SoraGuardSettings): Boolean = when (type) {
        AutoProtectedSiteType.LOGIN -> settings.autoProtectLogin
        AutoProtectedSiteType.SHOP -> settings.autoProtectShop
        AutoProtectedSiteType.COOKIE_DIALOG -> settings.autoProtectCookieDialog
        AutoProtectedSiteType.NONE -> false
    }

    private fun isHostExcludedFromMitm(host: String, settings: SoraGuardSettings): Boolean {
        if (host in sessionAutoBypass) return true
        for (excl in settings.httpsExcludedDomains) {
            if (host == excl || host.endsWith(".$excl")) return true
        }
        return false
    }

    private fun extractCharset(contentType: String): java.nio.charset.Charset {
        val idx = contentType.indexOf("charset=", ignoreCase = true)
        if (idx < 0) return Charsets.UTF_8
        val raw = contentType.substring(idx + 8)
            .substringBefore(';')
            .trim()
            .trim('"', '\'')
        return runCatching { java.nio.charset.Charset.forName(raw) }.getOrDefault(Charsets.UTF_8)
    }

    private fun resolveHostCached(host: String): List<InetAddress> {
        val now = System.nanoTime() / 1_000_000L
        hostDnsCache[host]?.let { hit ->
            if (hit.expiresAtMs > now && hit.addresses.isNotEmpty()) return hit.addresses
        }
        // Prefer SoraGuard's encrypted DoH/DoT resolver so proxied HTTPS hostnames never leak to ISP UDP DNS;
        // fall back to system DNS only for private LAN domains or if upstream resolver returns empty.
        val isPrivateLan = host.endsWith(".local") || host.endsWith(".lan") ||
            host.endsWith(".fritz.box") || host.endsWith(".home.arpa") || !host.contains('.')
        val resolver = dnsResolveHost
        val encryptedIps = if (!isPrivateLan && resolver != null) {
            runCatching { resolver.invoke(host) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val all = encryptedIps.ifEmpty {
            runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList())
        }
        if (all.isEmpty()) return emptyList()
        // Prefer IPv4 first on dual-stack networks to avoid IPv6 path stalls, with automatic IPv6 fallback
        val ordered = all.sortedBy { if (it is Inet4Address) 0 else 1 }
        if (hostDnsCache.size >= 256) {
            hostDnsCache.entries.removeIf { it.value.expiresAtMs <= now }
            if (hostDnsCache.size >= 512) hostDnsCache.clear()
        }
        hostDnsCache[host] = CachedHostIps(ordered, now + DNS_CACHE_TTL_MS)
        return ordered
    }

    private fun openProtectedSocket(host: String, port: Int): Socket? {
        val candidates = resolveHostCached(host)
        if (candidates.isEmpty()) return null
        for (addr in candidates.take(4)) {
            if (port == activePort && (addr.isLoopbackAddress || addr.isAnyLocalAddress)) continue
            val s = Socket()
            try {
                s.tcpNoDelay = true
                protectSocket(s)
                s.connect(InetSocketAddress(addr, port), CONNECT_TIMEOUT_MS)
                s.soTimeout = MITM_IDLE_TIMEOUT_MS
                return s
            } catch (_: Exception) {
                runCatching { s.close() }
            }
        }
        return null
    }

    /**
     * Leak-free bidirectional socket relay.
     * When EITHER side reaches EOF or errors, propagates TCP FIN via shutdownOutput() and
     * guarantees the opposite blocking read wakes up within <= 500 ms so threads NEVER leak.
     */
    private fun relayBidirectional(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamSocket: Socket,
        upstreamIn: InputStream,
        upstreamOut: OutputStream
    ) {
        val clientReadDone = CountDownLatch(1)
        val upstreamReadDone = CountDownLatch(1)

        val reverseFuture = try {
            workerExecutor.submit {
                try {
                    val buf = ByteArray(16_384)
                    while (isRunning && !upstreamSocket.isClosed && !clientSocket.isClosed) {
                        val n = upstreamIn.read(buf)
                        if (n <= 0) break
                        clientOut.write(buf, 0, n)
                        clientOut.flush()
                    }
                } catch (_: Exception) {
                    // Closed or timed out
                } finally {
                    upstreamReadDone.countDown()
                    runCatching { clientSocket.shutdownOutput() }
                    // Give the local app up to 500ms to react to FIN; otherwise close to unblock clientIn.read()
                    if (!runCatching { clientReadDone.await(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                        runCatching { clientSocket.close() }
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            return
        }

        try {
            val buf = ByteArray(16_384)
            while (isRunning && !clientSocket.isClosed && !upstreamSocket.isClosed) {
                val n = clientIn.read(buf)
                if (n <= 0) break
                upstreamOut.write(buf, 0, n)
                upstreamOut.flush()
            }
        } catch (_: Exception) {
            // Closed or timed out
        } finally {
            clientReadDone.countDown()
            runCatching { upstreamSocket.shutdownOutput() }
            if (!runCatching { upstreamReadDone.await(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                runCatching { upstreamSocket.close() }
            }
            runCatching { upstreamSocket.close() }
            runCatching { clientSocket.close() }
            reverseFuture.cancel(true)
        }
    }

    private fun friendlyResourceType(secFetchDest: String?, path: String): String {
        return when (secFetchDest?.lowercase()?.trim()) {
            "document" -> com.soraguard.app.util.tr("HTML-Dokument", "HTML Document")
            "style" -> "Stylesheet (CSS)"
            "script", "worker" -> com.soraguard.app.util.tr("Skript (JS)", "Script (JS)")
            "image" -> com.soraguard.app.util.tr("Bild", "Image")
            "font" -> com.soraguard.app.util.tr("Schriftart", "Font")
            "iframe", "frame" -> com.soraguard.app.util.tr("Frame / Einbettung", "Frame / Embed")
            "empty" -> "API / XHR"
            "audio", "video" -> com.soraguard.app.util.tr("Medien", "Media")
            else -> {
                val p = path.lowercase().substringBefore('?')
                when {
                    p.endsWith(".css") -> "Stylesheet (CSS)"
                    p.endsWith(".js") || p.endsWith(".mjs") -> com.soraguard.app.util.tr("Skript (JS)", "Script (JS)")
                    p.endsWith(".png") || p.endsWith(".jpg") || p.endsWith(".webp") || p.endsWith(".svg") -> com.soraguard.app.util.tr("Bild", "Image")
                    p.endsWith(".woff2") || p.endsWith(".woff") || p.endsWith(".ttf") -> com.soraguard.app.util.tr("Schriftart", "Font")
                    p.endsWith(".json") -> "API / JSON"
                    else -> com.soraguard.app.util.tr("HTTP-Ressource", "HTTP Resource")
                }
            }
        }
    }

    private data class StreamCopyResult(val bytes: Long, val completed: Boolean)

    private fun relayChunkedStream(input: InputStream, output: OutputStream): StreamCopyResult {
        val buf = ByteArray(16_384)
        var total = 0L
        while (true) {
            val sizeLine = readAsciiLine(input) ?: return StreamCopyResult(total, false)
            output.write((sizeLine + "\r\n").toByteArray(Charsets.ISO_8859_1))
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16)
                ?: return StreamCopyResult(total, false)
            if (chunkSize < 0) return StreamCopyResult(total, false)
            if (chunkSize == 0) {
                while (true) {
                    val trailer = readAsciiLine(input) ?: return StreamCopyResult(total, false)
                    output.write((trailer + "\r\n").toByteArray(Charsets.ISO_8859_1))
                    if (trailer.isEmpty()) return StreamCopyResult(total, true)
                }
            }
            var rem = chunkSize
            while (rem > 0) {
                val n = input.read(buf, 0, minOf(buf.size, rem))
                if (n <= 0) return StreamCopyResult(total, false)
                output.write(buf, 0, n)
                rem -= n
                total += n
            }
            if (readAsciiLine(input) == null) return StreamCopyResult(total, false)
            output.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code && sb.length < 8192) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    private fun readHeaders(input: InputStream): MutableList<Pair<String, String>>? {
        val list = mutableListOf<Pair<String, String>>()
        var seen = 0
        while (true) {
            val line = readAsciiLine(input) ?: return null
            if (line.isEmpty()) return list
            seen++
            if (seen > MAX_HTTP_HEADERS_HARD_CAP) return null
            if (list.size < MAX_HTTP_HEADERS) {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    list.add(line.substring(0, colon).trim() to line.substring(colon + 1).trim())
                }
            }
        }
    }

    private fun copyExact(input: InputStream, output: OutputStream, totalBytes: Long): StreamCopyResult {
        val buf = ByteArray(16_384)
        var rem = totalBytes
        var copied = 0L
        while (rem > 0) {
            val toRead = minOf(buf.size.toLong(), rem).toInt()
            val n = input.read(buf, 0, toRead)
            if (n <= 0) return StreamCopyResult(copied, false)
            output.write(buf, 0, n)
            rem -= n
            copied += n
        }
        return StreamCopyResult(copied, true)
    }

    private fun drainExact(input: InputStream, totalBytes: Long) {
        val buf = ByteArray(8192)
        var rem = totalBytes
        while (rem > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun copyUntilEof(input: InputStream, output: OutputStream): Long {
        val buf = ByteArray(16_384)
        var copied = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            copied += n
        }
        return copied
    }

    private data class BoundedReadResult(
        val decodedBytes: ByteArray,
        val rawWireBytes: ByteArray,
        val truncated: Boolean,
        val pendingChunkBytes: Int = 0
    )

    private fun readBoundedBody(input: InputStream, expectedLength: Long?, maxBytes: Long): BoundedReadResult {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        var total = 0L
        while (true) {
            val maxRead = if (expectedLength != null) {
                minOf(buf.size.toLong(), expectedLength - total).toInt()
            } else {
                buf.size
            }
            if (maxRead <= 0) break
            val n = input.read(buf, 0, maxRead)
            if (n <= 0) break
            total += n
            out.write(buf, 0, n)
            if (total > maxBytes) {
                val arr = out.toByteArray()
                return BoundedReadResult(arr, arr, truncated = true)
            }
        }
        val arr = out.toByteArray()
        return BoundedReadResult(arr, arr, truncated = false)
    }

    private fun readChunkedBody(input: InputStream, maxBytes: Long): BoundedReadResult? {
        val decoded = ByteArrayOutputStream()
        val rawWire = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val sizeLine = readAsciiLine(input) ?: return null
            rawWire.write((sizeLine + "\r\n").toByteArray(Charsets.ISO_8859_1))
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: return null
            if (chunkSize < 0) return null
            if (chunkSize == 0) {
                while (true) {
                    val l = readAsciiLine(input) ?: break
                    rawWire.write((l + "\r\n").toByteArray(Charsets.ISO_8859_1))
                    if (l.isEmpty()) break
                }
                break
            }
            if (total + chunkSize > maxBytes) {
                return BoundedReadResult(
                    decodedBytes = decoded.toByteArray(),
                    rawWireBytes = rawWire.toByteArray(),
                    truncated = true,
                    pendingChunkBytes = chunkSize
                )
            }
            var rem = chunkSize
            while (rem > 0) {
                val n = input.read(buf, 0, minOf(buf.size, rem))
                if (n <= 0) return null
                decoded.write(buf, 0, n)
                rawWire.write(buf, 0, n)
                rem -= n
                total += n
            }
            readAsciiLine(input)
            rawWire.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        }
        return BoundedReadResult(decoded.toByteArray(), rawWire.toByteArray(), truncated = false)
    }

    companion object {
        private const val MAX_WORKER_THREADS = 384
        private const val MAX_WORKER_THREADS_LOW_RAM = 192
        private const val MAX_CONCURRENT_CLIENTS = 180
        private const val MAX_CONCURRENT_CLIENTS_LOW_RAM = 88
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val MITM_IDLE_TIMEOUT_MS = 20_000
        private const val PASSTHROUGH_IDLE_TIMEOUT_MS = 300_000
        private const val DNS_CACHE_TTL_MS = 60_000L
        private const val CA_TRUST_CACHE_TTL_MS = 30_000L
        private const val MAX_HTML_INSPECT_BYTES = 1L * 1024L * 1024L
        private const val MAX_DECOMPRESSED_HTML_BYTES = 2L * 1024L * 1024L
        private const val MAX_BLOCKED_DRAIN_BYTES = 65_536L
        private const val MAX_HTTP_HEADERS = 128
        private const val MAX_HTTP_HEADERS_HARD_CAP = 512
    }
}
