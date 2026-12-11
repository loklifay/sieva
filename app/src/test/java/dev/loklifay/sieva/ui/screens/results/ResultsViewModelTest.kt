package dev.loklifay.sieva.ui.screens.results

import android.content.IntentSender
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeletionCoordinator
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.answer
import dev.loklifay.sieva.scan.groupIds
import dev.loklifay.sieva.scan.systemDeleter
import dev.loklifay.sieva.scan.testGroup
import dev.loklifay.sieva.scan.testUri
import dev.loklifay.sieva.scan.withDeletion
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ResultsViewModelTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val sender = mockk<IntentSender>()
    private val groups = listOf(testGroup(1, listOf(1, 2, 3)), testGroup(2, listOf(4, 5, 6)))

    private fun viewModel(store: ViewModelStore, controller: ScanController, coordinator: DeletionCoordinator) =
        ViewModelProvider.create(
            store,
            viewModelFactory { initializer { ResultsViewModel(controller, coordinator, mockk()) } },
        ).get(ResultsViewModel::class)

    @Test
    fun `retry keeps the mode of the confirmed snapshot when the switch changed`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        withDeletion(dir, dispatcher, groups, deleter) { controller, coordinator ->
            val viewModel = viewModel(ViewModelStore(), controller, coordinator)
            controller.toggle(2)
            viewModel.setPermanent(false)
            viewModel.requestDelete()
            viewModel.confirmDelete((viewModel.deletionState.value as DeletionState.Confirming).session)
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
            advanceUntilIdle()

            viewModel.setPermanent(true)
            viewModel.retryDelete((viewModel.deletionState.value as DeletionState.Failed).session)
            advanceUntilIdle()

            verify(exactly = 2) { deleter.createRequest(listOf(testUri(2)), false) }
            verify(exactly = 0) { deleter.createRequest(any(), true) }
        }
    }

    @Test
    fun `a deletion confirmed on a screen that is then left still applies its result`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, groups, systemDeleter(sender)) { controller, coordinator ->
            val store = ViewModelStore()
            val viewModel = viewModel(store, controller, coordinator)
            controller.toggle(2)
            viewModel.requestDelete()
            viewModel.confirmDelete((viewModel.deletionState.value as DeletionState.Confirming).session)
            store.clear()
            advanceUntilIdle()

            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
        }
    }
}
