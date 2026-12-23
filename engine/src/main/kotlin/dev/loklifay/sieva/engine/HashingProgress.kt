package dev.loklifay.sieva.engine

import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.engine.model.ScanProgress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The reading passes follow one another in the hashing phase, each as long as its expected cost. */
internal class HashingProgress(
    exactBytes: Long,
    photos: Int,
    videos: Int,
    private val onProgress: (ScanProgress) -> Unit,
) {
    private val exactCost = exactBytes / BYTES_PER_MS
    private val photoCost = photos * PHOTO_MS
    private val videoCost = videos * VIDEO_MS
    private val totalCost = (exactCost + photoCost + videoCost).coerceAtLeast(1)

    fun exact(items: Int, bytes: Long) = Pass(items, bytes, 0, exactCost, ITEM_STRIDE)

    fun photos(items: Int) = Pass(items, 0, exactCost, photoCost, ITEM_STRIDE)

    fun videos(items: Int) = Pass(items, 0, exactCost + photoCost, videoCost, 1)

    /** Measured in [bytes] when given and in files otherwise. */
    inner class Pass(
        private val items: Int,
        private val bytes: Long,
        private val before: Long,
        private val cost: Long,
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
            val share = if (bytes > 0) doneBytes.get().toFloat() / bytes else done.toFloat() / items
            val position = (before + cost * share.coerceIn(0f, 1f)) / totalCost
            onProgress(ScanProgress(ScanPhase.HASHING, done, items, position))
        }
    }

    private companion object {
        const val ITEM_STRIDE = 16
        const val BYTE_STRIDE = 16L * 1024 * 1024

        // Rough costs on a phone, used only to scale the bar.
        const val BYTES_PER_MS = 500_000L
        const val PHOTO_MS = 20L
        const val VIDEO_MS = 1_500L
    }
}
