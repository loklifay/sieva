package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue

class DuplicateEngineTest {

    private class FakeReader(
        val hashes: Map<Long, String> = emptyMap(),
        val grids: Map<Long, FloatArray> = emptyMap(),
        val pixels: Map<Long, String> = emptyMap(),
        val histograms: Map<Long, IntArray> = emptyMap(),
        val phashes: Map<Long, PerceptualHash> = emptyMap(),
        val pixelsFailOnce: Set<Long> = emptySet(),
    ) : ImageContentReader {
        val pixelReads = ConcurrentLinkedQueue<Long>()

        override suspend fun contentHash(image: GalleryImage) = hashes[image.id]
        override suspend fun perceptualHash(image: GalleryImage) =
            phashes[image.id] ?: grids[image.id]?.let { PerceptualHasher.hash(it) }
        override suspend fun pixelDigest(image: GalleryImage): String? {
            val firstRead = image.id !in pixelReads
            pixelReads.add(image.id)
            return if (firstRead && image.id in pixelsFailOnce) null else pixels[image.id]
        }
        override suspend fun colorHistogram(image: GalleryImage) = histograms[image.id]
    }

    private fun histogramOf(r: Int, g: Int, b: Int): IntArray =
        IntArray(ColorHistogram.SIZE).also { it[ColorHistogram.binIndex(r, g, b)] = 256 }

    private class FakeExclusions(
        private val denied: Set<Pair<Long, Long>> = emptySet(),
        private val hidden: Set<Set<Long>> = emptySet(),
    ) : ExclusionRules {
        override fun isPairDenied(a: Long, b: Long): Boolean = (a to b) in denied || (b to a) in denied
        override fun isGroupHidden(memberIds: List<Long>): Boolean = memberIds.toSet() in hidden
    }

    /** A hash with exactly the bits in [set] on, so distances between test hashes are chosen, not found. */
    private fun hashWithBits(set: IntRange): PerceptualHash {
        val words = LongArray(PerceptualHash.WORDS)
        for (bit in set) words[bit / 64] = words[bit / 64] or (1L shl (bit % 64))
        return PerceptualHash(words)
    }

