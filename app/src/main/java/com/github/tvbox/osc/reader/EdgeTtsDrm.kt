package com.github.tvbox.osc.reader

/**
 * Edge TTS v2 Sec-MS-GEC token generation.
 *
 * Faithful port of rany2/edge-tts `drm.py` `generate_sec_ms_gec_v2`
 * (patched SHA-256 + CS64 checksum). Microsoft moved Edge read-aloud
 * to `api.msedgeservices.com` on 2026-10-10 and answers the v1 token
 * with a bare 403, so the v1 token (plain SHA-256 of file-time +
 * trusted token) no longer works.
 *
 * The v2 token format is "<16 hex>-<64 hex>": a CS64 checksum and a
 * patched SHA-256 digest of "<windows file-time ticks><trusted token>".
 * The patched SHA-256 is NOT the standard one: its initial state is
 * computed from the first 7 bytes of the token data with adjusted
 * round constants and sigma terms (see [sha256Init]). The block
 * processing itself uses the standard SHA-256 rounds.
 *
 * All 32-bit arithmetic uses [UInt] so it wraps mod 2^32 exactly like
 * the Python reference (`& 0xFFFFFFFF` after every step).
 *
 * Reference vectors (from the Python implementation, unix seconds):
 * - 1760000000 -> 6D50DDDB91812C33-DD68EFB01898B0750C9797D51A5FF93471DFDAE6888A1039D532CBDCCE54545D
 * - 1764820000 -> D2233E11851DE576-BE73B28B6B8D745295A618B0DCBF4695E22FBCC9BC89796D223C78091A2855FD
 * - 1700000000 -> 2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2
 * - 1790000000 -> D4216A7D3DE0C94F-91D741832FD084A110FDAD52BE2FFA569C6EA5F7D06A9429380A398738F4559A
 */
internal object EdgeTtsDrm {

    private const val WIN_EPOCH_SECONDS = 11644473600L
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    // FIPS 180-4 initial values.
    private val SHA256_INITIAL = uintArrayOf(
        0x6A09E667u, 0xBB67AE85u, 0x3C6EF372u, 0xA54FF53Au,
        0x510E527Fu, 0x9B05688Cu, 0x1F83D9ABu, 0x5BE0CD19u,
    )

    // Patched initial state used by sha256Init.
    private val SHA256_STATE = uintArrayOf(
        0xFD9FBEA2u, 0x91243CE7u, 0xBE499094u, 0xCD2E1E0Au,
        0x6C006F49u, 0x04BD35ABu, 0xFEB0A7E4u, 0x03EFFBD2u,
    )

    // Schedule seed constants used by sha256Init for words 16..29.
    private val SHA256_SCHEDULE = uintArrayOf(
        0xEB24BF9Eu, 0x1558691Fu, 0xA0C09EE2u, 0x0CFA32BAu,
        0xA622EE8Cu, 0xD1DD9491u, 0xC0DD25A0u, 0xF9E70AB6u,
        0xF0C31573u, 0x7058CE4Eu, 0x7188E606u, 0x00E5AB33u,
        0xD258B060u, 0x72766564u,
    )

    // Standard SHA-256 round constants K[0..63].
    private val SHA256_ROUND_CONSTANTS = uintArrayOf(
        0x428A2F98u, 0x71374491u, 0xB5C0FBCFu, 0xE9B5DBA5u,
        0x3956C25Bu, 0x59F111F1u, 0x923F82A4u, 0xAB1C5ED5u,
        0xD807AA98u, 0x12835B01u, 0x243185BEu, 0x550C7DC3u,
        0x72BE5D74u, 0x80DEB1FEu, 0x9BDC06A7u, 0xC19BF174u,
        0xE49B69C1u, 0xEFBE4786u, 0x0FC19DC6u, 0x240CA1CCu,
        0x2DE92C6Fu, 0x4A7484AAu, 0x5CB0A9DCu, 0x76F988DAu,
        0x983E5152u, 0xA831C66Du, 0xB00327C8u, 0xBF597FC7u,
        0xC6E00BF3u, 0xD5A79147u, 0x06CA6351u, 0x14292967u,
        0x27B70A85u, 0x2E1B2138u, 0x4D2C6DFCu, 0x53380D13u,
        0x650A7354u, 0x766A0ABBu, 0x81C2C92Eu, 0x92722C85u,
        0xA2BFE8A1u, 0xA81A664Bu, 0xC24B8B70u, 0xC76C51A3u,
        0xD192E819u, 0xD6990624u, 0xF40E3585u, 0x106AA070u,
        0x19A4C116u, 0x1E376C08u, 0x2748774Cu, 0x34B0BCB5u,
        0x391C0CB3u, 0x4ED8AA4Au, 0x5B9CCA4Fu, 0x682E6FF3u,
        0x748F82EEu, 0x78A5636Fu, 0x84C87814u, 0x8CC70208u,
        0x90BEFFFAu, 0xA4506CEBu, 0xBEF9A3F7u, 0xC67178F2u,
    )

