package dev.loklifay.sieva.ui.screens.scan

import dev.loklifay.sieva.engine.model.MediaKind
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import dev.loklifay.sieva.R
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.theme.SievaTheme
import dev.loklifay.sieva.update.idleUpdates
import dev.loklifay.sieva.util.GalleryPermission
import io.mockk.coEvery
import io.mockk.coVerify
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ScanSetupScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `scan tapped while the size wheel rolls starts with the settled size`() {
        grantGallery()
        val started = slot<ScanSettings>()
        val controller = mockk<ScanController> {
            every { state } returns MutableStateFlow(ScanState.Idle)
            every { start(capture(started)) } just runs
        }
        val repository = repository(ScanSettings(minFileSizeBytes = 0))
        val model = ScanSetupViewModel(repository, controller, mockk<MediaSource>(), idleUpdates())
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
        val model = ScanSetupViewModel(repository(ScanSettings()), controller, mockk<MediaSource>(), idleUpdates())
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
        val images = mockk<MediaSource> { coEvery { albums(any()) } returns listOf(GalleryAlbum("Camera", 3, null)) }
        val controller = mockk<ScanController> { every { state } returns MutableStateFlow(ScanState.Idle) }
        val model = ScanSetupViewModel(repository(ScanSettings(albums = selection)), controller, images, idleUpdates())
        setScreen(model)

        rule.onNodeWithText(app.getString(R.string.scan_albums)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.albums_missing)).assertIsDisplayed()
        rule.onNodeWithText(stale).performClick()
        rule.waitForIdle()

        assertEquals(setOf("Camera"), model.settings.value?.albums?.buckets)
        assertTrue(rule.onAllNodesWithText(stale).fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(sdk = [34])
    fun `videos are off by default and asking for them requests their permission`() {
        grantGallery()
        val controller = mockk<ScanController> { every { state } returns MutableStateFlow(ScanState.Idle) }
        val model = ScanSetupViewModel(repository(ScanSettings()), controller, mockk<MediaSource>(), idleUpdates())
        setScreen(model)

        val videos = rule.onNodeWithText(app.getString(R.string.kind_videos))
        videos.performScrollTo().assertIsOff()
        rule.onNodeWithText(app.getString(R.string.kind_photos)).assertIsOn().assertIsNotEnabled()
        videos.performClick()
        rule.waitForIdle()

        val asked = shadowOf(rule.activity).lastRequestedPermission.requestedPermissions.toList()
        assertTrue("$asked", "android.permission.READ_MEDIA_VIDEO" in asked)
        assertEquals(setOf(MediaKind.PHOTO), model.settings.value?.kinds)
    }

    @Test
    @Config(sdk = [34])
    fun `with nothing readable the gate names and requests the saved kinds`() {
        setScreen(idleModel(ScanSettings(kinds = setOf(MediaKind.AUDIO))))

        rule.onNodeWithText(app.getString(R.string.permission_title_audio)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.permission_body_files)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.permission_grant)).performClick()
        rule.waitForIdle()

        assertEquals(listOf("android.permission.READ_MEDIA_AUDIO"), requestedPermissions())
    }

    @Test
    @Config(sdk = [34])
    fun `a partial grant for videos is worded for videos and its actions are buttons`() {
        shadowOf(app).grantPermissions("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        setScreen(idleModel(ScanSettings(kinds = setOf(MediaKind.VIDEO))))

        rule.onNodeWithText(app.getString(R.string.permission_partial_notice_videos)).assertIsDisplayed()
        val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        rule.onNodeWithText(app.getString(R.string.permission_allow_all_videos)).assert(button)
        rule.onNodeWithText(app.getString(R.string.permission_select_more_videos)).assert(button).performClick()
        rule.waitForIdle()

        val asked = requestedPermissions()
        assertTrue("$asked", "android.permission.READ_MEDIA_VIDEO" in asked)
        assertTrue("$asked", "android.permission.READ_MEDIA_IMAGES" !in asked)
    }

    @Test
    @Config(sdk = [34])
    fun `a partial grant for photos and videos names both`() {
        shadowOf(app).grantPermissions("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        setScreen(idleModel(ScanSettings(kinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO))))

        rule.onNodeWithText(app.getString(R.string.permission_partial_notice_photos_videos)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.permission_allow_all_photos_videos)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.permission_select_more_photos_videos)).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34])
    fun `the open album sheet loads once and again on resume with the kinds readable then`() {
        shadowOf(app).grantPermissions("android.permission.READ_MEDIA_IMAGES")
        val images = mockk<MediaSource> { coEvery { albums(any()) } returns listOf(GalleryAlbum("Camera", 3, null)) }
        val both = setOf(MediaKind.PHOTO, MediaKind.VIDEO)
        setScreen(idleModel(ScanSettings(kinds = both), images))
        rule.onNodeWithText(app.getString(R.string.scan_albums)).performScrollTo().performClick()
        rule.waitForIdle()
        coVerify(exactly = 1) { images.albums(any()) }

        leaveAndReturn()
        coVerify(exactly = 2) { images.albums(setOf(MediaKind.PHOTO)) }

        coEvery { images.albums(both) } returns listOf(GalleryAlbum("Movies", 1, null))
        leaveAndReturn { shadowOf(app).grantPermissions("android.permission.READ_MEDIA_VIDEO") }
        coVerify(exactly = 1) { images.albums(both) }
        rule.onNodeWithText("Movies").assertIsDisplayed()
    }

    @Test
    fun `scan tapped during a threshold drag starts with the shown value`() {
        grantGallery()
        val started = slot<ScanSettings>()
        val controller = mockk<ScanController> {
            every { state } returns MutableStateFlow(ScanState.Idle)
            every { start(capture(started)) } just runs
        }
        val settings = ScanSettings(method = HashMethod.BOTH, similarityThreshold = 80)
        setScreen(ScanSetupViewModel(repository(settings), controller, mockk<MediaSource>(), idleUpdates()))

        val ruler = rule.onNodeWithContentDescription(app.getString(R.string.scan_threshold))
        ruler.performScrollTo()
        ruler.performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width / 20f, 0f)) }
        }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.scan_start)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        val threshold = started.captured.similarityThreshold
        assertNotEquals(80, threshold)
        val shown = app.getString(R.string.scan_threshold_value, threshold)
        rule.onNodeWithText(shown).assertExists()
        ruler.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, shown))
    }

    private fun leaveAndReturn(meanwhile: () -> Unit = {}) {
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        meanwhile()
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    private fun requestedPermissions(): List<String> =
        shadowOf(rule.activity).lastRequestedPermission.requestedPermissions.toList()

    private fun idleModel(settings: ScanSettings, images: MediaSource = mockk()): ScanSetupViewModel {
        val controller = mockk<ScanController> { every { state } returns MutableStateFlow(ScanState.Idle) }
        return ScanSetupViewModel(repository(settings), controller, images, idleUpdates())
    }

    private val app get() = RuntimeEnvironment.getApplication()

    private fun grantGallery() =
        shadowOf(app).grantPermissions(
            *GalleryPermission.required(setOf(MediaKind.PHOTO)),
            "android.permission.POST_NOTIFICATIONS",
        )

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
