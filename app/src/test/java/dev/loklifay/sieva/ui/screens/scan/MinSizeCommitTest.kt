package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MinSizeCommitTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `scan button commits a typed size without the keyboard Done`() {
        var bytes by mutableLongStateOf(0L)
        var startedWith = -1L
        rule.setContent {
            SievaTheme {
                val focusManager = LocalFocusManager.current
                Column {
                    MinSizePicker(bytes = bytes, onChange = { bytes = it })
                    Button(onClick = {
                        focusManager.clearFocus(force = true)
                        startedWith = bytes
                    }) { Text("scan") }
                }
            }
        }
        rule.onNodeWithText("0").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("300")
        rule.onNodeWithText("scan").performClick()
        rule.waitForIdle()
        assertEquals(300L * 1_024, startedWith)
    }
}
