package dev.loklifay.sieva.data.media

import dev.loklifay.sieva.engine.model.GalleryImage

/** The ids of every image MediaStore still holds, trashed and pending ones included. */
fun interface GalleryIds {
    /** Throws when the provider does not answer: an empty set would read as an empty gallery. */
    suspend fun existingIds(): Set<Long>

    /** The listing of [existingIds] with each photo's fingerprint, null where the source does not provide one. */
    suspend fun existingPhotos(): Map<Long, PhotoFingerprint?> = existingIds().associateWith { null }
}

/**
 * A photo's identity apart from its MediaStore id, which a rebuild of the media database may renumber.
 * Size and modification time decide whether an id still names the same photo. The name only narrows a rebind.
 */
data class PhotoFingerprint(val sizeBytes: Long, val dateModifiedSeconds: Long, val displayName: String) {
    fun sameContent(other: PhotoFingerprint): Boolean =
        sizeBytes == other.sizeBytes && dateModifiedSeconds == other.dateModifiedSeconds

    companion object {
        fun of(image: GalleryImage) = PhotoFingerprint(image.sizeBytes, image.dateModifiedSeconds, image.displayName)
    }
}
