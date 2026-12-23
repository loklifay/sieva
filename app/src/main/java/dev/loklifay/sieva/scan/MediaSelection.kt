package dev.loklifay.sieva.scan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The marks for deletion. A background command applies only if no later command was given. */
internal class MediaSelection {
    private val lock = Any()
    private var commands = 0L

    private val _ids = MutableStateFlow<Set<Long>>(emptySet())
    val ids: StateFlow<Set<Long>> = _ids.asStateFlow()

    fun change(edit: (Set<Long>) -> Set<Long>) = synchronized(lock) {
        commands++
        _ids.value = edit(_ids.value)
    }

    /** The returned number goes to [finish]. */
    fun begin(): Long = synchronized(lock) { ++commands }

    /** Does nothing if a later command was given. */
    fun finish(command: Long, edit: (Set<Long>) -> Set<Long>) = synchronized(lock) {
        if (command == commands) _ids.value = edit(_ids.value)
    }

    /** [present] is read under the lock. Does not count as a command. */
    fun retain(present: () -> Set<Long>) = synchronized(lock) {
        val left = present()
        _ids.value = _ids.value.filterTo(HashSet()) { it in left }
    }
}
