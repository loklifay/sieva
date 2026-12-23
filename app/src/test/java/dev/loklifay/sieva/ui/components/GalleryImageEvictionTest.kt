package dev.loklifay.sieva.ui.components

import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import coil3.request.Options
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GalleryImageEvictionTest {
    private val context = RuntimeEnvironment.getApplication()
    private val cache = MemoryCache.Builder().maxSizeBytes(CACHE_BYTES).build()
    private val loader = ImageLoader.Builder(context).memoryCache { cache }.build()

    @Test
    fun `a gallery request is cached under its uri`() {
        val request = galleryImageRequestBuilder(context, image(1)).build()
        val options = Options(context)
        val mapped = loader.components.map(request.data, options)

        assertEquals(image(1).uri, loader.components.key(mapped, options))
    }

    @Test
    fun `eviction drops every cached size and version of the image and nothing else`() {
        val value = MemoryCache.Value(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImage())
        val kept = MemoryCache.Key(image(10).uri, mapOf("v" to "0:1000"))
        listOf(
            MemoryCache.Key(image(1).uri, mapOf("v" to "0:1000")),
            MemoryCache.Key(image(1).uri, mapOf("v" to "5:2000", "coil#size" to "256x256")),
            kept,
        ).forEach { cache[it] = value }

        loader.evictGalleryImages(listOf(image(1)))

        assertEquals(setOf(kept), cache.keys)
    }

    @Test
    fun `an album cover shares the key of its photo and an edit changes it`() {
        val photo = image(1)
        val album = GalleryAlbum("Camera", 1, photo.uri, photo.dateModifiedSeconds, photo.sizeBytes)
        val cover = albumCoverRequest(context, album)
        val options = Options(context)

        assertEquals(photo.uri, loader.components.key(loader.components.map(cover.data, options), options))
        val photoExtras = galleryImageRequestBuilder(context, photo).build().memoryCacheKeyExtras
        assertEquals(photoExtras, cover.memoryCacheKeyExtras)
        listOf(album.copy(coverDateModifiedSeconds = 5), album.copy(coverSizeBytes = 2_000)).forEach {
            assertNotEquals(cover.memoryCacheKeyExtras, albumCoverRequest(context, it).memoryCacheKeyExtras)
        }
    }

    private fun image(id: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = "$id.jpg",
        sizeBytes = 1_000,
        width = 10,
        height = 10,
        dateModifiedSeconds = 0,
        bucketName = null,
    )

    private companion object {
        const val CACHE_BYTES = 1_000_000L
    }
}
