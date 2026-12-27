package dev.loklifay.sieva.ui.screens.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.loklifay.sieva.BuildConfig
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.theme.SievaTheme
import dev.loklifay.sieva.update.UpdateProblem
import dev.loklifay.sieva.update.UpdateStage
import dev.loklifay.sieva.update.UpdateState
import dev.loklifay.sieva.update.testRelease
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class UpdateSectionTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val taps = mutableListOf<String>()

    @Test
    fun `untouched, it shows this version and offers a check with the daily one off`() {
        show(UpdateState())

        rule.onNodeWithText(text(R.string.settings_version, BuildConfig.VERSION_NAME)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.update_never_checked)).assertIsDisplayed()
        rule.onNode(isToggleable()).assertIsOff()
        tap(R.string.update_check)
        assertEquals(listOf("check"), taps)
    }

    @Test
    fun `a found release opens its notes and downloads`() {
        show(UpdateState(release = testRelease("- Faster scans")))

        rule.onNodeWithText("Faster scans").assertDoesNotExist()
        tap(R.string.update_whats_new)
        rule.onNodeWithText("Faster scans").assertIsDisplayed()
        tap(R.string.update_download)
        assertEquals(listOf("download"), taps)
    }

    @Test
    fun `a running download can be cancelled`() {
        show(UpdateState(release = testRelease(), stage = UpdateStage.Downloading(0.5f)))

        tap(R.string.action_cancel)
        assertEquals(listOf("cancel"), taps)
    }

    @Test
    fun `installing waits for a scan`() {
        show(UpdateState(release = testRelease(), stage = UpdateStage.Downloaded), busy = true)

        rule.onNodeWithText(text(R.string.update_install)).assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.update_busy)).assertIsDisplayed()
    }

    @Test
    fun `a refused install can be repeated`() {
        show(
            UpdateState(
                release = testRelease(),
                stage = UpdateStage.Downloaded,
                problem = UpdateProblem.INSTALL,
            ),
        )

        rule.onNodeWithText(text(R.string.update_install_failed)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.update_install)).assertIsEnabled()
        tap(R.string.update_install)
        assertEquals(listOf("install"), taps)
    }

    private fun show(state: UpdateState, busy: Boolean = false) = rule.setContent {
        SievaTheme {
            UpdateSection(
                state = state,
                busy = busy,
                autoCheck = false,
                lastCheckMs = null,
                actions = UpdateActions(
                    check = { taps += "check" },
                    download = { taps += "download" },
                    cancel = { taps += "cancel" },
                    install = { taps += "install" },
                    setAutoCheck = { taps += "auto $it" },
                ),
            )
        }
    }

    private fun tap(id: Int) = rule.onNodeWithText(text(id)).performClick()

    private fun text(id: Int, vararg arguments: Any) = rule.activity.getString(id, *arguments)
}
