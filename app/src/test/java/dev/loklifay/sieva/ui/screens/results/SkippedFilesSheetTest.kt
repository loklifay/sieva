package dev.loklifay.sieva.ui.screens.results

import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.scan.testGroup
import dev.loklifay.sieva.ui.theme.SievaTheme
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SkippedFilesSheetTest {
    @get:Rule
    val rule = createComposeRule()

    private val clipboard = FakeClipboard()
    private val files = testGroup(1, listOf(1, 2, 3)).items.map { it.media }
    private var shown by mutableStateOf<List<MediaItem>>(files)

    @Test
    fun `a refused copy takes back the mark of the previous one`() {
        show()
        text(R.string.skipped_copy).performClick()
        text(R.string.skipped_copied).assertIsDisplayed()

        clipboard.refuses = true
        text(R.string.skipped_copied).performClick()

        text(R.string.skipped_copy).assertIsDisplayed()
    }

    @Test
    fun `a changed list is no longer marked as copied`() {
        show()
        text(R.string.skipped_copy).performClick()
        text(R.string.skipped_copied).assertIsDisplayed()

        shown = files.drop(1)

        text(R.string.skipped_copy).assertIsDisplayed()
    }

    private fun text(id: Int) = rule.onNodeWithText(RuntimeEnvironment.getApplication().getString(id))

    private fun show() = rule.setContent {
        CompositionLocalProvider(LocalClipboard provides clipboard) {
            SievaTheme { SkippedFilesSheet(images = shown, onDismiss = {}) }
        }
    }

    private class FakeClipboard : Clipboard {
        var refuses = false

        @Deprecated("Declared by the interface")
        override val nativeClipboard: ClipboardManager = mockk()

        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            if (refuses) throw SecurityException("clipboard refused")
        }
    }
}
