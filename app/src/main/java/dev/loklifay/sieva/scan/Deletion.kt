package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.util.SievaLog

/** One photo of a deletion: the id the results know it by and the URI the provider deletes. */
data class DeleteTarget(val id: Long, val uri: String)

/**
 * The selection shared by the action bar, the confirm dialog and the delete snapshot.
 * [wipedGroups] counts groups losing every copy.
 */
data class SelectionSummary(val targets: List<DeleteTarget>, val bytes: Long, val wipedGroups: Int) {
    val count: Int get() = targets.size

    companion object {
        val EMPTY = SelectionSummary(emptyList(), 0, 0)
    }
}

/** Summarises [selected] over [groups] in group order, taking at most [limit] photos. */
fun selectionSummary(groups: List<DuplicateGroup>, selected: Set<Long>, limit: Int = Int.MAX_VALUE): SelectionSummary =
    deletionBatches(groups, selected, limit).firstOrNull() ?: SelectionSummary.EMPTY

/**
 * Splits [selected] over [groups] into batches of at most [limit] photos, in group order. A batch's
 * [SelectionSummary.wipedGroups] counts the fully selected groups whose last copy falls into it.
 */
fun deletionBatches(groups: List<DuplicateGroup>, selected: Set<Long>, limit: Int): List<SelectionSummary> {
    if (selected.isEmpty()) return emptyList()
    val targets = ArrayList<DeleteTarget>()
    val bytes = ArrayList<Long>()
    // The batch index that erases each fully selected group.
    val wipes = ArrayList<Int>()
    for (group in groups) {
        val taken = group.items.filter { it.media.id in selected }
        taken.forEach { item ->
            targets += DeleteTarget(item.media.id, item.media.uri)
            bytes += item.media.sizeBytes
        }
        if (taken.isNotEmpty() && taken.size == group.items.size) wipes += (targets.size - 1) / limit
    }
    return targets.indices.chunked(limit).mapIndexed { batch, indices ->
        SelectionSummary(
            targets = indices.map { targets[it] },
            bytes = indices.sumOf { bytes[it] },
            wipedGroups = wipes.count { it == batch },
        )
    }
}

/** A group counts as wiped when no copy outside [targets] and [gone] is left in it. */
internal fun DeletionSnapshot.summaryOf(targets: List<DeleteTarget>, gone: Set<Long>): SelectionSummary {
    val ids = targets.mapTo(HashSet()) { it.id }
    val touched = groups.map { group -> group.items.map { it.media } }.filter { items -> items.any { it.id in ids } }
    return SelectionSummary(
        targets = targets,
        bytes = touched.sumOf { items -> items.filter { it.id in ids }.sumOf { it.sizeBytes } },
        wipedGroups = touched.count { items -> items.all { it.id in ids || it.id in gone } },
    )
}

/** How the system dialog launched for a [DeleteStep.Confirm] ended. */
enum class ConfirmResult { CONFIRMED, CANCELLED, FAILED_TO_OPEN }

/** How a [DeleteSession] ended. */
enum class DeleteEnd {
    /** Every photo of the snapshot is gone. */
    COMPLETED,

    /** The user declined a system dialog. */
    CANCELLED,

    /** The system could not create or open its dialog. */
    NOT_STARTED,

    /** The provider kept at least one photo without asking the user. */
    REFUSED,

    /** Every photo that could be checked is gone, at least one could not be read. */
    UNREADABLE,
}

sealed interface DeleteStep {
    /** The system must ask the user: launch [intentSender], then report the result to the session. */
    data class Confirm(val intentSender: IntentSender) : DeleteStep

    /** The location of [redacted] photos could not be compared. */
    data class Warn(val redacted: Int) : DeleteStep

    /** The session is over. [deleted] are the photos actually gone. */
    data class Finished(val deleted: Set<Long>, val end: DeleteEnd = DeleteEnd.COMPLETED) : DeleteStep
}

/**
 * One deletion of a snapshot, stepped between system dialogs. Steps run off the main thread and never overlap.
 * A direct delete after a system dialog first calls [recheck] with the target's index. False skips the target.
 */
internal class DeleteSession(
    private val deleter: PhotoDeleter,
    private val targets: List<DeleteTarget>,
    permanent: Boolean,
    private val recheck: suspend (Int) -> Boolean,
) {
    private val permanent = deleter.effectivePermanent(permanent)
    private val deleted = LinkedHashSet<Long>()
    private var refused = false

    /** Valid also after a cancelled or failed step. */
    val deletedSoFar: Set<Long> get() = deleted.toSet()

    // Per-photo path: the target awaiting consent.
    private var pending = 0

    suspend fun start(): DeleteStep = when {
        targets.isEmpty() -> DeleteStep.Finished(emptySet())
        deleter.usesSystemRequest -> request()
        else -> deleteFrom(0, resumed = false)
    }

    suspend fun onResult(result: ConfirmResult): DeleteStep {
        when (result) {
            ConfirmResult.CONFIRMED -> Unit
            ConfirmResult.CANCELLED -> return DeleteStep.Finished(deletedSoFar, DeleteEnd.CANCELLED)
            ConfirmResult.FAILED_TO_OPEN -> {
                SievaLog.w("the system delete dialog failed to open")
                return DeleteStep.Finished(deletedSoFar, DeleteEnd.NOT_STARTED)
            }
        }
        if (deleter.usesSystemRequest) {
            targets.mapTo(deleted) { it.id }
            return DeleteStep.Finished(deletedSoFar)
        }
        if (recheck(pending)) deleteConsented(targets[pending])
        return deleteFrom(pending + 1, resumed = true)
    }

    private fun deleteConsented(target: DeleteTarget) {
        when (deleter.deleteOne(target.uri)) {
            SingleDelete.Deleted -> deleted += target.id
            // A second prompt right after a grant would loop.
            is SingleDelete.NeedsConsent, SingleDelete.NotDeleted -> {
                SievaLog.w("delete still refused after consent for ${target.uri}")
                refused = true
            }
        }
    }

    private fun request(): DeleteStep = try {
        DeleteStep.Confirm(deleter.createRequest(targets.map { it.uri }, permanent))
    } catch (e: IllegalArgumentException) {
        SievaLog.w("the system refused a delete request for ${targets.size} photos", e)
        DeleteStep.Finished(emptySet(), DeleteEnd.NOT_STARTED)
    }

    private suspend fun deleteFrom(start: Int, resumed: Boolean): DeleteStep {
        for (index in start until targets.size) {
            if (resumed && !recheck(index)) continue
            val target = targets[index]
            when (val outcome = deleter.deleteOne(target.uri)) {
                SingleDelete.Deleted -> deleted += target.id
                SingleDelete.NotDeleted -> refused = true
                is SingleDelete.NeedsConsent -> {
                    pending = index
                    return DeleteStep.Confirm(outcome.intentSender)
                }
            }
        }
        return DeleteStep.Finished(deletedSoFar, if (refused) DeleteEnd.REFUSED else DeleteEnd.COMPLETED)
    }
}
