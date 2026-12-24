package dev.loklifay.sieva.ui.screens.results

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.loklifay.sieva.R
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.ui.theme.SievaTheme
import dev.loklifay.sieva.util.formatBytes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class ActionBarTest {
    @get:Rule
    val rule = createComposeRule()

    private val resources get() = RuntimeEnvironment.getApplication().resources
    private val selectAll get() = resources.getString(R.string.select_all_duplicates)
    private val delete
        get() = resources.getQuantityString(
            R.plurals.selected_summary,
            COUNT,
            COUNT,
            formatBytes(RuntimeEnvironment.getApplication(), BYTES),
        )

    @Test
    @Config(qualifiers = "+fr")
    fun `French labels wrap in full on a narrow screen with a large font`() = assertLabelsWhole()

    @Test
    @Config(qualifiers = "+de")
    fun `German labels wrap in full on a narrow screen with a large font`() = assertLabelsWhole()

    @Test
    @Config(qualifiers = "+ru")
    fun `Russian labels wrap in full on a narrow screen with a large font`() = assertLabelsWhole()

    @Test
    fun `labels that fit keep the compact buttons`() {
        show()
        button(selectAll).assertHeightIsEqualTo(44.dp)
        button(delete).assertHeightIsEqualTo(50.dp)
    }

    @Test
    @Config(qualifiers = "+ru")
    fun `the check progress grows with its label`() {
        RuntimeEnvironment.setFontScale(LARGE_FONT)
        show(checking = true)
        val label = resources.getString(R.string.delete_checking, 40)
        assertWhole(rule.onNodeWithText(label), label)
    }

    private fun assertLabelsWhole() {
        RuntimeEnvironment.setFontScale(LARGE_FONT)
        show()
        listOf(selectAll, delete).forEach { label ->
            assertWhole(rule.onNodeWithText(label, useUnmergedTree = true), label)
            button(label).assertHeightIsAtLeast(44.dp)
        }
    }

    private fun assertWhole(node: SemanticsNodeInteraction, label: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val semantics = node.fetchSemanticsNode()
        semantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        assertFalse(label, layout.hasVisualOverflow)
        assertTrue(label, semantics.boundsInRoot.height >= layout.size.height)
        (1 until layout.lineCount).map(layout::getLineStart).forEach { start ->
            val insideWord = label[start - 1].isLetter() && label[start].isLetter()
            assertFalse("$label is split inside a word at $start", insideWord)
        }
    }

    private fun button(label: String) = rule.onNode(hasText(label) and hasClickAction())

    private fun show(checking: Boolean = false) = rule.setContent {
        SievaTheme {
            ActionBar(
                selectedCount = COUNT,
                selectedBytes = BYTES,
                permanent = true,
                onPermanentChange = {},
                onSelectAllButBest = {},
                onClear = {},
                deleteEnabled = true,
                checking = DeletionState.Checking(session = 1, progress = 0.4f).takeIf { checking },
                onStopCheck = {},
                onDelete = {},
            )
        }
    }

    private companion object {
        const val LARGE_FONT = 2f
        const val COUNT = 128
        const val BYTES = 1_500_000_000L
    }
}
