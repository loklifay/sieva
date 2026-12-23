package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.data.media.ContentDigest
import dev.loklifay.sieva.data.media.MediaContentReader
import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class CachingContentReaderTest {
    @TempDir
    lateinit var dir: File

    private class FakeReader : MediaContentReader {
        var digest = ContentDigest("redacted", original = false)
        var frames = FrameSignature(List(FrameSignature.FRAME_COUNT) { null }, complete = false)
        var reads = 0

        override suspend fun contentDigest(item: MediaItem, onBytes: (Long) -> Unit): ContentDigest {
            reads++
            return digest
        }

        override suspend fun frameSignature(video: MediaItem): FrameSignature {
            reads++
            return frames
        }

        override suspend fun perceptualHash(image: MediaItem): PerceptualHash? = null

        override suspend fun pixelDigest(image: MediaItem): String? = null
    }

    private val delegate = FakeReader()
    private val video = MediaItem(1, "id://1", "1", 2_000, 100, 100, 100, null, kind = MediaKind.VIDEO)

    @Test
    fun `only a digest of the original bytes is cached`() = runTest {
        val reader = CachingContentReader(delegate, ScanCaches(dir).apply { setEnabled(true) })
        assertEquals("redacted", reader.contentHash(video) {})

        delegate.digest = ContentDigest("original", original = true)
        repeat(2) { assertEquals("original", reader.contentHash(video) {}) }
        assertEquals(2, delegate.reads)
    }

    @Test
    fun `a signature with unread frames is used once and read again`() = runTest {
        val reader = CachingContentReader(delegate, ScanCaches(dir).apply { setEnabled(true) })
        assertEquals(delegate.frames, reader.frameSignature(video))

        // A flat frame leaves a gap in a complete signature.
        val complete = FrameSignature(
            List(FrameSignature.FRAME_COUNT) { if (it == 0) null else PerceptualHash(LongArray(PerceptualHash.WORDS)) },
        )
        delegate.frames = complete
        repeat(2) { assertEquals(complete, reader.frameSignature(video)) }
        assertEquals(2, delegate.reads)
    }
}
