package dev.loklifay.sieva.data.media

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.random.Random

class StreamsEqualTest {
    private val data = Random(1).nextBytes(700_000)

    /** Returns at most [most] bytes per read, as a provider's pipe does. */
    private class Trickle(bytes: ByteArray, private val most: Int) : InputStream() {
        private val source = ByteArrayInputStream(bytes)

        override fun read(): Int = source.read()

        override fun read(target: ByteArray, offset: Int, length: Int): Int =
            source.read(target, offset, minOf(length, most))
    }

    @Test
    fun `equal content is equal however it arrives`() = runTest {
        var read = 0L
        assertTrue(streamsEqual(ByteArrayInputStream(data), Trickle(data, 777)) { read += it })
        assertEquals(data.size.toLong(), read)
        assertTrue(streamsEqual(ByteArrayInputStream(ByteArray(0)), ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun `one differing byte or a missing tail is a difference`() = runTest {
        val flipped = data.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertFalse(streamsEqual(ByteArrayInputStream(data), ByteArrayInputStream(flipped)))
        assertFalse(streamsEqual(ByteArrayInputStream(data), ByteArrayInputStream(data.copyOf(data.size - 1))))
    }

    @Test
    fun `a difference stops the reading`() = runTest {
        val second = ByteArrayInputStream(data)
        assertFalse(streamsEqual(ByteArrayInputStream(ByteArray(data.size)), second))
        assertTrue(second.available() > 0)
    }
}
