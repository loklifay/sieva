package dev.loklifay.sieva.engine.model

import dev.loklifay.sieva.engine.PerceptualHash

/** How a scan decides two photos are duplicates. */
enum class HashMethod {
    /** Byte-for-byte identical files. */
    EXACT,

    /** Visually similar images, by perceptual hash. */
    PERCEPTUAL,

    /** Exact first, then perceptual among what is left. The default. */
    BOTH,
}

enum class MatchKind {
    /** Identical bytes. */
    EXACT,

    /** Identical decoded pixels, different bytes. */
    PIXELS,

    /** Visually similar, by perceptual hash. */
    SIMILAR,
}

/** One gallery album (MediaStore bucket). */
data class GalleryAlbum(
    val name: String,
    val count: Int,
    val coverUri: String?,
)

/** Which albums a scan covers. Buckets are identified by display name. */
data class AlbumSelection(
    val mode: Mode = Mode.ALL,
    val buckets: Set<String> = emptySet(),
) {
    enum class Mode { ALL, INCLUDE, EXCLUDE }

    /** An image with no album counts as not in [buckets]. An empty [buckets] allows everything. */
    fun allows(bucketName: String?): Boolean = when (mode) {
        Mode.ALL -> true
        Mode.INCLUDE -> buckets.isEmpty() || (bucketName != null && bucketName in buckets)
        Mode.EXCLUDE -> bucketName == null || bucketName !in buckets
    }

    /** False when the filter covers the whole gallery. */
    val isActive: Boolean get() = mode != Mode.ALL && buckets.isNotEmpty()

    /** Adds or removes [bucket]. Toggling in [Mode.ALL] switches to [Mode.INCLUDE]. */
    fun toggled(bucket: String): AlbumSelection {
        val next = if (bucket in buckets) buckets - bucket else buckets + bucket
        val nextMode = if (mode == Mode.ALL) Mode.INCLUDE else mode
        return copy(mode = nextMode, buckets = next)
    }

    /** Switches include/exclude. Choosing [Mode.ALL] drops the chosen buckets. */
    fun withMode(newMode: Mode): AlbumSelection =
        copy(mode = newMode, buckets = if (newMode == Mode.ALL) emptySet() else buckets)

    /** Chosen buckets absent from [available], sorted. */
    fun missingFrom(available: Collection<String>): List<String> = (buckets - available.toSet()).sorted()
}

/** One image as MediaStore reports it. `uri` is an opaque content-uri string so the engine has no Android types. */
data class GalleryImage(
    val id: Long,
    val uri: String,
    val displayName: String,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val dateModifiedSeconds: Long,
    val bucketName: String?,
    /** Display only: `DCIM/Camera/`, or an absolute directory below Android 10. */
    val relativePath: String? = null,
    /** MediaStore IS_FAVORITE (Android 11+), false below that. */
    val isFavorite: Boolean = false,
) {
    val pixels: Long get() = width.toLong() * height.toLong()
    val aspect: Float get() = if (height != 0) width.toFloat() / height.toFloat() else 0f

    companion object {
        /** Oldest first by modification time. Within one second the larger, later-inserted id counts as newer. */
        val OLDEST_FIRST: Comparator<GalleryImage> = compareBy({ it.dateModifiedSeconds }, { it.id })
    }
}

/** An image inside a duplicate group. [isBest] marks the copy to keep. */
data class DuplicateImage(
    val image: GalleryImage,
    val isBest: Boolean,
    /** Null for EXACT groups, which never compute one. */
    val perceptualHash: PerceptualHash? = null,
)

/** A set of duplicates of one another. */
data class DuplicateGroup(
    val id: Int,
    val images: List<DuplicateImage>,
    val matchKind: MatchKind,
    /** Measured similarity in percent, 100 for exact and pixel-identical groups. */
    val similarityPercent: Int,
) {
    val best: DuplicateImage get() = images.first { it.isBest }

    /** Bytes that would be freed by removing every copy but the best. */
    val reclaimableBytes: Long get() = images.sumOf { if (it.isBest) 0L else it.image.sizeBytes }
}

/** `similarityThreshold` is 50..100 and ignored for EXACT. Files below [minFileSizeBytes] are skipped, 0 keeps all. */
data class ScanSettings(
    val method: HashMethod = HashMethod.BOTH,
    val similarityThreshold: Int = DEFAULT_THRESHOLD,
    val minFileSizeBytes: Long = DEFAULT_MIN_FILE_SIZE_BYTES,
    val albums: AlbumSelection = AlbumSelection(),
) {
    init {
        require(minFileSizeBytes >= 0) { "minFileSizeBytes must not be negative: $minFileSizeBytes" }
        require(similarityThreshold in MIN_THRESHOLD..MAX_THRESHOLD) {
            "similarityThreshold must be in $MIN_THRESHOLD..$MAX_THRESHOLD: $similarityThreshold"
        }
    }

    companion object {
        const val MIN_THRESHOLD = 50
        const val MAX_THRESHOLD = 100
        const val DEFAULT_THRESHOLD = 90
        const val DEFAULT_MIN_FILE_SIZE_BYTES = 1_000L
    }
}

/** The outcome of a scan: the groups found and the images that could not be read at all. */
data class ScanResult(
    val groups: List<DuplicateGroup>,
    /** Images that every hashing attempt failed on. */
    val skipped: List<GalleryImage>,
)

enum class ScanPhase {
    SCANNING,
    HASHING,
    COMPARING,
    VERIFYING,
    DONE,
}

data class ScanProgress(
    val phase: ScanPhase,
    val current: Int,
    val total: Int,
) {
    val fraction: Float get() = if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f

    /** Monotonic 0..1 position across the whole scan. Hashing takes most of it. */
    fun overallFraction(): Float = when (phase) {
        ScanPhase.SCANNING -> 0f
        ScanPhase.HASHING -> HASH_BASE + HASH_SPAN * fraction
        ScanPhase.COMPARING -> COMPARE_BASE + COMPARE_SPAN * fraction
        ScanPhase.VERIFYING -> VERIFY_BASE + VERIFY_SPAN * fraction
        ScanPhase.DONE -> 1f
    }

    companion object {
        val IDLE = ScanProgress(ScanPhase.SCANNING, 0, 0)

        private const val HASH_BASE = 0.05f
        private const val HASH_SPAN = 0.60f
        private const val COMPARE_BASE = 0.70f
        private const val COMPARE_SPAN = 0.20f
        private const val VERIFY_BASE = 0.90f
        private const val VERIFY_SPAN = 0.09f
    }
}
