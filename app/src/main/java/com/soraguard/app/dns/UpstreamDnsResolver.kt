package com.soraguard.app.dns

import android.util.LruCache
import com.soraguard.app.data.DnsProtocol
import com.soraguard.app.data.DnsProvider
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class UpstreamDnsResolver(
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (DatagramSocket) -> Boolean
) {
    private data class CachedEntry(
        val responseBytes: ByteArray,
        val expiresAtMs: Long,
        val usedEncrypted: Boolean
    )

    private data class PooledDotConnection(
        val endpointKey: String,
        val rawSocket: Socket,
        val sslSocket: SSLSocket,
        val input: DataInputStream,
        val output: DataOutputStream,
        var lastUsedMs: Long
    ) {
        fun isAlive(nowMs: Long): Boolean {
            if (nowMs - lastUsedMs > DOT_IDLE_TTL_MS) return false
            return !sslSocket.isClosed && sslSocket.isConnected && !rawSocket.isClosed
        }

        fun closeQuietly() {
            runCatching { sslSocket.close() }
            runCatching { rawSocket.close() }
        }
    }

    private val cache = LruCache<String, CachedEntry>(4096)
    private val dotPoolLock = Any()
    private val dotPool = ArrayDeque<PooledDotConnection>(DOT_POOL_MAX_IDLE)

    @Volatile
    private var cachedProviderKey: String = ""

    @Volatile
    private var dohClient: OkHttpClient? = null

    fun clearCache() {
        cache.evictAll()
        evictDotPool()
    }

    /**
     * Evicts stale pooled HTTP/2 & TLS connections when the device switches between Wi-Fi and 4G/5G
     * so DNS queries never stall waiting on dead sockets.
     */
    fun onNetworkChanged() {
        cache.evictAll()
        evictDotPool()
        runCatching { dohClient?.connectionPool?.evictAll() }
    }

    private fun evictDotPool() {
        val toClose = synchronized(dotPoolLock) {
            val list = dotPool.toList()
            dotPool.clear()
            list
        }
        toClose.forEach { it.closeQuietly() }
    }

    private fun borrowDotConnection(endpointKey: String): PooledDotConnection? {
        val now = monotonicMs()
        val expired = mutableListOf<PooledDotConnection>()
        var match: PooledDotConnection? = null
        synchronized(dotPoolLock) {
            val iter = dotPool.iterator()
            while (iter.hasNext()) {
                val c = iter.next()
                if (!c.isAlive(now)) {
                    iter.remove()
                    expired.add(c)
                } else if (match == null && c.endpointKey == endpointKey) {
                    iter.remove()
                    match = c
                }
            }
        }
        expired.forEach { it.closeQuietly() }
        return match
    }

    private fun returnDotConnection(conn: PooledDotConnection) {
        conn.lastUsedMs = monotonicMs()
        var evicted: PooledDotConnection? = null
        synchronized(dotPoolLock) {
            if (dotPool.size >= DOT_POOL_MAX_IDLE) {
                evicted = dotPool.removeFirstOrNull()
            }
            dotPool.addLast(conn)
        }
        evicted?.closeQuietly()
    }

    @Synchronized
    fun close() {
        cache.evictAll()
        evictDotPool()
        val client = dohClient
        dohClient = null
        cachedProviderKey = ""
        if (client != null) {
            runCatching { client.connectionPool.evictAll() }
            runCatching { client.dispatcher.executorService.shutdown() }
        }
    }

    /**
     * Resolves A (IPv4) and AAAA (IPv6) addresses for [host] via the configured encrypted DNS
     * upstream (DoH/DoT) so local proxy connections never leak hostnames to ISP plaintext DNS.
     */
    fun resolveHostAddresses(
        host: String,
        provider: DnsProvider,
        allowPlaintextFallback: Boolean = true
    ): List<InetAddress> {
        val clean = host.trim().removePrefix("[").removeSuffix("]").lowercase()
        if (clean.isEmpty()) return emptyList()
        if (isIpLiteral(clean)) {
            return runCatching { listOf(InetAddress.getByName(clean)) }.getOrDefault(emptyList())
        }
        val out = mutableListOf<InetAddress>()
        val aRaw = DnsMessage.buildQuery(clean, DnsMessage.TYPE_A, txId = 0x50A1)
        val aQuery = DnsMessage.parseQuery(aRaw)
        if (aQuery != null) {
            val aResp = resolveWithMeta(aQuery, provider, allowPlaintextFallback)?.bytes
            val aInfo = aResp?.let { DnsMessage.inspectResponse(it) }
            if (aInfo != null) {
                for (ip in aInfo.aRecords) {
                    runCatching { InetAddress.getByAddress(clean, ip) }.getOrNull()?.let { out.add(it) }
                }
            }
        }
        if (out.isEmpty()) {
            val aaaaRaw = DnsMessage.buildQuery(clean, DnsMessage.TYPE_AAAA, txId = 0x50A2)
            val aaaaQuery = DnsMessage.parseQuery(aaaaRaw)
            if (aaaaQuery != null) {
                val aaaaResp = resolveWithMeta(aaaaQuery, provider, allowPlaintextFallback)?.bytes
                val aaaaInfo = aaaaResp?.let { DnsMessage.inspectResponse(it) }
                if (aaaaInfo != null) {
                    for (ip in aaaaInfo.aaaaRecords) {
                        runCatching { InetAddress.getByAddress(clean, ip) }.getOrNull()?.let { out.add(it) }
                    }
                }
            }
        }
        return out
    }

    /**
     * Resolves private LAN / router hostnames (fritz.box, *.local, *.lan, *.home.arpa)
     * directly against the physical Wi-Fi router's DNS server.
     */
    fun resolveViaLocalDns(query: ParsedDnsQuery, localDnsServers: List<InetAddress>): ByteArray? {
        for (addr in localDnsServers) {
            val host = addr.hostAddress ?: continue
            if (isVirtualVpnDns(host)) continue
            val resp = resolveUdpFallback(query.rawQuery, host, 53)
            if (resp != null) return DnsMessage.patchTxId(resp, query.txId)
        }
        return null
    }

    data class DnsResolveResult(
        val bytes: ByteArray,
        val fromCache: Boolean,
        val usedEncrypted: Boolean = true
    )

    fun resolveWithMeta(
        query: ParsedDnsQuery,
        provider: DnsProvider,
        allowPlaintextFallback: Boolean = true
    ): DnsResolveResult? {
        val cacheKey = "${provider.id}:${provider.endpoint}:${query.domain}:${query.qType}"
        val nowMs = monotonicMs()
        cache.get(cacheKey)?.let { hit ->
            if (hit.expiresAtMs > nowMs) {
                return DnsResolveResult(
                    bytes = DnsMessage.patchTxId(hit.responseBytes, query.txId),
                    fromCache = true,
                    usedEncrypted = hit.usedEncrypted
                )
            }
        }

        var usedEncrypted = provider.protocol != DnsProtocol.UDP
        val response = when (provider.protocol) {
            DnsProtocol.DOH -> {
                resolveDoH(query.rawQuery, provider) ?: if (allowPlaintextFallback && provider.bootstrapIps.isNotEmpty()) {
                    usedEncrypted = false
                    resolveUdpAcrossCandidates(query.rawQuery, provider.bootstrapIps, 53)
                } else null
            }
            DnsProtocol.DOT -> {
                resolveDoT(query.rawQuery, provider) ?: if (allowPlaintextFallback && provider.bootstrapIps.isNotEmpty()) {
                    usedEncrypted = false
                    resolveUdpAcrossCandidates(query.rawQuery, provider.bootstrapIps, 53)
                } else null
            }
            DnsProtocol.UDP -> {
                usedEncrypted = false
                resolveUdpFallback(query.rawQuery, provider.endpoint, provider.port)
            }
        } ?: return null

        val info = DnsMessage.inspectResponse(response)
        if (info != null && (info.rcode == 0 || info.rcode == 3)) {
            val maxTtl = if (usedEncrypted) 600 else 60
            val ttlSec = info.minTtl.coerceIn(15, maxTtl)
            cache.put(cacheKey, CachedEntry(response, nowMs + ttlSec * 1000L, usedEncrypted))
        }
        return DnsResolveResult(
            bytes = DnsMessage.patchTxId(response, query.txId),
            fromCache = false,
            usedEncrypted = usedEncrypted
        )
    }

    private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L

    private fun resolveDoH(rawQuery: ByteArray, provider: DnsProvider): ByteArray? {
        return runCatching {
            val client = getOrCreateDohClient(provider)
            val req = Request.Builder()
                .url(provider.endpoint)
                .post(rawQuery.toRequestBody(DOH_MEDIA_TYPE))
                .header("Accept", "application/dns-message")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                val contentLen = body.contentLength()
                if (contentLen > MAX_DOH_RESPONSE_BYTES) return null
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                body.byteStream().use { inp ->
                    var total = 0
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_DOH_RESPONSE_BYTES) return null
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun resolveDoT(rawQuery: ByteArray, provider: DnsProvider): ByteArray? {
        val cleanEndpoint = provider.endpoint.trim().removePrefix("[").removeSuffix("]")
        val endpointKey = "$cleanEndpoint:${provider.port}"

        // 1. Fast path: reuse an already handshaked TLS 1.3 DoT socket (10x lower CPU/thermals & latency)
        val pooled = borrowDotConnection(endpointKey)
        if (pooled != null) {
            val reusedResp = executeOnDotConnection(pooled, rawQuery)
            if (reusedResp != null) {
                returnDotConnection(pooled)
                return reusedResp
            }
            pooled.closeQuietly()
        }

        // 2. Establish a fresh TLS connection across bootstrap candidates and pool it on success
        val candidates = provider.bootstrapIps.ifEmpty { listOf(cleanEndpoint) }
        val isIp = isIpLiteral(cleanEndpoint)
        for (targetIp in candidates) {
            val fresh = openDotConnection(endpointKey, cleanEndpoint, targetIp, provider.port, isIp) ?: continue
            val resp = executeOnDotConnection(fresh, rawQuery)
            if (resp != null) {
                returnDotConnection(fresh)
                return resp
            }
            fresh.closeQuietly()
        }
        return null
    }

    private fun openDotConnection(
        endpointKey: String,
        cleanEndpoint: String,
        targetIp: String,
        port: Int,
        isIp: Boolean
    ): PooledDotConnection? {
        val rawSock = Socket()
        var sslSock: SSLSocket? = null
        return try {
            rawSock.tcpNoDelay = true
            protectSocket(rawSock)
            rawSock.connect(InetSocketAddress(InetAddress.getByName(targetIp), port), 2_200)
            rawSock.soTimeout = 3_000

            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSock = sslFactory.createSocket(rawSock, cleanEndpoint, port, true) as SSLSocket
            val params = sslSock.sslParameters
            if (!isIp) {
                runCatching { params.serverNames = listOf(SNIHostName(cleanEndpoint)) }
            }
            params.endpointIdentificationAlgorithm = "HTTPS"
            sslSock.sslParameters = params
            sslSock.soTimeout = 3_000
            sslSock.startHandshake()

            PooledDotConnection(
                endpointKey = endpointKey,
                rawSocket = rawSock,
                sslSocket = sslSock,
                input = DataInputStream(sslSock.inputStream),
                output = DataOutputStream(sslSock.outputStream),
                lastUsedMs = monotonicMs()
            )
        } catch (_: Throwable) {
            runCatching { sslSock?.close() }
            runCatching { rawSock.close() }
            null
        }
    }

    private fun executeOnDotConnection(conn: PooledDotConnection, rawQuery: ByteArray): ByteArray? {
        return runCatching {
            conn.output.writeShort(rawQuery.size)
            conn.output.write(rawQuery)
            conn.output.flush()

            val respLen = conn.input.readUnsignedShort()
            if (respLen <= 0 || respLen > 65535) return@runCatching null
            val resp = ByteArray(respLen)
            conn.input.readFully(resp)
            resp
        }.getOrNull()
    }

    private fun resolveUdpAcrossCandidates(rawQuery: ByteArray, hosts: List<String>, port: Int): ByteArray? {
        for (host in hosts.take(2)) {
            val resp = resolveUdpFallback(rawQuery, host, port, timeoutMs = 1_200)
            if (resp != null) return resp
        }
        return null
    }

    private fun resolveUdpFallback(rawQuery: ByteArray, host: String, port: Int, timeoutMs: Int = 2_000): ByteArray? {
        if (rawQuery.size < 2) return null
        return runCatching {
            DatagramSocket().use { sock ->
                protectDatagram(sock)
                sock.soTimeout = timeoutMs
                val addr = InetAddress.getByName(host)
                sock.send(DatagramPacket(rawQuery, rawQuery.size, addr, port))
                val recvBuf = ByteArray(4096)
                val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
                sock.receive(recvPacket)
                // Validate sender source and DNS transaction ID before accepting response
                if (recvPacket.length < 12 || recvPacket.address != addr || recvPacket.port != port) {
                    return@runCatching null
                }
                if (recvBuf[0] != rawQuery[0] || recvBuf[1] != rawQuery[1]) {
                    return@runCatching null
                }
                recvBuf.copyOf(recvPacket.length)
            }
        }.getOrNull()
    }

    @Synchronized
    private fun getOrCreateDohClient(provider: DnsProvider): OkHttpClient {
        val key = "${provider.id}|${provider.endpoint}"
        val existing = dohClient
        if (existing != null && cachedProviderKey == key) return existing

        val providerHost = runCatching { java.net.URI(provider.endpoint).host.orEmpty() }.getOrDefault("")
        val bootstrapAddresses = provider.bootstrapIps.mapNotNull { ip ->
            runCatching { InetAddress.getByName(ip) }.getOrNull()
        }.sortedBy { if (it is Inet4Address) 0 else 1 }

        val customDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                if (hostname.equals(providerHost, ignoreCase = true) && bootstrapAddresses.isNotEmpty()) {
                    return bootstrapAddresses
                }
                return Dns.SYSTEM.lookup(hostname)
            }
        }

        val protectedFactory = object : SocketFactory() {
            override fun createSocket(): Socket = Socket().also {
                it.tcpNoDelay = true
                protectSocket(it)
            }
            private inline fun openProtected(block: (Socket) -> Unit): Socket {
                val s = createSocket()
                try {
                    block(s)
                    return s
                } catch (t: Throwable) {
                    runCatching { s.close() }
                    throw t
                }
            }
            override fun createSocket(host: String?, port: Int): Socket =
                openProtected { it.connect(InetSocketAddress(host, port), 2_500) }
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                openProtected {
                    it.bind(InetSocketAddress(localHost, localPort))
                    it.connect(InetSocketAddress(host, port), 2_500)
                }
            override fun createSocket(host: InetAddress?, port: Int): Socket =
                openProtected { it.connect(InetSocketAddress(host, port), 2_500) }
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                openProtected {
                    it.bind(InetSocketAddress(localAddress, localPort))
                    it.connect(InetSocketAddress(address, port), 2_500)
                }
        }

        val created = OkHttpClient.Builder()
            .socketFactory(protectedFactory)
            .dns(customDns)
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(3000, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()

        // Cleanly retire previous client if provider changed
        if (existing != null) {
            runCatching { existing.connectionPool.evictAll() }
            runCatching { existing.dispatcher.executorService.shutdown() }
        }
        cachedProviderKey = key
        dohClient = created
        return created
    }

    companion object {
        const val VPN_DNS_IPV4 = "10.120.0.2"
        const val VPN_DNS_IPV6_PREFIX = "fd00:50a1"
        private const val DOT_POOL_MAX_IDLE = 6
        private const val DOT_IDLE_TTL_MS = 20_000L
        private const val MAX_DOH_RESPONSE_BYTES = 65_535
        private val DOH_MEDIA_TYPE = "application/dns-message".toMediaType()

        fun isVirtualVpnDns(hostAddress: String): Boolean {
            return hostAddress == VPN_DNS_IPV4 || hostAddress.startsWith(VPN_DNS_IPV6_PREFIX)
        }

        fun isIpLiteral(host: String): Boolean {
            val clean = host.trim().removePrefix("[").removeSuffix("]")
            if (clean.isEmpty()) return false
            if (clean.contains(':')) {
                // Strict structural IPv6 check: at most one "::", no ":::", only hex/colon/dot, valid groups
                if (clean.contains(":::")) return false
                if (!clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return false
                val doubleColons = clean.windowed(2).count { it == "::" }
                if (doubleColons > 1) return false
                val groups = clean.split(':').filter { it.isNotEmpty() }
                if (groups.isEmpty() && clean != "::") return false
                if (groups.size > 8) return false
                return groups.all { g ->
                    if (g.contains('.')) isIpLiteral(g) else g.length in 1..4
                }
            }
            val parts = clean.split('.')
            if (parts.size != 4) return false
            return parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() in 0..255) }
        }
    }
}
