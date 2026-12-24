package dev.loklifay.sieva.ui.screens.scan

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.theme.SievaTheme
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ScanningScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `progress updates then a result finish the screen exactly once`() {
        val state = MutableStateFlow<ScanState>(ScanState.Scanning(ScanProgress.IDLE))
        val model = ScanningViewModel(mockk<ScanController> { every { this@mockk.state } returns state })
        var finished = 0
        var cancelled = 0
        rule.setContent {
            SievaTheme {
                ScanningScreen(
                    onFinish = { finished++ },
                    onCancel = { cancelled++ },
                    viewModel = model,
                )
            }
        }
        (1..20).forEach {
            state.value = ScanState.Scanning(ScanProgress(ScanPhase.HASHING, it, 20), overall = it / 40f)
            rule.waitForIdle()
        }
        state.value = ScanState.Done(emptyList())
        rule.waitForIdle()

        assertEquals(1, finished)
        assertEquals(0, cancelled)
    }

    @Test
    @Config(qualifiers = "+tr")
    fun `the percentage follows the language`() {
        val progress = ScanProgress(ScanPhase.HASHING, 9, 20)
        val state = MutableStateFlow<ScanState>(ScanState.Scanning(progress, overall = 0.45f))
        val model = ScanningViewModel(mockk<ScanController> { every { this@mockk.state } returns state })
        rule.setContent { SievaTheme { ScanningScreen(onFinish = {}, onCancel = {}, viewModel = model) } }

        rule.onNodeWithText("%45").assertIsDisplayed()
    }
}
