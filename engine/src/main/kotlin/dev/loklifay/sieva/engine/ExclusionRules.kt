package dev.loklifay.sieva.engine

/**
 * User corrections applied on the SIMILAR tier only. EXACT and PIXELS groups are never excluded.
 * A denied pair never shares a group (checked between the representative and each candidate).
 * A hidden group stays hidden only while its membership is unchanged.
 */
interface ExclusionRules {
    fun isPairDenied(a: Long, b: Long): Boolean

    fun isGroupHidden(memberIds: List<Long>): Boolean

    object None : ExclusionRules {
        override fun isPairDenied(a: Long, b: Long): Boolean = false
        override fun isGroupHidden(memberIds: List<Long>): Boolean = false
    }
}