    private val SHA256_ADJUSTMENT = 0xC9DC06A7u
    private val SHA256_SIGMA0_ADJUSTMENT = 0x059C0B80u
    private val SHA256_SIGMA1_ADJUSTMENT = 0x000B92C0u

    // Block constants: standard K with index 14 replaced by the adjustment.
    private val SHA256_BLOCK_CONSTANTS: UIntArray by lazy {
        val copy = SHA256_ROUND_CONSTANTS.copyOf()
        copy[14] = SHA256_ADJUSTMENT
        copy
    }

    private val CS64_COEFFICIENTS = arrayOf(
        0xE82E91B1u to 0xB32700D0u,
        0x44DE24C6u to 0x88DFF51Du,
        0x3BEB65BCu to 0x29514038u,
        0xC89C5933u to 0xB328CBDFu,
        0x8D1EC211u to 0xD405B4D5u,
        0x314EF5D5u to 0x26E55F3Cu,
        0xE92491B1u to 0x607801C6u,
        0xF0A5B9D5u to 0x82B2C1FBu,
        0x06064CF3u to 0xFA51A3DAu,
        0xDA79FA60u to 0x207CC464u,
        0xBED20560u to 0x3C3C74F3u,
        0x89F9C9F8u to 0xD2D14B61u,
        0x35FA38C6u to 0xBB04A2C1u,
        0xCB49E3C6u to 0xC5626167u,
    )
    private val CS64_FACTOR = 0x82893933u
    private val CS64_ADJUSTMENT0 = 0xF2F90B1Au
    private val CS64_ADJUSTMENT1 = 0x0B1A0000u

    /**
     * Generates a v2 Sec-MS-GEC token value: "<16 hex>-<64 hex>".
     * The file-time ticks are the current unix time + Windows epoch,
     * rounded down to the nearest 5 minutes, in 100-nanosecond units.
     */
    fun generateSecMsGecV2(unixSeconds: Long = System.currentTimeMillis() / 1000): String {
        var ticks = unixSeconds + WIN_EPOCH_SECONDS
        ticks -= ticks % 300
        val fileTime = ticks * 10_000_000L
        val data = "$fileTime$TRUSTED_CLIENT_TOKEN".toByteArray(Charsets.US_ASCII)
        val (cs64, sha256) = tokenHash(data)
        return "$cs64-$sha256"
    }

    private fun tokenHash(data: ByteArray): Pair<String, String> {
        val digest = sha256Digest(data)
        val (csA, csB) = cs64Digest(data, digest)
        val csBytes = ByteArray(8)
        putLe32(csBytes, 0, csA)
        putLe32(csBytes, 4, csB)
        return csBytes.toHexUpper() to digest.toHexUpper()
    }

    // --- patched SHA-256 ---------------------------------------------

    private fun rol16(value: UInt): UInt = (value shl 16) or (value shr 16)

    private fun sigma0(value: UInt): UInt =
        (value shr 7) xor (value shl 25) xor (value shr 18) xor (value shl 14) xor (value shr 3)

    private fun sigma1(value: UInt): UInt =
        (value shr 17) xor (value shl 15) xor (value shr 19) xor (value shl 13) xor (value shr 10)

    private fun rotr(value: UInt, bits: Int): UInt = (value shr bits) or (value shl (32 - bits))

