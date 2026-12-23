package dev.loklifay.sieva.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RulerPickerTest {
    @get:Rule
    val rule = createComposeRule()

    private var changed = -1
    private var value by mutableIntStateOf(80)
    private var echo = true

    private fun showRuler(direction: LayoutDirection) {
        rule.setContent {
            SievaTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    RulerPicker(
                        range = 50..100,
                        value = value,
                        onValueChange = {
                            changed = it
                            if (echo) value = it
                        },
                        label = "ruler",
                        valueText = { "$it%" },
                    )
                }
            }
        }
    }

    private fun tapAt(share: Float) {
        rule.onNodeWithContentDescription("ruler").performTouchInput { click(Offset(width * share, centerY)) }
        rule.waitForIdle()
    }

    @Test
    fun `in LTR a tap on the right steps up`() {
        showRuler(LayoutDirection.Ltr)
        tapAt(0.9f)
        assertEquals(81, changed)
    }

    @Test
    fun `in RTL a tap on the left steps up`() {
        showRuler(LayoutDirection.Rtl)
        tapAt(0.1f)
        assertEquals(81, changed)
    }

    @Test
    fun `in RTL a tap on the right steps down`() {
        showRuler(LayoutDirection.Rtl)
        tapAt(0.9f)
        assertEquals(79, changed)
    }

    private fun dragRight() {
        rule.onNodeWithContentDescription("ruler").performTouchInput { swipeRight() }
        rule.waitForIdle()
    }

    @Test
    fun `in LTR dragging the tape right lowers the value`() {
        showRuler(LayoutDirection.Ltr)
        dragRight()
        assertTrue("got $changed", changed in 50..79)
    }

    @Test
    fun `in RTL dragging the tape right raises the value`() {
        showRuler(LayoutDirection.Rtl)
        dragRight()
        assertTrue("got $changed", changed in 81..100)
    }

    @Test
    fun `set progress stays numeric in RTL`() {
        showRuler(LayoutDirection.Rtl)
        rule.onNodeWithContentDescription("ruler").performSemanticsAction(SemanticsActions.SetProgress) { it(70f) }
        rule.waitForIdle()
        assertEquals(70, changed)
    }

    private fun assertDescribed(text: String) {
        rule.onNodeWithContentDescription("ruler")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
    }

    @Test
    fun `two quick taps move two steps`() {
        showRuler(LayoutDirection.Ltr)
        rule.mainClock.autoAdvance = false
        repeat(2) {
            rule.onNodeWithContentDescription("ruler").performTouchInput { click(Offset(width * 0.9f, centerY)) }
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        assertEquals(82, changed)
        assertDescribed("82%")
    }

    @Test
    fun `a drag reports the value under the mark before release and keeps it when cancelled`() {
        showRuler(LayoutDirection.Ltr)
        rule.onNodeWithContentDescription("ruler").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width / 20f, 0f)) }
        }
        rule.waitForIdle()
        val duringDrag = changed
        assertTrue("got $duringDrag", duringDrag in 81..100)
        assertDescribed("$duringDrag%")

        rule.onNodeWithContentDescription("ruler").performTouchInput { cancel() }
        rule.waitForIdle()
        assertEquals(duringDrag, changed)
        assertEquals(duringDrag, value)
        assertDescribed("$duringDrag%")
    }

    @Test
    fun `a value set from outside moves the ruler without being reported`() {
        showRuler(LayoutDirection.Ltr)
        value = 60
        rule.waitForIdle()

        assertEquals(-1, changed)
        assertDescribed("60%")
        tapAt(0.9f)
        assertEquals(61, changed)
    }

    @Test
    fun `a late echo of an earlier step does not move the ruler back`() {
        echo = false
        showRuler(LayoutDirection.Ltr)
        repeat(2) { tapAt(0.9f) }
        rule.mainClock.autoAdvance = false
        value = 81
        rule.mainClock.advanceTimeByFrame()
        value = 82
        rule.mainClock.advanceTimeByFrame()
        assertDescribed("82%")
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        assertDescribed("82%")
        assertEquals(82, changed)
    }
}
