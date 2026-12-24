package dev.loklifay.sieva.ui.screens.results

import android.content.IntentSender
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeleteTarget
import dev.loklifay.sieva.scan.DeletionCoordinator
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.SelectionSummary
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `a retry under another visible mode asks again in the agreed mode`() = runTest(dispatcher) {
        for (agreed in listOf(true, false)) {
            val deleter = systemDeleter(sender)
            withDeletion(File(dir, "$agreed"), dispatcher, groups, deleter) { controller, coordinator ->
                val viewModel = viewModel(ViewModelStore(), controller, coordinator)
                failDeletion(controller, coordinator, viewModel, agreed)

                viewModel.setPermanent(!agreed)
                controller.toggle(5)
                viewModel.retryDelete((viewModel.deletionState.value as DeletionState.Failed).session)
                advanceUntilIdle()

                val confirming = viewModel.deletionState.value as DeletionState.Confirming
                assertEquals(agreed, confirming.permanent)
                assertEquals(SelectionSummary(listOf(DeleteTarget(2, testUri(2))), 1_000, 0), confirming.summary)
                verify(exactly = 1) { deleter.createRequest(any(), any()) }

                viewModel.confirmDelete(confirming.session)
                advanceUntilIdle()
                verify(exactly = 2) { deleter.createRequest(listOf(testUri(2)), agreed) }
                verify(exactly = 0) { deleter.createRequest(any(), !agreed) }
            }
        }
    }

    @Test
    fun `a retry under the agreed mode runs at once`() = runTest(dispatcher) {
        for (agreed in listOf(true, false)) {
            val deleter = systemDeleter(sender)
            withDeletion(File(dir, "$agreed"), dispatcher, groups, deleter) { controller, coordinator ->
                val viewModel = viewModel(ViewModelStore(), controller, coordinator)
                failDeletion(controller, coordinator, viewModel, agreed)

                viewModel.retryDelete((viewModel.deletionState.value as DeletionState.Failed).session)
                advanceUntilIdle()

                assertTrue(viewModel.deletionState.value is DeletionState.AwaitingSystem)
                verify(exactly = 2) { deleter.createRequest(listOf(testUri(2)), agreed) }
            }
        }
    }

    /** Confirms the deletion of photo 2 in the [permanent] mode, then fails to open the system dialog. */
    private fun TestScope.failDeletion(
        controller: ScanController,
        coordinator: DeletionCoordinator,
        viewModel: ResultsViewModel,
        permanent: Boolean,
    ) {
        controller.toggle(2)
        viewModel.setPermanent(permanent)
        viewModel.requestDelete(null)
        viewModel.confirmDelete((viewModel.deletionState.value as DeletionState.Confirming).session)
        advanceUntilIdle()
        coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
        advanceUntilIdle()
    }

    @Test
    fun `a deletion confirmed on a screen that is then left still applies its result`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, groups, systemDeleter(sender)) { controller, coordinator ->
            val store = ViewModelStore()
            val viewModel = viewModel(store, controller, coordinator)
            controller.toggle(2)
            viewModel.requestDelete(null)
            viewModel.confirmDelete((viewModel.deletionState.value as DeletionState.Confirming).session)
            store.clear()
            advanceUntilIdle()

            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
        }
    }

    @Test
    fun `the chosen mode survives leaving the results and returns to permanent with a new scan`() =
        runTest(dispatcher) {
            withDeletion(dir, dispatcher, groups, systemDeleter(sender)) { controller, coordinator ->
                viewModel(ViewModelStore(), controller, coordinator).setPermanent(false)

                val reopened = viewModel(ViewModelStore(), controller, coordinator)
                assertFalse(reopened.permanent.value)
                controller.toggle(2)
                reopened.requestDelete(null)
                assertFalse((coordinator.state.value as DeletionState.Confirming).permanent)

                controller.start(ScanSettings())
                advanceUntilIdle()
                assertTrue(reopened.permanent.value)
            }
        }

    @Test
    fun `an action for a kind that has left the results does not widen to the others`() = runTest(dispatcher) {
        val mixed = listOf(testGroup(1, listOf(1, 2)), testGroup(2, listOf(3, 4, 5), MediaKind.VIDEO))
        withDeletion(dir, dispatcher, mixed, systemDeleter(sender)) { controller, coordinator ->
            val viewModel = viewModel(ViewModelStore(), controller, coordinator)
            viewModel.setFilter(MediaKind.PHOTO)
            controller.toggle(4)
            controller.removeDeleted(setOf(1L))

            viewModel.requestDelete(MediaKind.PHOTO)
            viewModel.selectAllButBest(MediaKind.PHOTO)
            viewModel.clearSelection(MediaKind.PHOTO)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(setOf(4L), controller.selected.value)
        }
    }
}
