package com.soraguard.app.filter

/**
 * Compact 96-bit open-addressing primitive hash table for domain lookup.
 * Stores up to 1,000,000+ domains in ~13 MB RAM with O(1) zero-allocation lookups
 * and preserves the originating filter index (0..127) for live filtering logs.
 */
class DomainHashTable(initialCapacity: Int = 1 shl 18) {

    private var capacity = nextPowerOfTwo(initialCapacity.coerceAtLeast(1024))
    private var mask = capacity - 1
    private var keysH1 = LongArray(capacity)
    private var keysH2 = IntArray(capacity)
    private var values = ByteArray(capacity)
    private var size = 0
    private var threshold = (capacity * 0.68).toInt()

    val count: Int get() = size

    fun put(domain: String, filterIndex: Byte): Boolean {
        val h1 = hash64(domain, 0, domain.length)
        val h2 = hash32(domain, 0, domain.length)
        return insertInternal(h1, h2, filterIndex)
    }

    private fun insertInternal(h1: Long, h2: Int, filterIndex: Byte): Boolean {
        if (size >= threshold) {
            rehash()
        }
        var slot = (h1.toInt() xor (h1 ushr 32).toInt()) and mask
        while (true) {
            val existing = keysH1[slot]
            if (existing == 0L) {
                keysH1[slot] = h1
                keysH2[slot] = h2
                values[slot] = filterIndex
                size++
                return true
            }
            if (existing == h1 && keysH2[slot] == h2) {
                return false // already present
            }
            slot = (slot + 1) and mask
        }
    }

    /**
     * Exact match over substring [start, end) without allocating a new String.
     * Returns filter index (0..127) if present, or -1 if absent.
     */
    fun getSubstring(domain: String, start: Int, end: Int): Int {
        if (size == 0 || start >= end) return -1
        val h1 = hash64(domain, start, end)
        val h2 = hash32(domain, start, end)
        var slot = (h1.toInt() xor (h1 ushr 32).toInt()) and mask
        while (true) {
            val existing = keysH1[slot]
            if (existing == 0L) return -1
            if (existing == h1 && keysH2[slot] == h2) {
                return values[slot].toInt() and 0xFF
            }
            slot = (slot + 1) and mask
        }
    }

    /**
     * Walks the domain and every parent suffix (e.g. a.b.c.com -> b.c.com -> c.com)
     * without String allocations. Returns packed (filterIndex) or -1 if unmatched.
     */
    fun matchDomainOrParent(domain: String): DomainMatch? {
        if (size == 0 || domain.isEmpty()) return null
        val end = if (domain.endsWith('.')) domain.length - 1 else domain.length
        var start = 0
        while (start < end) {
            val idx = getSubstring(domain, start, end)
            if (idx >= 0) {
                return DomainMatch(idx, domain.substring(start, end))
            }
            val dot = domain.indexOf('.', start)
            if (dot < 0 || dot + 1 >= end) break
            // Ensure at least one more dot remains unless single TLD was explicitly blocked
            val nextStart = dot + 1
            val nextDot = domain.indexOf('.', nextStart)
            if (nextDot < 0 || nextDot >= end) {
                // Check final 2nd-level check only if needed; skip bare TLDs like "com" (even with trailing dot)
                break
            }
            start = nextStart
        }
        return null
    }

    private fun rehash() {
        val newCap = capacity shl 1
        val newMask = newCap - 1
        val newH1 = LongArray(newCap)
        val newH2 = IntArray(newCap)
        val newVals = ByteArray(newCap)
        for (i in 0 until capacity) {
            val h1 = keysH1[i]
            if (h1 != 0L) {
                var slot = (h1.toInt() xor (h1 ushr 32).toInt()) and newMask
                while (newH1[slot] != 0L) {
                    slot = (slot + 1) and newMask
                }
                newH1[slot] = h1
                newH2[slot] = keysH2[i]
                newVals[slot] = values[i]
            }
        }
        capacity = newCap
        mask = newMask
        keysH1 = newH1
        keysH2 = newH2
        values = newVals
        threshold = (newCap * 0.68).toInt()
    }

    data class DomainMatch(val filterIndex: Int, val matchedDomain: String)

    companion object {
        private fun nextPowerOfTwo(v: Int): Int {
            var n = v - 1
            n = n or (n ushr 1)
            n = n or (n ushr 2)
            n = n or (n ushr 4)
            n = n or (n ushr 8)
            n = n or (n ushr 16)
            return n + 1
        }

        private fun toLowerAscii(c: Char): Int {
            return if (c in 'A'..'Z') c.code + 32 else c.code
        }

        fun hash64(s: String, start: Int, end: Int): Long {
            var h = -3750763034362895579L // FNV-1a 64-bit offset basis
            for (i in start until end) {
                h = h xor toLowerAscii(s[i]).toLong()
                h *= 1099511628211L
            }
            // SplitMix64 avalanche finalizer
            h = h xor (h ushr 30)
            h *= -4658895280553007687L
            h = h xor (h ushr 27)
            h *= -7723592293110705685L
            h = h xor (h ushr 31)
            return if (h == 0L) 1L else h
        }

        fun hash32(s: String, start: Int, end: Int): Int {
            var h = 0x811c9dc5.toInt()
            for (i in start until end) {
                h = (h * 31) + toLowerAscii(s[i])
                h = Integer.rotateLeft(h, 5) xor 0x27d4eb2d
            }
            h = h xor (h ushr 16)
            h *= 0x85ebca6b.toInt()
            h = h xor (h ushr 13)
            h *= 0xc2b2ae35.toInt()
            h = h xor (h ushr 16)
            return h
        }
    }
}
