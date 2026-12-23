package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import kotlin.math.abs

interface MediaSource {
    /** In no particular order. */
    suspend fun items(kind: MediaKind, minSizeBytes: Long): List<MediaItem>

    /** Files of all [kinds] are counted together. */
    suspend fun albums(kinds: Set<MediaKind>): List<GalleryAlbum>

    /** Empty where the platform has no favourites. */
    suspend fun favoriteIds(kind: MediaKind, ids: Collection<Long>): Set<Long>
}

/** Every method returns null when the file cannot be read. */
interface ContentReader {
    /** Hex digest of the original bytes. [onBytes] receives the size of each chunk read. */
    suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit = {}): String?

    /** EXIF orientation is applied. */
    suspend fun perceptualHash(image: MediaItem): PerceptualHash?

    suspend fun pixelDigest(image: MediaItem): String?

    /** Colour histogram of [ColorHistogram.SIZE] bins, null by default for readers without colour support. */
    suspend fun colorHistogram(image: MediaItem): IntArray? = null

    /** Frames are taken at [FrameSignature.frameTimeUs]. Null for readers without video. */
    suspend fun frameSignature(video: MediaItem): FrameSignature? = null
}

private const val ASPECT_TOLERANCE = 0.1f

/** Keeps a portrait and a landscape apart. Unknown dimensions match anything. */
internal fun aspectCompatible(a: MediaItem, b: MediaItem): Boolean {
    if (a.pixels == 0L || b.pixels == 0L) return true
    return abs(a.aspect - b.aspect) <= ASPECT_TOLERANCE
}
