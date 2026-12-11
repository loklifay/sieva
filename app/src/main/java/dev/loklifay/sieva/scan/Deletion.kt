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
        val taken = group.images.filter { it.image.id in selected }
        taken.forEach { item ->
            targets += DeleteTarget(item.image.id, item.image.uri)
            bytes += item.image.sizeBytes
        }
        if (taken.isNotEmpty() && taken.size == group.images.size) wipes += (targets.size - 1) / limit
    }
    return targets.indices.chunked(limit).mapIndexed { batch, indices ->
        SelectionSummary(
            targets = indices.map { targets[it] },
            bytes = indices.sumOf { bytes[it] },
            wipedGroups = wipes.count { it == batch },
        )
    }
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
}

sealed interface DeleteStep {
    /** The system must ask the user: launch [intentSender], then report the result to the session. */
    data class Confirm(val intentSender: IntentSender) : DeleteStep

    /** The session is over. [deleted] are the photos actually gone. */
    data class Finished(val deleted: Set<Long>, val end: DeleteEnd = DeleteEnd.COMPLETED) : DeleteStep
}

/**
 * One deletion of a snapshot of photos, stepped by the caller between system dialogs. Reports only what was
 * actually deleted. Steps reach the media provider, run off the main thread and never overlap.
 */
internal class DeleteSession(
    private val deleter: PhotoDeleter,
    private val targets: List<DeleteTarget>,
    permanent: Boolean,
) {
    private val permanent = deleter.effectivePermanent(permanent)
    private val deleted = LinkedHashSet<Long>()
    private var refused = false

    // Per-photo path: the target awaiting consent.
    private var pending = 0

    fun start(): DeleteStep = when {
        targets.isEmpty() -> DeleteStep.Finished(emptySet())
        deleter.usesSystemRequest -> request()
        else -> deleteFrom(0)
    }

    fun onResult(result: ConfirmResult): DeleteStep {
        when (result) {
            ConfirmResult.CONFIRMED -> Unit
            ConfirmResult.CANCELLED -> return DeleteStep.Finished(deleted.toSet(), DeleteEnd.CANCELLED)
            ConfirmResult.FAILED_TO_OPEN -> {
                SievaLog.w("the system delete dialog failed to open")
                return DeleteStep.Finished(deleted.toSet(), DeleteEnd.NOT_STARTED)
            }
        }
        if (deleter.usesSystemRequest) return DeleteStep.Finished(targets.mapTo(LinkedHashSet()) { it.id })
        val target = targets[pending]
        when (deleter.deleteOne(target.uri)) {
            SingleDelete.Deleted -> deleted += target.id
            // A second prompt right after a grant would loop.
            is SingleDelete.NeedsConsent, SingleDelete.NotDeleted -> {
                SievaLog.w("delete still refused after consent for ${target.uri}")
                refused = true
            }
        }
        return deleteFrom(pending + 1)
    }

    private fun request(): DeleteStep = try {
        DeleteStep.Confirm(deleter.createRequest(targets.map { it.uri }, permanent))
    } catch (e: IllegalArgumentException) {
        SievaLog.w("the system refused a delete request for ${targets.size} photos", e)
        DeleteStep.Finished(emptySet(), DeleteEnd.NOT_STARTED)
    }

    private fun deleteFrom(start: Int): DeleteStep {
        for (index in start until targets.size) {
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
        return DeleteStep.Finished(deleted.toSet(), if (refused) DeleteEnd.REFUSED else DeleteEnd.COMPLETED)
    }
}
