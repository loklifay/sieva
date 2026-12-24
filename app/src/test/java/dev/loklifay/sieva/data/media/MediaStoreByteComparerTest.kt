package dev.loklifay.sieva.data.media

import android.net.Uri
import android.provider.MediaStore
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [30])
class MediaStoreByteComparerTest {
    private val context = RuntimeEnvironment.getApplication()
    private val comparer = MediaStoreByteComparer(context)

    private fun item(id: Long, kind: MediaKind = MediaKind.PHOTO) =
        MediaItem(id, "content://media/external/file/$id", "$id", 1, 1, 1, 0, null, kind = kind)

    /** Serves one byte per file, null failing the read. [original] is what the unredacted URI gives. */
    private fun serve(item: MediaItem, plain: Int?, original: Int? = null) {
        val uri = Uri.parse(item.uri)
        val resolver = shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(uri) { stream(plain) ?: throw IOException("busy") }
        resolver.registerInputStreamSupplier(MediaStore.setRequireOriginal(uri)) {
            stream(original) ?: throw UnsupportedOperationException("no permission")
        }
    }

    private fun stream(content: Int?) = content?.let { ByteArrayInputStream(byteArrayOf(it.toByte())) }

    private suspend fun compared(kind: MediaKind = MediaKind.PHOTO) = comparer.compare(item(1, kind), item(2, kind)) {}

    @Test
    fun `originals decide when both open`() = runTest {
        serve(item(1), plain = 1, original = 5)
        serve(item(2), plain = 1, original = 5)
        assertEquals(ByteMatch.SAME, compared())

        serve(item(2), plain = 1, original = 6)
        assertEquals(ByteMatch.DIFFERENT, compared())
    }

    @Test
    fun `a match found without both originals is told apart`() = runTest {
        serve(item(1), plain = 1, original = 5)
        serve(item(2), plain = 1)
        assertEquals(ByteMatch.SAME_REDACTED, compared())

        serve(item(2), plain = 2)
        assertEquals(ByteMatch.DIFFERENT, compared())
    }

    @Test
    fun `a file neither way can read is unreadable until it opens again`() = runTest {
        serve(item(1), plain = 1, original = 5)
        serve(item(2), plain = null)
        assertEquals(ByteMatch.UNREADABLE, compared())

        serve(item(2), plain = 1, original = 5)
        assertEquals(ByteMatch.SAME, compared())
    }

    @Test
    fun `audio has nothing to redact`() = runTest {
        listOf(1L, 2L).forEach { serve(item(it, MediaKind.AUDIO), plain = 1) }
        assertEquals(ByteMatch.SAME, compared(MediaKind.AUDIO))
    }

    @Test
    @Config(sdk = [28])
    fun `nothing is redacted before Android 10`() = runTest {
        val resolver = shadowOf(context.contentResolver)
        listOf(1L, 2L).forEach { id ->
            resolver.registerInputStreamSupplier(Uri.parse(item(id).uri)) { ByteArrayInputStream(byteArrayOf(1)) }
        }
        assertEquals(ByteMatch.SAME, compared())
    }
}
