package dev.loklifay.sieva.ui.screens.scan

import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ScanController
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScanSetupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val images = mockk<GalleryImageSource>()
    private val repository = mockk<SettingsRepository>()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ScanSetupViewModel(repository, mockk<ScanController>(), images)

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
    fun `reopening the album list reloads it`() = runTest(dispatcher) {
        every { repository.scanSettings } returns flowOf(ScanSettings())
        val first = listOf(GalleryAlbum("A", 1, null))
        coEvery { images.albums() } returns first
        val model = viewModel()
        model.loadAlbums()
        advanceUntilIdle()
        assertEquals(first, model.albums.value)

        val gate = CompletableDeferred<List<GalleryAlbum>>()
        coEvery { images.albums() } coAnswers { gate.await() }
        model.loadAlbums()
        advanceUntilIdle()
        assertNull(model.albums.value)
        gate.complete(emptyList())
        advanceUntilIdle()
        assertEquals(emptyList<GalleryAlbum>(), model.albums.value)
    }
}
