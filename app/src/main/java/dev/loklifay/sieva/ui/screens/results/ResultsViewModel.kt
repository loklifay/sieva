package dev.loklifay.sieva.ui.screens.results

import android.content.IntentSender
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeleteStep
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.SelectionSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One-shot effects of a deletion the screen must carry out. */
sealed interface ResultsEvent {
    /** Launch the system dialog and report its result through [ResultsViewModel.onSystemResult]. */
    data class LaunchConfirm(val intentSender: IntentSender) : ResultsEvent

    /** The system could not run the deletion. [retry] is the part of the same snapshot still on the device. */
    data class DeleteFailed(val retry: SelectionSummary?) : ResultsEvent
}

@HiltViewModel
class ResultsViewModel @Inject constructor(private val controller: ScanController) : ViewModel() {
    val state = controller.state
    val selected = controller.selected

    /** Below Android 11 there is no OS trash: the mode switch is hidden and every deletion is permanent. */
    val trashSupported: Boolean = controller.trashSupported

    // Permanent deletion is the default. The confirm dialog spells out the risk.
    private val _permanent = MutableStateFlow(true)
    val permanent: StateFlow<Boolean> = _permanent.asStateFlow()

    private val _events = Channel<ResultsEvent>(Channel.BUFFERED)
    val events: Flow<ResultsEvent> = _events.receiveAsFlow()

    fun setPermanent(value: Boolean) {
        _permanent.value = value || !trashSupported
    }

    fun toggle(imageId: Long) = controller.toggle(imageId)

    fun selectAllButBest() = controller.selectAllButBest()

    fun keepNewest(groupId: Int) = controller.keepNewest(groupId)

    fun keepOldest(groupId: Int) = controller.keepOldest(groupId)

    fun keepNewestAllGroups() = controller.keepNewestAllGroups()

    fun keepOldestAllGroups() = controller.keepOldestAllGroups()

    fun hideGroup(groupId: Int) = controller.hideGroup(groupId)

    fun notDuplicate(groupId: Int, imageId: Long) = controller.notDuplicate(groupId, imageId)

    fun clearSelection() = controller.clearSelection()

    /** The snapshot the confirm dialog shows. The same one is passed to [delete]. */
    fun deletionSummary(): SelectionSummary = controller.deletionSummary()

    // The snapshot of the deletion in progress, kept so a failure can offer to retry exactly it.
    private var attempt: SelectionSummary? = null

    fun delete(summary: SelectionSummary) {
        val permanent = _permanent.value || !trashSupported
        attempt = summary
        viewModelScope.launch { handle(controller.startDeletion(summary, permanent)) }
    }

    fun onSystemResult(result: ConfirmResult) {
        viewModelScope.launch { controller.continueDeletion(result)?.let { handle(it) } }
    }

    private suspend fun handle(step: DeleteStep) {
        when (step) {
            is DeleteStep.Confirm -> _events.send(ResultsEvent.LaunchConfirm(step.intentSender))
            is DeleteStep.Finished ->
                if (step.failed) _events.send(ResultsEvent.DeleteFailed(remainingOf(step.deleted)))
        }
    }

    // Photos already gone must not be requested again: a request naming a missing URI is refused outright.
    private fun remainingOf(deleted: Set<Long>): SelectionSummary? {
        val summary = attempt ?: return null
        val remaining = summary.targets.filterNot { it.id in deleted }
        return if (remaining.isEmpty()) null else summary.copy(targets = remaining)
    }

    fun reset() = controller.reset()
}
