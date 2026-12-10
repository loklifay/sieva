package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind

/**
 * Index of the copy to keep: smallest file for EXACT/PIXELS. Highest resolution, then larger file, for SIMILAR.
 * A full tie goes to the first image in the group's order.
 */
object BestImageSelector {
    fun bestIndex(images: List<GalleryImage>, kind: MatchKind): Int {
        require(images.isNotEmpty()) { "a group cannot be empty" }
        return when (kind) {
            MatchKind.EXACT, MatchKind.PIXELS ->
                images.indices.minBy { images[it].sizeBytes }
            MatchKind.SIMILAR ->
                images.indices.maxWith(compareBy({ images[it].pixels }, { images[it].sizeBytes }))
        }
    }

    fun mark(images: List<GalleryImage>, kind: MatchKind): List<DuplicateImage> {
        val best = bestIndex(images, kind)
        return images.mapIndexed { index, image -> DuplicateImage(image, index == best) }
    }
}
