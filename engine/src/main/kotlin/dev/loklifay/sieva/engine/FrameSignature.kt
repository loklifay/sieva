package dev.loklifay.sieva.engine

import kotlin.math.sqrt

/**
 * Perceptual hashes of a video's frames at fixed shares of its length. Null marks an unreadable or too even frame.
 * [complete] is false when a frame could not be read. It is not part of equality.
 */
class FrameSignature(val frames: List<PerceptualHash?>, val complete: Boolean = true) {
    init {
        require(frames.size == FRAME_COUNT) { "a signature is $FRAME_COUNT frames, got ${frames.size}" }
    }

    /** The upper median of the frame distances, or null when fewer than [MIN_COMMON_FRAMES] frames compare. */
    fun distanceTo(other: FrameSignature): Int? {
        val distances = IntArray(FRAME_COUNT)
        var common = 0
        for (index in frames.indices) {
            val own = frames[index]
            val others = other.frames[index]
            if (own != null && others != null) distances[common++] = own.distanceTo(others)
        }
        if (common < MIN_COMMON_FRAMES) return null
        distances.sort(0, common)
        return distances[common / 2]
    }

    override fun equals(other: Any?): Boolean = other is FrameSignature && frames == other.frames

    override fun hashCode(): Int = frames.hashCode()

    companion object {
        const val FRAME_COUNT = 8
        const val MIN_COMMON_FRAMES = 4

        // On a 0..255 scale. Below it noise decides the hash bits.
        private const val MIN_DEVIATION = 6.0

        /** [luma] is 32x32. Null for a frame too even to tell shots apart, such as a black one. */
        fun frameHash(luma: FloatArray): PerceptualHash? {
            val mean = luma.average()
            val variance = luma.sumOf { (it - mean) * (it - mean) } / luma.size
            return if (sqrt(variance) < MIN_DEVIATION) null else PerceptualHasher.hash(luma)
        }

        /** The very start and end of the video are avoided. */
        fun frameTimeUs(index: Int, durationMs: Long): Long =
            durationMs * US_PER_MS * (2 * index + 1) / (2 * FRAME_COUNT)

        private const val US_PER_MS = 1_000L
    }
}
