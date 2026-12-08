package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BestImageSelectorTest {

    private fun image(id: Long, size: Long, width: Int = 100, height: Int = 100) =
        GalleryImage(id, "id://$id", "$id.jpg", size, width, height, 0, null)

    @Test
    fun `identical content keeps the smallest file, the first on a tie`() {
        val images = listOf(image(1, 2000), image(2, 1000), image(3, 1000))
        assertEquals(1, BestImageSelector.bestIndex(images, MatchKind.EXACT))
        assertEquals(1, BestImageSelector.bestIndex(images, MatchKind.PIXELS))
    }

    @Test
    fun `look-alikes keep the most pixels, then the larger file, then the first`() {
        val images = listOf(
            image(1, 9000, 100, 100),
            image(2, 1000, 200, 200),
            image(3, 2000, 200, 200),
            image(4, 2000, 200, 200),
        )
        assertEquals(2, BestImageSelector.bestIndex(images, MatchKind.SIMILAR))
    }
}
