package dev.loklifay.sieva.data.media

import android.net.Uri
import android.provider.MediaStore
import dev.loklifay.sieva.engine.model.MediaItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Random
import javax.imageio.ImageIO

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaStoreContentReaderTest {
    private val context = RuntimeEnvironment.getApplication()
    private val reader = MediaStoreContentReader(context)

    @Test
    fun `perceptualHash reads a JPEG`() = runTest {
        val image = serve("photo.jpg", encode("jpg"))

        assertNotNull(reader.perceptualHash(image))
    }

    @Test
    fun `perceptualHash is null when any of its opens fails`() = runTest {
        for (failingOpen in 1..OPENS_PER_PERCEPTUAL_HASH) {
            val image = serve("photo-$failingOpen.jpg", encode("jpg"), failingOpen)

            assertNull("open $failingOpen failed", reader.perceptualHash(image))
        }
    }

    @Test
    fun `pixelDigest reads a PNG`() = runTest {
        assertNotNull(reader.pixelDigest(serve("still.png", encode("png"))))
    }

    @Test
    fun `pixelDigest skips a GIF`() = runTest {
        assertNull(reader.pixelDigest(serve("animation.gif", encode("gif"))))
    }

    @Test
    fun `pixelDigest skips an animated PNG`() = runTest {
        val still = encode("png")
        // An acTL chunk of one frame, right after the signature and IHDR. The decoder does not check its CRC.
        val control = byteArrayOf(0, 0, 0, 8) + "acTL".toByteArray() + ByteArray(12)
        val animated = still.copyOf(PNG_HEADER_BYTES) + control + still.drop(PNG_HEADER_BYTES)

        assertNotNull(reader.perceptualHash(serve("animated-hash.png", animated)))
        assertNull(reader.pixelDigest(serve("animated.png", animated)))
    }

    @Test
    fun `contentDigest tells the original from the redacted copy`() = runTest {
        val image = serve("photo.jpg", encode("jpg"))
        val plain = Uri.parse("content://media/external/images/media/1")
        val original = MediaStore.setRequireOriginal(plain)
        val item = image.copy(uri = plain.toString())
        val resolver = shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(plain) { ByteArrayInputStream(byteArrayOf(1)) }
        resolver.registerInputStreamSupplier(original) { throw UnsupportedOperationException("no permission") }

        assertEquals(false, reader.contentDigest(item) {}?.original)

        resolver.registerInputStreamSupplier(original) { ByteArrayInputStream(byteArrayOf(2)) }
        assertEquals(true, reader.contentDigest(item) {}?.original)
    }

    /** A change of these bits invalidates every cached perceptual hash. */
    @Test
    fun `perceptualHash of a fixed colour PNG is pinned`() = runTest {
        val hash = reader.perceptualHash(servePinned())

        assertEquals(PINNED_PHASH, hash?.bits?.joinToString("") { "%016x".format(it) })
    }

    /** A change of these bins invalidates every cached colour histogram. */
    @Test
    fun `colorHistogram of a fixed colour PNG is pinned`() = runTest {
        val histogram = reader.colorHistogram(servePinned())

        assertEquals(PINNED_HISTOGRAM, histogram?.joinToString(","))
    }

    /** A change of this digest invalidates every cached pixel digest. */
    @Test
    fun `pixelDigest of a fixed colour PNG is pinned`() = runTest {
        assertEquals(PINNED_DIGEST, reader.pixelDigest(servePinned()))
    }

    private fun servePinned() = serve("pinned.png", texturedPng(), width = PINNED_WIDTH, height = PINNED_HEIGHT)

    // Independent random channels per block make every luma weight matter, and the size forces inSampleSize 2.
    private fun texturedPng(): ByteArray {
        val random = Random(PINNED_SEED)
        val blocks = Array(PINNED_HEIGHT / BLOCK) { IntArray(PINNED_WIDTH / BLOCK) { random.nextInt(0x1000000) } }
        val image = BufferedImage(PINNED_WIDTH, PINNED_HEIGHT, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until PINNED_HEIGHT) {
            for (x in 0 until PINNED_WIDTH) image.setRGB(x, y, blocks[y / BLOCK][x / BLOCK])
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun encode(format: String): ByteArray {
        val image = BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) image.setRGB(x, y, (x * 4 shl 16) or (y * 4 shl 8))
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, format, it) }.toByteArray()
    }

    /** Serves [bytes] at a file URI that does not exist on disk, so open number [failingOpen] fails. */
    private fun serve(
        name: String,
        bytes: ByteArray,
        failingOpen: Int = 0,
        width: Int = SIDE,
        height: Int = SIDE,
    ): MediaItem {
        val uri = Uri.parse("file:///sieva-test-missing/$name")
        var opens = 0
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            opens++
            // A null supplier result makes the shadow open the real path, which throws FileNotFoundException.
            if (opens == failingOpen) null else ByteArrayInputStream(bytes) as InputStream
        }
        return MediaItem(1L, uri.toString(), name, bytes.size.toLong(), width, height, 0L, null)
    }

    private companion object {
        const val SIDE = 64
        const val PNG_HEADER_BYTES = 33
        const val OPENS_PER_PERCEPTUAL_HASH = 3
        const val PINNED_SEED = 20261211L
        const val PINNED_WIDTH = 300
        const val PINNED_HEIGHT = 200
        const val BLOCK = 10
        const val PINNED_PHASH = "b8dacdbf10648157afae0dd7cdc18668a5b54c0700bb7af8bf0c217cca1da343"
        const val PINNED_DIGEST = "427f60c2b7d62bdf"
        const val PINNED_HISTOGRAM = "2,0,1,5,4,4,5,7,2,4,5,4,4,4,7,1,7,5,5,2,3,4,5,1,8,8,6,4,3,5,12,1," +
            "3,2,5,6,1,0,2,1,5,4,5,7,8,2,3,3,3,4,2,1,5,7,1,4,2,3,6,2,4,4,1,12"
    }
}
