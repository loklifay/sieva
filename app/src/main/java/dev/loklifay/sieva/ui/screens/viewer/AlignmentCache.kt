package dev.loklifay.sieva.ui.screens.viewer

import androidx.compose.ui.geometry.Offset
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.ui.components.cacheVersion

/** The last few diff alignments, keyed by the ordered pair of photo versions. Main thread only. */
internal class AlignmentCache(private val capacity: Int = ALIGNMENT_CACHE_SIZE) {
    private data class Key(val baseId: Long, val baseVersion: String, val overlayId: Long, val overlayVersion: String)

    private val entries = object : LinkedHashMap<Key, Offset>(capacity, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Offset>?): Boolean = size > capacity
    }

    operator fun get(base: GalleryImage, overlay: GalleryImage): Offset? = entries[key(base, overlay)]

    operator fun set(base: GalleryImage, overlay: GalleryImage, offset: Offset) {
        entries[key(base, overlay)] = offset
    }

    private fun key(base: GalleryImage, overlay: GalleryImage) =
        Key(base.id, base.cacheVersion(), overlay.id, overlay.cacheVersion())
}

private const val ALIGNMENT_CACHE_SIZE = 8
private const val LOAD_FACTOR = 0.75f
