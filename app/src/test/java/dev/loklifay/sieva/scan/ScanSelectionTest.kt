package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ScanSelectionTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private val groups = listOf(testGroup(1, listOf(1, 2, 3)), testGroup(2, listOf(4, 5)))

    /** Gives [command] while a bulk selection waits for the favourites, then checks the outcome with [verify]. */
    private suspend fun TestScope.whileSelectingAll(
        command: suspend TestScope.(ScanController) -> Unit,
        verify: (ScanController) -> Unit,
    ) {
        val answer = CompletableDeferred<Set<Long>>()
        val favorites: suspend (MediaKind, Collection<Long>) -> Set<Long> = { _, _ -> answer.await() }
        withDeletion(dir, dispatcher, groups, legacyDeleter(), favorites = favorites) { controller, _ ->
            controller.selectAllButBest()
            advanceUntilIdle()
            command(controller)
            answer.complete(emptySet())
            advanceUntilIdle()
            verify(controller)
        }
    }

    @Test
    fun `a manual mark made while all duplicates are being selected wins`() = runTest(dispatcher) {
        whileSelectingAll({ it.toggle(1) }) { assertEquals(setOf(1L), it.selected.value) }
    }

    @Test
    fun `a group command given while all duplicates are being selected wins`() = runTest(dispatcher) {
        whileSelectingAll({ it.keepNewest(1) }) { assertEquals(setOf(1L, 2L), it.selected.value) }
    }

    @Test
    fun `clearing an empty selection stops the bulk selection under way`() = runTest(dispatcher) {
        whileSelectingAll({ it.clearSelection() }) { assertEquals(emptySet<Long>(), it.selected.value) }
    }

    @Test
    fun `a bulk selection skips files removed while it was prepared`() = runTest(dispatcher) {
        whileSelectingAll({ it.removeDeleted(setOf(3L, 4L)) }) { assertEquals(setOf(2L), it.selected.value) }
    }

    @Test
    fun `a bulk selection does not reach the results of the next scan`() = runTest(dispatcher) {
        whileSelectingAll({ controller ->
            controller.start(ScanSettings())
            advanceUntilIdle()
        }) { controller ->
            assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L, 5L)), controller.groupIds())
            assertEquals(emptySet<Long>(), controller.selected.value)
        }
    }

    @Test
    fun `a failed favourites read of one kind keeps the answer for the other`() = runTest(dispatcher) {
        val mixed = listOf(testGroup(1, listOf(1, 2, 3)), testGroup(2, listOf(4, 5, 6), MediaKind.VIDEO))
        val expected = mapOf(MediaKind.VIDEO to setOf(3L, 5L, 6L), MediaKind.PHOTO to setOf(2L, 3L, 6L))
        for ((failing, marks) in expected) {
            val favorites: suspend (MediaKind, Collection<Long>) -> Set<Long> = { kind, ids ->
                check(kind != failing) { "null cursor" }
                ids.toSet() intersect setOf(2L, 5L)
            }
            withDeletion(dir, dispatcher, mixed, legacyDeleter(), favorites = favorites) { controller, _ ->
                controller.selectAllButBest()
                advanceUntilIdle()
                assertEquals(marks, controller.selected.value, "$failing failed")
            }
        }
    }

    @Test
    fun `stale files leave only the results of their own scan`() = runTest(dispatcher) {
        withDeletion(dir, dispatcher, groups, legacyDeleter()) { controller, _ ->
            val run = controller.deletionSnapshot().run
            controller.toggle(3)
            controller.removeStale(setOf(3L), run + 1)
            assertEquals(listOf(listOf(1L, 2L, 3L), listOf(4L, 5L)), controller.groupIds())
            assertEquals(setOf(3L), controller.selected.value)

            controller.removeStale(setOf(3L), run)
            assertEquals(listOf(listOf(1L, 2L), listOf(4L, 5L)), controller.groupIds())
            assertEquals(emptySet<Long>(), controller.selected.value)
        }
    }
}
