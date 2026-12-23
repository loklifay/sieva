package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class MediaKindsTest {
    private class Reader(
        private val hashes: Map<Long, String> = emptyMap(),
        private val signatures: Map<Long, FrameSignature> = emptyMap(),
        private val chunk: Long? = null,
    ) : ContentReader {
        val decoded = ConcurrentLinkedQueue<Long>()

        override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit): String? {
            chunk?.let { size -> repeat((item.sizeBytes / size).toInt()) { onBytes(size) } }
            return hashes[item.id]
        }

        override suspend fun perceptualHash(image: MediaItem): PerceptualHash? = null

        override suspend fun pixelDigest(image: MediaItem): String? = null

        override suspend fun frameSignature(video: MediaItem): FrameSignature? {
            decoded += video.id
            return signatures[video.id]
        }
    }

    private val everything = ScanSettings(minFileSizeBytes = 0, kinds = MediaKind.entries.toSet())

    private fun item(id: Long, kind: MediaKind, size: Long = 1_000, durationMs: Long = 0, width: Int = 1920) =
        MediaItem(id, "id://$id", "$id", size, width, 1080, id, null, kind = kind, durationMs = durationMs)

    private fun video(id: Long, durationMs: Long = 60_000, size: Long = 1_000 + id, width: Int = 1920) =
        item(id, MediaKind.VIDEO, size, durationMs, width)

    /** Every frame has the first [bits] bits on, so two signatures differ by the difference of their counts. */
    private fun signature(bits: Int) = FrameSignature(List(FrameSignature.FRAME_COUNT) { hashWithBits(0 until bits) })

    private suspend fun scan(items: List<MediaItem>, reader: Reader, settings: ScanSettings = everything) =
        DuplicateScanner(ListImageSource(items), reader).scan(settings) {}

    @Test
    fun `only the chosen kinds are scanned`() = runTest {
        val items = listOf(
            item(1, MediaKind.PHOTO), item(2, MediaKind.PHOTO), item(3, MediaKind.VIDEO), item(4, MediaKind.VIDEO),
        )
        val reader = Reader(hashes = (1L..4L).associateWith { "same" })

        val result = scan(items, reader, everything.copy(method = HashMethod.EXACT, kinds = setOf(MediaKind.VIDEO)))

        assertEquals(listOf(setOf(3L, 4L)), result.groups.map { group -> group.items.map { it.media.id }.toSet() })
    }

    @Test
    fun `equal bytes of different kinds never share a group`() = runTest {
        val items = listOf(item(1, MediaKind.VIDEO), item(2, MediaKind.AUDIO), item(3, MediaKind.AUDIO))

        val group = scan(items, Reader(hashes = (1L..3L).associateWith { "same" })).groups.single()

        assertEquals(MediaKind.AUDIO, group.kind)
        assertEquals(setOf(2L, 3L), group.items.map { it.media.id }.toSet())
    }

    @Test
    fun `audio is matched by bytes when only look-alikes are wanted`() = runTest {
        val items = listOf(item(1, MediaKind.AUDIO), item(2, MediaKind.AUDIO), video(3, size = 5), video(4, size = 5))
        val reader = Reader(hashes = (1L..4L).associateWith { "same" })

        val groups = scan(items, reader, everything.copy(method = HashMethod.PERCEPTUAL)).groups

        assertEquals(listOf(MediaKind.AUDIO), groups.map { it.kind })
    }

    @Test
    fun `re-encoded videos group and the largest picture is kept`() = runTest {
        val items = listOf(video(1, 60_000), video(2, 60_200, width = 1900), video(3, 60_000))
        val reader = Reader(signatures = mapOf(1L to signature(10), 2L to signature(30), 3L to signature(200)))

        val group = scan(items, reader).groups.single()

        assertEquals(MatchKind.SIMILAR, group.matchKind)
        assertEquals(setOf(1L, 2L), group.items.map { it.media.id }.toSet())
        assertEquals(1L, group.best.media.id)
        assertEquals(100 - 20 * 100 / 256, group.similarityPercent)
    }

    @Test
    fun `a video nothing else matches in length or shape is not decoded`() = runTest {
        val items = listOf(video(1, 60_000), video(2, 61_000), video(3, 60_000, width = 600), video(4, 0), video(5, 0))
        val reader = Reader()

        scan(items, reader)

        assertTrue(reader.decoded.isEmpty(), "decoded ${reader.decoded}")
    }

    @Test
    fun `an unreadable video is reported as skipped and a featureless one is not`() = runTest {
        val blank = FrameSignature(List(FrameSignature.FRAME_COUNT) { null })
        val result = scan(listOf(video(1), video(2)), Reader(signatures = mapOf(1L to blank)))

        assertTrue(result.groups.isEmpty())
        assertEquals(listOf(2L), result.skipped.map { it.id })
    }

    @Test
    fun `a threshold looser than 75 percent does not loosen videos further`() = runTest {
        val reader = Reader(signatures = mapOf(1L to signature(0), 2L to signature(65)))
        val loose = everything.copy(similarityThreshold = 50)
        assertTrue(scan(listOf(video(1), video(2)), reader, loose).groups.isEmpty())

        val near = Reader(signatures = mapOf(1L to signature(0), 2L to signature(64)))
        assertEquals(1, scan(listOf(video(1), video(2)), near, loose).groups.size)
    }

    @Test
    fun `corrections apply to videos`() = runTest {
        val source = ListImageSource(listOf(video(1), video(2)))
        val reader = Reader(signatures = mapOf(1L to signature(0), 2L to signature(0)))
        val denied = FakeExclusions(denied = setOf(1L to 2L))
        val hidden = FakeExclusions(hidden = setOf(setOf(1L, 2L)))

        assertEquals(1, DuplicateScanner(source, reader).scan(everything) {}.groups.size)
        assertTrue(DuplicateScanner(source, reader, denied).scan(everything) {}.groups.isEmpty())
        assertTrue(DuplicateScanner(source, reader, hidden).scan(everything) {}.groups.isEmpty())
    }

    @Test
    fun `videos of a denied pair stay apart under a newer copy`() = runTest {
        // Duration order differs from scan order, which decides who stays with 4.
        val items = listOf(video(1, 60_000), video(2, 60_300), video(3, 60_100), video(4, 60_200))
        val reader = Reader(signatures = (1L..4L).associateWith { signature(0) })
        val rules = FakeExclusions(denied = setOf(1L to 3L, 2L to 3L))

        val groups = DuplicateScanner(ListImageSource(items), reader, rules).scan(everything) {}.groups

        assertEquals(setOf(listOf(4L, 3L), listOf(2L, 1L)), ids(groups).toSet())
    }

    @Test
    fun `a video denied against its only match is not decoded`() = runTest {
        val reader = Reader(signatures = mapOf(1L to signature(0), 2L to signature(0)))
        val rules = FakeExclusions(denied = setOf(1L to 2L))

        DuplicateScanner(ListImageSource(listOf(video(1), video(2))), reader, rules).scan(everything) {}

        assertTrue(reader.decoded.isEmpty(), "decoded ${reader.decoded}")
    }

    @Test
    fun `cancellation stops the search for video candidates inside one long window`() = runTest {
        val videos = List(20_000) { video(it + 1L) }
        val lookups = AtomicInteger()
        val search = launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext.job
            val rules = object : ExclusionRules {
                override fun isPairDenied(a: Long, b: Long): Boolean {
                    if (lookups.incrementAndGet() == 1) job.cancel()
                    return false
                }
                override fun isGroupHidden(memberIds: List<Long>) = false
            }
            VideoGrouper(rules).candidates(videos)
        }
        search.join()

        assertTrue(search.isCancelled)
        assertTrue(lookups.get() < 2_000, "${lookups.get()} lookups")
    }

    @Test
    fun `videos of unknown length are reported unless their bytes were read`() = runTest {
        val items = listOf(
            video(1, 0, size = 5), video(2, 0, size = 5),
            video(3, 0, size = 6), video(4, 0, size = 6),
            video(5, 0, size = 7),
        )
        val reader = Reader(hashes = mapOf(1L to "same", 2L to "same", 3L to "a", 4L to "b"))

        val result = scan(items, reader)
        assertEquals(setOf(1L, 2L), result.groups.single().items.map { it.media.id }.toSet())
        assertEquals(listOf(5L), result.skipped.map { it.id })

        val lookAlikesOnly = scan(items, reader, everything.copy(method = HashMethod.PERCEPTUAL))
        assertEquals((1L..5L).toSet(), lookAlikesOnly.skipped.map { it.id }.toSet())
        assertTrue(scan(items, reader, everything.copy(method = HashMethod.EXACT)).skipped.isEmpty())
        assertTrue(reader.decoded.isEmpty())
    }

    @Test
    fun `an edit drops videos left without a comparable pair and keeps the rest`() = runTest {
        val frames = signature(0).frames
        val opening = FrameSignature(frames.mapIndexed { index, frame -> frame.takeIf { index < 4 } })
        val ending = FrameSignature(frames.mapIndexed { index, frame -> frame.takeIf { index >= 4 } })
        val reader = Reader(
            signatures = mapOf(5L to signature(0), 4L to opening, 3L to opening, 2L to ending, 1L to signature(0)),
        )

        val groups = scan((1L..5L).map { video(it) }, reader).groups
        assertEquals(5, groups.single().items.size)

        assertEquals(3, GroupEditor.removing(groups, setOf(5L, 1L)).single().items.size)
        assertTrue(GroupEditor.removing(groups, setOf(5L, 1L, 3L)).isEmpty())
        assertEquals(100, GroupEditor.removing(groups, setOf(5L, 1L, 2L)).single().similarityPercent)
    }

    @Test
    fun `removing the farthest video re-measures the group`() = runTest {
        val items = listOf(video(1), video(2), video(3))
        val reader = Reader(signatures = mapOf(1L to signature(0), 2L to signature(2), 3L to signature(20)))
        val groups = scan(items, reader).groups
        assertEquals(100 - 20 * 100 / 256, groups.single().similarityPercent)

        assertEquals(100, GroupEditor.removing(groups, setOf(3L)).single().similarityPercent)
    }

    @Test
    fun `one mismatched frame does not part two videos, too few common frames do`() {
        val base = signature(0)
        val frames = base.frames.toMutableList().also { it[3] = hashWithBits(0 until 200) }
        assertEquals(0, base.distanceTo(FrameSignature(frames)))

        val sparse = FrameSignature(List(FrameSignature.FRAME_COUNT) { if (it < 3) hashWithBits(0..1) else null })
        assertNull(base.distanceTo(sparse))
    }

    @Test
    fun `frame times stay inside the video`() {
        val times = List(FrameSignature.FRAME_COUNT) { FrameSignature.frameTimeUs(it, 16_000) }
        assertEquals(listOf(1L, 3L, 5L, 7L, 9L, 11L, 13L, 15L).map { it * 1_000_000 }, times)
    }

    @Test
    fun `a large file moves the progress while it is read, and re-read bytes do not overrun it`() = runTest {
        val size = 64L * 1024 * 1024
        val items = listOf(item(1, MediaKind.VIDEO, size), item(2, MediaKind.VIDEO, size))
        val seen = ConcurrentLinkedQueue<ScanProgress>()
        val reader = Reader(hashes = mapOf(1L to "a", 2L to "a"), chunk = size / 8)
        val exact = everything.copy(method = HashMethod.EXACT)
        DuplicateScanner(ListImageSource(items), reader, parallelism = 1).scan(exact) { seen += it }

        val hashing = seen.filter { it.phase == ScanPhase.HASHING }
        assertTrue(hashing.count { it.current == 0 } >= 3, "$hashing")
        assertTrue(hashing.all { it.fraction in 0f..1f })
        assertEquals(1f, hashing.last().fraction)
    }

    @Test
    fun `what the exact pass leaves is divided by the files still to be read`() = runTest {
        // The videos are all exact copies, so only the two photos are left for the time the videos were given.
        val copies = (1L..10L).map { video(it, size = 5) }
        val items = copies + item(21, MediaKind.PHOTO) + item(22, MediaKind.PHOTO, 2_000)
        val seen = ConcurrentLinkedQueue<ScanProgress>()
        val reader = Reader(hashes = copies.associate { it.id to "same" })
        DuplicateScanner(ListImageSource(items), reader, parallelism = 1).scan(everything) { seen += it }

        val positions = seen.filter { it.phase == ScanPhase.HASHING }.map { it.fraction }
        assertEquals(positions.sorted(), positions)
        assertEquals(1f, positions.last())
    }

    @Test
    fun `reading videos announces its own count at once`() = runTest {
        val seen = ConcurrentLinkedQueue<ScanProgress>()
        val items = listOf(video(1, size = 5), video(2, size = 5), video(3), video(4))
        val reader = Reader(hashes = mapOf(1L to "same", 2L to "same"), signatures = mapOf(3L to signature(0)))
        DuplicateScanner(ListImageSource(items), reader, parallelism = 1).scan(everything) { seen += it }

        val hashing = seen.filter { it.phase == ScanPhase.HASHING }.map { it.current to it.total }
        assertEquals(listOf(0 to 2, 2 to 2, 0 to 2, 1 to 2, 2 to 2), hashing)
    }

    @Test
    fun `a scan of no kinds is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ScanSettings(kinds = emptySet()) }
    }
}
