package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.ByteMatch
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaKind
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DeletionCheckTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val sender = mockk<IntentSender>()
    private val triple = listOf(testGroup(1, listOf(1, 2, 3)))
    private val compared = ArrayList<Pair<Long, Long>>()

    private val sameBytes = ByteComparer { a, b, _ ->
        compared += a.id to b.id
        ByteMatch.SAME
    }

    private suspend fun check(
        selected: Set<Long>,
        changed: Set<Long> = emptySet(),
        missing: Set<Long> = emptySet(),
        bytes: ByteComparer = sameBytes,
        compareBytes: Boolean = true,
        groups: List<DuplicateGroup> = triple,
    ) = DeletionCheck(unchanged(groups, changed, missing), bytes)
        .run(DeletionSnapshot(groups, selected), selected, compareBytes) {}

    @Test
    fun `an untouched copy is compared with the one that stays and may go`() = runTest {
        assertEquals(CheckedTargets(setOf(2L, 3L), emptySet()), check(setOf(2, 3)))
        assertEquals(listOf(2L to 1L, 3L to 1L), compared)
    }

    @Test
    fun `a copy edited after the scan stays`() = runTest {
        assertEquals(CheckedTargets(safe = setOf(3L), stale = setOf(2L)), check(setOf(2, 3), changed = setOf(2)))
    }

    @Test
    fun `nothing is deleted when the only copy to keep changed or is gone`() = runTest {
        assertEquals(CheckedTargets(emptySet(), setOf(1L)), check(setOf(2, 3), changed = setOf(1)))
        assertEquals(CheckedTargets(emptySet(), emptySet(), setOf(1L)), check(setOf(2, 3), missing = setOf(1)))
    }

    @Test
    fun `another unchanged copy takes over for a lost keeper`() = runTest {
        assertEquals(CheckedTargets(setOf(3L), emptySet(), setOf(1L)), check(setOf(3), missing = setOf(1)))
        assertEquals(listOf(3L to 2L), compared)
    }

    @Test
    fun `a copy whose bytes are not proven equal stays`() = runTest {
        val differs = ByteComparer { a, _, _ -> if (a.id == 2L) ByteMatch.DIFFERENT else ByteMatch.SAME }
        assertEquals(CheckedTargets(setOf(3L), setOf(2L)), check(setOf(2, 3), bytes = differs))
    }

    @Test
    fun `a copy differing from one that stays is compared with the next`() = runTest {
        val quad = listOf(testGroup(1, listOf(1, 2, 3, 4)))
        val firstDiffers = ByteComparer { a, b, _ ->
            compared += a.id to b.id
            if (b.id == 1L) ByteMatch.DIFFERENT else ByteMatch.SAME
        }
        assertEquals(CheckedTargets(setOf(3L), emptySet()), check(setOf(3), bytes = firstDiffers, groups = quad))
        assertEquals(listOf(3L to 1L, 3L to 2L), compared)
    }

    @Test
    fun `a copy matching none of those that stay is kept`() = runTest {
        val differs = ByteComparer { _, _, _ -> ByteMatch.DIFFERENT }
        assertEquals(CheckedTargets(emptySet(), setOf(3L)), check(setOf(3), bytes = differs))
    }

    @Test
    fun `a copy that cannot be read is neither safe nor stale unless another copy confirms it`() = runTest {
        val quad = listOf(testGroup(1, listOf(1, 2, 3, 4)))
        fun against(first: ByteMatch, second: ByteMatch) =
            ByteComparer { _, b, _ -> if (b.id == 1L) first else second }

        for (second in listOf(ByteMatch.DIFFERENT, ByteMatch.UNREADABLE)) {
            val checked = check(setOf(3, 4), bytes = against(ByteMatch.UNREADABLE, second), groups = quad)
            assertEquals(CheckedTargets(emptySet(), emptySet(), unreadable = setOf(3L, 4L)), checked)
        }
        val confirmed = check(setOf(3, 4), bytes = against(ByteMatch.UNREADABLE, ByteMatch.SAME), groups = quad)
        assertEquals(CheckedTargets(setOf(3L, 4L), emptySet()), confirmed)
    }

    @Test
    fun `a copy that fails to read because it is gone or changed is not unreadable`() = runTest {
        val missing = HashSet<Long>()
        val changed = HashSet<Long>()
        val failing = ByteComparer { a, _, _ ->
            if (a.id == 2L) missing += a.id else changed += a.id
            ByteMatch.UNREADABLE
        }
        val files = CurrentFiles { kind, ids -> unchanged(triple, changed, missing).fingerprints(kind, ids) }
        val checked = DeletionCheck(files, failing).run(DeletionSnapshot(triple, setOf(2, 3)), setOf(2, 3), true) {}

        assertEquals(CheckedTargets(emptySet(), stale = setOf(3L), missing = setOf(2L)), checked)
    }

    @Test
    fun `a copy compared without its location is safe but reported`() = runTest {
        val redacted = ByteComparer { a, _, _ -> if (a.id == 2L) ByteMatch.SAME_REDACTED else ByteMatch.SAME }
        val checked = check(setOf(2, 3), bytes = redacted)
        assertEquals(CheckedTargets(setOf(2L, 3L), emptySet(), redacted = setOf(2L)), checked)
    }

    @Test
    fun `further comparisons never move the progress back or past the end`() = runTest {
        val reported = ArrayList<Float>()
        val firstDiffers = ByteComparer { _, b, onBytes ->
            repeat(if (b.id == 1L) 3 else 5) { onBytes(250) }
            if (b.id == 1L) ByteMatch.DIFFERENT else ByteMatch.SAME
        }
        val quad = listOf(testGroup(1, listOf(1, 2, 3, 4)))
        DeletionCheck(unchanged(quad), firstDiffers)
            .run(DeletionSnapshot(quad, setOf(3, 4)), setOf(3, 4), compareBytes = true) { reported += it }

        assertEquals(reported.sorted(), reported)
        assertEquals(1f, reported.last())
    }

    @Test
    fun `bytes are read only for identical copies deleted for good`() = runTest {
        val similar = listOf(testGroup(1, listOf(1, 2), matchKind = MatchKind.SIMILAR))
        assertEquals(setOf(2L), check(setOf(2), groups = similar).safe)
        assertEquals(setOf(2L, 3L), check(setOf(2, 3), compareBytes = false).safe)
        assertTrue(compared.isEmpty())
    }

    @Test
    fun `a group chosen whole has no copy to compare with`() = runTest {
        assertEquals(CheckedTargets(setOf(1L, 2L), setOf(3L)), check(setOf(1, 2, 3), changed = setOf(3)))
        assertTrue(compared.isEmpty())
    }

    @Test
    fun `the deletion takes the safe copies and then tells how many it kept`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        val check = DeletionCheck(unchanged(triple, changed = setOf(2)), sameBytes)
        withDeletion(dir, dispatcher, triple, deleter, check = check) { controller, coordinator ->
            listOf(2L, 3L).forEach(controller::toggle)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()

            verify(exactly = 1) { deleter.createRequest(listOf(testUri(3)), true) }
            coordinator.answer(ConfirmResult.CONFIRMED)
            advanceUntilIdle()

            val kept = coordinator.state.value as DeletionState.Kept
            assertEquals(1, kept.count)
            assertTrue(controller.groupIds().isEmpty(), "a single unchanged copy is no group")
            coordinator.dismiss(kept.session)
            assertEquals(DeletionState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun `a file gone from the device leaves the results without counting as kept`() = runTest(dispatcher) {
        val check = DeletionCheck(unchanged(triple, missing = setOf(2)), sameBytes)
        withDeletion(dir, dispatcher, triple, systemDeleter(sender), check = check) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(listOf(listOf(1L, 3L)), controller.groupIds())
        }
    }

    @Test
    fun `no system dialog opens when every copy was kept`() = runTest(dispatcher) {
        val deleter = systemDeleter(sender)
        val check = DeletionCheck(unchanged(triple, changed = setOf(1)), sameBytes)
        withDeletion(dir, dispatcher, triple, deleter, check = check) { controller, coordinator ->
            controller.toggle(3)
            coordinator.request(permanent = false)
            coordinator.confirmShown()
            advanceUntilIdle()

            // Copy 2 was never chosen and is intact, so it guards the deletion of 3.
            assertTrue(coordinator.state.value is DeletionState.AwaitingSystem)
        }
        val none = DeletionCheck(unchanged(triple, changed = setOf(1, 2)), sameBytes)
        withDeletion(dir, dispatcher, triple, deleter, check = none) { controller, coordinator ->
            controller.toggle(3)
            coordinator.request(permanent = false)
            coordinator.confirmShown()
            advanceUntilIdle()

            assertEquals(1, (coordinator.state.value as DeletionState.Kept).count)
        }
        verify(exactly = 1) { deleter.createRequest(any(), any()) }
    }

    @Test
    fun `a dismissed check deletes nothing and keeps the selection`() = runTest(dispatcher) {
        val deleter = legacyDeleter()
        val endless = ByteComparer { _, _, onBytes ->
            onBytes(500)
            awaitCancellation()
        }
        val check = DeletionCheck(unchanged(triple), endless)
        withDeletion(dir, dispatcher, triple, deleter, check = check) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()
            val checking = coordinator.state.value as DeletionState.Checking
            assertEquals(0.5f, checking.progress)
            assertTrue(checking.isActive)

            coordinator.dismiss(checking.session)
            advanceUntilIdle()

            assertEquals(DeletionState.Idle, coordinator.state.value)
            assertEquals(setOf(2L), controller.selected.value)
            verify(exactly = 0) { deleter.deleteOne(any()) }
        }
    }

    @Test
    fun `a gallery that does not answer fails the deletion with a retry`() = runTest(dispatcher) {
        val deleter = legacyDeleter()
        val check = DeletionCheck({ _, _ -> error("null cursor") }, sameBytes)
        withDeletion(dir, dispatcher, triple, deleter, check = check) { controller, coordinator ->
            controller.toggle(2)
            coordinator.request(permanent = true)
            coordinator.confirmShown()
            advanceUntilIdle()

            assertEquals(DeleteEnd.NOT_STARTED, (coordinator.state.value as DeletionState.Failed).end)
            verify(exactly = 0) { deleter.deleteOne(any()) }
        }
    }

    @Test
    fun `bulk marks and deletion stay within the shown kind`() = runTest(dispatcher) {
        val groups = listOf(testGroup(1, listOf(1, 2)), testGroup(2, listOf(3, 4), MediaKind.VIDEO))
        val deleter = systemDeleter(sender)
        withDeletion(dir, dispatcher, groups, deleter) { controller, coordinator ->
            controller.selectAllButBest()
            advanceUntilIdle()
            assertEquals(setOf(2L, 4L), controller.selected.value)

            controller.clearSelection(MediaKind.VIDEO)
            assertEquals(setOf(2L), controller.selected.value)
            controller.keepOldestAllGroups(MediaKind.VIDEO)
            assertEquals(setOf(2L, 4L), controller.selected.value)

            coordinator.request(permanent = false, kind = MediaKind.VIDEO)
            coordinator.confirmShown()
            advanceUntilIdle()
            verify(exactly = 1) { deleter.createRequest(listOf(testUri(4)), false) }
        }
    }
}
