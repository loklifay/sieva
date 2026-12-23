package dev.loklifay.sieva.data.media

import dev.loklifay.sieva.engine.ContentReader
import dev.loklifay.sieva.engine.model.MediaItem

/** [original] is false when only the copy with its location redacted could be read. */
class ContentDigest(val hex: String, val original: Boolean)

interface MediaContentReader : ContentReader {
    /** Null when the file cannot be read. */
    suspend fun contentDigest(item: MediaItem, onBytes: (Long) -> Unit): ContentDigest?

    override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit): String? =
        contentDigest(item, onBytes)?.hex
}
