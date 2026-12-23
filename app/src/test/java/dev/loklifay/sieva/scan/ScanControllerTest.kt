package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.data.cache.DuplicateExclusions
import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCache
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.ContentReader
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.engine.model.ScanResult
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.GalleryAccess
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

private typealias Run = suspend ((ScanProgress) -> Unit) -> ScanResult

@OptIn(ExperimentalCoroutinesApi::class)
class ScanControllerTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val scanner = mockk<DuplicateScanner>()
    private val source = mockk<MediaSource> { coEvery { favoriteIds(any(), any()) } returns emptySet() }
    private val settings = mockk<SettingsRepository>()
    private var galleryIds = GalleryIds { emptySet() }
    private val host = FakeHost()
    private val runs = ArrayDeque<Run>()

    private val empty = ScanResult(emptyList(), emptyList())

    private class FakeHost(var access: GalleryAccess = GalleryAccess.FULL) : ScanHost {
        var starts = 0
        override fun startService() {
            starts++
        }

        override fun galleryAccess(kind: MediaKind): GalleryAccess = access

        override fun missingDeletePermission(): String? = null
    }

    private suspend fun TestScope.controller(
        cacheEnabled: Flow<Boolean> = flowOf(true),
        cache: ScanCache = ScanCache(dir),
        exclusions: DuplicateExclusions = DuplicateExclusions(dir),
        engine: DuplicateScanner = scanner,
        block: suspend TestScope.(ScanController) -> Unit,
    ) {
        every { settings.colorGateEnabled } returns flowOf(false)
        every { settings.cacheEnabled } returns cacheEnabled
        coEvery { scanner.scan(any(), any(), any()) } coAnswers { runs.removeFirst()(thirdArg()) }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = ScanController(
                engine, ScanCaches(MediaKind.entries.associateWith { cache }),
                ExclusionStores(mapOf(MediaKind.PHOTO to exclusions)),
                source, galleryIds, settings, host, scope, dispatcher,
            )
            block(controller)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a superseded run that dies late does not reset the next one`() = runTest(dispatcher) {
        val releaseFirst = CompletableDeferred<Unit>()
        runs += { _ ->
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { releaseFirst.await() }
            }
        }
        runs += { progress ->
            progress(ScanProgress(ScanPhase.HASHING, 1, 2))
            awaitCancellation()
        }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            controller.start(ScanSettings())
            advanceUntilIdle()
            releaseFirst.complete(Unit)
            advanceUntilIdle()

            val state = controller.state.value
            assertTrue(state is ScanState.Scanning, "state was $state")
            assertEquals(ScanProgress(ScanPhase.HASHING, 1, 2), (state as ScanState.Scanning).progress)
        }
    }

    @Test
    fun `a superseded run's result is ignored and the next run's is kept`() = runTest(dispatcher) {
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        val stale = ScanResult(emptyList(), listOf(image(1)))
        runs += { _ ->
            withContext(NonCancellable) { releaseFirst.await() }
            stale
        }
        runs += { _ ->
            releaseSecond.await()
            empty
        }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            controller.start(ScanSettings())
            advanceUntilIdle()
            releaseFirst.complete(Unit)
            advanceUntilIdle()
            assertTrue(controller.state.value is ScanState.Scanning, "state was ${controller.state.value}")

            releaseSecond.complete(Unit)
            advanceUntilIdle()
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 2), controller.state.value)
        }
    }

    @Test
    fun `overall progress never moves back within a run`() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        runs += { progress ->
            progress(ScanProgress(ScanPhase.HASHING, 9, 10))
            progress(ScanProgress(ScanPhase.HASHING, 2, 10))
            release.await()
            empty
        }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            val state = controller.state.value as ScanState.Scanning
            assertEquals(ScanProgress(ScanPhase.HASHING, 9, 10).overallFraction(), state.overall)
            assertEquals(ScanProgress(ScanPhase.HASHING, 2, 10), state.progress)
            release.complete(Unit)
        }
    }

    @Test
    fun `retry starts the foreground service like the first scan`() = runTest(dispatcher) {
        runs += { _ -> error("provider gone") }
        runs += { _ -> empty }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertEquals(ScanState.Error, controller.state.value)

            controller.retry()
            advanceUntilIdle()
            assertEquals(2, host.starts)
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 2), controller.state.value)
        }
    }

    /** Hashing blocks on [gate] past cancellation, like a decode the coroutine cannot interrupt. */
    private class GatedReader : ContentReader {
        val gate = CompletableDeferred<Unit>()
        val entered = AtomicInteger()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()

        override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit): String? = null

        override suspend fun perceptualHash(image: MediaItem): PerceptualHash {
            entered.incrementAndGet()
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
            try {
                withContext(NonCancellable) { gate.await() }
            } finally {
                inFlight.decrementAndGet()
            }
            return PerceptualHash(LongArray(PerceptualHash.WORDS) { image.id * it })
        }

        override suspend fun pixelDigest(image: MediaItem): String? = null
    }

    private fun gatedScanner(reader: GatedReader): DuplicateScanner {
        val images = mockk<MediaSource> { coEvery { items(any(), any()) } returns (1L..4L).map { image(it) } }
        return DuplicateScanner(images, reader, parallelism = 2, cpuDispatcher = dispatcher)
    }

    private val perceptual = ScanSettings(method = HashMethod.PERCEPTUAL)

    @Test
    fun `a new scan waits for the stopped one to finish its blocking reads`() = runTest(dispatcher) {
        val reader = GatedReader()
        controller(engine = gatedScanner(reader)) { controller ->
            controller.start(perceptual)
            advanceUntilIdle()
            assertEquals(2, reader.inFlight.get())

            assertTrue(controller.cancel((controller.state.value as ScanState.Scanning).run))
            controller.start(perceptual)
            advanceUntilIdle()
            assertEquals(2, reader.entered.get())

            reader.gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, reader.maxInFlight.get())
            assertEquals(6, reader.entered.get())
            assertTrue(controller.state.value is ScanState.Done, "state was ${controller.state.value}")
        }
    }

    @Test
    fun `quick restarts run only the last scan, after the first one finishes`() = runTest(dispatcher) {
        val reader = GatedReader()
        controller(engine = gatedScanner(reader)) { controller ->
            controller.start(perceptual)
            advanceUntilIdle()
            assertEquals(2, reader.inFlight.get())

            repeat(3) {
                controller.start(perceptual)
                advanceUntilIdle()
            }
            assertEquals(2, reader.entered.get())

            reader.gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, reader.maxInFlight.get())
            assertEquals(6, reader.entered.get())
            assertTrue(controller.state.value is ScanState.Done, "state was ${controller.state.value}")
        }
    }

    @Test
    fun `the cache setting is applied before the scan reads the cache`() = runTest(dispatcher) {
        val cache = ScanCache(dir)
        var cachedDuringScan: String? = "unset"
        runs += { _ ->
            cache.putContentHash(image(1), "abc")
            cachedDuringScan = cache.getContentHash(image(1))
            empty
        }
        val lateSetting = flow {
            delay(SETTING_DELAY_MS)
            emit(false)
        }
        controller(cacheEnabled = lateSetting, cache = cache) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertNull(cachedDuringScan)
        }
    }

    @Test
    fun `a stale read of the cache setting cannot switch the cache back on`() = runTest(dispatcher) {
        val cache = ScanCache(dir)
        var cachedDuringScan: String? = "unset"
        runs += { _ ->
            cache.putContentHash(image(1), "abc")
            cachedDuringScan = cache.getContentHash(image(1))
            empty
        }
        // The first reader sees the stored "off". Any later one gets a stale "on", as a read racing a toggle would.
        var reads = 0
        val setting = flow { emit(reads++ > 0) }
        controller(cacheEnabled = setting, cache = cache) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertNull(cachedDuringScan)
            assertFalse(File(dir, CACHE_FILE).exists())
        }
    }

    @Test
    fun `a cache setting that never arrives scans uncached and keeps the stored file`() = runTest(dispatcher) {
        ScanCache(dir).apply {
            setEnabled(true)
            putContentHash(image(1), "abc")
            persist()
        }
        val stored = File(dir, CACHE_FILE).readBytes()
        val cache = ScanCache(dir)
        var cachedDuringScan: String? = "unset"
        runs += { _ ->
            cache.putContentHash(image(2), "def")
            cachedDuringScan = cache.getContentHash(image(1))
            empty
        }
        controller(cacheEnabled = flow { awaitCancellation() }, cache = cache) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 1), controller.state.value)
            assertNull(cachedDuringScan)
            assertArrayEquals(stored, File(dir, CACHE_FILE).readBytes())
        }
    }

    @Test
    fun `denied pairs survive a scan under partial access`() = runTest(dispatcher) {
        host.access = GalleryAccess.PARTIAL
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(2)) }
        galleryIds = GalleryIds { setOf(3L) }
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(exclusions.isPairDenied(1, 2))
        }
    }

    @Test
    fun `denied pairs for removed images are pruned under full access`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(2)) }
        galleryIds = GalleryIds { setOf(1L, 3L) }
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertFalse(exclusions.isPairDenied(1, 2))
        }
    }

    @Test
    fun `a failed gallery listing prunes nothing`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(2)) }
        galleryIds = GalleryIds { throw IllegalStateException("null cursor") }
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(exclusions.isPairDenied(1, 2))
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 1), controller.state.value)
        }
    }

    @Test
    fun `a pair denied before the gallery is renumbered stays denied under the new ids`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir)
        var listing = emptyMap<Long, MediaFingerprint?>()
        galleryIds = object : GalleryIds {
            override suspend fun existingIds(kind: MediaKind): Set<Long> = listing.keys

            override suspend fun existingItems(kind: MediaKind): Map<Long, MediaFingerprint?> = listing
        }
        val similar = group(1, 1, 2, 3, similar = true)
        withGroups(similar, exclusions = exclusions) { controller ->
            controller.notDuplicate(1, 3)
            advanceUntilIdle()
            // A rebuilt SD-card volume: every photo is listed again under a new id.
            listing = similar.items.associate { it.media.id + 100 to MediaFingerprint.of(it.media) }
            runs += { _ -> empty }
            controller.start(ScanSettings())
            advanceUntilIdle()

            assertTrue(exclusions.isPairDenied(103, 101))
            assertTrue(exclusions.isPairDenied(103, 102))
            assertFalse(exclusions.isPairDenied(101, 102))
            assertFalse(exclusions.isPairDenied(3, 1))
            assertTrue(DuplicateExclusions(dir).isPairDenied(103, 101))
        }
    }

    private fun renumbered(vararg items: MediaItem) = object : GalleryIds {
        private val listing = items.associate { it.id + 100 to MediaFingerprint.of(it) }

        override suspend fun existingIds(kind: MediaKind): Set<Long> = listing.keys

        override suspend fun existingItems(kind: MediaKind): Map<Long, MediaFingerprint?> = listing
    }

    @Test
    fun `the first scan after the gallery is renumbered already applies the denied pairs`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(2)) }
        galleryIds = renumbered(image(1), image(2))
        var deniedDuringScan = false
        runs += { _ ->
            deniedDuringScan = exclusions.isPairDenied(101, 102) && !exclusions.isPairDenied(1, 2)
            empty
        }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(deniedDuringScan)
        }
    }

    @Test
    fun `pairs moved to new ids are saved even when the scan is stopped`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(2)) }
        galleryIds = renumbered(image(1), image(2))
        runs += { _ -> awaitCancellation() }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(controller.cancel((controller.state.value as ScanState.Scanning).run))
            advanceUntilIdle()
            assertTrue(DuplicateExclusions(dir).isPairDenied(101, 102))
        }
    }

    @Test
    fun `a photo in the trash keeps its denied pair and cached hash`() = runTest(dispatcher) {
        val cache = ScanCache(dir)
        val exclusions = DuplicateExclusions(dir).apply { denyPair(image(1), image(3)) }
        coEvery { source.items(any(), 0) } returns listOf(image(1), image(2))
        galleryIds = GalleryIds { setOf(1L, 2L, 3L) }
        runs += { _ ->
            cache.putContentHash(image(3), "abc")
            empty
        }
        controller(cache = cache, exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(exclusions.isPairDenied(1, 3))
            assertEquals("abc", cache.getContentHash(image(3)))
        }
    }

    @Test
    fun `a correction that cannot be written stays applied and is saved by a retry`() = runTest(dispatcher) {
        val storage = File(dir, "store").apply { writeText("") }
        val exclusions = DuplicateExclusions(storage)
        withGroups(group(1, 1, 2, 3, similar = true), exclusions = exclusions) { controller ->
            assertFalse(controller.exclusionsSaver.unsaved.value)
            controller.notDuplicate(1, 3)
            advanceUntilIdle()
            assertTrue(controller.exclusionsSaver.unsaved.value)
            assertTrue(exclusions.isPairDenied(1, 3))
            assertEquals(listOf(listOf(1L, 2L)), controller.groupIds())

            assertFalse(controller.exclusionsSaver.retry())
            assertTrue(controller.exclusionsSaver.unsaved.value)

            storage.delete()
            storage.mkdirs()
            assertTrue(controller.exclusionsSaver.retry())
            assertFalse(controller.exclusionsSaver.unsaved.value)
            assertTrue(DuplicateExclusions(storage).isPairDenied(1, 3))
        }
    }

    @Test
    fun `a hidden group that cannot be written stays hidden and is saved by a retry`() = runTest(dispatcher) {
        val storage = File(dir, "store").apply { writeText("") }
        val exclusions = DuplicateExclusions(storage)
        withGroups(group(1, 1, 2, similar = true), group(2, 3, 4), exclusions = exclusions) { controller ->
            controller.hideGroup(1)
            advanceUntilIdle()
            assertTrue(controller.exclusionsSaver.unsaved.value)
            assertTrue(exclusions.isGroupHidden(listOf(1L, 2L)))
            assertEquals(listOf(listOf(3L, 4L)), controller.groupIds())

            controller.exclusionsSaver.dismiss()
            assertFalse(controller.exclusionsSaver.unsaved.value)

            storage.delete()
            storage.mkdirs()
            assertTrue(controller.exclusionsSaver.retry())
            assertFalse(controller.exclusionsSaver.unsaved.value)
            assertTrue(DuplicateExclusions(storage).isGroupHidden(listOf(1L, 2L)))
        }
    }

    @Test
    fun `keeping newest then oldest in a pair leaves exactly one copy selected`() = runTest(dispatcher) {
        withGroups(group(1, 1, 2), group(2, 3, 4)) { controller ->
            controller.toggle(3)
            controller.keepNewest(1)
            controller.keepOldest(1)
            assertEquals(setOf(2L, 3L), controller.selected.value)
        }
    }

    @Test
    fun `within the same second the higher id is the newest copy`() = runTest(dispatcher) {
        val sameSecond = DuplicateGroup(
            id = 1,
            items = listOf(7L, 3L, 9L).map { DuplicateItem(image(it), isBest = it == 7L) },
            matchKind = MatchKind.EXACT,
            similarityPercent = 100,
        )
        withGroups(sameSecond) { controller ->
            controller.keepNewest(1)
            assertEquals(setOf(3L, 7L), controller.selected.value)
            controller.keepOldest(1)
            assertEquals(setOf(7L, 9L), controller.selected.value)
        }
    }

    @Test
    fun `selecting all duplicates skips favourites but a manual toggle still marks them`() = runTest(dispatcher) {
        val favourites = setOf(2L, 5L, 6L)
        val groups = arrayOf(group(1, 1, 2, 3, favourites = favourites), group(2, 4, 5, 6, favourites = favourites))
        withGroups(*groups) { controller ->
            controller.selectAllButBest()
            advanceUntilIdle()
            assertEquals(setOf(3L), controller.selected.value)

            controller.toggle(2)
            assertEquals(setOf(2L, 3L), controller.selected.value)
        }
    }

    @Test
    fun `selecting all duplicates leaves a group of favourites unmarked`() = runTest(dispatcher) {
        withGroups(group(1, 1, 2, favourites = setOf(1L, 2L)), group(2, 3, 4)) { controller ->
            controller.selectAllButBest()
            advanceUntilIdle()
            assertEquals(setOf(4L), controller.selected.value)
        }
    }

    @Test
    fun `selecting all duplicates skips a photo favourited after the scan and stars it`() = runTest(dispatcher) {
        coEvery { source.favoriteIds(any(), any()) } returns setOf(3L)
        withGroups(group(1, 1, 2, 3, favourites = setOf(2L))) { controller ->
            controller.selectAllButBest()
            advanceUntilIdle()
            assertEquals(emptySet<Long>(), controller.selected.value)
            val images = (controller.state.value as ScanState.Done).groups.single().items
            assertEquals(listOf(false, true, true), images.map { it.media.isFavorite })
        }
    }

    @Test
    fun `a failed favourites read falls back to the flags from the scan`() = runTest(dispatcher) {
        coEvery { source.favoriteIds(any(), any()) } throws IllegalStateException("null cursor")
        withGroups(group(1, 1, 2, 3, favourites = setOf(2L))) { controller ->
            controller.selectAllButBest()
            advanceUntilIdle()
            assertEquals(setOf(3L), controller.selected.value)
        }
    }

    @Test
    fun `cancelling a superseded run keeps the current scan`() = runTest(dispatcher) {
        runs += { _ -> awaitCancellation() }
        runs += { _ -> awaitCancellation() }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            val first = (controller.state.value as ScanState.Scanning).run
            controller.start(ScanSettings())
            advanceUntilIdle()
            val second = (controller.state.value as ScanState.Scanning).run

            assertFalse(controller.cancel(first))
            advanceUntilIdle()
            assertEquals(second, (controller.state.value as? ScanState.Scanning)?.run)

            assertTrue(controller.cancel(second))
            advanceUntilIdle()
            assertEquals(ScanState.Idle, controller.state.value)
        }
    }

    @Test
    fun `a cancel arriving after the scan finished keeps the result`() = runTest(dispatcher) {
        val release = CompletableDeferred<Unit>()
        runs += { _ ->
            release.await()
            empty
        }
        controller { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            val run = (controller.state.value as ScanState.Scanning).run
            release.complete(Unit)
            advanceUntilIdle()

            assertFalse(controller.cancel(run))
            advanceUntilIdle()
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 1), controller.state.value)
        }
    }

    @Test
    fun `splitting out a photo from another group changes nothing`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir)
        val groups = listOf(group(1, 1, 2, similar = true), group(2, 3, 4, similar = true))
        withGroups(*groups.toTypedArray(), exclusions = exclusions) { controller ->
            controller.notDuplicate(1, 3)
            assertEquals(groups, (controller.state.value as ScanState.Done).groups)
            assertFalse(exclusions.isPairDenied(3, 1))
            assertFalse(exclusions.isPairDenied(3, 2))
        }
    }

    @Test
    fun `exact groups cannot be split or hidden`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir)
        val groups = listOf(group(1, 1, 2, 3))
        withGroups(*groups.toTypedArray(), exclusions = exclusions) { controller ->
            controller.notDuplicate(1, 1)
            controller.hideGroup(1)
            assertEquals(groups, (controller.state.value as ScanState.Done).groups)
            assertFalse(exclusions.isPairDenied(1, 2))
            assertFalse(exclusions.isGroupHidden(listOf(1L, 2L, 3L)))
        }
    }

    @Test
    fun `splitting a copy out of a pair also clears its partner's selection`() = runTest(dispatcher) {
        withGroups(group(1, 1, 2, similar = true), group(2, 3, 4)) { controller ->
            controller.toggle(2)
            controller.toggle(4)
            controller.notDuplicate(1, 1)
            assertEquals(setOf(4L), controller.selected.value)
        }
    }

    @Test
    fun `removing deleted photos drops dissolved groups and their selection`() = runTest(dispatcher) {
        withGroups(group(1, 1, 2), group(2, 3, 4, 5)) { controller ->
            listOf(1L, 2L, 4L).forEach(controller::toggle)
            controller.removeDeleted(setOf(2L, 3L))

            val groups = (controller.state.value as ScanState.Done).groups
            assertEquals(listOf(listOf(4L, 5L)), groups.map { group -> group.items.map { it.media.id } })
            assertEquals(setOf(4L), controller.selected.value)
        }
    }

    private suspend fun TestScope.withGroups(
        vararg groups: DuplicateGroup,
        exclusions: DuplicateExclusions = DuplicateExclusions(dir),
        block: suspend TestScope.(ScanController) -> Unit,
    ) {
        runs += { _ -> ScanResult(groups.toList(), emptyList()) }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            block(controller)
        }
    }

    private fun group(
        id: Int,
        vararg ids: Long,
        similar: Boolean = false,
        favourites: Set<Long> = emptySet(),
    ) = DuplicateGroup(
        id = id,
        items = ids.mapIndexed { index, imageId ->
            val image = image(imageId).copy(dateModifiedSeconds = imageId, isFavorite = imageId in favourites)
            DuplicateItem(image, isBest = index == 0)
        },
        matchKind = if (similar) MatchKind.SIMILAR else MatchKind.EXACT,
        similarityPercent = 100,
    )

    private fun image(id: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = "$id.jpg",
        sizeBytes = 1_000,
        width = 10,
        height = 10,
        dateModifiedSeconds = 0,
        bucketName = null,
    )

    private companion object {
        const val SETTING_DELAY_MS = 1_000L
        const val CACHE_FILE = "scan-hash-cache.bin"
    }
}
