package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.ExclusionRules
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import java.io.File

/** One [ScanCache] per kind of file, each pruned on its own because kinds have separate read permissions. */
class ScanCaches(private val byKind: Map<MediaKind, ScanCache>) {
    constructor(directory: File) : this(
        mapOf(
            MediaKind.PHOTO to ScanCache(directory),
            MediaKind.VIDEO to ScanCache(directory, "scan-hash-cache-video.bin"),
            MediaKind.AUDIO to ScanCache(directory, "scan-hash-cache-audio.bin"),
        ),
    )

    fun of(kind: MediaKind): ScanCache = byKind.getValue(kind)

    fun setEnabled(value: Boolean) = byKind.values.forEach { it.setEnabled(value) }

    fun ensureLoaded(kinds: Set<MediaKind>) = kinds.forEach { of(it).ensureLoaded() }

    fun persist(kinds: Set<MediaKind>) = kinds.forEach { of(it).persist() }
}

/** One [DuplicateExclusions] per kind of file that has look-alikes. */
class ExclusionStores(private val byKind: Map<MediaKind, DuplicateExclusions>) : ExclusionRules {
    constructor(directory: File) : this(
        mapOf(
            MediaKind.PHOTO to DuplicateExclusions(directory),
            MediaKind.VIDEO to DuplicateExclusions(directory, "duplicate-exclusions-video.bin"),
        ),
    )

    override val hasDeniedPairs: Boolean get() = byKind.values.any { it.hasDeniedPairs }

    // Media ids are unique across kinds.
    override fun isPairDenied(a: Long, b: Long): Boolean = byKind.values.any { it.isPairDenied(a, b) }

    override fun isGroupHidden(memberIds: List<Long>): Boolean = byKind.values.any { it.isGroupHidden(memberIds) }

    /** Null for a kind without look-alikes. */
    fun of(kind: MediaKind): DuplicateExclusions? = byKind[kind]

    fun denyPair(a: MediaItem, b: MediaItem) {
        of(a.kind)?.denyPair(a, b)
    }

    fun hideGroup(items: List<MediaItem>) {
        of(items.first().kind)?.hideGroup(items)
    }

    fun ensureLoaded() = byKind.values.forEach { it.ensureLoaded() }

    /** Returns false when any store stays in memory only. */
    fun persist(): Boolean = byKind.values.map { it.persist() }.all { it }
}
