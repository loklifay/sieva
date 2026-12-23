package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import javax.inject.Inject

/** The results and the selection at the time a deletion was requested. */
class DeletionSnapshot(val groups: List<DuplicateGroup>, val selected: Set<Long>)

/** [stale] files no longer match the scan. A target in neither set is unproven and stays. */
data class CheckedTargets(val safe: Set<Long>, val stale: Set<Long>)

/** A copy is safe to delete while it is unchanged and an unchanged copy of its group stays, or none was meant to. */
class DeletionCheck @Inject constructor(private val files: CurrentFiles, private val bytes: ByteComparer) {

    /**
     * [compareBytes] reads identical copies against the one that stays. [onProgress] gets the 0..1 share of the reads.
     */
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
        val pairs = ArrayList<Pair<MediaItem, MediaItem>>()
        for (group in groups) {
            val (intact, changed) = group.items.map { it.media }.partition { it.isUnchanged(current[it.id]) }
            val goners = intact.filter { it.id in targets }
            val keeper = intact.firstOrNull { it.id !in snapshot.selected }
            val wiped = group.items.all { it.media.id in snapshot.selected }
            // A copy deleted by an earlier batch is missing too, and is no longer in the results.
            changed.mapTo(stale) { it.id }
            when {
                wiped -> goners.mapTo(safe) { it.id }
                keeper == null -> SievaLog.w("group ${group.id} has no unchanged copy to keep, nothing deleted from it")
                compareBytes && group.matchKind == MatchKind.EXACT -> goners.mapTo(pairs) { it to keeper }
                else -> goners.mapTo(safe) { it.id }
            }
        }
        compare(pairs, onProgress).forEach { (id, same) -> if (same) safe += id else stale += id }
        return CheckedTargets(safe, stale)
    }

    private suspend fun compare(
        pairs: List<Pair<MediaItem, MediaItem>>,
        onProgress: (Float) -> Unit,
    ): Map<Long, Boolean> {
        val total = pairs.sumOf { it.first.sizeBytes }.coerceAtLeast(1)
        var done = 0L
        return pairs.associate { (target, keeper) ->
            val before = done
            val same = bytes.sameBytes(target, keeper) { chunk ->
                done = (done + chunk).coerceAtMost(before + target.sizeBytes)
                onProgress(done.toFloat() / total)
            }
            done = before + target.sizeBytes
            onProgress(done.toFloat() / total)
            if (!same) SievaLog.w("${target.displayName} is not proven identical to the copy that stays, kept")
            target.id to same
        }
    }

    private fun MediaItem.isUnchanged(now: MediaFingerprint?): Boolean =
        now != null && MediaFingerprint.of(this).sameContent(now)
}
