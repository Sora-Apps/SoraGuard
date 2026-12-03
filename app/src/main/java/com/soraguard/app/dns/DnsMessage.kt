package com.soraguard.app.dns

import com.soraguard.app.data.BlockResponseMode
import java.io.ByteArrayOutputStream

data class ParsedDnsQuery(
    val txId: Int,
    val flags: Int,
    val domain: String,
    val qType: Int,
    val questionEndOffset: Int,
    val rawQuery: ByteArray
)

data class ParsedDnsAnswerInfo(
    val rcode: Int,
    val cnames: List<String>,
    val aRecords: List<ByteArray>,
    val aaaaRecords: List<ByteArray>,
    val minTtl: Int
)

object DnsMessage {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    const val TYPE_SVCB = 64
    const val TYPE_HTTPS = 65

    fun parseQuery(raw: ByteArray): ParsedDnsQuery? {
        if (raw.size < 12) return null
        val txId = readU16(raw, 0)
        val flags = readU16(raw, 2)
        val isResponse = (flags and 0x8000) != 0
        if (isResponse) return null
        val qdCount = readU16(raw, 4)
        if (qdCount < 1) return null

        val nameResult = readName(raw, 12) ?: return null
        val nextOffset = nameResult.second
        if (nextOffset + 4 > raw.size) return null
        val qType = readU16(raw, nextOffset)
        return ParsedDnsQuery(
            txId = txId,
            flags = flags,
            domain = nameResult.first.lowercase(),
            qType = qType,
            questionEndOffset = nextOffset + 4,
            rawQuery = raw
        )
    }

    /**
     * Builds a standard RD=1 DNS query packet for [domain] and [qType] (e.g. TYPE_A / TYPE_AAAA).
     */
    fun buildQuery(domain: String, qType: Int, txId: Int = 0x50A1): ByteArray {
        val clean = domain.trim().trimEnd('.').lowercase()
        val out = ByteArrayOutputStream(clean.length + 24)
        writeU16(out, txId and 0xFFFF)
        writeU16(out, 0x0100) // Standard query, RD=1
        writeU16(out, 1) // QDCOUNT=1
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        for (label in clean.split('.')) {
            if (label.isEmpty() || label.length > 63) continue
            out.write(label.length)
            out.write(label.toByteArray(Charsets.US_ASCII))
        }
        out.write(0)
        writeU16(out, qType)
        writeU16(out, 1) // IN
        return out.toByteArray()
    }

    fun inspectResponse(raw: ByteArray): ParsedDnsAnswerInfo? {
        if (raw.size < 12) return null
        val flags = readU16(raw, 2)
        val rcode = flags and 0x0F
        val qdCount = readU16(raw, 4)
        val anCount = readU16(raw, 6)

        var offset = 12
        repeat(qdCount) {
            val res = readName(raw, offset) ?: return null
            offset = res.second + 4
            if (offset > raw.size) return null
        }

        val cnames = mutableListOf<String>()
        val aRecs = mutableListOf<ByteArray>()
        val aaaaRecs = mutableListOf<ByteArray>()
        var minTtl = Int.MAX_VALUE
        var sawTtl = false

        for (i in 0 until anCount) {
            val nameRes = readName(raw, offset) ?: break
            offset = nameRes.second
            if (offset + 10 > raw.size) break
            val rrType = readU16(raw, offset)
            val ttl = readU32(raw, offset + 4).coerceIn(15L, 3600L).toInt()
            val rdLen = readU16(raw, offset + 8)
            offset += 10
            if (offset + rdLen > raw.size) break
            if (ttl < minTtl) minTtl = ttl
            sawTtl = true

            when (rrType) {
                TYPE_CNAME -> {
                    readName(raw, offset)?.first?.lowercase()?.let { cnames.add(it) }
                }
                TYPE_A -> {
                    if (rdLen == 4) aRecs.add(raw.copyOfRange(offset, offset + 4))
                }
                TYPE_AAAA -> {
                    if (rdLen == 16) aaaaRecs.add(raw.copyOfRange(offset, offset + 16))
                }
            }
            offset += rdLen
        }

        val resolvedTtl = if (sawTtl) minTtl else if (rcode == 3) 60 else 30
        return ParsedDnsAnswerInfo(
            rcode = rcode,
            cnames = cnames,
            aRecords = aRecs,
            aaaaRecords = aaaaRecs,
            minTtl = resolvedTtl
        )
    }

    fun buildServfailResponse(query: ParsedDnsQuery): ByteArray {
        val out = ByteArrayOutputStream(query.questionEndOffset + 4)
        val rdBit = query.flags and 0x0100
        writeU16(out, query.txId)
        writeU16(out, 0x8080 or rdBit or 2) // QR=1, RA=1, SERVFAIL (2)
        writeU16(out, 1)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(query.rawQuery, 12, query.questionEndOffset - 12)
        return out.toByteArray()
    }

    fun buildTruncatedResponse(query: ParsedDnsQuery): ByteArray {
        val out = ByteArrayOutputStream(query.questionEndOffset + 4)
        val rdBit = query.flags and 0x0100
        writeU16(out, query.txId)
        writeU16(out, 0x8280 or rdBit) // QR=1, TC=1, RA=1, NOERROR
        writeU16(out, 1)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(query.rawQuery, 12, query.questionEndOffset - 12)
        return out.toByteArray()
    }

