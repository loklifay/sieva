package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MatchKind

object GroupEditor {
    /**
     * Groups left after [removedIds] are deleted. Groups under two copies drop, untouched groups keep their instance.
     * A touched group re-picks its best copy and re-measures SIMILAR similarity, but keeps its match kind.
     */
    fun removing(groups: List<DuplicateGroup>, removedIds: Set<Long>): List<DuplicateGroup> =
        groups.mapNotNull { group ->
            val kept = group.items.filterNot { it.media.id in removedIds }
            when {
                kept.size == group.items.size -> group
                kept.size < 2 -> null
                else -> {
                    val best = BestImageSelector.bestIndex(kept.map { it.media }, group.matchKind)
                    group.copy(
                        items = kept.mapIndexed { index, item -> item.copy(isBest = index == best) },
                        similarityPercent = similarityOf(group, kept),
                    )
                }
            }
        }

    private fun similarityOf(group: DuplicateGroup, kept: List<DuplicateItem>): Int {
        if (group.matchKind != MatchKind.SIMILAR) return group.similarityPercent
        val hashes = kept.mapNotNull { it.perceptualHash }
        val frames = kept.mapNotNull { it.frames }
        return when (kept.size) {
            hashes.size -> Similarity.percent(hashes)
            frames.size -> Similarity.percentOfFrames(frames)
            else -> group.similarityPercent
        }
    }
}
