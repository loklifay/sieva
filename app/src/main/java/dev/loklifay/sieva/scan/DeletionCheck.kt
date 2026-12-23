package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import javax.inject.Inject

/** The results of scan [run] and the selection at the time a deletion was requested. */
class DeletionSnapshot(val groups: List<DuplicateGroup>, val selected: Set<Long>, internal val run: Long = 0)

/**
 * [stale] files no longer match the scan, [missing] ones are not in the gallery.
 * A target in none of the sets is unproven and stays.
 */
data class CheckedTargets(val safe: Set<Long>, val stale: Set<Long>, val missing: Set<Long> = emptySet())

/** A copy is safe to delete while it is unchanged and an unchanged copy of its group stays, or none was meant to. */
class DeletionCheck @Inject constructor(private val files: CurrentFiles, private val bytes: ByteComparer) {

    /** [compareBytes] reads identical copies against those that stay. [onProgress] gets the 0..1 share of the reads. */
    suspend fun run(
        snapshot: DeletionSnapshot,
        targets: Set<Long>,
        compareBytes: Boolean,
        onProgress: (Float) -> Unit,
    ): CheckedTargets {
        val groups = snapshot.groups.filter { group -> group.items.any { it.media.id in targets } }
        val current = groups.flatMap { group -> group.items.map { it.media } }
            .groupBy({ it.kind }, { it.id })
            .flatMap { (kind, ids) -> files.fingerprints(kind, ids).entries }
            .associate { it.key to it.value }

        val safe = HashSet<Long>()
        val stale = HashSet<Long>()
        val missing = HashSet<Long>()
        val unproven = ArrayList<Pair<MediaItem, List<MediaItem>>>()
        for (group in groups) {
            val (intact, changed) = group.items.map { it.media }.partition { it.isUnchanged(current[it.id]) }
            val goners = intact.filter { it.id in targets }
            val keepers = intact.filter { it.id !in snapshot.selected }
            val wiped = group.items.all { it.media.id in snapshot.selected }
            // A copy deleted by an earlier batch is missing too, and is no longer in the results.
            changed.forEach { if (it.id in current) stale += it.id else missing += it.id }
            when {
                wiped -> goners.mapTo(safe) { it.id }
                keepers.isEmpty() ->
                    SievaLog.w("group ${group.id} has no unchanged copy to keep, nothing deleted from it")
                compareBytes && group.matchKind == MatchKind.EXACT -> goners.mapTo(unproven) { it to keepers }
                else -> goners.mapTo(safe) { it.id }
            }
        }
        compare(unproven, onProgress).forEach { (id, same) -> if (same) safe += id else stale += id }
        return CheckedTargets(safe, stale, missing)
    }

    /** Stops at the first matching keeper. Further keepers of a target do not move the progress back. */
    private suspend fun compare(
        targets: List<Pair<MediaItem, List<MediaItem>>>,
        onProgress: (Float) -> Unit,
    ): Map<Long, Boolean> {
        val total = targets.sumOf { it.first.sizeBytes }.coerceAtLeast(1)
        var done = 0L
        return targets.associate { (target, keepers) ->
            val before = done
            val same = keepers.any { keeper ->
                var read = 0L
                bytes.sameBytes(target, keeper) { chunk ->
                    read = (read + chunk).coerceAtMost(target.sizeBytes)
                    done = maxOf(done, before + read)
                    onProgress(done.toFloat() / total)
                }
            }
            done = before + target.sizeBytes
            onProgress(done.toFloat() / total)
            if (!same) SievaLog.w("${target.displayName} is not proven identical to a copy that stays, kept")
            target.id to same
        }
    }

    private fun MediaItem.isUnchanged(now: MediaFingerprint?): Boolean =
        now != null && MediaFingerprint.of(this).sameContent(now)
}
