package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.ByteComparer
import dev.loklifay.sieva.data.media.ByteMatch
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
 * [stale] files no longer match the scan, [missing] ones are not in the gallery. [redacted] are safe targets whose
 * location could not be compared. A target in none of the sets is unproven and stays.
 */
data class CheckedTargets(
    val safe: Set<Long>,
    val stale: Set<Long>,
    val missing: Set<Long> = emptySet(),
    val unreadable: Set<Long> = emptySet(),
    val redacted: Set<Long> = emptySet(),
)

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
        val current = fingerprints(groups.flatMap { group -> group.items.map { it.media } })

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
        val matches = compare(unproven, onProgress)
        val redacted = matches.filterValues { it == ByteMatch.SAME_REDACTED }.keys
        safe += redacted + matches.filterValues { it == ByteMatch.SAME }.keys
        stale += matches.filterValues { it == ByteMatch.DIFFERENT }.keys

        // A file that vanished or changed during the read is unreadable too.
        val unread = unproven.map { it.first }.filter { matches[it.id] == ByteMatch.UNREADABLE }
        val afterwards = fingerprints(unread)
        val (unreadable, moved) = unread.partition { it.isUnchanged(afterwards[it.id]) }
        moved.forEach { if (it.id in afterwards) stale += it.id else missing += it.id }
        return CheckedTargets(safe, stale, missing, unreadable.mapTo(HashSet()) { it.id }, redacted)
    }

    private suspend fun fingerprints(items: List<MediaItem>): Map<Long, MediaFingerprint> =
        items.groupBy({ it.kind }, { it.id })
            .flatMap { (kind, ids) -> files.fingerprints(kind, ids).entries }
            .associate { it.key to it.value }

    /** Stops at the first matching keeper. Further keepers of a target do not move the progress back. */
    private suspend fun compare(
        targets: List<Pair<MediaItem, List<MediaItem>>>,
        onProgress: (Float) -> Unit,
    ): Map<Long, ByteMatch> {
        val total = targets.sumOf { it.first.sizeBytes }.coerceAtLeast(1)
        var done = 0L
        return targets.associate { (target, keepers) ->
            val before = done
            val match = firstMatch(keepers) { keeper ->
                var read = 0L
                bytes.compare(target, keeper) { chunk ->
                    read = (read + chunk).coerceAtMost(target.sizeBytes)
                    done = maxOf(done, before + read)
                    onProgress(done.toFloat() / total)
                }
            }
            done = before + target.sizeBytes
            onProgress(done.toFloat() / total)
            when (match) {
                ByteMatch.SAME -> Unit
                ByteMatch.SAME_REDACTED -> SievaLog.w("${target.displayName} was compared without its location")
                ByteMatch.DIFFERENT, ByteMatch.UNREADABLE ->
                    SievaLog.w("${target.displayName} is not proven identical to a copy that stays: $match, kept")
            }
            target.id to match
        }
    }

    /** Without a match, one unreadable keeper makes the result UNREADABLE. */
    private inline fun firstMatch(keepers: List<MediaItem>, compare: (MediaItem) -> ByteMatch): ByteMatch {
        var result = ByteMatch.DIFFERENT
        for (keeper in keepers) {
            when (val match = compare(keeper)) {
                ByteMatch.SAME, ByteMatch.SAME_REDACTED -> return match
                ByteMatch.UNREADABLE -> result = match
                ByteMatch.DIFFERENT -> Unit
            }
        }
        return result
    }

    private fun MediaItem.isUnchanged(now: MediaFingerprint?): Boolean =
        now != null && MediaFingerprint.of(this).sameContent(now)
}
