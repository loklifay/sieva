package dev.loklifay.sieva.ui.screens.results

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.loklifay.sieva.ui.theme.SievaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EmptyStateTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(skippedCount: Int) {
        rule.setContent { SievaTheme { EmptyState(skippedCount = skippedCount, onRescan = {}) } }
    }

    @Test
    fun `a complete scan calls the gallery clean`() {
        show(skippedCount = 0)
        rule.onNodeWithText("Your gallery is clean. Nothing to remove.").assertIsDisplayed()
    }

    @Test
    fun `unread files keep the empty result from claiming a clean gallery`() {
        show(skippedCount = 2)
        rule.onNodeWithText("No duplicates among the files that could be read.").assertIsDisplayed()
        rule.onNodeWithText("Your gallery is clean. Nothing to remove.").assertDoesNotExist()
    }
}
