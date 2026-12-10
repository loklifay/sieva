package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.GalleryImage

internal fun image(id: Long, size: Long = 1_000, width: Int = 100, height: Int = 100) =
    GalleryImage(id, "id://$id", "$id.jpg", size, width, height, 0, null)

internal class ListImageSource(private val items: List<GalleryImage>) : GalleryImageSource {
    override suspend fun images(minSizeBytes: Long) = items.filter { it.sizeBytes >= minSizeBytes }
    override suspend fun albums() = emptyList<GalleryAlbum>()
}
