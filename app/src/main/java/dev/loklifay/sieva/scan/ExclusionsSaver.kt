package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.DuplicateExclusions
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Writes the user's corrections off the main thread. A failed write leaves them applied in memory only. */
class ExclusionsSaver internal constructor(
    private val exclusions: DuplicateExclusions,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _unsaved = MutableStateFlow(false)

    /** True while a correction is applied but its last write failed, so it lasts only until the process dies. */
    val unsaved: StateFlow<Boolean> = _unsaved.asStateFlow()

    // Orders the writes, so a late failure cannot overwrite the flag of a later success.
    private val writes = Mutex()

    fun save() {
        scope.launch(io) { write() }
    }

    /** Writes the corrections again. Returns whether they reached the disk. */
    suspend fun retry(): Boolean = scope.async(io) { write() }.await()

    fun dismiss() {
        _unsaved.value = false
    }

    /** Writes after a scan. Pruning is not a correction, so a failure here does not raise [unsaved]. */
    suspend fun saveAfterScan() = writes.withLock {
        if (exclusions.persist()) _unsaved.value = false
    }

    private suspend fun write(): Boolean = writes.withLock {
        exclusions.persist().also { _unsaved.value = !it }
    }
}
