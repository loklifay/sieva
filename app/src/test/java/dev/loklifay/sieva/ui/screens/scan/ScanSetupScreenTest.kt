package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import dev.loklifay.sieva.R
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.theme.SievaTheme
import dev.loklifay.sieva.util.GalleryPermission
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ScanSetupScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `scan tapped while the size wheel rolls starts with the settled size`() {
        grantGallery()
        val started = slot<ScanSettings>()
        val controller = mockk<ScanController> {
            every { state } returns MutableStateFlow(ScanState.Idle)
            every { start(capture(started)) } just runs
        }
        val repository = repository(ScanSettings(minFileSizeBytes = 0))
        val model = ScanSetupViewModel(repository, controller, mockk<GalleryImageSource>())
        setScreen(model)

        val numberWheel = rule.onAllNodesWithContentDescription(app.getString(R.string.scan_min_size))[0]
        numberWheel.performScrollTo()
        rule.mainClock.autoAdvance = false
        numberWheel.performTouchInput { swipeUp(durationMillis = 100) }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText(app.getString(R.string.scan_start)).performClick()
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        verify(exactly = 1) { controller.start(any()) }
        val settled = model.settings.value?.minFileSizeBytes
        assertNotEquals(0L, settled)
        assertEquals(settled, started.captured.minFileSizeBytes)
    }

    @Test
    fun `a finished scan offers its results and opening them starts nothing`() {
        grantGallery()
        val controller = mockk<ScanController> {
            every { state } returns MutableStateFlow(ScanState.Done(emptyList()))
            every { start(any()) } just runs
        }
        val model = ScanSetupViewModel(repository(ScanSettings()), controller, mockk<GalleryImageSource>())
        var resultsOpened = 0
        setScreen(model, onOpenResults = { resultsOpened++ })

        rule.onNodeWithText(app.getString(R.string.scan_start)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.scan_show_results)).performClick()
        rule.waitForIdle()

        assertEquals(1, resultsOpened)
        verify(exactly = 0) { controller.start(any()) }
    }

    @Test
    fun `a chosen album missing from the gallery is listed and tapping it unchooses it`() {
        grantGallery()
        val stale = "Old trips"
        val selection = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf(stale, "Camera"))
        val images = mockk<GalleryImageSource> { coEvery { albums() } returns listOf(GalleryAlbum("Camera", 3, null)) }
        val controller = mockk<ScanController> { every { state } returns MutableStateFlow(ScanState.Idle) }
        val model = ScanSetupViewModel(repository(ScanSettings(albums = selection)), controller, images)
        setScreen(model)

        rule.onNodeWithText(app.getString(R.string.scan_albums)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.albums_missing)).assertIsDisplayed()
        rule.onNodeWithText(stale).performClick()
        rule.waitForIdle()

        assertEquals(setOf("Camera"), model.settings.value?.albums?.buckets)
        assertTrue(rule.onAllNodesWithText(stale).fetchSemanticsNodes().isEmpty())
    }

    private val app get() = RuntimeEnvironment.getApplication()

    private fun grantGallery() =
        shadowOf(app).grantPermissions(*GalleryPermission.required(), "android.permission.POST_NOTIFICATIONS")

    private fun repository(settings: ScanSettings) = mockk<SettingsRepository> {
        every { scanSettings } returns flowOf(settings)
        coEvery { save(any()) } just runs
    }

    private fun setScreen(model: ScanSetupViewModel, onOpenResults: () -> Unit = {}) {
        rule.setContent {
            SievaTheme {
                ScanSetupScreen(
                    onOpenProgress = {},
                    onOpenResults = onOpenResults,
                    onOpenSettings = {},
                    viewModel = model,
                )
            }
        }
        rule.waitForIdle()
    }
}
