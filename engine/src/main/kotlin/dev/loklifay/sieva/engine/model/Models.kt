package dev.loklifay.sieva.engine.model

import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash

/** Files of different kinds never share a group. */
enum class MediaKind {
    PHOTO,
    VIDEO,

    /** Matched by identical bytes only. */
    AUDIO,
}

enum class HashMethod {
    /** Byte-for-byte identical files. */
    EXACT,

    /** Audio has no perceptual check and is matched as [EXACT]. */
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
    val coverDateModifiedSeconds: Long = 0,
    val coverSizeBytes: Long = 0,
)

/** Which albums a scan covers. Buckets are identified by display name. */
data class AlbumSelection(
    val mode: Mode = Mode.ALL,
    val buckets: Set<String> = emptySet(),
) {
    enum class Mode { ALL, INCLUDE, EXCLUDE }

    /** A file with no album counts as not in [buckets]. An empty [buckets] allows everything. */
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

/** `uri` is an opaque string, so the engine has no Android types. */
data class MediaItem(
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
    val kind: MediaKind = MediaKind.PHOTO,
    /** 0 when unknown. */
    val durationMs: Long = 0,
) {
    val pixels: Long get() = width.toLong() * height.toLong()
    val aspect: Float get() = if (height != 0) width.toFloat() / height.toFloat() else 0f

    companion object {
        /** Oldest first by modification time. Within one second the larger, later-inserted id counts as newer. */
        val OLDEST_FIRST: Comparator<MediaItem> = compareBy({ it.dateModifiedSeconds }, { it.id })
    }
}

/** [isBest] marks the copy to keep. */
data class DuplicateItem(
    val media: MediaItem,
    val isBest: Boolean,
    /** Only in PIXELS and SIMILAR groups of photos. */
    val perceptualHash: PerceptualHash? = null,
    /** Only in SIMILAR groups of videos. */
    val frames: FrameSignature? = null,
)

/** A set of duplicates of one another. */
data class DuplicateGroup(
    val id: Int,
    val items: List<DuplicateItem>,
    val matchKind: MatchKind,
    /** Measured similarity in percent, 100 for exact and pixel-identical groups. */
    val similarityPercent: Int,
) {
    val best: DuplicateItem get() = items.first { it.isBest }

    val kind: MediaKind get() = items.first().media.kind

    /** Bytes that would be freed by removing every copy but the best. */
    val reclaimableBytes: Long get() = items.sumOf { if (it.isBest) 0L else it.media.sizeBytes }
}

/** `similarityThreshold` is 50..100 and ignored for EXACT. Files below [minFileSizeBytes] are skipped, 0 keeps all. */
data class ScanSettings(
    val method: HashMethod = HashMethod.BOTH,
    val similarityThreshold: Int = DEFAULT_THRESHOLD,
    val minFileSizeBytes: Long = DEFAULT_MIN_FILE_SIZE_BYTES,
    val albums: AlbumSelection = AlbumSelection(),
    val kinds: Set<MediaKind> = setOf(MediaKind.PHOTO),
) {
    init {
        require(kinds.isNotEmpty()) { "a scan needs at least one kind of file" }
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

data class ScanResult(
    val groups: List<DuplicateGroup>,
    /** Files that every hashing attempt failed on. */
    val skipped: List<MediaItem>,
)

enum class ScanPhase {
    SCANNING,
    HASHING,
    COMPARING,

    /** Interleaved with [COMPARING] and counted along with it. */
    VERIFYING,
    DONE,
}

/** [position] is the 0..1 place within the phase, set when the file count alone does not give it. */
data class ScanProgress(
    val phase: ScanPhase,
    val current: Int,
    val total: Int,
    val position: Float? = null,
) {
    val fraction: Float
        get() = position ?: if (total > 0) (current.toFloat() / total).coerceIn(0f, 1f) else 0f

    /** Monotonic 0..1 position across the whole scan. Hashing takes most of it. */
    fun overallFraction(): Float = when (phase) {
        ScanPhase.SCANNING -> 0f
        ScanPhase.HASHING -> HASH_BASE + HASH_SPAN * fraction
        ScanPhase.COMPARING, ScanPhase.VERIFYING -> COMPARE_BASE + COMPARE_SPAN * fraction
        ScanPhase.DONE -> 1f
    }

    companion object {
        val IDLE = ScanProgress(ScanPhase.SCANNING, 0, 0)

        private const val HASH_BASE = 0.05f
        private const val HASH_SPAN = 0.60f
        private const val COMPARE_BASE = 0.70f
        private const val COMPARE_SPAN = 0.29f
    }
}
