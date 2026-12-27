package dev.loklifay.sieva.ui

import android.app.Instrumentation
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.BackEventCompat
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import dev.loklifay.sieva.MainActivity
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanService
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.scan.testGroup
import dev.loklifay.sieva.util.GalleryPermission
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SievaAppNavigationTest {
    // Robolectric has no install source for the app until one is set.
    @get:Rule(order = 0)
    val installSource = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).setInstallSourceInfo(app.packageName, null, null)
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    private val scanning = ScanState.Scanning(ScanProgress.IDLE)
    private val done = ScanState.Done(emptyList())

    @Test
    fun `a scan that ends while the progress screen slides away leaves the setup screen on top`() {
        openFromNotification(scanning)
        assertShown(R.string.scanning_title)

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        assertPresent(R.string.scanning_title)
        setState(done)
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        rule.mainClock.autoAdvance = true

        assertShown(R.string.scan_title)
        assertAbsent(R.string.results_title)
    }

    @Test
    fun `a scan that ends during a back gesture does not outrun the gesture`() {
        openFromNotification(scanning)

        rule.mainClock.autoAdvance = false
        val dispatcher = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(50f, 0f, 0.3f, BackEventCompat.EDGE_LEFT))
        }
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        setState(done)
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.mainClock.autoAdvance = true

        assertShown(R.string.scan_title)
        assertAbsent(R.string.results_title)
    }

    @Test
    fun `a scan that ends during a cancelled back gesture opens its results`() {
        openFromNotification(scanning)

        rule.mainClock.autoAdvance = false
        val dispatcher = rule.activity.onBackPressedDispatcher
        rule.runOnUiThread {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(50f, 0f, 0.3f, BackEventCompat.EDGE_LEFT))
        }
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        setState(done)
        rule.mainClock.advanceTimeBy(MID_TRANSITION_MS)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.mainClock.autoAdvance = true

        assertShown(R.string.results_empty_title)
    }

    @Test
    fun `an empty finished scan shows the empty result`() {
        openFromNotification(done)
        assertShown(R.string.results_empty_title)
    }

    @Test
    fun `results restored after process death lead back to the setup screen`() {
        openFromNotification(done)

        restoreWithoutResults()

        assertShown(R.string.scan_title)
        assertAbsent(R.string.results_title)
        assertAbsent(R.string.results_empty_title)
    }

    @Test
    fun `a viewer restored after process death leads back to the setup screen`() {
        // Resumed results drop files the gallery does not hold and keep them when it fails to answer.
        Robolectric.setupContentProvider(FailingProvider::class.java, MediaStore.AUTHORITY)
        shadowOf(rule.activity.application).grantPermissions(*GalleryPermission.required(setOf(MediaKind.PHOTO)))
        openFromNotification(ScanState.Done(listOf(testGroup(1, listOf(1, 2)))))
        rule.onAllNodesWithContentDescription(text(R.string.action_open))[0].performClick()
        rule.waitForIdle()
        assertAbsent(R.string.results_title)

        restoreWithoutResults()

        assertShown(R.string.scan_title)
        assertAbsent(R.string.results_title)
    }

    @Test
    fun `a double tap on Back leaves the results once`() {
        openFromNotification(done)
        doubleTapBack()
        assertShown(R.string.scan_title)
    }

    @Test
    fun `a double tap on Back leaves the settings once`() {
        rule.onNodeWithContentDescription(text(R.string.settings_title)).performClick()
        assertShown(R.string.settings_title)
        doubleTapBack()
        assertShown(R.string.scan_title)
    }

    private fun doubleTapBack() {
        rule.mainClock.autoAdvance = false
        repeat(2) {
            rule.onNodeWithContentDescription(text(R.string.action_back)).performClick()
            rule.mainClock.advanceTimeByFrame()
        }
        rule.mainClock.autoAdvance = true
    }

    /** Recreates the activity from its saved state with the controller of a fresh process. */
    private fun restoreWithoutResults() {
        val scenario = rule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        setState(ScanState.Idle)
        scenario.recreate()
        scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun openFromNotification(state: ScanState) {
        setState(state)
        // ActivityScenario tracks the activity by its intent, so the new one differs in extras only.
        val intent = Intent(rule.activity.intent).putExtra(ScanService.EXTRA_OPEN_SCAN, true)
        rule.runOnUiThread { Instrumentation().callActivityOnNewIntent(rule.activity, intent) }
        rule.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setState(state: ScanState) {
        val field = ScanController::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(rule.activity.scanController) as MutableStateFlow<ScanState>).value = state
    }

    private fun text(id: Int) = rule.activity.getString(id)

    private fun assertShown(id: Int) {
        rule.waitForIdle()
        rule.onNodeWithText(text(id)).assertIsDisplayed()
    }

    private fun assertPresent(id: Int) =
        assertTrue(rule.onAllNodesWithText(text(id)).fetchSemanticsNodes().isNotEmpty())

    private fun assertAbsent(id: Int) = rule.onNodeWithText(text(id)).assertDoesNotExist()

    class FailingProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?) =
            throw IllegalStateException("no gallery")

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    }

    private companion object {
        const val MID_TRANSITION_MS = 100L
    }
}
