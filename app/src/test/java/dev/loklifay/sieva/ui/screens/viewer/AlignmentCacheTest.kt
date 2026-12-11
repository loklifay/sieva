package dev.loklifay.sieva.ui.screens.viewer

import androidx.compose.ui.geometry.Offset
import dev.loklifay.sieva.engine.model.GalleryImage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AlignmentCacheTest {
    private fun image(id: Long, modified: Long = 1_700_000_000) =
        GalleryImage(id, "content://m/$id", "$id.jpg", 100, 10, 10, modified, null)

    private val offset = Offset(0.1f, -0.05f)

    @Test
    fun `a stored offset is found for the same ordered pair`() {
        val cache = AlignmentCache()
        cache[image(1), image(2)] = offset
        assertEquals(offset, cache[image(1), image(2)])
    }

    @Test
    fun `the swapped pair is a different entry`() {
        val cache = AlignmentCache()
        cache[image(1), image(2)] = offset
        assertNull(cache[image(2), image(1)])
    }

    @Test
    fun `an edited photo misses the cache`() {
        val cache = AlignmentCache()
        cache[image(1), image(2)] = offset
        assertNull(cache[image(1, modified = 1_700_000_001), image(2)])
    }

    @Test
    fun `the least recently used entry is evicted`() {
        val cache = AlignmentCache(capacity = 2)
        cache[image(1), image(2)] = offset
        cache[image(3), image(4)] = offset
        cache[image(1), image(2)]
        cache[image(5), image(6)] = offset
        assertEquals(offset, cache[image(1), image(2)])
        assertNull(cache[image(3), image(4)])
    }
}
