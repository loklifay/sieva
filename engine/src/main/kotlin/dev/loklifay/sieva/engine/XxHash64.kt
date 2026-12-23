package dev.loklifay.sieva.engine

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream

/**
 * Streaming XXH64 in pure Kotlin. [digest] does not depend on how input is split across [update] calls.
 * Matches the reference with seed 0 (empty input hashes to `0xEF46DB3751D8E999`).
 */
@Suppress("MagicNumber")
class XxHash64(private val seed: Long = 0L) {
    private var v1 = seed + PRIME1 + PRIME2
    private var v2 = seed + PRIME2
    private var v3 = seed
    private var v4 = seed - PRIME1
    private val memory = ByteArray(BLOCK)
    private var memSize = 0
    private var totalLen = 0L

    /** Feeds `input[offset, offset + length)`. */
    fun update(input: ByteArray, offset: Int = 0, length: Int = input.size - offset): XxHash64 {
        if (offset < 0 || length < 0 || offset > input.size - length) {
            throw IndexOutOfBoundsException("range [$offset, +$length) is outside an array of ${input.size}")
        }
        var p = offset
        val end = offset + length
        totalLen += length

        if (memSize + length < BLOCK) {
            input.copyInto(memory, memSize, p, end)
            memSize += length
            return this
        }

        if (memSize > 0) {
            val fill = BLOCK - memSize
            input.copyInto(memory, memSize, p, p + fill)
            v1 = round(v1, readLong(memory, 0))
            v2 = round(v2, readLong(memory, 8))
            v3 = round(v3, readLong(memory, 16))
            v4 = round(v4, readLong(memory, 24))
            p += fill
            memSize = 0
        }

        if (p <= end - BLOCK) {
            val limit = end - BLOCK
            var a = v1
            var b = v2
            var c = v3
            var d = v4
            while (p <= limit) {
                a = round(a, readLong(input, p)); p += 8
                b = round(b, readLong(input, p)); p += 8
                c = round(c, readLong(input, p)); p += 8
                d = round(d, readLong(input, p)); p += 8
            }
            v1 = a
            v2 = b
            v3 = c
            v4 = d
        }

        if (p < end) {
            input.copyInto(memory, 0, p, end)
            memSize = end - p
        }
        return this
    }

    fun digest(): Long {
        var h: Long = if (totalLen >= BLOCK) {
            var acc = rotl(v1, 1) + rotl(v2, 7) + rotl(v3, 12) + rotl(v4, 18)
            acc = mergeRound(acc, v1)
            acc = mergeRound(acc, v2)
            acc = mergeRound(acc, v3)
            acc = mergeRound(acc, v4)
            acc
        } else {
            seed + PRIME5
        }
        h += totalLen

        var p = 0
        while (p + 8 <= memSize) {
            h = h xor round(0L, readLong(memory, p))
            h = rotl(h, 27) * PRIME1 + PRIME4
            p += 8
        }
        if (p + 4 <= memSize) {
            h = h xor ((readInt(memory, p).toLong() and 0xFFFFFFFFL) * PRIME1)
            h = rotl(h, 23) * PRIME2 + PRIME3
            p += 4
        }
        while (p < memSize) {
            h = h xor ((memory[p].toLong() and 0xFFL) * PRIME5)
            h = rotl(h, 11) * PRIME1
            p++
        }

        h = h xor (h ushr 33)
        h *= PRIME2
        h = h xor (h ushr 29)
        h *= PRIME3
        h = h xor (h ushr 32)
        return h
    }

    /** Checks for cancellation before every chunk. [onBytes] receives each chunk's size. */
    suspend fun update(
        input: InputStream,
        bufferSize: Int = DEFAULT_STREAM_BUFFER,
        onBytes: (Long) -> Unit = {},
    ): XxHash64 {
        require(bufferSize > 0) { "bufferSize must be positive: $bufferSize" }
        val buffer = ByteArray(bufferSize)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) return this
            update(buffer, 0, read)
            onBytes(read.toLong())
        }
    }

    /** The digest as a fixed-width 16-char hex string. */
    fun digestHex(): String = HEX.let {
        val value = digest()
        val chars = CharArray(16)
        for (i in 0 until 16) chars[15 - i] = it[((value ushr (i * 4)) and 0xF).toInt()]
        String(chars)
    }

    companion object {
        private const val PRIME1 = -0x61c8864e7a143579L // 0x9E3779B185EBCA87
        private const val PRIME2 = -0x3d4d51c2d82b14b1L // 0xC2B2AE3D27D4EB4F
        private const val PRIME3 = 0x165667B19E3779F9L
        private const val PRIME4 = -0x7a1435883d4d519dL // 0x85EBCA77C2B2AE63
        private const val PRIME5 = 0x27D4EB2F165667C5L
        private const val BLOCK = 32
        private const val DEFAULT_STREAM_BUFFER = 256 * 1024
        private val HEX = "0123456789abcdef".toCharArray()

        fun hash(data: ByteArray, seed: Long = 0L): Long = XxHash64(seed).update(data).digest()

        private fun round(acc: Long, input: Long): Long {
            val a = acc + input * PRIME2
            return rotl(a, 31) * PRIME1
        }

        private fun mergeRound(acc: Long, value: Long): Long {
            val a = acc xor round(0L, value)
            return a * PRIME1 + PRIME4
        }

        private fun rotl(x: Long, r: Int): Long = (x shl r) or (x ushr (64 - r))

        private fun readLong(data: ByteArray, i: Int): Long =
            (data[i].toLong() and 0xFF) or
                ((data[i + 1].toLong() and 0xFF) shl 8) or
                ((data[i + 2].toLong() and 0xFF) shl 16) or
                ((data[i + 3].toLong() and 0xFF) shl 24) or
                ((data[i + 4].toLong() and 0xFF) shl 32) or
                ((data[i + 5].toLong() and 0xFF) shl 40) or
                ((data[i + 6].toLong() and 0xFF) shl 48) or
                ((data[i + 7].toLong() and 0xFF) shl 56)

        private fun readInt(data: ByteArray, i: Int): Int =
            (data[i].toInt() and 0xFF) or
                ((data[i + 1].toInt() and 0xFF) shl 8) or
                ((data[i + 2].toInt() and 0xFF) shl 16) or
                ((data[i + 3].toInt() and 0xFF) shl 24)
    }
}
