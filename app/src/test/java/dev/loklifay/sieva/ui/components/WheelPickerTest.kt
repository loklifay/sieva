package dev.loklifay.sieva.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WheelPickerTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a settled wheel commits its value before it reports it stopped rolling`() {
        var selected by mutableIntStateOf(0)
        val events = mutableListOf<String>()
        rule.setContent {
            SievaTheme {
                WheelPicker(
                    items = (0..20).map(Int::toString),
                    selectedIndex = selected,
                    onSelect = {
                        events += "select"
                        selected = it
                    },
                    label = "wheel",
                    onRollingChange = { events += "rolling $it" },
                )
            }
        }
        rule.onNodeWithContentDescription("wheel").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertNotEquals(0, selected)
        assertTrue(events.toString(), "rolling true" in events)
        val select = events.lastIndexOf("select")
        assertEquals(events.toString(), listOf("select", "rolling false"), events.subList(select, events.size))
    }
}
