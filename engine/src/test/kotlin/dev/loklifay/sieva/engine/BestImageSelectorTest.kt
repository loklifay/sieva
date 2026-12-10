package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.MatchKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BestImageSelectorTest {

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

    @Test
    fun `mark keeps the order and flags only the best index`() {
        val images = listOf(image(1, 2000, 100, 100), image(2, 1000, 50, 50), image(3, 3000, 200, 200))
        for (kind in listOf(MatchKind.EXACT, MatchKind.SIMILAR)) {
            val marked = BestImageSelector.mark(images, kind)

            assertEquals(images, marked.map { it.image })
            assertEquals(listOf(BestImageSelector.bestIndex(images, kind)), marked.indices.filter { marked[it].isBest })
        }
        assertTrue(BestImageSelector.mark(images, MatchKind.EXACT)[1].isBest)
        assertTrue(BestImageSelector.mark(images, MatchKind.SIMILAR)[2].isBest)
    }
}
