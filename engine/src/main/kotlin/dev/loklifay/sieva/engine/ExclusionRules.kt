package dev.loklifay.sieva.engine

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * User corrections, applied to SIMILAR groups only. No two members of such a group are a denied pair.
 * A hidden group stays hidden only while its membership is unchanged.
 */
interface ExclusionRules {
    /** False only when no pair is denied, which skips the pairwise checks. */
    val hasDeniedPairs: Boolean get() = true

    fun isPairDenied(a: Long, b: Long): Boolean

    fun isGroupHidden(memberIds: List<Long>): Boolean

    object None : ExclusionRules {
        override val hasDeniedPairs: Boolean get() = false
        override fun isPairDenied(a: Long, b: Long): Boolean = false
        override fun isGroupHidden(memberIds: List<Long>): Boolean = false
    }
}

/** Drops members denied against an earlier kept one. [leader] always stays, the caller checks its own pairs. */
internal suspend fun ExclusionRules.withoutDeniedPairs(
    members: List<Int>,
    leader: Int,
    idOf: (Int) -> Long,
): List<Int> {
    if (!hasDeniedPairs || members.size <= 2) return members
    val kept = ArrayList<Long>()
    return members.filter { member ->
        if (member == leader) return@filter true
        coroutineContext.ensureActive()
        val id = idOf(member)
        val allowed = kept.none { isPairDenied(it, id) }
        if (allowed) kept += id
        allowed
    }
}