    /**
     * Standard SHA-256 compression rounds over [words], starting at
     * [firstRound], with the given round [constants]. Equivalent to the
     * reference's unrolled implementation; the boolean identities
     * ch = (e&f)^(~e&g) and maj = (a&b)^(a&c)^(b&c) are used directly.
     */
    private fun sha256Rounds(
        state: UIntArray,
        words: UIntArray,
        firstRound: Int,
        constants: UIntArray,
    ): UIntArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        for (i in firstRound until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = h + s1 + ch + constants[i] + words[i]
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            h = g
            g = f
            f = e
            e = d + t1
            d = c
            c = b
            b = a
            a = t1 + t2
        }
        return uintArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun expandSha256Schedule(words: MutableList<UInt>, firstWord: Int = 16) {
        for (index in firstWord until 64) {
            val x = words[index - 2]
            val y = words[index - 15]
            val s1 = (x shr 17) xor (x shl 15) xor (x shr 19) xor (x shl 13) xor (x shr 10)
            val s0 = (y shr 7) xor (y shl 25) xor (y shr 18) xor (y shl 14) xor (y shr 3)
            words.add(s1 + words[index - 7] + s0 + words[index - 16])
        }
    }

    /**
     * Computes the initial SHA-256 state for token data: runs rounds
     * 14..63 of a virtual first block (words 0..13 zero, words 14..15
     * holding the first 7 bytes of [data]) from the patched state,
     * then adds the standard initial values.
     */
    private fun sha256Init(data: ByteArray): UIntArray {
        require(data.size == 7)
        val words = MutableList(14) { 0u }
        val w14 = ((data[0].toUInt() and 0xFFu) shl 16) or
            ((data[1].toUInt() and 0xFFu) shl 8) or
            (data[2].toUInt() and 0xFFu)
        val w15 = ((data[3].toUInt() and 0xFFu) shl 24) or
            ((data[4].toUInt() and 0xFFu) shl 16) or
            ((data[5].toUInt() and 0xFFu) shl 8) or
            (data[6].toUInt() and 0xFFu)
        words.add(w14)
        words.add(w15)
        for (index in 16 until 30) {
            var value = SHA256_SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                value += if (index == 16) {
                    sigma1(words[index - 2]) xor SHA256_SIGMA1_ADJUSTMENT
                } else {
                    sigma1(words[index - 2])
                }
            }
            if (index - 7 >= 14) {
                value += words[index - 7]
            }
            if (index - 15 >= 14) {
                value += if (index == 29) {
                    sigma0(words[index - 15]) xor SHA256_SIGMA0_ADJUSTMENT
                } else {
                    sigma0(words[index - 15])
                }
            }
            words.add(value)
        }
        words.add(
            sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
                SHA256_ADJUSTMENT - SHA256_ROUND_CONSTANTS[14],
        )
        expandSha256Schedule(words, 31)
        val working = sha256Rounds(SHA256_STATE, words.toUIntArray(), 14, SHA256_BLOCK_CONSTANTS)
        return UIntArray(8) { SHA256_INITIAL[it] + working[it] }
    }

    /**
     * Patched SHA-256 digest of [data]: the first 7 bytes feed
     * [sha256Init]; the rest plus padding is processed as standard
     * blocks. The length field is (57 + data.size) * 8 bits.
     */
    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7)
        val length = 57 + data.size
        val tail = data.copyOfRange(7, data.size)
        val padZeros = ((55 - length) % 64 + 64) % 64
        val padded = ByteArray(tail.size + 1 + padZeros + 8)
        tail.copyInto(padded, 0)
        padded[tail.size] = 0x80.toByte()
        putBe64(padded, tail.size + 1 + padZeros, length.toLong() * 8L)
        var state = sha256Init(data.copyOfRange(0, 7))
        var offset = 0
        while (offset < padded.size) {
            val words = UIntArray(16) { i ->
                val o = offset + i * 4
                ((padded[o].toUInt() and 0xFFu) shl 24) or
                    ((padded[o + 1].toUInt() and 0xFFu) shl 16) or
                    ((padded[o + 2].toUInt() and 0xFFu) shl 8) or
                    (padded[o + 3].toUInt() and 0xFFu)
            }
            val expanded = words.toMutableList()
            expandSha256Schedule(expanded)
            val working = sha256Rounds(state, expanded.toUIntArray(), 0, SHA256_ROUND_CONSTANTS)
            state = UIntArray(8) { state[it] + working[it] }
            offset += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) putBe32(out, i * 4, state[i])
        return out
    }

    // --- CS64 checksum -----------------------------------------------

    private fun wordsLe4Even(data: ByteArray): List<UInt> {
        val pad = (-data.size) % 4
        val paddedSize = data.size + if (pad < 0) pad + 4 else pad
        if (paddedSize == 0) return emptyList()
        val padded = ByteArray(paddedSize)
        data.copyInto(padded, 0)
        val words = ArrayList<UInt>(paddedSize / 4)
        var o = 0
        while (o < paddedSize) {
            words.add(
                (padded[o].toUInt() and 0xFFu) or
                    ((padded[o + 1].toUInt() and 0xFFu) shl 8) or
                    ((padded[o + 2].toUInt() and 0xFFu) shl 16) or
                    ((padded[o + 3].toUInt() and 0xFFu) shl 24),
            )
            o += 4
        }
        if (words.size % 2 == 1) words.add(0u)
        return words
    }

    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<UInt, UInt> {
        val keyA = getLe32(digest, 0) or 1u
        val keyB = getLe32(digest, 4) or 1u
        val factors = arrayOf(keyA * CS64_FACTOR, keyB * CS64_FACTOR)
        val terms = ArrayList<UInt>()
        val offsets = ArrayList<UInt>()
        for ((index, pair) in CS64_COEFFICIENTS.withIndex()) {
            terms.add(pair.first * factors[index % 2])
            offsets.add(pair.second)
        }
        val prefixed = ByteArray(data.size + 1)
        data.copyInto(prefixed, 1)
        for ((index, word) in wordsLe4Even(prefixed).withIndex()) {
            var term = word * (if (index % 2 == 0) keyA else keyB)
            var offset = rol16(word) * (if (index % 2 == 0) 0xEF0569FBu else 0xC31713DBu)
            if (index == 0) {
                term += CS64_ADJUSTMENT0 * factors[0]
                offset += CS64_ADJUSTMENT1
            }
            terms.add(term)
            offsets.add(offset)
        }
        var swapAcc = 0u
        var swapLast = 0u
        var state = 0u
        var acc = 0u
        var index = 0
        while (index < terms.size) {
            val x = terms[index]
            val y = terms[index + 1]
            var t = rol16(offsets[index] + x)
            var q = t * 0x76F50F34u
            swapAcc += rol16(q) * 0xC3EFEA97u + q
            t = rol16(offsets[index + 1] + y)
            q = t * 0x1881CE3Cu
            swapLast = rol16(q) * 0x35BD1EC9u + q
            swapAcc += swapLast
            state = state * keyA + x
            state = rol16(state) * 0xCF98B111u
            state = rol16(state) * 0x87085B9Fu
            state = rol16(state) * 0x12CEB96Du
            state = rol16(state) * 0x257E1D83u
            acc += state
            t = state * keyB + y
            t = rol16(t) * 0xA27416F5u
            t = rol16(t) * 0xD38396FFu
            state = rol16(rol16(t) * 0x7C932B89u) * 0xBFA49F69u
            acc += state
            index += 2
        }
        return (swapLast xor state) to (swapAcc xor acc)
    }

    // --- byte helpers --------------------------------------------------

    private fun getLe32(bytes: ByteArray, offset: Int): UInt =
        (bytes[offset].toUInt() and 0xFFu) or
            ((bytes[offset + 1].toUInt() and 0xFFu) shl 8) or
            ((bytes[offset + 2].toUInt() and 0xFFu) shl 16) or
            ((bytes[offset + 3].toUInt() and 0xFFu) shl 24)

    private fun putLe32(bytes: ByteArray, offset: Int, value: UInt) {
        bytes[offset] = (value and 0xFFu).toByte()
        bytes[offset + 1] = ((value shr 8) and 0xFFu).toByte()
        bytes[offset + 2] = ((value shr 16) and 0xFFu).toByte()
        bytes[offset + 3] = ((value shr 24) and 0xFFu).toByte()
    }

    private fun putBe32(bytes: ByteArray, offset: Int, value: UInt) {
        bytes[offset] = ((value shr 24) and 0xFFu).toByte()
        bytes[offset + 1] = ((value shr 16) and 0xFFu).toByte()
        bytes[offset + 2] = ((value shr 8) and 0xFFu).toByte()
        bytes[offset + 3] = (value and 0xFFu).toByte()
    }

    private fun putBe64(bytes: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            bytes[offset + i] = ((value ushr (56 - i * 8)) and 0xFFL).toByte()
        }
    }

    private fun ByteArray.toHexUpper(): String {
        val hex = "0123456789ABCDEF"
        val out = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            out.append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
        return out.toString()
    }
}
