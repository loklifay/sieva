package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.DuplicateExclusions
import dev.loklifay.sieva.data.cache.ScanCache
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Test
import java.io.File

private typealias Run = suspend ((ScanProgress) -> Unit) -> ScanResult

@OptIn(ExperimentalCoroutinesApi::class)
class ScanControllerTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val scanner = mockk<DuplicateScanner>()
    private val source = mockk<GalleryImageSource>()
    private val settings = mockk<SettingsRepository>()
    private val host = FakeHost()
    private val runs = ArrayDeque<Run>()

    private val empty = ScanResult(emptyList(), emptyList())

    private class FakeHost(var access: GalleryAccess = GalleryAccess.FULL) : ScanHost {
        var starts = 0
        override fun startService() {
            starts++
        }

        override fun galleryAccess(): GalleryAccess = access
    }

    private suspend fun TestScope.controller(
        cacheEnabled: Flow<Boolean> = flowOf(true),
        cache: ScanCache = ScanCache(dir),
        exclusions: DuplicateExclusions = DuplicateExclusions(dir),
        deleter: PhotoDeleter = mockk(),
        block: suspend TestScope.(ScanController) -> Unit,
    ) {
        every { settings.colorGateEnabled } returns flowOf(false)
        every { settings.cacheEnabled } returns cacheEnabled
        coEvery { scanner.scan(any(), any(), any()) } coAnswers { runs.removeFirst()(thirdArg()) }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = ScanController(
                scanner, deleter, cache, exclusions, source, settings, host, scope, dispatcher,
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
            assertEquals(ScanState.Done(emptyList(), emptyList()), controller.state.value)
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
            assertEquals(ScanState.Done(emptyList(), emptyList()), controller.state.value)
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
    fun `denied pairs survive a scan under partial access`() = runTest(dispatcher) {
        host.access = GalleryAccess.PARTIAL
        val exclusions = DuplicateExclusions(dir).apply { denyPair(1, 2) }
        coEvery { source.images(0) } returns listOf(image(3))
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(exclusions.isPairDenied(1, 2))
        }
    }

    @Test
    fun `denied pairs for removed images are pruned under full access`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(1, 2) }
        coEvery { source.images(0) } returns listOf(image(1), image(3))
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertFalse(exclusions.isPairDenied(1, 2))
        }
    }

    @Test
    fun `a failed gallery listing prunes nothing`() = runTest(dispatcher) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(1, 2) }
        coEvery { source.images(0) } throws IllegalStateException("null cursor")
        runs += { _ -> empty }
        controller(exclusions = exclusions) { controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(exclusions.isPairDenied(1, 2))
            assertEquals(ScanState.Done(emptyList(), emptyList()), controller.state.value)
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
    fun `selecting all duplicates skips favourites but a manual toggle still marks them`() = runTest(dispatcher) {
        val favourites = setOf(2L, 5L, 6L)
        val groups = arrayOf(group(1, 1, 2, 3, favourites = favourites), group(2, 4, 5, 6, favourites = favourites))
        withGroups(*groups) { controller ->
            controller.selectAllButBest()
            assertEquals(setOf(3L), controller.selected.value)

            controller.toggle(2)
            assertEquals(setOf(2L, 3L), controller.selected.value)
        }
    }

    @Test
    fun `selecting all duplicates leaves a group of favourites unmarked`() = runTest(dispatcher) {
        withGroups(group(1, 1, 2, favourites = setOf(1L, 2L)), group(2, 3, 4)) { controller ->
            controller.selectAllButBest()
            assertEquals(setOf(4L), controller.selected.value)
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
    fun `a deletion removes only the photos actually deleted and keeps the rest selected`() = runTest(dispatcher) {
        val deleter = mockk<PhotoDeleter> {
            every { usesSystemRequest } returns false
            every { maxPerRequest } returns Int.MAX_VALUE
            every { effectivePermanent(any()) } returns true
            every { deleteOne(any()) } answers {
                if (firstArg<String>().endsWith("/3")) SingleDelete.NotDeleted else SingleDelete.Deleted
            }
        }
        withGroups(group(1, 1, 2, 3), group(2, 4, 5), deleter = deleter) { controller ->
            listOf(2L, 3L, 5L).forEach(controller::toggle)
            val step = controller.startDeletion(controller.deletionSummary(), permanent = true)

            assertEquals(DeleteStep.Finished(setOf(2L, 5L)), step)
            val groups = (controller.state.value as ScanState.Done).groups
            assertEquals(listOf(listOf(1L, 3L)), groups.map { group -> group.images.map { it.image.id } })
            assertEquals(setOf(3L), controller.selected.value)
        }
    }

    @Test
    fun `a confirmed deletion applies its snapshot, not the selection at callback time`() = runTest(dispatcher) {
        val deleter = mockk<PhotoDeleter> {
            every { usesSystemRequest } returns true
            every { maxPerRequest } returns PhotoDeleter.MAX_URIS_PER_REQUEST
            every { effectivePermanent(any()) } answers { firstArg() }
            every { createRequest(any(), any()) } returns mockk()
        }
        withGroups(group(1, 1, 2, 3), group(2, 4, 5, 6), deleter = deleter) { controller ->
            controller.toggle(2)
            assertTrue(controller.startDeletion(controller.deletionSummary(), permanent = false) is DeleteStep.Confirm)
            controller.toggle(5)
            controller.continueDeletion(ConfirmResult.CONFIRMED)

            val groups = (controller.state.value as ScanState.Done).groups
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), groups.map { g -> g.images.map { it.image.id } })
            assertEquals(setOf(5L), controller.selected.value)
            assertNull(controller.continueDeletion(ConfirmResult.CONFIRMED))
        }
    }

    private suspend fun TestScope.withGroups(
        vararg groups: DuplicateGroup,
        deleter: PhotoDeleter = mockk(),
        block: suspend TestScope.(ScanController) -> Unit,
    ) {
        coEvery { source.images(0) } returns emptyList()
        runs += { _ -> ScanResult(groups.toList(), emptyList()) }
        controller(deleter = deleter) { controller ->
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
        images = ids.mapIndexed { index, imageId ->
            val image = image(imageId).copy(dateModifiedSeconds = imageId, isFavorite = imageId in favourites)
            DuplicateImage(image, isBest = index == 0)
        },
        matchKind = if (similar) MatchKind.SIMILAR else MatchKind.EXACT,
        similarityPercent = 100,
    )

    private fun image(id: Long) = GalleryImage(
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
    }
}
