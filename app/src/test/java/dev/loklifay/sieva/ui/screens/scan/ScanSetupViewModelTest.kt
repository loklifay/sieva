package dev.loklifay.sieva.ui.screens.scan

import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.ScanSettings
import app.cash.turbine.test
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.update.idleUpdates
import io.mockk.coEvery
import io.mockk.Runs
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScanSetupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val images = mockk<MediaSource>()
    private val repository = mockk<SettingsRepository> { coEvery { save(any()) } just Runs }
    private val scanState = MutableStateFlow<ScanState>(ScanState.Idle)
    private val controller = mockk<ScanController> { every { state } returns scanState }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ScanSetupViewModel(repository, controller, images, idleUpdates())

    @Test
    fun `settings are null until stored ones arrive and edits before that are ignored`() = runTest(dispatcher) {
        val stored = MutableSharedFlow<ScanSettings>()
        every { repository.scanSettings } returns stored
        val model = viewModel()
        advanceUntilIdle()
        assertNull(model.settings.value)

        model.setMethod(HashMethod.EXACT)
        assertNull(model.settings.value)

        stored.emit(ScanSettings(minFileSizeBytes = 2_048))
        advanceUntilIdle()
        assertEquals(ScanSettings(minFileSizeBytes = 2_048), model.settings.value)
        model.setMethod(HashMethod.EXACT)
        assertEquals(HashMethod.EXACT, model.settings.value?.method)
    }

    @Test
    fun `an edit is saved without starting a scan and the loaded settings are not written back`() =
        runTest(dispatcher) {
            every { repository.scanSettings } returns flowOf(ScanSettings())
            val model = viewModel()
            advanceUntilIdle()
            coVerify(exactly = 0) { repository.save(any()) }

            model.setThreshold(70)
            advanceUntilIdle()
            coVerify(exactly = 1) { repository.save(ScanSettings(similarityThreshold = 70)) }
        }

    @Test
    fun `the last kind cannot be turned off and a scan takes only the readable ones`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        every { controller.start(any()) } just Runs
        val model = viewModel()
        advanceUntilIdle()

        model.setKind(MediaKind.PHOTO, false)
        assertEquals(setOf(MediaKind.PHOTO), model.settings.value?.kinds)
        model.setKind(MediaKind.VIDEO, true)
        model.start(readable = setOf(MediaKind.PHOTO))
        verify(exactly = 1) { controller.start(ScanSettings()) }

        model.start(readable = setOf(MediaKind.AUDIO))
        verify(exactly = 1) { controller.start(any()) }
    }

    @Test
    fun `reopening the album list reloads it`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        val first = listOf(GalleryAlbum("A", 1, null))
        coEvery { images.albums(any()) } returns first
        val model = viewModel()
        model.loadAlbums(setOf(MediaKind.PHOTO))
        advanceUntilIdle()
        assertEquals(first, model.albums.value)

        val gate = CompletableDeferred<List<GalleryAlbum>>()
        coEvery { images.albums(any()) } coAnswers { gate.await() }
        model.loadAlbums(setOf(MediaKind.PHOTO))
        advanceUntilIdle()
        assertNull(model.albums.value)
        gate.complete(emptyList())
        advanceUntilIdle()
        assertEquals(emptyList<GalleryAlbum>(), model.albums.value)
    }

    @Test
    fun `refreshing the shown album list keeps it until the new one arrives or if the load fails`() =
        runTest(dispatcher) {
            every { repository.scanSettings } returns flowOf(ScanSettings())
            val first = listOf(GalleryAlbum("A", 1, null))
            coEvery { images.albums(any()) } returns first
            val model = viewModel()
            model.loadAlbums(setOf(MediaKind.PHOTO))
            advanceUntilIdle()

            val gate = CompletableDeferred<List<GalleryAlbum>>()
            coEvery { images.albums(any()) } coAnswers { gate.await() }
            model.loadAlbums(setOf(MediaKind.PHOTO), keepShown = true)
            advanceUntilIdle()
            assertEquals(first, model.albums.value)
            val second = listOf(GalleryAlbum("B", 2, null))
            gate.complete(second)
            advanceUntilIdle()
            assertEquals(second, model.albums.value)

            coEvery { images.albums(any()) } throws IllegalStateException("provider is gone")
            model.loadAlbums(setOf(MediaKind.PHOTO), keepShown = true)
            advanceUntilIdle()
            assertEquals(second, model.albums.value)
        }

    @Test
    fun `an older album load finishing late does not replace a newer one`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        val gate = CompletableDeferred<List<GalleryAlbum>>()
        val newer = listOf(GalleryAlbum("New", 1, null))
        coEvery { images.albums(setOf(MediaKind.PHOTO)) } coAnswers { withContext(NonCancellable) { gate.await() } }
        coEvery { images.albums(setOf(MediaKind.VIDEO)) } returns newer
        val model = viewModel()
        model.loadAlbums(setOf(MediaKind.PHOTO))
        advanceUntilIdle()
        model.loadAlbums(setOf(MediaKind.VIDEO), keepShown = true)
        advanceUntilIdle()
        gate.complete(listOf(GalleryAlbum("Old", 1, null)))
        advanceUntilIdle()

        assertEquals(newer, model.albums.value)
    }

    @Test
    fun `last scan changes only when a scan starts or ends, not on progress`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        val model = viewModel()
        model.lastScan.test {
            assertEquals(LastScan.IDLE, awaitItem())
            scanState.value = ScanState.Scanning(ScanProgress.IDLE)
            assertEquals(LastScan.RUNNING, awaitItem())
            (1..5).forEach { scanState.value = ScanState.Scanning(ScanProgress(ScanPhase.HASHING, it, 5)) }
            scanState.value = ScanState.Done(emptyList())
            assertEquals(LastScan.DONE, awaitItem())
            scanState.value = ScanState.Done(emptyList(), skipped = emptyList())
            scanState.value = ScanState.Scanning(ScanProgress.IDLE, run = 2)
            assertEquals(LastScan.RUNNING, awaitItem())
            scanState.value = ScanState.Error
            assertEquals(LastScan.ERROR, awaitItem())
            expectNoEvents()
        }
    }

    @Test
    fun `last scan starts from the controller's current state`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        scanState.value = ScanState.Done(emptyList())
        assertEquals(LastScan.DONE, viewModel().lastScan.value)
    }
}
