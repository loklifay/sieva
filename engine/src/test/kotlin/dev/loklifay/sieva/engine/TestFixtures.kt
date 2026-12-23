package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import java.util.concurrent.ConcurrentLinkedQueue

internal fun image(id: Long, size: Long = 1_000, width: Int = 100, height: Int = 100) =
    MediaItem(id, "id://$id", "$id.jpg", size, width, height, 0, null)

/** A hash with exactly the bits in [set] on. */
internal fun hashWithBits(set: IntRange): PerceptualHash {
    val words = LongArray(PerceptualHash.WORDS)
    for (bit in set) words[bit / 64] = words[bit / 64] or (1L shl (bit % 64))
    return PerceptualHash(words)
}

internal val similar90 = ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0)

internal fun ids(groups: List<DuplicateGroup>) = groups.map { group -> group.items.map { it.media.id } }

internal class ListImageSource(private val items: List<MediaItem>) : MediaSource {
    override suspend fun items(kind: MediaKind, minSizeBytes: Long) =
        items.filter { it.kind == kind && it.sizeBytes >= minSizeBytes }
    override suspend fun albums(kinds: Set<MediaKind>) = emptyList<GalleryAlbum>()
    override suspend fun favoriteIds(kind: MediaKind, ids: Collection<Long>) = emptySet<Long>()
}

/** [phashes] win over [grids] for the same photo. */
internal class FakeReader(
    val hashes: Map<Long, String> = emptyMap(),
    val grids: Map<Long, FloatArray> = emptyMap(),
    val pixels: Map<Long, String> = emptyMap(),
    val histograms: Map<Long, IntArray> = emptyMap(),
    val phashes: Map<Long, PerceptualHash> = emptyMap(),
    val pixelsFailOnce: Set<Long> = emptySet(),
) : ContentReader {
    val pixelReads = ConcurrentLinkedQueue<Long>()

    override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit) = hashes[item.id]
    override suspend fun perceptualHash(image: MediaItem) =
        phashes[image.id] ?: grids[image.id]?.let { PerceptualHasher.hash(it) }
    override suspend fun pixelDigest(image: MediaItem): String? {
        val firstRead = image.id !in pixelReads
        pixelReads.add(image.id)
        return if (firstRead && image.id in pixelsFailOnce) null else pixels[image.id]
    }
    override suspend fun colorHistogram(image: MediaItem) = histograms[image.id]
}

internal class FakeExclusions(
    private val denied: Set<Pair<Long, Long>> = emptySet(),
    private val hidden: Set<Set<Long>> = emptySet(),
) : ExclusionRules {
    override fun isPairDenied(a: Long, b: Long): Boolean = (a to b) in denied || (b to a) in denied
    override fun isGroupHidden(memberIds: List<Long>): Boolean = memberIds.toSet() in hidden
}
