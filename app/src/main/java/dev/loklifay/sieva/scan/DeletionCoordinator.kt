package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/** Where the app's one deletion stands. [session] and a step id tie every answer to the request it answers. */
sealed interface DeletionState {
    data object Idle : DeletionState

    /** The confirm dialog shows [summary], to be deleted in the [permanent] mode fixed at the request. */
    data class Confirming(val session: Long, val summary: SelectionSummary, val permanent: Boolean) : DeletionState

    /** Android 8-9: [permission] must be requested once, while the screen is resumed, before any photo is touched. */
    data class AwaitingPermission(
        val session: Long,
        val step: Long,
        val permission: String,
        val launched: Boolean = false,
    ) : DeletionState

    data class Working(val session: Long) : DeletionState

    /** Identical copies are being read against the ones that stay. [progress] is 0..1. */
    data class Checking(val session: Long, val progress: Float) : DeletionState

    /** The system dialog of [step] must be launched once, while the screen is resumed. */
    data class AwaitingSystem(
        val session: Long,
        val step: Long,
        val intentSender: IntentSender,
        val launched: Boolean = false,
    ) : DeletionState

    /** The deletion stopped ([end]) with [remaining] confirmed photos still on the device. Retry repeats them. */
    data class Failed(val session: Long, val end: DeleteEnd, val remaining: Int) : DeletionState

    /** [total] selected photos did not fit into the requests so far. [next] of them form the next batch. */
    data class Deferred(val session: Long, val total: Int, val next: Int) : DeletionState

    /** [count] confirmed files were kept: they changed since the scan or could not be compared. */
    data class Kept(val session: Long, val count: Int) : DeletionState
}

/** Whether a new deletion has to wait. A failure or a deferred offer gives way to it. */
val DeletionState.isActive: Boolean
    get() = when (this) {
        DeletionState.Idle, is DeletionState.Failed, is DeletionState.Deferred, is DeletionState.Kept -> false
        is DeletionState.Confirming, is DeletionState.AwaitingPermission, is DeletionState.Working,
        is DeletionState.Checking, is DeletionState.AwaitingSystem -> true
    }

/**
 * Owns the app's single deletion, from the confirm dialog to the last system result, in an application scope.
 * Results that match no current step are dropped, so a late or repeated answer never deletes or applies twice.
 */
