package dev.loklifay.sieva.ui.screens.results

import androidx.lifecycle.ViewModel
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.scan.ConfirmResult
import dev.loklifay.sieva.scan.DeletionCoordinator
import dev.loklifay.sieva.scan.DeletionState
import dev.loklifay.sieva.scan.GalleryAccessCheck
import dev.loklifay.sieva.scan.ScanController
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

    fun toggle(imageId: Long) = controller.toggle(imageId)

    fun selectAllButBest() = controller.selectAllButBest()

    fun keepNewest(groupId: Int) = controller.keepNewest(groupId)

    fun keepOldest(groupId: Int) = controller.keepOldest(groupId)

    fun keepNewestAllGroups() = controller.keepNewestAllGroups()

    fun keepOldestAllGroups() = controller.keepOldestAllGroups()

    fun hideGroup(groupId: Int) = controller.hideGroup(groupId)

    fun notDuplicate(groupId: Int, imageId: Long) = controller.notDuplicate(groupId, imageId)

    suspend fun retrySaveExclusions(): Boolean = controller.exclusionsSaver.retry()

    fun dismissExclusionsUnsaved() = controller.exclusionsSaver.dismiss()

    fun clearSelection() = controller.clearSelection()

    suspend fun dropInaccessible(): List<GalleryImage> = accessCheck.dropInaccessible()

    /** Opens the confirm dialog for the selection in the current mode. */
    fun requestDelete() {
        deletion.request(_permanent.value)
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
