package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Expected decoding time in milliseconds on a phone, used only to scale the bar. */
internal class ReadCosts(photos: Int, videos: Int, colorGate: Boolean) {
    val photos = costOf(photos, PHOTO_MS)
    val videos = costOf(videos, VIDEO_MS)
    val histograms = if (colorGate) this.photos else 0
    val total = this.photos + this.videos + histograms

    // A lone file is not read.
    private fun costOf(files: Int, each: Long) = if (files < 2) 0 else files * each

    companion object {
        val None = ReadCosts(photos = 0, videos = 0, colorGate = false)

        private const val PHOTO_MS = 20L
        private const val VIDEO_MS = 1_500L
    }
}

/**
 * The reading passes follow one another in the hashing phase, each as long as its expected cost.
 * The exact pass takes files off the later ones, so [reading] divides the rest by the actual counts.
 */
internal class HashingProgress(
    exactBytes: Long,
    expected: ReadCosts,
    private val onProgress: (ScanProgress) -> Unit,
) {
    private val exactShare: Double = run {
        val exactCost = exactBytes / BYTES_PER_MS
        if (expected.total == 0L) 1.0 else exactCost.toDouble() / (exactCost + expected.total)
    }

    fun exact(items: Int, bytes: Long) = Pass(items, bytes, 0.0, exactShare, ITEM_STRIDE)

    fun reading(costs: ReadCosts) = Reading(costs)

    inner class Reading(private val costs: ReadCosts) {
        private val scale = (1 - exactShare) / costs.total.coerceAtLeast(1)

        fun photos(items: Int) = pass(items, before = 0, costs.photos, ITEM_STRIDE)

        fun videos(items: Int) = pass(items, before = costs.photos, costs.videos, stride = 1)

        fun histograms(items: Int) = pass(items, before = costs.photos + costs.videos, costs.histograms, ITEM_STRIDE)

        private fun pass(items: Int, before: Long, cost: Long, stride: Int) =
            Pass(items, bytes = 0, exactShare + before * scale, cost * scale, stride)
    }

    /** Measured in [bytes] when given and in files otherwise. */
    inner class Pass(
        private val items: Int,
        private val bytes: Long,
        private val start: Double,
        private val span: Double,
        private val stride: Int,
    ) {
        private val doneItems = AtomicInteger()
        private val doneBytes = AtomicLong()

        init {
            if (items > 0) emit(0)
        }

        fun onBytes(count: Long) {
            val now = doneBytes.addAndGet(count)
            if (now / BYTE_STRIDE != (now - count) / BYTE_STRIDE) emit(doneItems.get())
        }

        fun onItem() {
            val done = doneItems.incrementAndGet()
            if (done % stride == 0 || done == items) emit(done)
        }

        private fun emit(done: Int) {
            val share = if (bytes > 0) doneBytes.get().toDouble() / bytes else done.toDouble() / items
            val position = (start + span * share.coerceIn(0.0, 1.0)).toFloat().coerceAtMost(1f)
            onProgress(ScanProgress(ScanPhase.HASHING, done, items, position))
        }
    }

    private companion object {
        const val ITEM_STRIDE = 16
        const val BYTE_STRIDE = 16L * 1024 * 1024
        const val BYTES_PER_MS = 500_000L
    }
}
