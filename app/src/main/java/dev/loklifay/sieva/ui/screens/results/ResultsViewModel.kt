package dev.loklifay.sieva.ui.screens.results

import androidx.lifecycle.ViewModel
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeletionCoordinator
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.scan.GalleryAccessCheck
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class ResultsViewModel @Inject constructor(
    private val controller: ScanController,
    private val deletion: DeletionCoordinator,
    private val accessCheck: GalleryAccessCheck,
) : ViewModel() {
    val state = controller.state
    val selected = controller.selected
    val deletionState: StateFlow<DeletionState> = deletion.state
    val exclusionsUnsaved: StateFlow<Boolean> = controller.exclusionsSaver.unsaved

    /** Below Android 11 there is no OS trash: the mode switch is hidden and every deletion is permanent. */
    val trashSupported: Boolean = deletion.trashSupported

    // Permanent deletion is the default. The confirm dialog spells out the risk.
    private val _permanent = MutableStateFlow(true)
    val permanent: StateFlow<Boolean> = _permanent.asStateFlow()

    fun setPermanent(value: Boolean) {
        _permanent.value = value || !trashSupported
    }

    private val _filter = MutableStateFlow<MediaKind?>(null)

    /** Null for all kinds. [shownKind] tells whether it still applies. */
    val filter: StateFlow<MediaKind?> = _filter.asStateFlow()

    fun setFilter(kind: MediaKind?) {
        _filter.value = kind
    }

    /** Bulk actions and deletion cover exactly the groups on screen. */
    private fun shownKind(): MediaKind? =
        shownKind((controller.state.value as? ScanState.Done)?.groups.orEmpty(), _filter.value)

    fun toggle(imageId: Long) = controller.toggle(imageId)

    fun selectAllButBest() = controller.selectAllButBest(shownKind())

    fun keepNewest(groupId: Int) = controller.keepNewest(groupId)

    fun keepOldest(groupId: Int) = controller.keepOldest(groupId)

    fun keepNewestAllGroups() = controller.keepNewestAllGroups(shownKind())

    fun keepOldestAllGroups() = controller.keepOldestAllGroups(shownKind())

    fun hideGroup(groupId: Int) = controller.hideGroup(groupId)

    fun notDuplicate(groupId: Int, imageId: Long) = controller.notDuplicate(groupId, imageId)

    suspend fun retrySaveExclusions(): Boolean = controller.exclusionsSaver.retry()

    fun dismissExclusionsUnsaved() = controller.exclusionsSaver.dismiss()

    fun clearSelection() = controller.clearSelection(shownKind())

    suspend fun dropInaccessible(): List<MediaItem> = accessCheck.dropInaccessible()

    /** Opens the confirm dialog for the selection in the current mode. */
    fun requestDelete() {
        deletion.request(_permanent.value, shownKind())
    }

    fun confirmDelete(session: Long) = deletion.confirm(session)

    fun dismissDeletion(session: Long) = deletion.dismiss(session)

    fun retryDelete(session: Long) = deletion.retry(session)

    fun deleteDeferred(session: Long) = deletion.acceptDeferred(session)

    fun markLaunched(session: Long, step: Long): Boolean = deletion.markLaunched(session, step)

    fun onSystemResult(session: Long, step: Long, result: ConfirmResult) =
        deletion.onSystemResult(session, step, result)

    fun onPermissionResult(session: Long, step: Long, granted: Boolean) =
        deletion.onPermissionResult(session, step, granted)

    fun reset() = controller.reset()
}

/** In display order. */
internal fun kindsOf(groups: List<DuplicateGroup>): List<MediaKind> = groups.map { it.kind }.distinct().sorted()

/** Null once [filter] would hide everything or nothing. */
internal fun shownKind(groups: List<DuplicateGroup>, filter: MediaKind?): MediaKind? {
    val kinds = kindsOf(groups)
    return filter?.takeIf { it in kinds && kinds.size > 1 }
}
