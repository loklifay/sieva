package dev.loklifay.sieva.scan

import android.content.IntentSender
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
}

/** Whether a new deletion has to wait. A failure or a deferred offer gives way to it. */
val DeletionState.isActive: Boolean
    get() = when (this) {
        DeletionState.Idle, is DeletionState.Failed, is DeletionState.Deferred -> false
        is DeletionState.Confirming, is DeletionState.AwaitingPermission, is DeletionState.Working,
        is DeletionState.AwaitingSystem -> true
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
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(controller: ScanController, deleter: PhotoDeleter, host: ScanHost) : this(
        controller, deleter, host,
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        Dispatchers.IO,
    )

    /** [targets] are the confirmed photos not yet known to be deleted. [deferred] were never confirmed. */
    private class Session(val id: Long, val permanent: Boolean, var deferred: List<SelectionSummary>) {
        var targets: List<DeleteTarget> = emptyList()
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
        // A new scan makes an unconfirmed batch or a pending retry refer to a selection no longer on screen.
        scope.launch { controller.state.collect { if (it !is ScanState.Done) dropInactive() } }
    }

    /** Opens the confirm dialog for the current selection. Returns false while another deletion is active. */
    fun request(permanent: Boolean): Boolean = synchronized(lock) {
        if (_state.value.isActive) {
            SievaLog.w("a deletion is already in progress, the new request is ignored")
            return false
        }
        val batches = controller.selectionBatches(deleter.maxPerRequest)
        val first = batches.firstOrNull() ?: return false
        val next = Session(Random.nextLong(), permanent || !deleter.trashSupported, batches.drop(1))
        session = next
        offer(next, first)
        true
    }

    fun confirm(sessionId: Long) = withSession<DeletionState.Confirming>(sessionId, "confirm") { _, active ->
        begin(active)
    }

    /** Ends the session waiting in a dialog or a message. */
    fun dismiss(sessionId: Long) = synchronized(lock) {
        val current = _state.value
        val waiting = current is DeletionState.Confirming || current is DeletionState.Failed ||
            current is DeletionState.Deferred
        if (waiting && session?.id == sessionId) end("dismissed") else ignore("dismiss")
    }

    /** Repeats the confirmed photos still on the device, in the session's original mode. */
    fun retry(sessionId: Long) = withSession<DeletionState.Failed>(sessionId, "retry") { _, active ->
        begin(active)
    }

    /** Opens the confirm dialog for the next deferred batch. */
    fun acceptDeferred(sessionId: Long) = withSession<DeletionState.Deferred>(sessionId, "deferred") { _, active ->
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

    private fun execute(active: Session) {
        val run = DeleteSession(deleter, active.targets, active.permanent)
        active.run = run
        advance(active) { run.start() }
    }

    // Any failure ends the session: a session stuck in Working blocks every later deletion.
    @Suppress("TooGenericExceptionCaught")
    private fun advance(active: Session, step: () -> DeleteStep) {
        _state.value = DeletionState.Working(active.id)
        scope.launch {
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
            finished.end == DeleteEnd.CANCELLED -> end("cancelled by the user")
            finished.end != DeleteEnd.COMPLETED && active.targets.isNotEmpty() -> {
                SievaLog.w("deletion ended ${finished.end} with ${active.targets.size} photos left")
                _state.value = DeletionState.Failed(active.id, finished.end, active.targets.size)
            }
            active.deferred.isNotEmpty() -> _state.value = DeletionState.Deferred(
                session = active.id,
                total = active.deferred.sumOf { it.count },
                next = active.deferred.first().count,
            )
            else -> end("finished")
        }
    }

    private fun dropInactive() = synchronized(lock) {
        when (_state.value) {
            is DeletionState.Confirming, is DeletionState.Failed, is DeletionState.Deferred -> end("the scan changed")
            else -> Unit
        }
    }

    private fun end(reason: String) {
        SievaLog.d("deletion session ended: $reason")
        session = null
        _state.value = DeletionState.Idle
    }
}
