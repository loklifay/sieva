package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GroupEditorTest {

    private fun group(kind: MatchKind, vararg images: Pair<GalleryImage, Boolean>) =
        DuplicateGroup(1, images.map { DuplicateImage(it.first, it.second) }, kind, 100)

    private class HashReader(
        private val hashes: Map<Long, PerceptualHash>,
        private val pixels: Map<Long, String> = emptyMap(),
    ) : ImageContentReader {
        override suspend fun contentHash(image: GalleryImage): String? = null
        override suspend fun perceptualHash(image: GalleryImage) = hashes[image.id]
        override suspend fun pixelDigest(image: GalleryImage) = pixels[image.id]
    }

    private val similar80 = ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 80, minFileSizeBytes = 0)

    private val imageA = image(1, 1000, width = 400, height = 400)
    private val imageB = image(2, 2000, width = 400, height = 400)
    private val imageC = image(3, 3000, width = 400, height = 400)

    private suspend fun scan(
        images: List<GalleryImage>,
        hashes: Map<Long, PerceptualHash>,
        pixels: Map<Long, String> = emptyMap(),
    ): List<DuplicateGroup> =
        DuplicateScanner(ListImageSource(images), HashReader(hashes, pixels)).scan(similar80) {}.groups

    private fun similarGroup(vararg members: Pair<GalleryImage, PerceptualHash>): DuplicateGroup {
        val hashes = members.map { it.second }
        val images = BestImageSelector.mark(members.map { it.first }, MatchKind.SIMILAR, hashes)
        return DuplicateGroup(1, images, MatchKind.SIMILAR, Similarity.percent(hashes))
    }

    @Test
    fun `deleting one of three leaves a two-copy group`() {
        val g = group(
            MatchKind.SIMILAR,
            image(1, 1000) to false,
            image(2, 2000) to false,
            image(3, 3000, width = 200, height = 200) to true,
        )

        val result = GroupEditor.removing(listOf(g), setOf(1L))

        assertEquals(1, result.size)
        assertEquals(2, result.first().images.size)
        assertEquals(setOf(2L, 3L), result.first().images.map { it.image.id }.toSet())
    }

    @Test
    fun `a group drops when fewer than two copies remain`() {
        val g = group(
            MatchKind.EXACT,
            image(1, 1000) to true,
            image(2, 1000) to false,
        )

        assertTrue(GroupEditor.removing(listOf(g), setOf(2L)).isEmpty())
    }

    @Test
    fun `removing the best re-picks a best among survivors`() {
        val g = group(
            MatchKind.SIMILAR,
            image(1, 1000, width = 100, height = 100) to false,
            image(2, 1000, width = 200, height = 200) to false,
            image(3, 1000, width = 400, height = 400) to true,
        )

        val result = GroupEditor.removing(listOf(g), setOf(3L))

        assertEquals(2, result.first().images.size)
        assertEquals(2L, result.first().images.first { it.isBest }.image.id)
    }

    @Test
    fun `a group the deletion does not touch is the same instance`() {
        val untouched = group(MatchKind.EXACT, image(1, 1000) to true, image(2, 1000) to false)
        val touched = group(MatchKind.EXACT, image(3, 1000) to true, image(4, 1000) to false, image(5, 1000) to false)

        val result = GroupEditor.removing(listOf(untouched, touched), setOf(5L))

        assertSame(untouched, result[0])
        assertEquals(listOf(3L, 4L), result[1].images.map { it.image.id })
    }

    @Test
    fun `removing the far member re-measures similarity from the remaining pair`() {
        // C is 30 bits from A and 34 from B, so the triple measures its worst pair at 34.
        val g = similarGroup(
            imageA to hashWithBits(IntRange.EMPTY),
            imageB to hashWithBits(0..3),
            imageC to hashWithBits(100..129),
        )
        assertEquals(100 - 34 * 100 / 256, g.similarityPercent)

        val result = GroupEditor.removing(listOf(g), setOf(3L)).single()

        assertEquals(100 - 4 * 100 / 256, result.similarityPercent)
    }

    @Test
    fun `a remaining pair with equal hashes is 100 percent and stays similar`() {
        val g = similarGroup(
            imageA to hashWithBits(0..9),
            imageB to hashWithBits(0..9),
            imageC to hashWithBits(100..129),
        )

        val result = GroupEditor.removing(listOf(g), setOf(3L)).single()

        assertEquals(100, result.similarityPercent)
        assertEquals(MatchKind.SIMILAR, result.matchKind)
    }

    @Test
    fun `an edited similar group matches a rescan of its survivors`() = runTest {
        val hashes = mapOf(1L to hashWithBits(IntRange.EMPTY), 2L to hashWithBits(0..3), 3L to hashWithBits(100..129))
        val full = scan(listOf(imageA, imageB, imageC), hashes).single()

        val edited = GroupEditor.removing(listOf(full), setOf(3L)).single()
        val rescanned = scan(listOf(imageA, imageB), hashes).single()

        assertEquals(MatchKind.SIMILAR, rescanned.matchKind)
        assertEquals(rescanned.matchKind, edited.matchKind)
        assertEquals(rescanned.similarityPercent, edited.similarityPercent)
        assertEquals(rescanned.images.map { it.image.id }, edited.images.map { it.image.id })
        assertEquals(rescanned.best.image.id, edited.best.image.id)
    }

    @Test
    fun `an edit never promotes a similar remainder to pixels`() = runTest {
        val hashes = mapOf(1L to hashWithBits(0..9), 2L to hashWithBits(0..9), 3L to hashWithBits(100..129))
        val pixels = mapOf(1L to "same", 2L to "same", 3L to "other")
        val full = scan(listOf(imageA, imageB, imageC), hashes, pixels).single()
        assertEquals(MatchKind.SIMILAR, full.matchKind)

        val edited = GroupEditor.removing(listOf(full), setOf(3L)).single()

        assertEquals(MatchKind.SIMILAR, edited.matchKind)
        assertEquals(100, edited.similarityPercent)
        assertEquals(MatchKind.PIXELS, scan(listOf(imageA, imageB), hashes, pixels).single().matchKind)
    }

    @Test
    fun `exact and pixel groups keep 100 percent after an edit`() {
        for (kind in listOf(MatchKind.EXACT, MatchKind.PIXELS)) {
            val g = group(kind, image(1, 1000) to true, image(2, 1000) to false, image(3, 1000) to false)

            assertEquals(100, GroupEditor.removing(listOf(g), setOf(3L)).single().similarityPercent)
        }
    }

    @Test
    fun `a similar group without hashes keeps its measured percent`() {
        val g = group(MatchKind.SIMILAR, image(1) to true, image(2) to false, image(3) to false)
            .copy(similarityPercent = 93)

        assertEquals(93, GroupEditor.removing(listOf(g), setOf(3L)).single().similarityPercent)
    }
}
