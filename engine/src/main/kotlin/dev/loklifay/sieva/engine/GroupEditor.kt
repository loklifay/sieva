package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup

object GroupEditor {
    /**
     * Groups remaining after [removedIds] are deleted: groups left with fewer than two copies are dropped,
     * touched groups re-pick their best copy, untouched groups are returned as the same instance.
     */
    fun removing(groups: List<DuplicateGroup>, removedIds: Set<Long>): List<DuplicateGroup> =
        groups.mapNotNull { group ->
            val kept = group.images.filterNot { it.image.id in removedIds }
            when {
                kept.size == group.images.size -> group
                kept.size < 2 -> null
                else -> {
                    val images = kept.map { it.image }
                    val bestIndex = BestImageSelector.bestIndex(images, group.matchKind)
                    group.copy(images = kept.mapIndexed { index, image -> image.copy(isBest = index == bestIndex) })
                }
            }
        }
}
