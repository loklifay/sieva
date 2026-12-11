package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.engine.model.ScanResult
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * The cascade follows Rinva's: size prefilter, exact hash by (size, hash), perceptual hash + BK-tree with
 * groups formed around a representative (no transitive merge), then pixel verify.
 * A cancelled scan throws and never returns a partial set.
 */
class DuplicateScanner(
    private val source: GalleryImageSource,
    private val reader: ImageContentReader,
    private val exclusions: ExclusionRules = ExclusionRules.None,
    private val parallelism: Int = defaultParallelism(),
    private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    init {
        require(parallelism >= 1) { "parallelism must be at least 1: $parallelism" }
    }

    /** Tracks hashing outcomes so images that fail every attempt can be reported. */
    private class SkipTracker {
        private val failed = ConcurrentHashMap<Long, GalleryImage>()
        private val readable = ConcurrentHashMap.newKeySet<Long>()

        fun record(image: GalleryImage, ok: Boolean) {
            if (ok) readable.add(image.id) else failed[image.id] = image
        }

        /** Images that failed and never succeeded, ordered by path. */
        fun skipped(): List<GalleryImage> = failed.values
            .filter { it.id !in readable }
            .sortedWith(compareBy({ it.relativePath.orEmpty() }, { it.displayName }))
    }

    suspend fun scan(
        settings: ScanSettings,
        colorGate: Boolean = false,
        onProgress: (ScanProgress) -> Unit,
    ): ScanResult = coroutineScope {
        onProgress(ScanProgress(ScanPhase.SCANNING, 0, 0))
        // Scan order picks representatives and best-copy ties: newest first, id breaks equal timestamps.
        val all = source.images(settings.minFileSizeBytes)
            .filter { settings.albums.allows(it.bucketName) }
            .sortedWith(SCAN_ORDER)
        onProgress(ScanProgress(ScanPhase.SCANNING, all.size, all.size))

        val wantExact = settings.method != HashMethod.PERCEPTUAL
        val wantSimilar = settings.method != HashMethod.EXACT

        val groups = ArrayList<DuplicateGroup>()
        val taken = HashSet<Long>()
        val skip = SkipTracker()
        var nextId = 0

        if (wantExact) {
            nextId = collectExact(all, taken, groups, nextId, skip, onProgress)
        }
        if (wantSimilar) {
            val remaining = all.filter { it.id !in taken }
            nextId = collectSimilar(
                remaining, settings.similarityThreshold, groups, nextId, skip, colorGate, onProgress,
            )
        }

        onProgress(ScanProgress(ScanPhase.DONE, 1, 1))
        val byReclaimable = groups.map { it to it.reclaimableBytes }.sortedByDescending { it.second }
        ScanResult(byReclaimable.map { it.first }, skip.skipped())
    }

    private suspend fun collectExact(
        all: List<GalleryImage>,
        taken: HashSet<Long>,
        groups: MutableList<DuplicateGroup>,
        startId: Int,
        skip: SkipTracker,
        onProgress: (ScanProgress) -> Unit,
    ): Int {
        val candidates = all.groupBy { it.sizeBytes }.filterValues { it.size > 1 }.values.flatten()
        if (candidates.isEmpty()) return startId

        val counter = AtomicInteger(0)
        val total = candidates.size
        val hashes = candidates
            .mapParallel { image ->
                coroutineContext.ensureActive()
                val hash = reader.contentHash(image)
                skip.record(image, hash != null)
                emitStride(counter.incrementAndGet(), total, ScanPhase.HASHING, onProgress)
                image.id to hash
            }
            .toMap()

        var id = startId
        val byContent = candidates
            .filter { hashes[it.id] != null }
            .groupBy { it.sizeBytes to hashes[it.id] }
            .filterValues { it.size > 1 }
        for (imgs in byContent.values) {
            id = emitGroup(groups, id, imgs, MatchKind.EXACT, PERCENT)
            imgs.forEach { taken.add(it.id) }
        }
        return id
    }

    private suspend fun collectSimilar(
        remaining: List<GalleryImage>,
        threshold: Int,
        groups: MutableList<DuplicateGroup>,
        startId: Int,
        skip: SkipTracker,
        colorGate: Boolean,
        onProgress: (ScanProgress) -> Unit,
    ): Int {
        if (remaining.size < 2) return startId

        val counter = AtomicInteger(0)
        val total = remaining.size
        val hashed = remaining
            .mapParallel { image ->
                coroutineContext.ensureActive()
                val hash = reader.perceptualHash(image)
                skip.record(image, hash != null)
                emitStride(counter.incrementAndGet(), total, ScanPhase.HASHING, onProgress)
                hash?.let { image to it }
            }
            .filterNotNull()
        if (hashed.size < 2) return startId

        val images = hashed.map { it.first }
        val histograms: Map<Long, IntArray?> = if (colorGate) {
            images.mapParallel { it.id to reader.colorHistogram(it) }.toMap()
        } else {
            emptyMap()
        }
        val tree = BkTree()
        hashed.forEachIndexed { index, (_, hash) -> tree.add(index, hash) }
        val maxDistance = PerceptualHash.BIT_COUNT * (PERCENT - threshold) / PERCENT

        val used = BooleanArray(hashed.size)
        var id = startId
        for (i in hashed.indices) {
            coroutineContext.ensureActive()
            if (i % PROGRESS_STRIDE == 0) onProgress(ScanProgress(ScanPhase.COMPARING, i, hashed.size))
            if (used[i]) continue

            val representative = images[i]
            val neighbors = ArrayList<Pair<Int, Int>>()
            tree.search(hashed[i].second, maxDistance) { index, distance ->
                if (aspectCompatible(images[index], representative)) neighbors.add(index to distance)
            }
            // Scan order makes group order and the best-copy tie-break independent of tree layout.
            neighbors.sortBy { it.first }
            formAround(neighbors, representative, hashed, colorGate, histograms, onProgress)?.let { formed ->
                formed.members.forEach {
                    used[it] = true
                    tree.remove(it, hashed[it].second)
                }
                // Hidden members are still consumed so a changed subset does not re-form the group.
                if (formed is Formed.Shown) {
                    val members = formed.members.map { hashed[it] }
                    id = emitGroup(
                        groups, id, members.map { it.first }, formed.kind, formed.similarity, members.map { it.second },
                    )
                }
            }
        }
        return id
    }

    private sealed interface Formed {
        val members: List<Int>

        class Shown(override val members: List<Int>, val kind: MatchKind, val similarity: Int) : Formed

        class Hidden(override val members: List<Int>) : Formed
    }

    /**
     * The group [representative] leads from its aspect-compatible [neighbors], or null when fewer than two remain.
     * Pixel-identical copies are settled before SIMILAR-tier exclusions apply.
     */
    private suspend fun formAround(
        neighbors: List<Pair<Int, Int>>,
        representative: GalleryImage,
        hashed: List<Pair<GalleryImage, PerceptualHash>>,
        colorGate: Boolean,
        histograms: Map<Long, IntArray?>,
        onProgress: (ScanProgress) -> Unit,
    ): Formed? {
        if (neighbors.size < 2) return null
        val digests = HashMap<Long, String>()
        if (neighbors.all { it.second == 0 } &&
            samePixels(neighbors.map { hashed[it.first].first }, digests, onProgress)
        ) {
            return Formed.Shown(neighbors.map { it.first }, MatchKind.PIXELS, PERCENT)
        }

        val members = neighbors.filter { (index, _) ->
            val candidate = hashed[index].first
            !exclusions.isPairDenied(representative.id, candidate.id) &&
                (!colorGate || colorCompatible(histograms[representative.id], histograms[candidate.id]))
        }
        if (members.size < 2) return null
        val indices = members.map { it.first }
        val groupImages = indices.map { hashed[it].first }
        // The full set failed the pixel check, but the subset left by an exclusion may pass.
        val subsetPixels = members.size < neighbors.size &&
            members.all { it.second == 0 } &&
            samePixels(groupImages, digests, onProgress)
        return when {
            subsetPixels -> Formed.Shown(indices, MatchKind.PIXELS, PERCENT)
            exclusions.isGroupHidden(groupImages.map { it.id }) -> Formed.Hidden(indices)
            else -> Formed.Shown(
                indices, MatchKind.SIMILAR, Similarity.percent(indices.map { hashed[it].second }, coroutineContext),
            )
        }
    }

    /**
     * True when every member has the same dimensions and decoded-pixel digest. Stops at the first mismatch.
     * Only successful reads are cached in [digests], so a failed one is retried.
     */
    private suspend fun samePixels(
        images: List<GalleryImage>,
        digests: MutableMap<Long, String>,
        onProgress: (ScanProgress) -> Unit,
    ): Boolean {
        val first = images.first()
        if (images.any { it.width != first.width || it.height != first.height }) return false
        onProgress(ScanProgress(ScanPhase.VERIFYING, 0, 1))
        val reference = pixelDigest(first, digests) ?: return false
        for (index in 1 until images.size) {
            coroutineContext.ensureActive()
            if (pixelDigest(images[index], digests) != reference) return false
        }
        return true
    }

    private suspend fun pixelDigest(image: GalleryImage, digests: MutableMap<Long, String>): String? =
        digests[image.id] ?: reader.pixelDigest(image)?.also { digests[image.id] = it }

    private fun emitGroup(
        groups: MutableList<DuplicateGroup>,
        id: Int,
        imgs: List<GalleryImage>,
        kind: MatchKind,
        similarity: Int,
        perceptualHashes: List<PerceptualHash>? = null,
    ): Int {
        groups.add(DuplicateGroup(id, BestImageSelector.mark(imgs, kind, perceptualHashes), kind, similarity))
        return id + 1
    }

    private fun aspectCompatible(a: GalleryImage, b: GalleryImage): Boolean {
        if (a.height == 0 || b.height == 0) return true
        return abs(a.aspect - b.aspect) <= ASPECT_TOLERANCE
    }

    // Missing histograms never drop a candidate.
    private fun colorCompatible(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null) return true
        return ColorHistogram.distance(a, b) <= COLOR_GATE_MAX_DISTANCE
    }

    private fun emitStride(done: Int, total: Int, phase: ScanPhase, onProgress: (ScanProgress) -> Unit) {
        if (done % PROGRESS_STRIDE == 0 || done == total) onProgress(ScanProgress(phase, done, total))
    }

    private suspend fun <T, R> List<T>.mapParallel(transform: suspend (T) -> R): List<R> = coroutineScope {
        val semaphore = Semaphore(parallelism)
        map { item -> async(cpuDispatcher) { semaphore.withPermit { transform(item) } } }.awaitAll()
    }

    companion object {
        private const val ASPECT_TOLERANCE = 0.1f
        private const val COLOR_GATE_MAX_DISTANCE = 0.5
        private const val PROGRESS_STRIDE = 16
        private const val PERCENT = 100

        private val SCAN_ORDER: Comparator<GalleryImage> = GalleryImage.OLDEST_FIRST.reversed()

        internal suspend fun worstDistance(hashes: List<PerceptualHash>): Int =
            Similarity.worstDistance(hashes, coroutineContext)

        private fun defaultParallelism(): Int =
            (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2)
    }
}
