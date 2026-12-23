package dev.loklifay.sieva.data.media

import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind

/** Trashed and pending files are included. */
fun interface GalleryIds {
    /** Throws when the provider does not answer: an empty set would read as an empty gallery. */
    suspend fun existingIds(kind: MediaKind): Set<Long>

    /** A fingerprint is null where the source does not provide one. */
    suspend fun existingItems(kind: MediaKind): Map<Long, MediaFingerprint?> = existingIds(kind).associateWith { null }
}

fun interface CurrentFiles {
    /** Leaves out trashed and missing files. Throws when the gallery cannot be queried. */
    suspend fun fingerprints(kind: MediaKind, ids: Collection<Long>): Map<Long, MediaFingerprint>
}

/**
 * A file's identity apart from its MediaStore id, which a rebuild of the media database may renumber.
 * Size and modification time decide whether an id still names the same file. The name only narrows a rebind.
 */
data class MediaFingerprint(val sizeBytes: Long, val dateModifiedSeconds: Long, val displayName: String) {
    fun sameContent(other: MediaFingerprint): Boolean =
        sizeBytes == other.sizeBytes && dateModifiedSeconds == other.dateModifiedSeconds

    companion object {
        fun of(item: MediaItem) = MediaFingerprint(item.sizeBytes, item.dateModifiedSeconds, item.displayName)
    }
}
