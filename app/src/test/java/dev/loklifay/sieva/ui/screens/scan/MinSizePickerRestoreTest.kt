package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import dev.loklifay.sieva.R
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MinSizePickerRestoreTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a size being typed survives recreation`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { SievaTheme { MinSizePicker(bytes = 0L, onChange = {}) } }
        rule.onNodeWithText("0").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement("300")

        tester.emulateSavedInstanceStateRestore()

        rule.onNode(hasSetTextAction()).assertTextEquals("300")
    }

    @Test
    fun `zero keeps the last unit through recreation`() {
        var bytes by mutableLongStateOf(5_000_000L)
        val tester = StateRestorationTester(rule)
        tester.setContent { SievaTheme { MinSizePicker(bytes = bytes, onChange = { bytes = it }) } }
        rule.waitForIdle()
        bytes = 0L
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()

        val megabytes = RuntimeEnvironment.getApplication().getString(R.string.scan_unit_mb)
        rule.onNode(hasStateDescription(megabytes)).assertExists()
    }
}
