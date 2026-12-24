package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.ByteMatch
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanSettings
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DeletionSafetyTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val sender = mockk<IntentSender>()
    private val groups = listOf(testGroup(1, listOf(1, 2, 3)), testGroup(2, listOf(4, 5)))

    private val changed = HashSet<Long>()
    private val missing = HashSet<Long>()
    private var answering = true
    private val files = CurrentFiles { kind, ids ->
        check(answering) { "null cursor" }
        unchanged(groups, changed, missing).fingerprints(kind, ids)
    }

    private val matches = HashMap<Long, ByteMatch>()
    private var onCompare: suspend (Long) -> Unit = {}
    private val bytes = ByteComparer { target, _, onBytes ->
        onBytes(target.sizeBytes / 2)
        onCompare(target.id)
        matches[target.id] ?: ByteMatch.SAME
    }

    /** Confirms the permanent deletion of [selected] and runs to the next stop. */
    private suspend fun TestScope.confirmed(
        deleter: PhotoDeleter,
        vararg selected: Long,
        warnAboutLocation: Boolean = true,
        block: suspend TestScope.(ScanController, DeletionCoordinator) -> Unit,
    ) = withDeletion(
        dir, dispatcher, groups, deleter,
        check = DeletionCheck(files, bytes),
        warnAboutLocation = warnAboutLocation,
    ) { controller, coordinator ->
        selected.forEach(controller::toggle)
        coordinator.request(permanent = true)
        coordinator.confirmShown()
        advanceUntilIdle()
        block(controller, coordinator)
    }

    private fun consentFor(vararg ids: Long): PhotoDeleter =
        legacyDeleter(*ids.map { it to listOf(SingleDelete.NeedsConsent(sender), SingleDelete.Deleted) }.toTypedArray())

    @Test
    fun `a target changed during the Android 10 dialog stays and the rest goes on`() = runTest(dispatcher) {
        val deleter = consentFor(2)
        confirmed(deleter, 2, 3) { controller, coordinator ->
            changed += 2
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            verify(exactly = 1) { deleter.deleteOne(testUri(2)) }
            verify(exactly = 1) { deleter.deleteOne(testUri(3)) }
            assertEquals(1, (coordinator.state.value as DeletionState.Kept).count)
            assertEquals(listOf(listOf(4L, 5L)), controller.groupIds())
        }
    }

    @Test
    fun `nothing more goes once the last staying copy vanished during the dialog`() = runTest(dispatcher) {
        val deleter = consentFor(3)
        confirmed(deleter, 2, 3, 5) { _, coordinator ->
            missing += setOf(1L, 2L)
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            verify(exactly = 1) { deleter.deleteOne(testUri(3)) }
            verify(exactly = 1) { deleter.deleteOne(testUri(5)) }
            assertEquals(1, (coordinator.state.value as DeletionState.Kept).count)
        }
    }

    @Test
    fun `bytes that differ after the dialog keep the file`() = runTest(dispatcher) {
        val deleter = consentFor(2)
        confirmed(deleter, 2) { _, coordinator ->
            matches[2] = ByteMatch.DIFFERENT
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            verify(exactly = 1) { deleter.deleteOne(testUri(2)) }
            assertTrue(coordinator.state.value is DeletionState.Kept)
        }
    }

    @Test
    fun `a group chosen whole goes on after its first copies are gone`() = runTest(dispatcher) {
        confirmed(consentFor(5), 4, 5) { controller, coordinator ->
            missing += 4
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 2L, 3L)), controller.groupIds())
        }
    }

    @Test
    fun `a gallery that stops answering after the dialog keeps what was deleted and offers the rest`() =
        runTest(dispatcher) {
            val deleter = consentFor(3)
            confirmed(deleter, 2, 3) { controller, coordinator ->
                answering = false
                coordinator.answer(ConfirmResult.CONFIRMED)
                advanceUntilIdle()

                val failed = coordinator.state.value as DeletionState.Failed
                assertEquals(DeletionState.Failed(failed.session, DeleteEnd.NOT_STARTED, remaining = 1), failed)
                assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L)), controller.groupIds())

                answering = true
                missing += 2
                coordinator.retry(failed.session)
                advanceUntilIdle()
                assertEquals(DeletionState.Idle, coordinator.state.value)
                assertEquals(listOf(listOf(4L, 5L)), controller.groupIds())
            }
        }

    @Test
    fun `a stop while checking after the dialog applies what was already deleted`() = runTest(dispatcher) {
        val deleter = consentFor(2)
        confirmed(deleter, 2, 3) { controller, coordinator ->
            onCompare = { if (it == 3L) awaitCancellation() }
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()
            val checking = coordinator.state.value as DeletionState.Checking
            assertEquals(0.75f, checking.progress)

            coordinator.dismiss(checking.session)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L)), controller.groupIds())
            assertEquals(setOf(3L), controller.selected.value)
            verify(exactly = 0) { deleter.deleteOne(testUri(3)) }
        }
    }

    @Test
    fun `an unreadable file stays marked and goes with a successful retry`() = runTest(dispatcher) {
        val deleter = legacyDeleter()
        matches[2] = ByteMatch.UNREADABLE
        confirmed(deleter, 2, 3) { controller, coordinator ->
            val failed = coordinator.state.value as DeletionState.Failed
            assertEquals(DeletionState.Failed(failed.session, DeleteEnd.UNREADABLE, 1, unreadable = 1), failed)
            assertEquals(listOf(listOf(1L, 2L), listOf(4L, 5L)), controller.groupIds())
            assertEquals(setOf(2L), controller.selected.value)
            verify(exactly = 0) { deleter.deleteOne(testUri(2)) }

            matches.clear()
            coordinator.retry(failed.session)
            advanceUntilIdle()

            verify(exactly = 1) { deleter.deleteOne(testUri(2)) }
            verify(exactly = 1) { deleter.deleteOne(testUri(3)) }
            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(4L, 5L)), controller.groupIds())
        }
    }

    @Test
    fun `a refusal and an unreadable file are retried together`() = runTest(dispatcher) {
        matches[2] = ByteMatch.UNREADABLE
        val deleter = legacyDeleter(3L to listOf(SingleDelete.NotDeleted, SingleDelete.Deleted))
        confirmed(deleter, 2, 3) { _, coordinator ->
            val failed = coordinator.state.value as DeletionState.Failed
            assertEquals(DeletionState.Failed(failed.session, DeleteEnd.REFUSED, 2, unreadable = 1), failed)

            matches.clear()
            coordinator.retry(failed.session)
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
            verify(exactly = 1) { deleter.deleteOne(testUri(2)) }
        }
    }

    @Test
    fun `an unreadable file does not take back the next batch`() = runTest(dispatcher) {
        matches[2] = ByteMatch.UNREADABLE
        confirmed(systemDeleter(sender, limit = 1), 2, 5) { controller, coordinator ->
            val failed = coordinator.state.value as DeletionState.Failed
            assertEquals(DeleteEnd.UNREADABLE, failed.end)
            coordinator.dismiss(failed.session)

            assertEquals(DeletionState.Deferred(failed.session, total = 1, next = 1), coordinator.state.value)
            assertEquals(setOf(2L, 5L), controller.selected.value)
        }
    }

    @Test
    fun `a comparison without locations waits for the user before anything is deleted`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        for (deleter in listOf(systemDeleter(sender), legacyDeleter())) {
            confirmed(deleter, 2, 3) { controller, coordinator ->
                val warning = coordinator.state.value as DeletionState.ConfirmingRedacted
                assertEquals(DeletionState.ConfirmingRedacted(warning.session, count = 2, redacted = 1), warning)
                assertTrue(warning.isActive)

                coordinator.dismiss(warning.session)
                advanceUntilIdle()
                assertEquals(DeletionState.Idle, coordinator.state.value)
                assertEquals(setOf(2L, 3L), controller.selected.value)
            }
            verify(exactly = 0) { deleter.deleteOne(any()) }
            verify(exactly = 0) { deleter.createRequest(any(), any()) }
        }
    }

    @Test
    fun `with the warning off a comparison without locations deletes at once`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        val deleter = consentFor(2)
        confirmed(deleter, 2, warnAboutLocation = false) { controller, coordinator ->
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L), listOf(4L, 5L)), controller.groupIds())
        }
    }

    @Test
    fun `an accepted warning deletes and is not repeated after a system dialog or by a retry`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        val outcomes = listOf(SingleDelete.NeedsConsent(sender), SingleDelete.NotDeleted, SingleDelete.Deleted)
        confirmed(legacyDeleter(2L to outcomes), 2) { _, coordinator ->
            coordinator.confirmRedacted((coordinator.state.value as DeletionState.ConfirmingRedacted).session)
            advanceUntilIdle()
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            coordinator.retry((coordinator.state.value as DeletionState.Failed).session)
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a file changed while the warning was open is not deleted`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        val deleter = systemDeleter(sender)
        confirmed(deleter, 2) { _, coordinator ->
            changed += 2
            coordinator.confirmRedacted((coordinator.state.value as DeletionState.ConfirmingRedacted).session)
            advanceUntilIdle()

            assertEquals(1, (coordinator.state.value as DeletionState.Kept).count)
            verify(exactly = 0) { deleter.createRequest(any(), any()) }
        }
    }

    @Test
    fun `a location that becomes unreadable after the dialog is not deleted without the warning`() =
        runTest(dispatcher) {
            val deleter = consentFor(2)
            confirmed(deleter, 2) { _, coordinator ->
                matches[2] = ByteMatch.SAME_REDACTED
                coordinator.answer(ConfirmResult.CONFIRMED)
                advanceUntilIdle()

                val failed = coordinator.state.value as DeletionState.Failed
                assertEquals(DeleteEnd.UNREADABLE, failed.end)
                verify(exactly = 1) { deleter.deleteOne(testUri(2)) }

                coordinator.retry(failed.session)
                advanceUntilIdle()
                assertTrue(coordinator.state.value is DeletionState.ConfirmingRedacted)
            }
        }

    @Test
    fun `a new scan drops the warning`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        confirmed(systemDeleter(sender), 2) { controller, coordinator ->
            assertTrue(coordinator.state.value is DeletionState.ConfirmingRedacted)
            controller.start(ScanSettings())
            advanceUntilIdle()
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a trash request and look-alikes are never warned about`() = runTest(dispatcher) {
        matches[2] = ByteMatch.SAME_REDACTED
        val check = DeletionCheck(files, bytes)
        withDeletion(
            dir, dispatcher, groups, systemDeleter(sender), check = check, warnAboutLocation = true,
        ) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = false)
            coordinator.confirmShown()
            advanceUntilIdle()
            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
        }
        val similar = listOf(testGroup(1, listOf(1, 2), matchKind = MatchKind.SIMILAR))
        withDeletion(
            dir, dispatcher, similar, systemDeleter(sender), check = check, warnAboutLocation = true,
        ) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
        }
    }
}
