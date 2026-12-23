package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/** Finds re-encoded copies of a video: about the same length and shape, and matching frames. */
internal class VideoGrouper(private val exclusions: ExclusionRules) {
    class Group(val members: List<Pair<MediaItem, FrameSignature>>, val similarity: Int)

    /** Videos that another one could be a copy of. Only these are decoded. */
    fun candidates(videos: List<MediaItem>): List<MediaItem> {
        val sorted = videos.filter { it.durationMs > 0 }.sortedBy { it.durationMs }
        val matched = HashSet<Long>()
        for (i in sorted.indices) {
            var j = i + 1
            while (j < sorted.size && durationsMatch(sorted[i], sorted[j])) {
                if (aspectCompatible(sorted[i], sorted[j])) {
                    matched += sorted[i].id
                    matched += sorted[j].id
                }
                j++
            }
        }
        return videos.filter { it.id in matched }
    }

    /** Groups form around the first ungrouped video, never through a chain of neighbours. */
    suspend fun group(videos: List<Pair<MediaItem, FrameSignature>>, threshold: Int): List<Group> {
        val maxDistance = maxDistance(threshold)
        val byDuration = videos.indices.sortedBy { videos[it].first.durationMs }
        val position = IntArray(videos.size).also { byDuration.forEachIndexed { place, index -> it[index] = place } }
        val used = BooleanArray(videos.size)
        val groups = ArrayList<Group>()
        for (i in videos.indices) {
            coroutineContext.ensureActive()
            if (used[i]) continue
            val members = window(i, position[i], byDuration, videos)
                .filter { it == i || !used[it] && isCopy(videos[i], videos[it], maxDistance) }
                .sorted()
            if (members.size >= 2) {
                // Hidden members are still consumed so a changed subset does not re-form the group.
                members.forEach { used[it] = true }
                val group = members.map { videos[it] }
                if (!exclusions.isGroupHidden(group.map { it.first.id })) {
                    groups += Group(group, Similarity.percentOfFrames(group.map { it.second }, coroutineContext))
                }
            }
        }
        return groups
    }

    private fun isCopy(
        representative: Pair<MediaItem, FrameSignature>,
        candidate: Pair<MediaItem, FrameSignature>,
        maxDistance: Int,
    ): Boolean {
        if (!aspectCompatible(candidate.first, representative.first)) return false
        if (exclusions.isPairDenied(representative.first.id, candidate.first.id)) return false
        val distance = representative.second.distanceTo(candidate.second)
        return distance != null && distance <= maxDistance
    }

    /** Indices of videos of a matching duration, [index] included. */
    private fun window(
        index: Int,
        place: Int,
        byDuration: List<Int>,
        videos: List<Pair<MediaItem, FrameSignature>>,
    ): List<Int> {
        val video = videos[index].first
        var from = place
        while (from > 0 && durationsMatch(videos[byDuration[from - 1]].first, video)) from--
        var to = place
        while (to < byDuration.lastIndex && durationsMatch(videos[byDuration[to + 1]].first, video)) to++
        return byDuration.subList(from, to + 1)
    }

    companion object {
        private const val DURATION_TOLERANCE_MS = 500L
        private const val DURATION_TOLERANCE_SHARE = 200

        // Frames of unrelated videos start to match by chance near half of the bits.
        private const val LOOSEST_THRESHOLD = 75

        fun maxDistance(threshold: Int): Int = PerceptualHash.BIT_COUNT *
            (ScanSettings.MAX_THRESHOLD - threshold.coerceAtLeast(LOOSEST_THRESHOLD)) / ScanSettings.MAX_THRESHOLD

        fun durationsMatch(a: MediaItem, b: MediaItem): Boolean = abs(a.durationMs - b.durationMs) <=
            maxOf(DURATION_TOLERANCE_MS, maxOf(a.durationMs, b.durationMs) / DURATION_TOLERANCE_SHARE)
    }
}