    private val similar90 = ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0)

    private fun ids(groups: List<DuplicateGroup>) = groups.map { group -> group.images.map { it.image.id } }

    private fun gradientGrid(): FloatArray {
        val side = PerceptualHasher.INPUT_SIDE
        return FloatArray(side * side) { (it % side) * 8f }
    }

    @Test
    fun `identical luma grids hash to zero distance`() {
        val a = PerceptualHasher.hash(gradientGrid())
        val b = PerceptualHasher.hash(gradientGrid())
        assertEquals(0, a.distanceTo(b))
    }

    @Test
    fun `different images are far apart`() {
        val side = PerceptualHasher.INPUT_SIDE
        val a = PerceptualHasher.hash(gradientGrid())
        val b = PerceptualHasher.hash(FloatArray(side * side) { (it / side) * 8f })
        assertTrue(a.distanceTo(b) > 0)
    }

    @Test
    fun `bk-tree finds neighbours within radius`() {
        val tree = BkTree()
        val base = PerceptualHasher.hash(gradientGrid())
        tree.add(0, base)
        tree.add(1, base)
        val found = mutableListOf<Int>()
        tree.search(base, maxDistance = 4) { index, _ -> found.add(index) }
        assertEquals(setOf(0, 1), found.toSet())
    }

    @Test
    fun `exact scan groups by size and content hash`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val c = image(3, 2000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b, c)),
            FakeReader(hashes = mapOf(1L to "x", 2L to "x", 3L to "y")),
        )

        val groups = scanner.scan(ScanSettings(method = HashMethod.EXACT, minFileSizeBytes = 0)) {}.groups

        assertEquals(1, groups.size)
        assertEquals(MatchKind.EXACT, groups.first().matchKind)
        assertEquals(setOf(1L, 2L), groups.first().images.map { it.image.id }.toSet())
    }

    @Test
    fun `a free-form size floor leaves smaller files out`() = runTest {
        val small = image(1, 300 * 1_024 - 1)
        val smallTwin = image(2, 300 * 1_024 - 1)
        val big = image(3, 300 * 1_024)
        val bigTwin = image(4, 300 * 1_024)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(small, smallTwin, big, bigTwin)),
            FakeReader(hashes = mapOf(1L to "s", 2L to "s", 3L to "b", 4L to "b")),
        )

        val groups = scanner.scan(ScanSettings(method = HashMethod.EXACT, minFileSizeBytes = 300L * 1_024)) {}.groups

        assertEquals(listOf(setOf(3L, 4L)), groups.map { group -> group.images.map { it.image.id }.toSet() })
    }

    @Test
    fun `a negative size floor is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ScanSettings(minFileSizeBytes = -1) }
    }

    @Test
    fun `album include filter scans only the chosen buckets`() = runTest {
        val a = image(1, 1000).copy(bucketName = "Camera")
        val b = image(2, 1000).copy(bucketName = "Camera")
        val c = image(3, 1000).copy(bucketName = "Screenshots")
        val d = image(4, 1000).copy(bucketName = "Screenshots")
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b, c, d)),
            FakeReader(hashes = mapOf(1L to "x", 2L to "x", 3L to "y", 4L to "y")),
        )

        val groups = scanner.scan(
            ScanSettings(
                method = HashMethod.EXACT,
                minFileSizeBytes = 0,
                albums = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf("Camera")),
            ),
        ) {}.groups

        assertEquals(1, groups.size)
        assertEquals(setOf(1L, 2L), groups.first().images.map { it.image.id }.toSet())
    }

    @Test
    fun `album exclude filter skips the chosen buckets`() = runTest {
        val a = image(1, 1000).copy(bucketName = "Camera")
        val b = image(2, 1000).copy(bucketName = "Camera")
        val c = image(3, 1000).copy(bucketName = "Screenshots")
        val d = image(4, 1000).copy(bucketName = "Screenshots")
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b, c, d)),
            FakeReader(hashes = mapOf(1L to "x", 2L to "x", 3L to "y", 4L to "y")),
        )

        val groups = scanner.scan(
            ScanSettings(
                method = HashMethod.EXACT,
                minFileSizeBytes = 0,
                albums = AlbumSelection(AlbumSelection.Mode.EXCLUDE, setOf("Camera")),
            ),
        ) {}.groups

        assertEquals(1, groups.size)
        assertEquals(setOf(3L, 4L), groups.first().images.map { it.image.id }.toSet())
    }

    @Test
    fun `similar scan keeps the highest resolution as best`() = runTest {
        val small = image(1, 1000, width = 100, height = 100)
        val large = image(2, 1200, width = 200, height = 200)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(small, large)),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "p1", 2L to "p2"),
            ),
        )

        val groups = scanner.scan(
            ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0),
        ) {}.groups

        assertEquals(1, groups.size)
        assertEquals(MatchKind.SIMILAR, groups.first().matchKind)
        assertEquals(2L, groups.first().best.image.id)
    }

    @Test
    fun `identical pixels on a zero-distance group are labelled pixels`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 2000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b)),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "same", 2L to "same"),
            ),
        )

        val groups = scanner.scan(
            ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0),
        ) {}.groups

        assertEquals(MatchKind.PIXELS, groups.first().matchKind)
        assertEquals(1L, groups.first().best.image.id)
    }

    @Test
    fun `images that cannot be read are reported as skipped`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val c = image(3, 1000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b, c)),
            // 2L has no content hash.
            FakeReader(hashes = mapOf(1L to "x", 3L to "x")),
        )

        val result = scanner.scan(
            ScanSettings(method = HashMethod.EXACT, minFileSizeBytes = 0),
        ) {}

        assertEquals(setOf(1L, 3L), result.groups.first().images.map { it.image.id }.toSet())
        assertEquals(listOf(b), result.skipped)
    }

    @Test
    fun `a denied pair is never grouped together`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b)),
            FakeReader(grids = mapOf(1L to gradientGrid(), 2L to gradientGrid())),
            FakeExclusions(denied = setOf(1L to 2L)),
        )

        val result = scanner.scan(
            ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0),
        ) {}

        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun `colour gate splits look-alikes whose colours differ`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b)),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                histograms = mapOf(1L to histogramOf(200, 0, 0), 2L to histogramOf(0, 0, 200)),
            ),
        )
        val settings = ScanSettings(
            method = HashMethod.PERCEPTUAL,
            similarityThreshold = 90,
            minFileSizeBytes = 0,
        )

        assertEquals(1, scanner.scan(settings) {}.groups.size)
        assertTrue(scanner.scan(settings, colorGate = true) {}.groups.isEmpty())
    }

    @Test
    fun `colour gate keeps look-alikes whose colours match`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b)),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                histograms = mapOf(1L to histogramOf(200, 0, 0), 2L to histogramOf(200, 0, 0)),
            ),
        )
        val settings = ScanSettings(
            method = HashMethod.PERCEPTUAL,
            similarityThreshold = 90,
            minFileSizeBytes = 0,
        )

        assertEquals(1, scanner.scan(settings, colorGate = true) {}.groups.size)
    }

    @Test
    fun `a hidden group does not reappear while its membership is unchanged`() = runTest {
        val a = image(1, 1000)
        val b = image(2, 1000)
        val scanner = DuplicateScanner(
            ListImageSource(listOf(a, b)),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "p", 2L to "q"),
            ),
            FakeExclusions(hidden = setOf(setOf(1L, 2L))),
        )

        val result = scanner.scan(
            ScanSettings(method = HashMethod.PERCEPTUAL, similarityThreshold = 90, minFileSizeBytes = 0),
        ) {}

        assertTrue(result.groups.isEmpty())
    }

    @Test
    fun `similarity reports the farthest pair, not the farthest from the representative`() = runTest {
        // Radius at 90% is 25 bits. The look-alikes are 20 bits from representative 3 and 40 from each other.
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000), image(2, 1000), image(3, 1000))),
            FakeReader(
                phashes = mapOf(
                    3L to hashWithBits(IntRange.EMPTY),
                    2L to hashWithBits(0..19),
                    1L to hashWithBits(20..39),
                ),
            ),
        )

        val group = scanner.scan(similar90) {}.groups.single()

        assertEquals(listOf(3L, 2L, 1L), group.images.map { it.image.id })
        assertEquals(85, group.similarityPercent)
    }

    @Test
    fun `worst distance is the farthest pair of distinct hashes`() {
        val a = hashWithBits(IntRange.EMPTY)
        val b = hashWithBits(0..3)
        val c = hashWithBits(8..11)
        assertEquals(0, DuplicateScanner.worstDistance(List(1000) { a }))
        assertEquals(8, DuplicateScanner.worstDistance(listOf(a, b, a, c)))
    }

    @Test
    fun `the scan order is fixed whatever order the source lists images in`() = runTest {
        // Chain 1 - 2 - 3 with 1 and 3 40 bits apart. Equal timestamps order by id, newest first.
        val images = listOf(image(1, 1000), image(2, 1000), image(3, 1000)).map { it.copy(dateModifiedSeconds = 50) }
        val reader = FakeReader(
            phashes = mapOf(1L to hashWithBits(IntRange.EMPTY), 2L to hashWithBits(0..19), 3L to hashWithBits(0..39)),
        )
        for (order in listOf(images, images.reversed(), listOf(images[1], images[0], images[2]))) {
            val groups = DuplicateScanner(ListImageSource(order), reader).scan(similar90) {}.groups
            assertEquals(listOf(listOf(3L, 2L)), ids(groups), "source order ${order.map { it.id }}")
        }
    }

    @Test
    fun `a newer modification time leads the scan before a higher id`() = runTest {
        val images = listOf(
            image(1, 1000).copy(dateModifiedSeconds = 90),
            image(2, 1000).copy(dateModifiedSeconds = 50),
            image(3, 1000).copy(dateModifiedSeconds = 50),
        )
        val reader = FakeReader(
            phashes = mapOf(1L to hashWithBits(IntRange.EMPTY), 2L to hashWithBits(0..19), 3L to hashWithBits(0..39)),
        )

        val groups = DuplicateScanner(ListImageSource(images.reversed()), reader).scan(similar90) {}.groups

        assertEquals(listOf(listOf(1L, 2L)), ids(groups))
    }

    @Test
    fun `equal digests at different dimensions are similar, not pixels`() = runTest {
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000, 100, 100), image(2, 2000, 200, 200))),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "same", 2L to "same"),
            ),
        )

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(MatchKind.SIMILAR, groups.single().matchKind)
    }

    @Test
    fun `pixel verification stops at the first copy that differs`() = runTest {
        val reader = FakeReader(
            grids = (1L..4L).associateWith { gradientGrid() },
            pixels = mapOf(4L to "p", 3L to "q", 2L to "p", 1L to "p"),
        )
        val scanner = DuplicateScanner(ListImageSource((1L..4L).map { image(it, 1000) }), reader)

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(MatchKind.SIMILAR, groups.single().matchKind)
        assertEquals(listOf(4L, 3L), reader.pixelReads.toList())
    }

    @Test
    fun `a hidden group still surfaces once its copies are pixel-identical`() = runTest {
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000), image(2, 2000))),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "same", 2L to "same"),
            ),
            FakeExclusions(hidden = setOf(setOf(1L, 2L))),
        )

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(MatchKind.PIXELS, groups.single().matchKind)
    }

    @Test
    fun `a denied pair still groups once its copies are pixel-identical`() = runTest {
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000), image(2, 2000))),
            FakeReader(
                grids = mapOf(1L to gradientGrid(), 2L to gradientGrid()),
                pixels = mapOf(1L to "same", 2L to "same"),
            ),
            FakeExclusions(denied = setOf(1L to 2L)),
        )

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(MatchKind.PIXELS, groups.single().matchKind)
    }

    @Test
    fun `a denied copy leaves a pixel-identical rest labelled pixels`() = runTest {
        // 1 matches the representative 3 by pHash but not by pixels, and the user split 1 from 3.
        val reader = FakeReader(
            grids = (1L..3L).associateWith { gradientGrid() },
            pixels = mapOf(3L to "same", 2L to "same", 1L to "other"),
        )
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000), image(2, 2000), image(3, 3000))),
            reader,
            FakeExclusions(denied = setOf(3L to 1L)),
        )

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(listOf(listOf(3L, 2L)), ids(groups))
        assertEquals(MatchKind.PIXELS, groups.single().matchKind)
        assertEquals(listOf(3L, 2L, 1L), reader.pixelReads.toList())
    }

    @Test
    fun `a pixel digest that fails once is read again for the subset`() = runTest {
        val reader = FakeReader(
            grids = (1L..3L).associateWith { gradientGrid() },
            pixels = mapOf(3L to "same", 2L to "same", 1L to "other"),
            pixelsFailOnce = setOf(2L),
        )
        val scanner = DuplicateScanner(
            ListImageSource(listOf(image(1, 1000), image(2, 2000), image(3, 3000))),
            reader,
            FakeExclusions(denied = setOf(3L to 1L)),
        )

        val groups = scanner.scan(similar90) {}.groups

        assertEquals(listOf(listOf(3L, 2L)), ids(groups))
        assertEquals(MatchKind.PIXELS, groups.single().matchKind)
        assertEquals(listOf(3L, 2L, 2L), reader.pixelReads.toList())
    }

    @Test
    fun `a threshold outside its range is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ScanSettings(similarityThreshold = 101) }
        assertThrows(IllegalArgumentException::class.java) { ScanSettings(similarityThreshold = 49) }
    }

    @Test
    fun `parallelism below one is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            DuplicateScanner(ListImageSource(emptyList()), FakeReader(), parallelism = 0)
        }
    }
}
