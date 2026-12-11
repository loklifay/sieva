package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DeletionTest {
    private val sender = mockk<IntentSender>()

    @Test
    fun `summary counts bytes and fully selected groups`() {
        val groups = listOf(group(1, 1, 2, 3), group(2, 4, 5))
        val summary = selectionSummary(groups, setOf(2, 4, 5))

        assertEquals(listOf(2L, 4L, 5L), summary.targets.map { it.id })
        assertEquals(3, summary.count)
        assertEquals(2_000L + 4_000L + 5_000L, summary.bytes)
        assertEquals(1, summary.wipedGroups)
        assertEquals(uri(4), summary.targets[1].uri)
    }

    @Test
    fun `summary ignores ids no group holds`() {
        val summary = selectionSummary(listOf(group(1, 1, 2)), setOf(2, 99))
        assertEquals(listOf(2L), summary.targets.map { it.id })
    }

    @Test
    fun `a capped summary takes the first photos and counts only groups it erases`() {
        val groups = listOf(group(1, 1, 2), group(2, 3, 4))
        val summary = selectionSummary(groups, setOf(1, 2, 3, 4), limit = 3)

        assertEquals(listOf(1L, 2L, 3L), summary.targets.map { it.id })
        assertEquals(1, summary.wipedGroups)
    }

    @Test
    fun `a system request carries at most 2000 photos and the rest waits`() {
        val ids = (1L..2001L).toList().toLongArray()
        val limit = PhotoDeleter(mockk(), sdkInt = SDK_R).maxPerRequest
        val summary = selectionSummary(listOf(group(1, *ids)), ids.toSet(), limit)

        assertEquals(2000, summary.count)
        assertEquals(0, summary.wipedGroups)
        assertEquals(1L..2000L, summary.targets.first().id..summary.targets.last().id)
    }

    @Test
    fun `batches split the selection and warn about a group in the batch that takes its last copy`() {
        val groups = listOf(group(1, 1, 2, 3), group(2, 4, 5))
        val batches = deletionBatches(groups, setOf(1, 2, 3, 4, 5), limit = 2)

        assertEquals(listOf(listOf(1L, 2L), listOf(3L, 4L), listOf(5L)), batches.map { b -> b.targets.map { it.id } })
        assertEquals(listOf(0, 1, 1), batches.map { it.wipedGroups })
        assertEquals(listOf(3_000L, 7_000L, 5_000L), batches.map { it.bytes })
    }

    @Test
    fun `trash exists only from Android 11 and is forced permanent below`() {
        val legacy = PhotoDeleter(mockk(), sdkInt = SDK_Q)
        assertFalse(legacy.trashSupported)
        assertFalse(legacy.usesSystemRequest)
        assertTrue(legacy.effectivePermanent(false))
        assertEquals(Int.MAX_VALUE, legacy.maxPerRequest)

        val modern = PhotoDeleter(mockk(), sdkInt = SDK_R)
        assertTrue(modern.trashSupported)
        assertFalse(modern.effectivePermanent(false))
    }

    @Test
    fun `a confirmed system request deletes the whole snapshot`() {
        val deleter = systemDeleter()
        every { deleter.createRequest(listOf(uri(1), uri(2)), true) } returns sender
        val session = DeleteSession(deleter, targets(1, 2), permanent = true)

        assertSame(sender, (session.start() as DeleteStep.Confirm).intentSender)
        assertEquals(DeleteStep.Finished(setOf(1L, 2L)), session.onResult(ConfirmResult.CONFIRMED))
    }

    @Test
    fun `a cancelled system request deletes nothing`() {
        val deleter = systemDeleter()
        every { deleter.createRequest(any(), any()) } returns sender
        val session = DeleteSession(deleter, targets(1, 2), permanent = false)
        session.start()

        assertEquals(DeleteStep.Finished(emptySet(), DeleteEnd.CANCELLED), session.onResult(ConfirmResult.CANCELLED))
    }

    @Test
    fun `a request the system refuses is a failure, not a crash`() {
        val deleter = systemDeleter()
        every { deleter.createRequest(any(), any()) } throws IllegalArgumentException("too many")

        assertEquals(
            DeleteStep.Finished(emptySet(), DeleteEnd.NOT_STARTED),
            DeleteSession(deleter, targets(1), true).start(),
        )
    }

    @Test
    fun `a dialog that failed to open is reported apart from a cancel`() {
        val deleter = systemDeleter()
        every { deleter.createRequest(any(), any()) } returns sender
        val session = DeleteSession(deleter, targets(1), permanent = true)
        session.start()

        assertEquals(
            DeleteStep.Finished(emptySet(), DeleteEnd.NOT_STARTED),
            session.onResult(ConfirmResult.FAILED_TO_OPEN),
        )
    }

    @Test
    fun `Android 10 asks per photo, retries it after consent and goes on`() {
        val deleter = legacyDeleter(
            uri(1) to listOf(SingleDelete.Deleted),
            uri(2) to listOf(SingleDelete.NeedsConsent(sender), SingleDelete.Deleted),
            uri(3) to listOf(SingleDelete.NotDeleted),
        )
        val session = DeleteSession(deleter, targets(1, 2, 3), permanent = true)

        assertEquals(DeleteStep.Confirm(sender), session.start())
        assertEquals(DeleteStep.Finished(setOf(1L, 2L), DeleteEnd.REFUSED), session.onResult(ConfirmResult.CONFIRMED))
        verify(exactly = 2) { deleter.deleteOne(uri(2)) }
    }

    @Test
    fun `a cancel on Android 10 keeps what was already deleted and stops`() {
        val deleter = legacyDeleter(
            uri(1) to listOf(SingleDelete.Deleted),
            uri(2) to listOf(SingleDelete.NeedsConsent(sender)),
        )
        val session = DeleteSession(deleter, targets(1, 2, 3), permanent = true)
        session.start()

        assertEquals(DeleteStep.Finished(setOf(1L), DeleteEnd.CANCELLED), session.onResult(ConfirmResult.CANCELLED))
        verify(exactly = 0) { deleter.deleteOne(uri(3)) }
    }

    @Test
    fun `a direct delete reports a refusal even after a success`() {
        val deleter = legacyDeleter(
            uri(1) to listOf(SingleDelete.Deleted),
            uri(2) to listOf(SingleDelete.NotDeleted),
        )
        assertEquals(
            DeleteStep.Finished(setOf(1L), DeleteEnd.REFUSED),
            DeleteSession(deleter, targets(1, 2), true).start(),
        )
    }

    @Test
    fun `a direct delete that removes every photo completes`() {
        val deleter = legacyDeleter(uri(1) to listOf(SingleDelete.Deleted), uri(2) to listOf(SingleDelete.Deleted))
        assertEquals(DeleteStep.Finished(setOf(1L, 2L)), DeleteSession(deleter, targets(1, 2), true).start())
    }

    @Test
    fun `a direct delete that removes nothing is refused`() {
        val deleter = legacyDeleter(uri(1) to listOf(SingleDelete.NotDeleted))
        assertEquals(
            DeleteStep.Finished(emptySet(), DeleteEnd.REFUSED),
            DeleteSession(deleter, targets(1), true).start(),
        )
    }

    private fun systemDeleter(): PhotoDeleter = mockk {
        every { usesSystemRequest } returns true
        every { effectivePermanent(any()) } answers { firstArg() }
    }

    private fun legacyDeleter(vararg outcomes: Pair<String, List<SingleDelete>>): PhotoDeleter = mockk {
        every { usesSystemRequest } returns false
        every { effectivePermanent(any()) } returns true
        outcomes.forEach { (uri, results) -> every { deleteOne(uri) } returnsMany results }
    }

    private fun targets(vararg ids: Long) = ids.map { DeleteTarget(it, uri(it)) }

    private companion object {
        const val SDK_Q = 29
        const val SDK_R = 30

        fun uri(id: Long) = "content://media/external/images/media/$id"

        fun group(id: Int, vararg ids: Long) = DuplicateGroup(
            id = id,
            images = ids.mapIndexed { index, imageId ->
                DuplicateImage(
                    GalleryImage(
                        id = imageId,
                        uri = uri(imageId),
                        displayName = "$imageId.jpg",
                        sizeBytes = imageId * 1_000,
                        width = 10,
                        height = 10,
                        dateModifiedSeconds = imageId,
                        bucketName = null,
                    ),
                    isBest = index == 0,
                )
            },
            matchKind = MatchKind.EXACT,
            similarityPercent = 100,
        )
    }
}
