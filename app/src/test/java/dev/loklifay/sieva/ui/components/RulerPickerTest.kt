package dev.loklifay.sieva.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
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

    private fun showRuler(direction: LayoutDirection) {
        rule.setContent {
            SievaTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    RulerPicker(range = 50..100, value = 80, onValueChange = { changed = it }, label = "ruler")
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
}
