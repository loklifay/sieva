package dev.loklifay.sieva.ui.screens.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ZoomActionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun zoomAction() =
        rule.onNodeWithTag(TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions].single()

    @Test
    fun `the zoom action toggles the zoom and its label follows the state`() {
        val zoom = ZoomPan()
        rule.setContent {
            Box(Modifier.size(100.dp).testTag(TAG).zoomGestures(zoom, captureAtRest = false, zoomActionLabel(zoom)))
        }

        assertEquals("Zoom in", zoomAction().label)
        rule.runOnIdle { zoomAction().action() }
        assertEquals(DOUBLE_TAP, zoom.scale)
        assertEquals("Fit", zoomAction().label)
        rule.runOnIdle { zoomAction().action() }
        assertEquals(1f, zoom.scale)
        assertEquals("Zoom in", zoomAction().label)
    }

    private companion object {
        const val TAG = "zoom"
        const val DOUBLE_TAP = 2.5f
    }
}