    fun buildBlockedResponse(query: ParsedDnsQuery, mode: BlockResponseMode): ByteArray {
        val out = ByteArrayOutputStream(query.questionEndOffset + 32)
        val rdBit = query.flags and 0x0100

        if (mode == BlockResponseMode.NXDOMAIN) {
            // QR=1, RD=copied, RA=1, RCODE=3 (NXDOMAIN)
            writeU16(out, query.txId)
            writeU16(out, 0x8080 or rdBit or 3)
            writeU16(out, 1) // QDCOUNT
            writeU16(out, 0) // ANCOUNT
            writeU16(out, 0) // NSCOUNT
            writeU16(out, 0) // ARCOUNT
            out.write(query.rawQuery, 12, query.questionEndOffset - 12)
            return out.toByteArray()
        }

        // ZERO_IP mode: return 0.0.0.0 for A, :: for AAAA, NODATA for other types (HTTPS/SVCB/etc.)
        val answerCount = if (query.qType == TYPE_A || query.qType == TYPE_AAAA) 1 else 0
        writeU16(out, query.txId)
        writeU16(out, 0x8080 or rdBit) // QR=1, RA=1, NOERROR
        writeU16(out, 1)
        writeU16(out, answerCount)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(query.rawQuery, 12, query.questionEndOffset - 12)

        if (query.qType == TYPE_A) {
            writeU16(out, 0xC00C) // pointer to question name
            writeU16(out, TYPE_A)
            writeU16(out, 1) // IN
            writeU32(out, 60L) // TTL 60s
            writeU16(out, 4)
            out.write(ByteArray(4)) // 0.0.0.0
        } else if (query.qType == TYPE_AAAA) {
            writeU16(out, 0xC00C)
            writeU16(out, TYPE_AAAA)
            writeU16(out, 1)
            writeU32(out, 60L)
            writeU16(out, 16)
            out.write(ByteArray(16)) // ::
        }
        return out.toByteArray()
    }

    fun buildQueryForDomain(txId: Int, domain: String, qType: Int): ByteArray {
        val out = ByteArrayOutputStream(64)
        writeU16(out, txId)
        writeU16(out, 0x0100) // Standard query, RD=1
        writeU16(out, 1)
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, 0)
        for (label in domain.trimEnd('.').split('.')) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(Charsets.US_ASCII)
            val len = bytes.size.coerceAtMost(63)
            out.write(len)
            out.write(bytes, 0, len)
        }
        out.write(0)
        writeU16(out, qType)
        writeU16(out, 1) // IN
        return out.toByteArray()
    }

    fun buildIpAnswerResponse(
        originalQuery: ParsedDnsQuery,
        aRecords: List<ByteArray>,
        aaaaRecords: List<ByteArray>,
        ttl: Int = 120
    ): ByteArray {
        val records = when (originalQuery.qType) {
            TYPE_A -> aRecords
            TYPE_AAAA -> aaaaRecords
            else -> emptyList()
        }
        val out = ByteArrayOutputStream(originalQuery.questionEndOffset + records.size * 28 + 16)
        val rdBit = originalQuery.flags and 0x0100
        writeU16(out, originalQuery.txId)
        writeU16(out, 0x8080 or rdBit)
        writeU16(out, 1)
        writeU16(out, records.size)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(originalQuery.rawQuery, 12, originalQuery.questionEndOffset - 12)

        for (ip in records) {
            writeU16(out, 0xC00C)
            writeU16(out, originalQuery.qType)
            writeU16(out, 1)
            writeU32(out, ttl.toLong())
            writeU16(out, ip.size)
            out.write(ip)
        }
        return out.toByteArray()
    }

    fun patchTxId(response: ByteArray, txId: Int): ByteArray {
        if (response.size < 2) return response
        val copy = response.copyOf()
        copy[0] = ((txId ushr 8) and 0xFF).toByte()
        copy[1] = (txId and 0xFF).toByte()
        return copy
    }

    private fun readName(buf: ByteArray, startOffset: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var offset = startOffset
        var endOffset = -1
        var jumps = 0

        while (offset < buf.size) {
            val len = buf[offset].toInt() and 0xFF
            if (len == 0) {
                if (endOffset < 0) endOffset = offset + 1
                break
            }
            if ((len and 0xC0) == 0xC0) {
                if (offset + 1 >= buf.size) return null
                val ptr = ((len and 0x3F) shl 8) or (buf[offset + 1].toInt() and 0xFF)
                if (endOffset < 0) endOffset = offset + 2
                if (ptr >= buf.size || ++jumps > 16) return null
                offset = ptr
            } else if ((len and 0xC0) != 0) {
                // Reserved label-type bits (64..191) are invalid in standard DNS names
                return null
            } else {
                offset++
                if (offset + len > buf.size) return null
                if (sb.isNotEmpty()) sb.append('.')
                if (sb.length + len > 253) return null
                for (i in 0 until len) {
                    sb.append((buf[offset + i].toInt() and 0xFF).toChar())
                }
                offset += len
            }
        }
        if (endOffset < 0) return null
        return sb.toString() to endOffset
    }

    private fun readU16(buf: ByteArray, off: Int): Int = PacketCodec.readU16(buf, off)

    private fun readU32(buf: ByteArray, off: Int): Long {
        return ((buf[off].toLong() and 0xFF) shl 24) or
            ((buf[off + 1].toLong() and 0xFF) shl 16) or
            ((buf[off + 2].toLong() and 0xFF) shl 8) or
            (buf[off + 3].toLong() and 0xFF)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Long) {
        out.write(((value ushr 24) and 0xFF).toInt())
        out.write(((value ushr 16) and 0xFF).toInt())
        out.write(((value ushr 8) and 0xFF).toInt())
        out.write((value and 0xFF).toInt())
    }
}