@Singleton
class DeletionCoordinator internal constructor(
    private val controller: ScanController,
    private val deleter: PhotoDeleter,
    private val host: ScanHost,
    private val check: DeletionCheck,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(controller: ScanController, deleter: PhotoDeleter, host: ScanHost, check: DeletionCheck) : this(
        controller, deleter, host, check,
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        Dispatchers.IO,
    )

    /** [targets] are the confirmed photos not yet known to be deleted. [deferred] were never confirmed. */
    private class Session(
        val id: Long,
        val permanent: Boolean,
        val snapshot: DeletionSnapshot,
        var deferred: List<SelectionSummary>,
    ) {
        var targets: List<DeleteTarget> = emptyList()
        var kept = 0
        var job: Job? = null
        var steps = 0L
        lateinit var run: DeleteSession
    }

    private val lock = Any()
    private var session: Session? = null

    private val _state = MutableStateFlow<DeletionState>(DeletionState.Idle)
    val state: StateFlow<DeletionState> = _state.asStateFlow()

    /** Below Android 11 there is no OS trash and every deletion is permanent. */
    val trashSupported: Boolean get() = deleter.trashSupported

    init {
        scope.launch { controller.state.collect { dropOutdated() } }
    }

    /**
     * Opens the confirm dialog for the selection in the groups of [kind], or in all groups for null.
     * Returns false while another deletion is active.
     */
    fun request(permanent: Boolean, kind: MediaKind? = null): Boolean = synchronized(lock) {
        if (_state.value.isActive) {
            SievaLog.w("a deletion is already in progress, the new request is ignored")
            return false
        }
        val snapshot = controller.deletionSnapshot(kind)
        val batches = deletionBatches(snapshot.groups, snapshot.selected, deleter.maxPerRequest)
        val first = batches.firstOrNull() ?: return false
        val next = Session(Random.nextLong(), permanent || !deleter.trashSupported, snapshot, batches.drop(1))
        session = next
        offer(next, first)
        true
    }

    fun confirm(sessionId: Long) = withCurrentResults<DeletionState.Confirming>(sessionId, "confirm") { active ->
        begin(active)
    }

    /** Also stops a running check. */
    fun dismiss(sessionId: Long) = synchronized(lock) {
        val active = session
        if (active == null || active.id != sessionId) return ignore("dismiss")
        when (_state.value) {
            is DeletionState.Checking -> {
                active.job?.cancel()
                end("the check was stopped")
            }
            is DeletionState.Confirming, is DeletionState.Kept -> end("dismissed")
            is DeletionState.Failed, is DeletionState.Deferred -> close(active, "dismissed")
            else -> ignore("dismiss")
        }
    }

    /** Repeats the confirmed photos still on the device, in the session's original mode. */
    fun retry(sessionId: Long) = withCurrentResults<DeletionState.Failed>(sessionId, "retry") { active ->
        begin(active)
    }

    /** Opens the confirm dialog for the next deferred batch. */
    fun acceptDeferred(sessionId: Long) = withCurrentResults<DeletionState.Deferred>(sessionId, "deferred") { active ->
        offer(active, active.deferred.first())
        active.deferred = active.deferred.drop(1)
    }

    /** Claims the launch of [step]. True only for the first caller, which then launches it. */
    fun markLaunched(sessionId: Long, step: Long): Boolean = synchronized(lock) {
        if (session?.id != sessionId) return false
        val claimed = when (val current = _state.value) {
            is DeletionState.AwaitingSystem ->
                current.takeIf { it.step == step && !it.launched }?.copy(launched = true)
            is DeletionState.AwaitingPermission ->
                current.takeIf { it.step == step && !it.launched }?.copy(launched = true)
            else -> null
        } ?: return false
        _state.value = claimed
        true
    }

    fun onSystemResult(sessionId: Long, step: Long, result: ConfirmResult) =
        withSession<DeletionState.AwaitingSystem>(sessionId, "system result $result") { current, active ->
            if (current.step != step) return@withSession ignore("system result $result for step $step")
            val run = active.run
            advance(active) { run.onResult(result) }
        }

    fun onPermissionResult(sessionId: Long, step: Long, granted: Boolean) =
        withSession<DeletionState.AwaitingPermission>(sessionId, "permission result") { current, active ->
            if (current.step != step) return@withSession ignore("permission result for step $step")
            if (granted) execute(active) else end("write permission denied")
        }

    private inline fun <reified T : DeletionState> withSession(
        sessionId: Long,
        action: String,
        block: (T, Session) -> Unit,
    ) = synchronized(lock) {
        val current = _state.value
        val active = session
        if (current is T && active != null && active.id == sessionId) block(current, active) else ignore(action)
    }

    /** [withSession] that ends the session once its results are off the screen. */
    private inline fun <reified T : DeletionState> withCurrentResults(
        sessionId: Long,
        action: String,
        block: (Session) -> Unit,
    ) = withSession<T>(sessionId, action) { _, active ->
        if (active.isOutdated()) end("the scan changed before the $action") else block(active)
    }

    /** Whether the session's results are off the screen. */
    private fun Session.isOutdated(): Boolean =
        (controller.state.value as? ScanState.Done)?.run != snapshot.run

    private fun ignore(action: String) {
        SievaLog.w("$action ignored: it matches no current deletion step")
    }

    private fun offer(active: Session, batch: SelectionSummary) {
        active.targets = batch.targets
        _state.value = DeletionState.Confirming(active.id, batch, active.permanent)
    }

    private fun begin(active: Session) {
        val permission = host.missingDeletePermission()
        if (permission == null) {
            execute(active)
        } else {
            _state.value = DeletionState.AwaitingPermission(active.id, ++active.steps, permission)
        }
    }

    private fun execute(active: Session) = advance(active) {
        val confirmed = active.targets
        val checked = check.run(
            snapshot = active.snapshot,
            targets = confirmed.mapTo(HashSet()) { it.id },
            compareBytes = active.permanent,
            onProgress = { report(active, it) },
        )
        val safe = confirmed.filter { it.id in checked.safe }
        val run = DeleteSession(deleter, safe, active.permanent)
        synchronized(lock) {
            // The check may have been dismissed after its last read.
            if (session !== active) throw CancellationException("the deletion was dismissed")
            active.kept += confirmed.count { it.id !in checked.safe && it.id !in checked.missing }
            active.targets = safe
            active.run = run
            _state.value = DeletionState.Working(active.id)
        }
        controller.removeStale(checked.stale + checked.missing, active.snapshot.run)
        run.start()
    }

    /** Updates in whole percents. */
    private fun report(active: Session, progress: Float) = synchronized(lock) {
        if (session !== active) return@synchronized
        val shown = (_state.value as? DeletionState.Checking)?.progress ?: -1f
        if ((progress * PERCENT).toInt() != (shown * PERCENT).toInt()) {
            _state.value = DeletionState.Checking(active.id, progress)
        }
    }

    // Any failure ends the session: a session stuck in Working blocks every later deletion.
    @Suppress("TooGenericExceptionCaught")
    private fun advance(active: Session, step: suspend () -> DeleteStep) {
        _state.value = DeletionState.Working(active.id)
        active.job = scope.launch {
            val next = try {
                withContext(io) { step() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (e: Exception) {
                SievaLog.e("a deletion step failed", e)
                DeleteStep.Finished(emptySet(), DeleteEnd.NOT_STARTED)
            }
            if (next is DeleteStep.Finished) controller.removeDeleted(next.deleted)
            synchronized(lock) {
                if (session !== active) return@launch
                when (next) {
                    is DeleteStep.Confirm ->
                        _state.value = DeletionState.AwaitingSystem(active.id, ++active.steps, next.intentSender)
                    is DeleteStep.Finished -> settle(active, next)
                }
            }
        }
    }

    private fun settle(active: Session, finished: DeleteStep.Finished) {
        active.targets = active.targets.filterNot { it.id in finished.deleted }
        when {
            active.isOutdated() -> end("finished as ${finished.end} after the scan changed")
            finished.end == DeleteEnd.CANCELLED -> close(active, "cancelled by the user")
            finished.end != DeleteEnd.COMPLETED && active.targets.isNotEmpty() -> {
                SievaLog.w("deletion ended ${finished.end} with ${active.targets.size} photos left")
                active.deferred = emptyList()
                _state.value = DeletionState.Failed(active.id, finished.end, active.targets.size)
            }
            active.deferred.isNotEmpty() -> _state.value = DeletionState.Deferred(
                session = active.id,
                total = active.deferred.sumOf { it.count },
                next = active.deferred.first().count,
            )
            else -> close(active, "finished")
        }
    }

    /** Reports the kept files before the session ends. */
    private fun close(active: Session, reason: String) {
        if (active.kept == 0) return end(reason)
        SievaLog.w("${active.kept} files kept by the check before deletion")
        _state.value = DeletionState.Kept(active.id, active.kept)
    }

    /** Ends a session waiting for the user once its results are off the screen. */
    private fun dropOutdated() = synchronized(lock) {
        if (session?.isOutdated() != true) return@synchronized
        when (_state.value) {
            is DeletionState.Confirming, is DeletionState.Failed, is DeletionState.Deferred, is DeletionState.Kept ->
                end("the scan changed")
            else -> Unit
        }
    }

    private fun end(reason: String) {
        SievaLog.d("deletion session ended: $reason")
        session = null
        _state.value = DeletionState.Idle
    }

    private companion object {
        const val PERCENT = 100
    }
}
