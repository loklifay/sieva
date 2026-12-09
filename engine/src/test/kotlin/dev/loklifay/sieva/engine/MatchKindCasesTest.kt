package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Everyday edits run through the real perceptual hasher; luma grids stand in for the decoded input. */
class MatchKindCasesTest {
    private val side = PerceptualHasher.INPUT_SIDE

    private class Source(private val items: List<GalleryImage>) : GalleryImageSource {
        override suspend fun images(minSizeBytes: Long) = items
        override suspend fun albums() = emptyList<GalleryAlbum>()
    }

    private class Reader(
        private val grids: Map<Long, FloatArray>,
        private val pixels: Map<Long, String>,
    ) : ImageContentReader {
        override suspend fun contentHash(image: GalleryImage): String? = null
        override suspend fun perceptualHash(image: GalleryImage) = grids[image.id]?.let { PerceptualHasher.hash(it) }
        override suspend fun pixelDigest(image: GalleryImage) = pixels[image.id]
        override suspend fun colorHistogram(image: GalleryImage): IntArray? = null
    }

    private fun image(id: Long, size: Long = 1_000) = GalleryImage(id, "id://$id", "$id.jpg", size, 100, 100, 0, null)

    /** Waves plus fixed texture: on a smooth grid any noise flips most pHash bits. */
    private fun scene(): FloatArray {
        val texture = Random(1)
        return FloatArray(side * side) { i ->
            val x = (i % side).toDouble() / side
            val y = (i / side).toDouble() / side
            val waves = 128 + 40 * sin(2 * PI * x) + 30 * sin(3 * PI * y)
            (waves + texture.nextDouble(-40.0, 40.0)).toFloat()
        }
    }

    private suspend fun scan(
        grids: Map<Long, FloatArray>,
        pixels: Map<Long, String>,
        threshold: Int = 90,
    ) = DuplicateScanner(Source(grids.keys.map { image(it) }), Reader(grids, pixels))
        .scan(ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = threshold, minFileSizeBytes = 0)) {}
        .groups

    @Test
    fun `a re-encoded copy is similar, never pixels`() = runTest {
        val random = Random(7)
        val reencoded = scene().map { it + random.nextFloat() * 4 - 2 }.toFloatArray()

        val groups = scan(mapOf(1L to scene(), 2L to reencoded), mapOf(1L to "a", 2L to "b"))

        assertEquals(MatchKind.SIMILAR, groups.single().matchKind)
        assertTrue(groups.single().similarityPercent >= 90, "similarity ${groups.single().similarityPercent}")
    }

    @Test
    fun `a recolour at the same luma reads as 100 percent similar, not pixels`() = runTest {
        val groups = scan(mapOf(1L to scene(), 2L to scene()), mapOf(1L to "red", 2L to "blue"))

        assertEquals(MatchKind.SIMILAR, groups.single().matchKind)
        assertEquals(100, groups.single().similarityPercent)
    }

    @Test
    fun `screenshots that differ in one digit group as similar, and pixel verify keeps them apart`() = runTest {
        val page = FloatArray(side * side) { i -> if ((i / side) % 4 == 0 && (i % side) in 4..27) 40f else 235f }
        val edited = page.copyOf().also { it[12 * side + 20] = 40f }

        val groups = scan(mapOf(1L to page, 2L to edited), mapOf(1L to "a", 2L to "b"))

        assertEquals(MatchKind.SIMILAR, groups.single().matchKind)
        assertEquals(100, groups.single().similarityPercent)
    }

    @Test
    fun `copies whose decoded rasters match are pixels whatever their bytes`() = runTest {
        val groups = scan(mapOf(1L to scene(), 2L to scene()), mapOf(1L to "same", 2L to "same"))

        assertEquals(MatchKind.PIXELS, groups.single().matchKind)
    }

    @Test
    fun `a different scene is not grouped at 70 percent`() = runTest {
        val other = FloatArray(side * side) { i -> if ((i % side + i / side) % 8 < 4) 30f else 220f }

        val groups = scan(mapOf(1L to scene(), 2L to other), mapOf(1L to "a", 2L to "b"), threshold = 70)

        assertEquals(emptyList<Any>(), groups)
    }
}
