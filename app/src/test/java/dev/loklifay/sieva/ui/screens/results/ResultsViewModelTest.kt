package dev.loklifay.sieva.ui.screens.results

import dev.loklifay.sieva.scan.DeleteStep
import dev.loklifay.sieva.scan.DeleteTarget
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.SelectionSummary
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ResultsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val controller = mockk<ScanController>(relaxed = true)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { controller.trashSupported } returns true
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private val snapshot = SelectionSummary(
        targets = listOf(1L, 2L, 3L).map { DeleteTarget(it, "content://m/$it") },
        bytes = 3_000,
        wipedGroups = 0,
    )

    @Test
    fun `a failed deletion offers to retry only the photos still on the device`() = runTest(dispatcher) {
        coEvery { controller.startDeletion(snapshot, any()) } returns DeleteStep.Finished(setOf(2L), failed = true)
        val viewModel = ResultsViewModel(controller)

        viewModel.delete(snapshot)
        val event = viewModel.events.first() as ResultsEvent.DeleteFailed

        assertEquals(listOf(1L, 3L), event.retry?.targets?.map { it.id })
    }

    @Test
    fun `nothing is left to retry when every photo is already gone`() = runTest(dispatcher) {
        coEvery { controller.startDeletion(snapshot, any()) } returns
            DeleteStep.Finished(setOf(1L, 2L, 3L), failed = true)
        val viewModel = ResultsViewModel(controller)

        viewModel.delete(snapshot)
        val event = viewModel.events.first() as ResultsEvent.DeleteFailed

        assertNull(event.retry)
    }
}
