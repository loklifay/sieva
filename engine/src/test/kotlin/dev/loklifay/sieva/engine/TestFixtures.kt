package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind

internal fun image(id: Long, size: Long = 1_000, width: Int = 100, height: Int = 100) =
    MediaItem(id, "id://$id", "$id.jpg", size, width, height, 0, null)

internal fun hashWithBits(set: IntRange): PerceptualHash {
    val words = LongArray(PerceptualHash.WORDS)
    for (bit in set) words[bit / 64] = words[bit / 64] or (1L shl (bit % 64))
    return PerceptualHash(words)
}

internal class ListImageSource(private val items: List<MediaItem>) : MediaSource {
    override suspend fun items(kind: MediaKind, minSizeBytes: Long) =
        items.filter { it.kind == kind && it.sizeBytes >= minSizeBytes }
    override suspend fun albums(kinds: Set<MediaKind>) = emptyList<GalleryAlbum>()
    override suspend fun favoriteIds(kind: MediaKind, ids: Collection<Long>) = emptySet<Long>()
}
