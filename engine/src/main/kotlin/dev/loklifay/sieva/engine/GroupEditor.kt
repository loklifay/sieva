package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.MatchKind

object GroupEditor {
    /**
     * Groups left after [removedIds] are deleted. Groups under two copies drop, untouched groups keep their instance.
     * A touched group re-picks its best copy and re-measures SIMILAR similarity, but keeps its match kind.
     */
    fun removing(groups: List<DuplicateGroup>, removedIds: Set<Long>): List<DuplicateGroup> =
        groups.mapNotNull { group ->
            val kept = group.images.filterNot { it.image.id in removedIds }
            when {
                kept.size == group.images.size -> group
                kept.size < 2 -> null
                else -> {
                    val best = BestImageSelector.bestIndex(kept.map { it.image }, group.matchKind)
                    group.copy(
                        images = kept.mapIndexed { index, item -> item.copy(isBest = index == best) },
                        similarityPercent = similarityOf(group, kept),
                    )
                }
            }
        }

    private fun similarityOf(group: DuplicateGroup, kept: List<DuplicateImage>): Int {
        if (group.matchKind != MatchKind.SIMILAR) return group.similarityPercent
        val hashes = kept.mapNotNull { it.perceptualHash }
        return if (hashes.size == kept.size) Similarity.percent(hashes) else group.similarityPercent
    }
}
