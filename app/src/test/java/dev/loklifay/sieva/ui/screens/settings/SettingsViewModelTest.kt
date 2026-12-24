package dev.loklifay.sieva.ui.screens.settings

import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.data.settings.ThemeMode
import dev.loklifay.sieva.util.AppIconManager
import dev.loklifay.sieva.util.AppIconManager.AppIcon
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the cache setting is unknown until it is read, not shown as on`() = runTest(dispatcher) {
        val stored = MutableSharedFlow<Boolean>()
        val repository = mockk<SettingsRepository> {
            every { themeMode } returns flowOf(ThemeMode.SYSTEM)
            every { colorGateEnabled } returns flowOf(false)
            every { cacheEnabled } returns stored
            every { locationWarningEnabled } returns flowOf(false)
        }
        val icons = mockk<AppIconManager> { every { getCurrentIcon() } returns AppIcon.LIGHT }
        val model = SettingsViewModel(repository, icons)
        advanceUntilIdle()
        assertNull(model.cacheEnabled.value)

        stored.emit(false)
        advanceUntilIdle()
        assertEquals(false, model.cacheEnabled.value)
    }
}
