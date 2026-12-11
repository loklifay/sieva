package dev.loklifay.sieva.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.random.Random

class XxHash64Test {

    @Test
    fun `a non-positive stream buffer is refused`() = runTest {
        val failure = runCatching { XxHash64().update(ByteArrayInputStream(ByteArray(4)), bufferSize = 0) }

        assertTrue(failure.exceptionOrNull() is IllegalArgumentException, "$failure")
    }

    @Test
    fun `empty input matches the reference vector`() {
        // Canonical XXH64 test vector for the empty input with seed 0.
        assertEquals(0xEF46DB3751D8E999uL.toLong(), XxHash64.hash(ByteArray(0)))
    }

    // Reference values from Bun's xxHash64 over input byte i = (i * 31 + 7) and 0xFF.
    private fun patterned(length: Int) = ByteArray(length) { ((it * 31 + 7) and 0xFF).toByte() }

    @Test
    fun `patterned inputs match independent reference values`() {
        val expected = listOf(
            1 to 0xa96c7f0ce858bbb7uL,
            3 to 0x56e6957632a487f9uL,
            4 to 0xc60d15b1e3ff8f04uL,
            8 to 0x3da5c7aa269683e0uL,
            31 to 0x4a74f3a1a39ad4a1uL,
            32 to 0x8d57d6a4671cc43duL,
            33 to 0x62c9fd21ed857664uL,
            100 to 0xefa0ad2d3e70c151uL,
            1000 to 0x99594f4828043d35uL,
        )
        for ((length, digest) in expected) {
            assertEquals(digest.toLong(), XxHash64.hash(patterned(length)), "length $length")
        }
    }

    @Test
    fun `a non-zero seed matches independent reference values`() {
        val seed = 0x9E3779B1L
        val expected = listOf(
            0 to 0xac75fda2929b17efuL,
            5 to 0x840b6a418001cba3uL,
            33 to 0x5a653650552f822cuL,
            1000 to 0xf8735ce614aeb002uL,
        )
        for ((length, digest) in expected) {
            assertEquals(digest.toLong(), XxHash64.hash(patterned(length), seed), "length $length")
        }
    }

    @Test
    fun `an offset without a length hashes the rest of the array`() {
        val data = patterned(100)
        assertEquals(XxHash64.hash(data.copyOfRange(10, 100)), XxHash64().update(data, 10).digest())
    }

    @Test
    fun `an out-of-range update is refused before it changes the state`() {
        val data = patterned(40)
        val hasher = XxHash64().update(data, 0, 5)
        assertThrows(IndexOutOfBoundsException::class.java) { hasher.update(data, 30, 20) }
        assertThrows(IndexOutOfBoundsException::class.java) { hasher.update(data, -1, 2) }
        assertThrows(IndexOutOfBoundsException::class.java) { hasher.update(data, 0, -1) }
        assertEquals(XxHash64.hash(data.copyOfRange(0, 5)), hasher.digest())
    }

    @Test
    fun `hashing is deterministic`() {
        val data = Random(1).nextBytes(500)
        assertEquals(XxHash64.hash(data), XxHash64.hash(data.copyOf()))
    }

    @Test
    fun `different inputs hash differently`() {
        val a = XxHash64.hash(byteArrayOf(1, 2, 3))
        val b = XxHash64.hash(byteArrayOf(1, 2, 4))
        assertNotEquals(a, b)
    }

    @Test
    fun `streaming in any chunking equals the one-shot digest`() {
        // 1000 bytes cross the 32-byte block boundary many times. Odd chunk sizes exercise the carry buffer.
        val data = Random(7).nextBytes(1000)
        val oneShot = XxHash64.hash(data)
        for (chunk in intArrayOf(1, 7, 31, 32, 33, 256)) {
            val hasher = XxHash64()
            var offset = 0
            while (offset < data.size) {
                val length = minOf(chunk, data.size - offset)
                hasher.update(data, offset, length)
                offset += length
            }
            assertEquals(oneShot, hasher.digest(), "chunk size $chunk diverged")
        }
    }

    @Test
    fun `digestHex is a fixed-width 16-char hex string`() {
        val hex = XxHash64().update(byteArrayOf(0)).digestHex()
        assertEquals(16, hex.length)
        assertEquals(hex, hex.lowercase())
    }

    @Test
    fun `hashing a stream matches hashing its bytes for any buffer size`() = runTest {
        val data = Random(3).nextBytes(10_000)
        for (buffer in listOf(1, 31, 32, 4_096, 100_000)) {
            val streamed = XxHash64().update(ByteArrayInputStream(data), buffer).digest()
            assertEquals(XxHash64.hash(data), streamed, "buffer $buffer")
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `hashing a stream stops at the next chunk once cancelled`() = runTest {
        var reads = 0
        val job = launch {
            val self = coroutineContext.job
            val endless = object : InputStream() {
                override fun read(): Int = 0
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (++reads == 3) self.cancel()
                    return len
                }
            }
            XxHash64().update(endless, bufferSize = 16)
        }
        advanceUntilIdle()

        assertTrue(job.isCancelled)
        assertEquals(3, reads)
    }
}
