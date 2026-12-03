package com.soraguard.app.dns

data class ParsedUdpPacket(
    val isIpv6: Boolean,
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray
)

object PacketCodec {
    private const val PROTO_UDP = 17

    fun parseUdpPacket(buffer: ByteArray, length: Int): ParsedUdpPacket? {
        if (length < 28) return null
        val version = (buffer[0].toInt() ushr 4) and 0x0F
        return when (version) {
            4 -> parseIpv4Udp(buffer, length)
            6 -> parseIpv6Udp(buffer, length)
            else -> null
        }
    }

    private fun parseIpv4Udp(buf: ByteArray, length: Int): ParsedUdpPacket? {
        val ihl = (buf[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        // Skip fragmented IPv4 packets (MF flag or non-zero fragment offset)
        val fragField = readU16(buf, 6)
        if ((fragField and 0x3FFF) != 0) return null
        val protocol = buf[9].toInt() and 0xFF
        if (protocol != PROTO_UDP) return null

        val srcIp = buf.copyOfRange(12, 16)
        val dstIp = buf.copyOfRange(16, 20)
        val srcPort = readU16(buf, ihl)
        val dstPort = readU16(buf, ihl + 2)
        val udpLen = readU16(buf, ihl + 4)
        val payloadLen = (udpLen - 8).coerceAtMost(length - ihl - 8)
        if (payloadLen <= 0) return null

        val payload = buf.copyOfRange(ihl + 8, ihl + 8 + payloadLen)
        return ParsedUdpPacket(
            isIpv6 = false,
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            payload = payload
        )
    }

    private fun parseIpv6Udp(buf: ByteArray, length: Int): ParsedUdpPacket? {
        if (length < 48) return null
        val nextHeader = buf[6].toInt() and 0xFF
        if (nextHeader != PROTO_UDP) return null

        val srcIp = buf.copyOfRange(8, 24)
        val dstIp = buf.copyOfRange(24, 40)
        val srcPort = readU16(buf, 40)
        val dstPort = readU16(buf, 42)
        val udpLen = readU16(buf, 44)
        val payloadLen = (udpLen - 8).coerceAtMost(length - 48)
        if (payloadLen <= 0) return null

        val payload = buf.copyOfRange(48, 48 + payloadLen)
        return ParsedUdpPacket(
            isIpv6 = true,
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            payload = payload
        )
    }

    fun buildUdpResponse(request: ParsedUdpPacket, responsePayload: ByteArray): ByteArray {
        return if (request.isIpv6) {
            buildIpv6UdpResponse(
                srcIp = request.dstIp,
                dstIp = request.srcIp,
                srcPort = request.dstPort,
                dstPort = request.srcPort,
                payload = responsePayload
            )
        } else {
            buildIpv4UdpResponse(
                srcIp = request.dstIp,
                dstIp = request.srcIp,
                srcPort = request.dstPort,
                dstPort = request.srcPort,
                payload = responsePayload
            )
        }
    }

    private fun buildIpv4UdpResponse(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val ipHeaderLen = 20
        val udpLen = 8 + payload.size
        val totalLen = ipHeaderLen + udpLen
        val out = ByteArray(totalLen)

        // IPv4 Header
        out[0] = 0x45.toByte() // Version 4, IHL 5
        out[1] = 0x00
        writeU16(out, 2, totalLen)
        writeU16(out, 4, (System.nanoTime() and 0xFFFF).toInt())
        out[6] = 0x40.toByte() // Don't Fragment
        out[7] = 0x00
        out[8] = 64.toByte() // TTL
        out[9] = PROTO_UDP.toByte()
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)
        val ipChecksum = onesComplementChecksum(out, 0, ipHeaderLen)
        writeU16(out, 10, ipChecksum)

        // UDP Header
        writeU16(out, 20, srcPort)
        writeU16(out, 22, dstPort)
        writeU16(out, 24, udpLen)
        System.arraycopy(payload, 0, out, 28, payload.size)

        val udpChecksum = computeIpv4UdpChecksum(srcIp, dstIp, out, 20, udpLen)
        writeU16(out, 26, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        return out
    }

    private fun buildIpv6UdpResponse(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val ipHeaderLen = 40
        val udpLen = 8 + payload.size
        val out = ByteArray(ipHeaderLen + udpLen)

        // IPv6 Header
        out[0] = 0x60.toByte() // Version 6
        writeU16(out, 4, udpLen)
        out[6] = PROTO_UDP.toByte()
        out[7] = 64.toByte() // Hop limit
        System.arraycopy(srcIp, 0, out, 8, 16)
        System.arraycopy(dstIp, 0, out, 24, 16)

        // UDP Header
        writeU16(out, 40, srcPort)
        writeU16(out, 42, dstPort)
        writeU16(out, 44, udpLen)
        System.arraycopy(payload, 0, out, 48, payload.size)

        val udpChecksum = computeIpv6UdpChecksum(srcIp, dstIp, out, 40, udpLen)
        writeU16(out, 46, if (udpChecksum == 0) 0xFFFF else udpChecksum)
        return out
    }

    private fun computeIpv4UdpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        udpSegment: ByteArray,
        offset: Int,
        udpLen: Int
    ): Int {
        var sum = 0L
        sum += readU16(srcIp, 0) + readU16(srcIp, 2)
        sum += readU16(dstIp, 0) + readU16(dstIp, 2)
        sum += PROTO_UDP
        sum += udpLen
        sum = addBytesToSum(sum, udpSegment, offset, udpLen)
        return foldChecksum(sum)
    }

    private fun computeIpv6UdpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        udpSegment: ByteArray,
        offset: Int,
        udpLen: Int
    ): Int {
        var sum = 0L
        for (i in 0 until 16 step 2) sum += readU16(srcIp, i)
        for (i in 0 until 16 step 2) sum += readU16(dstIp, i)
        sum += (udpLen ushr 16) and 0xFFFF
        sum += udpLen and 0xFFFF
        sum += PROTO_UDP
        sum = addBytesToSum(sum, udpSegment, offset, udpLen)
        return foldChecksum(sum)
    }

    private fun onesComplementChecksum(buf: ByteArray, offset: Int, len: Int): Int {
        val sum = addBytesToSum(0L, buf, offset, len)
        return foldChecksum(sum)
    }

    private fun addBytesToSum(initial: Long, buf: ByteArray, offset: Int, len: Int): Long {
        var sum = initial
        var i = offset
        val end = offset + len
        while (i + 1 < end) {
            sum += readU16(buf, i)
            i += 2
        }
        if (i < end) {
            sum += (buf[i].toInt() and 0xFF) shl 8
        }
        return sum
    }

    private fun foldChecksum(initial: Long): Int {
        var sum = initial
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    internal fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    internal fun writeU16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }
}
