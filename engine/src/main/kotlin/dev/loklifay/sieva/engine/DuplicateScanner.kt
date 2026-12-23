package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaKind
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * The cascade follows Rinva's: size prefilter, exact hash by (size, hash), perceptual hash + BK-tree with
 * groups formed around a representative (no transitive merge), then pixel verify. Videos compare by their frames.
 * A cancelled scan throws and never returns a partial set.
 */
class DuplicateScanner(
    private val source: MediaSource,
    private val reader: ContentReader,
    private val exclusions: ExclusionRules = ExclusionRules.None,
    private val parallelism: Int = defaultParallelism(),
    private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val videoGrouper = VideoGrouper(exclusions)

    init {
        require(parallelism >= 1) { "parallelism must be at least 1: $parallelism" }
    }

    private class SkipTracker {
        private val failed = ConcurrentHashMap<Long, MediaItem>()
        private val readable = ConcurrentHashMap.newKeySet<Long>()

        fun record(image: MediaItem, ok: Boolean) {
            if (ok) readable.add(image.id) else failed[image.id] = image
        }

        /** Files that failed every attempt, ordered by path. */
        fun skipped(): List<MediaItem> = failed.values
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
        val all = settings.kinds.flatMap { source.items(it, settings.minFileSizeBytes) }
            .filter { settings.albums.allows(it.bucketName) }
            .sortedWith(SCAN_ORDER)
        onProgress(ScanProgress(ScanPhase.SCANNING, all.size, all.size))

        val wantSimilar = settings.method != HashMethod.EXACT
        val exact = sameSizeCandidates(
            all.filter { settings.method != HashMethod.PERCEPTUAL || it.kind == MediaKind.AUDIO },
        )
        val progress = HashingProgress(
            exactBytes = exact.sumOf { it.sizeBytes },
            expected = if (wantSimilar) {
                ReadCosts(
                    photos = all.count { it.kind == MediaKind.PHOTO },
                    videos = videoGrouper.candidates(all.ofKind(MediaKind.VIDEO)).size,
                    colorGate = colorGate,
                )
            } else {
                ReadCosts.None
            },
            onProgress = onProgress,
        )

        val groups = ArrayList<DuplicateGroup>()
        val skip = SkipTracker()
        val taken = collectExact(exact, groups, skip, progress)
        if (wantSimilar) {
            val remaining = all.filter { it.id !in taken }
            val photos = remaining.ofKind(MediaKind.PHOTO)
            val videos = remaining.ofKind(MediaKind.VIDEO)
            val candidates = videoGrouper.candidates(videos)
            if (videos.size > 1) videos.filter { it.durationMs <= 0 }.forEach { skip.record(it, ok = false) }

            val reading = progress.reading(ReadCosts(photos.size, candidates.size, colorGate))
            val hashes = readAll(photos, parallelism, skip, reading::photos, reader::perceptualHash)
            val videoLimit = minOf(parallelism, VIDEO_PARALLELISM)
            val frames = readAll(candidates, videoLimit, skip, reading::videos, reader::frameSignature)
            val histograms = if (colorGate) readHistograms(hashes.map { it.first }, reading) else emptyMap()
            collectSimilarPhotos(hashes, settings.similarityThreshold, groups, histograms, onProgress)
            collectSimilarVideos(frames, settings.similarityThreshold, groups)
        }

        onProgress(ScanProgress(ScanPhase.DONE, 1, 1))
        val byReclaimable = groups.map { it to it.reclaimableBytes }.sortedByDescending { it.second }
        ScanResult(byReclaimable.map { it.first }, skip.skipped())
    }

    private fun List<MediaItem>.ofKind(kind: MediaKind) = filter { it.kind == kind }

    /** Only files of the same size and kind can have an identical copy. */
    private fun sameSizeCandidates(items: List<MediaItem>): List<MediaItem> =
        items.groupBy { it.kind to it.sizeBytes }.values.filter { it.size > 1 }.flatten()

    /** Returns the ids taken by the EXACT groups. */
    private suspend fun collectExact(
        candidates: List<MediaItem>,
        groups: MutableList<DuplicateGroup>,
        skip: SkipTracker,
        progress: HashingProgress,
    ): Set<Long> {
        val pass = progress.exact(candidates.size, candidates.sumOf { it.sizeBytes })
        val hashes = candidates
            .mapParallel(parallelism) { item ->
                var counted = 0L
                val hash = reader.contentHash(item) { bytes ->
                    // A read restarted after a failure must not count twice.
                    val fresh = bytes.coerceAtMost(item.sizeBytes - counted).coerceAtLeast(0)
                    counted += fresh
                    if (fresh > 0) pass.onBytes(fresh)
                }
                if (counted < item.sizeBytes) pass.onBytes(item.sizeBytes - counted)
                skip.record(item, hash != null)
                pass.onItem()
                item.id to hash
            }
            .toMap()

        val taken = HashSet<Long>()
        val byContent = candidates
            .filter { hashes[it.id] != null }
            .groupBy { Triple(it.kind, it.sizeBytes, hashes[it.id]) }
            .filterValues { it.size > 1 }
        for (items in byContent.values) {
            emitGroup(groups, BestImageSelector.mark(items, MatchKind.EXACT), MatchKind.EXACT, PERCENT)
            items.forEach { taken.add(it.id) }
        }
        return taken
    }

    /** Leaves out files that [read] fails on and keeps the order. A lone file is not read. */
    private suspend fun <T : Any> readAll(
        files: List<MediaItem>,
        limit: Int,
        skip: SkipTracker,
        startPass: (Int) -> HashingProgress.Pass,
        read: suspend (MediaItem) -> T?,
    ): List<Pair<MediaItem, T>> {
        if (files.size < 2) return emptyList()
        val pass = startPass(files.size)
        return files
            .mapParallel(limit) { file ->
                val content = read(file)
                skip.record(file, content != null)
                pass.onItem()
                content?.let { file to it }
            }
            .filterNotNull()
    }

    private suspend fun readHistograms(
        photos: List<MediaItem>,
        reading: HashingProgress.Reading,
    ): Map<Long, IntArray?> {
        if (photos.size < 2) return emptyMap()
        val pass = reading.histograms(photos.size)
        return photos
            .mapParallel(parallelism) { photo -> (photo.id to reader.colorHistogram(photo)).also { pass.onItem() } }
            .toMap()
    }

    private suspend fun collectSimilarVideos(
        videos: List<Pair<MediaItem, FrameSignature>>,
        threshold: Int,
        groups: MutableList<DuplicateGroup>,
    ) {
        for (found in videoGrouper.group(videos, threshold)) {
            val items = BestImageSelector.mark(found.members.map { it.first }, MatchKind.SIMILAR)
                .mapIndexed { index, item -> item.copy(frames = found.members[index].second) }
            emitGroup(groups, items, MatchKind.SIMILAR, found.similarity)
        }
    }

    private suspend fun collectSimilarPhotos(
        hashed: List<Pair<MediaItem, PerceptualHash>>,
        threshold: Int,
        groups: MutableList<DuplicateGroup>,
        histograms: Map<Long, IntArray?>,
        onProgress: (ScanProgress) -> Unit,
    ) {
        if (hashed.size < 2) return

        val images = hashed.map { it.first }
        val tree = BkTree()
        hashed.forEachIndexed { index, (_, hash) -> tree.add(index, hash) }
        val maxDistance = Similarity.maxDistance(threshold)

        val used = BooleanArray(hashed.size)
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
            val formed = formAround(neighbors, i, hashed, histograms) {
                onProgress(ScanProgress(ScanPhase.VERIFYING, i, hashed.size))
            }
            if (formed != null) {
                formed.members.forEach {
                    used[it] = true
                    tree.remove(it, hashed[it].second)
                }
                // Hidden members are still consumed so a changed subset does not re-form the group.
                if (formed is Formed.Shown) {
                    val members = formed.members.map { hashed[it] }
                    val items = BestImageSelector.mark(members.map { it.first }, formed.kind, members.map { it.second })
                    emitGroup(groups, items, formed.kind, formed.similarity)
                }
            }
        }
    }

    private sealed interface Formed {
        val members: List<Int>

        class Shown(override val members: List<Int>, val kind: MatchKind, val similarity: Int) : Formed

        class Hidden(override val members: List<Int>) : Formed
    }

    /** Null when fewer than two neighbors remain. Pixel-identical copies are settled before SIMILAR-tier exclusions. */
    private suspend fun formAround(
        neighbors: List<Pair<Int, Int>>,
        leader: Int,
        hashed: List<Pair<MediaItem, PerceptualHash>>,
        histograms: Map<Long, IntArray?>,
        onVerify: () -> Unit,
    ): Formed? {
        if (neighbors.size < 2) return null
        val digests = HashMap<Long, String>()
        if (neighbors.all { it.second == 0 } &&
            samePixels(neighbors.map { hashed[it.first].first }, digests, onVerify)
        ) {
            return Formed.Shown(neighbors.map { it.first }, MatchKind.PIXELS, PERCENT)
        }

        val representative = hashed[leader].first
        val allowed = neighbors.map { it.first }.filter { index ->
            val candidate = hashed[index].first
            !exclusions.isPairDenied(representative.id, candidate.id) &&
                colorCompatible(histograms[representative.id], histograms[candidate.id])
        }
        val indices = exclusions.withoutDeniedPairs(allowed, leader) { hashed[it].first.id }
        if (indices.size < 2) return null
        val groupImages = indices.map { hashed[it].first }
        // The full set failed the pixel check, but the subset left by an exclusion may pass.
        val subsetPixels = indices.size < neighbors.size &&
            indices.all { hashed[it].second == hashed[leader].second } &&
            samePixels(groupImages, digests, onVerify)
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
        images: List<MediaItem>,
        digests: MutableMap<Long, String>,
        onVerify: () -> Unit,
    ): Boolean {
        val first = images.first()
        if (images.any { it.width != first.width || it.height != first.height }) return false
        onVerify()
        val reference = pixelDigest(first, digests) ?: return false
        for (index in 1 until images.size) {
            coroutineContext.ensureActive()
            if (pixelDigest(images[index], digests) != reference) return false
        }
        return true
    }

    private suspend fun pixelDigest(image: MediaItem, digests: MutableMap<Long, String>): String? =
        digests[image.id] ?: reader.pixelDigest(image)?.also { digests[image.id] = it }

    private fun emitGroup(
        groups: MutableList<DuplicateGroup>,
        items: List<DuplicateItem>,
        kind: MatchKind,
        similarity: Int,
    ) {
        groups.add(DuplicateGroup(groups.size, items, kind, similarity))
    }

    // Missing histograms never drop a candidate.
    private fun colorCompatible(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null) return true
        return ColorHistogram.distance(a, b) <= COLOR_GATE_MAX_DISTANCE
    }

    /** Keeps the order. The first failure stops the rest. */
    private suspend fun <T, R> List<T>.mapParallel(
        limit: Int,
        transform: suspend (T) -> R,
    ): List<R> = coroutineScope {
        val next = AtomicInteger()
        val workers = List(minOf(limit, size)) {
            async(cpuDispatcher) {
                val done = ArrayList<IndexedValue<R>>()
                while (true) {
                    // A cached read never suspends, so cancellation is checked here.
                    ensureActive()
                    val index = next.getAndIncrement()
                    if (index >= this@mapParallel.size) break
                    done += IndexedValue(index, transform(this@mapParallel[index]))
                }
                done
            }
        }
        workers.awaitAll().flatten().sortedBy { it.index }.map { it.value }
    }

    companion object {
        // Video decoding does not get faster with more readers.
        private const val VIDEO_PARALLELISM = 2
        private const val COLOR_GATE_MAX_DISTANCE = 0.5
        private const val PROGRESS_STRIDE = 16
        private const val PERCENT = 100

        private val SCAN_ORDER: Comparator<MediaItem> = MediaItem.OLDEST_FIRST.reversed()

        private fun defaultParallelism(): Int =
            (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(2)
    }
}
