package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.ByteMatch
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
import dev.loklifay.sieva.engine.model.ScanSettings
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DeletionCoordinatorTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val sender = mockk<IntentSender>()

    private val pairAndTriple = listOf(testGroup(1, listOf(1, 2, 3)), testGroup(2, listOf(4, 5, 6)))

    @Test
    fun `a second deletion is refused while the first prepares and the first result applies only to its photos`() =
        runTest(dispatcher) {
            val deleter = systemDeleter(sender)
            withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
                controller.toggle(2)
                assertTrue(coordinator.request(permanent = true))
                coordinator.confirmShown()
                assertTrue(coordinator.state.value is DeletionState.Working)

                controller.toggle(5)
                assertFalse(coordinator.request(permanent = true))
                advanceUntilIdle()
                coordinator.answer(ConfirmResult.CONFIRMED)
                advanceUntilIdle()

                assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
                assertEquals(setOf(5L), controller.selected.value)
                assertEquals(DeletionState.Idle, coordinator.state.value)
                verify(exactly = 1) { deleter.createRequest(any(), any()) }
            }
        }

    @Test
    fun `a system dialog is claimed for launch exactly once`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, pairAndTriple, systemDeleter(sender)) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            val awaiting = coordinator.state.value as DeletionState.AwaitingSystem

            assertTrue(coordinator.markLaunched(awaiting.session, awaiting.step))
            assertFalse(coordinator.markLaunched(awaiting.session, awaiting.step))
        }
    }

    @Test
    fun `results for another step or session are ignored`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, pairAndTriple, systemDeleter(sender)) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            val awaiting = coordinator.state.value as DeletionState.AwaitingSystem
            coordinator.markLaunched(awaiting.session, awaiting.step)

            coordinator.onSystemResult(awaiting.session, awaiting.step + 1, ConfirmResult.CONFIRMED)
            coordinator.onSystemResult(awaiting.session + 1, awaiting.step, ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(awaiting.copy(launched = true), coordinator.state.value)
            assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
        }
    }

    @Test
    fun `a result reaching a coordinator with no session deletes nothing`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            controller.toggle(2)
            coordinator.onSystemResult(sessionId = 42, step = 1, result = ConfirmResult.CONFIRMED)
            coordinator.onPermissionResult(sessionId = 42, step = 1, granted = true)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
            verify(exactly = 0) { deleter.createRequest(any(), any()) }
        }
    }

    @Test
    fun `retry repeats the agreed snapshot minus deleted photos in its original mode`() = runTest(dispatcher) {
        val deleter = legacyDeleter(3L to listOf(SingleDelete.NotDeleted, SingleDelete.Deleted))
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            listOf(2L, 3L).forEach(controller::toggle)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()

            val failed = coordinator.state.value as DeletionState.Failed
            assertEquals(DeletionState.Failed(failed.session, DeleteEnd.REFUSED, remaining = 1), failed)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
            assertEquals(setOf(3L), controller.selected.value)

            controller.toggle(4)
            coordinator.retry(failed.session)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(4L, 5L, 6L)), controller.groupIds())
            verify(exactly = 1) { deleter.deleteOne(testUri(2)) }
            verify(exactly = 0) { deleter.deleteOne(testUri(4)) }
        }
    }

    @Test
    fun `a dialog that fails to open offers a retry in the original mode`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            controller.toggle(2)
            controller.setPermanentDeletion(false)
            coordinator.request(permanent = false)
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
            advanceUntilIdle()
            val failed = coordinator.state.value as DeletionState.Failed
            assertEquals(DeleteEnd.NOT_STARTED, failed.end)

            coordinator.retry(failed.session)
            advanceUntilIdle()

            verify(exactly = 2) { deleter.createRequest(listOf(testUri(2)), false) }
            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
        }
    }

    @Test
    fun `a cancel on Android 10 applies what was deleted and ends quietly`() = runTest(dispatcher) {
        val deleter = legacyDeleter(3L to listOf(SingleDelete.NeedsConsent(sender)))
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            listOf(2L, 3L).forEach(controller::toggle)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CANCELLED)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
            assertEquals(setOf(3L), controller.selected.value)
        }
    }

    @Test
    fun `photos beyond one request stay offered after their group dissolves`() = runTest(dispatcher) {
        val ids = (1L..2001L).toList()
        val deleter = systemDeleter(sender, limit = PhotoDeleter.MAX_URIS_PER_REQUEST)
        withDeletion(dir, dispatcher, listOf(testGroup(1, ids)), deleter) { controller, coordinator ->
            controller.selectAllButBest()
            advanceUntilIdle()
            controller.toggle(1)
            coordinator.request(permanent = true)
            assertEquals(2000, (coordinator.state.value as DeletionState.Confirming).summary.count)
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(emptyList<List<Long>>(), controller.groupIds())
            assertEquals(emptySet<Long>(), controller.selected.value)
            val deferred = coordinator.state.value as DeletionState.Deferred
            assertEquals(DeletionState.Deferred(deferred.session, total = 1, next = 1), deferred)

            coordinator.acceptDeferred(deferred.session)
            val confirming = coordinator.state.value as DeletionState.Confirming
            assertEquals(listOf(2001L), confirming.summary.targets.map { it.id })
            assertEquals(1, confirming.summary.wipedGroups)
            assertTrue(confirming.permanent)

            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()
            verify(exactly = 1) { deleter.createRequest(listOf(testUri(2001)), true) }
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `the write permission is asked once and its grant continues the same session`() = runTest(dispatcher) {
        val host = FakeDeletionHost(missing = "android.permission.WRITE_EXTERNAL_STORAGE")
        withDeletion(dir, dispatcher, pairAndTriple, legacyDeleter(), host) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            val awaiting = coordinator.state.value as DeletionState.AwaitingPermission
            assertTrue(coordinator.markLaunched(awaiting.session, awaiting.step))
            assertFalse(coordinator.markLaunched(awaiting.session, awaiting.step))

            coordinator.onPermissionResult(awaiting.session, awaiting.step, granted = true)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
        }
    }

    @Test
    fun `a denied write permission deletes nothing`() = runTest(dispatcher) {
        val host = FakeDeletionHost(missing = "android.permission.WRITE_EXTERNAL_STORAGE")
        val deleter = legacyDeleter()
        withDeletion(dir, dispatcher, pairAndTriple, deleter, host) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            val awaiting = coordinator.state.value as DeletionState.AwaitingPermission
            coordinator.onPermissionResult(awaiting.session, awaiting.step, granted = false)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            verify(exactly = 0) { deleter.deleteOne(any()) }
        }
    }

    @Test
    fun `a finished session keeps nothing to retry`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            val session = (coordinator.state.value as DeletionState.Confirming).session
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            coordinator.retry(session)
            coordinator.confirm(session)
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
            verify(exactly = 1) { deleter.createRequest(any(), any()) }
        }
    }

    @Test
    fun `a new scan drops a pending retry`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, pairAndTriple, systemDeleter(sender)) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
            advanceUntilIdle()
            assertTrue(coordinator.state.value is DeletionState.Failed)

            controller.start(ScanSettings())
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a failure drops the deferred batches even after a successful retry`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender, limit = 1)
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            listOf(2L, 5L).forEach(controller::toggle)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
            advanceUntilIdle()

            coordinator.retry((coordinator.state.value as DeletionState.Failed).session)
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(setOf(5L), controller.selected.value)
        }
    }

    /** Confirms a deletion of [selected], finishes a second scan while its check waits, then lets the check go on. */
    private suspend fun TestScope.confirmedBeforeNewScan(
        selected: Set<Long>,
        deleter: PhotoDeleter,
        changed: Set<Long> = emptySet(),
        block: suspend TestScope.(ScanController, DeletionCoordinator) -> Unit,
    ) {
        val release = CompletableDeferred<Unit>()
        val files = unchanged(pairAndTriple, changed)
        val check = DeletionCheck(
            { kind, ids ->
                release.await()
                files.fingerprints(kind, ids)
            },
            { _, _, _ -> ByteMatch.SAME },
        )
        withDeletion(dir, dispatcher, pairAndTriple, deleter, check = check) { controller, coordinator ->
            selected.forEach(controller::toggle)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertTrue(controller.state.value is ScanState.Done)
            assertTrue(coordinator.state.value is DeletionState.Working)
            release.complete(Unit)
            advanceUntilIdle()
            block(controller, coordinator)
        }
    }

    @Test
    fun `a deletion outliving its scan removes from the new results only what it deleted`() = runTest(dispatcher) {
        confirmedBeforeNewScan(setOf(2, 3), systemDeleter(sender), changed = setOf(2)) { controller, coordinator ->
            assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(listOf(listOf(1L, 2L), listOf(4L, 5L, 6L)), controller.groupIds())
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a deletion outliving its scan offers no retry`() = runTest(dispatcher) {
        confirmedBeforeNewScan(setOf(2), systemDeleter(sender)) { _, coordinator ->
            coordinator.answer(ConfirmResult.FAILED_TO_OPEN)
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a deletion outliving its scan offers no deferred batch`() = runTest(dispatcher) {
        confirmedBeforeNewScan(setOf(2, 5), systemDeleter(sender, limit = 1)) { controller, coordinator ->
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L, 6L)), controller.groupIds())
        }
    }

    @Test
    fun `an answer given just after a new scan started deletes nothing`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender, limit = 1)
        withDeletion(dir, dispatcher, pairAndTriple, deleter) { controller, coordinator ->
            suspend fun offered(vararg answers: ConfirmResult): DeletionState {
                listOf(2L, 5L).forEach(controller::toggle)
                coordinator.request(permanent = true)
                for (answer in answers) {
                    coordinator.confirmShown()
                    advanceUntilIdle()
                    coordinator.answer(answer)
                    advanceUntilIdle()
                }
                return coordinator.state.value
            }

            val confirming = offered() as DeletionState.Confirming
            controller.start(ScanSettings())
            coordinator.confirm(confirming.session)
            assertEquals(DeletionState.Idle, coordinator.state.value)
            advanceUntilIdle()

            val failed = offered(ConfirmResult.FAILED_TO_OPEN) as DeletionState.Failed
            controller.start(ScanSettings())
            coordinator.retry(failed.session)
            assertEquals(DeletionState.Idle, coordinator.state.value)
            advanceUntilIdle()

            val deferred = offered(ConfirmResult.CONFIRMED) as DeletionState.Deferred
            controller.start(ScanSettings())
            coordinator.acceptDeferred(deferred.session)
            assertEquals(DeletionState.Idle, coordinator.state.value)
            advanceUntilIdle()
            verify(exactly = 2) { deleter.createRequest(any(), any()) }
        }
    }

    @Test
    fun `an offer is dropped by new results even if the scan before them was never observed`() = runTest(dispatcher) {
        val results = MutableStateFlow<ScanState>(ScanState.Done(pairAndTriple, run = 1))
        val controller = mockk<ScanController> {
            every { state } returns results
            every { deletionSnapshot(any()) } returns DeletionSnapshot(pairAndTriple, setOf(2), run = 1)
        }
        val check = DeletionCheck(unchanged(pairAndTriple)) { _, _, _ -> ByteMatch.SAME }
        val coordinator = DeletionCoordinator(
            controller, systemDeleter(sender), FakeDeletionHost(), check, mockk(), backgroundScope, dispatcher,
        )
        coordinator.request(permanent = true)
        runCurrent()
        assertTrue(coordinator.state.value is DeletionState.Confirming)

        results.value = ScanState.Done(pairAndTriple, run = 2)
        runCurrent()
        assertEquals(DeletionState.Idle, coordinator.state.value)
    }
}
