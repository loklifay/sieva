package dev.loklifay.sieva.engine

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Similarity of a SIMILAR group, shared by the scanner and by edits of a finished result. */
internal object Similarity {
    private const val PERCENT = 100
    private const val CANCEL_STRIDE = 32

    /** The most bits two hashes may differ by at [threshold] percent. */
    fun maxDistance(threshold: Int): Int = PerceptualHash.BIT_COUNT * (PERCENT - threshold) / PERCENT

    private fun percentAt(distance: Int): Int = PERCENT - distance * PERCENT / PerceptualHash.BIT_COUNT

    fun percent(hashes: List<PerceptualHash>, context: CoroutineContext = EmptyCoroutineContext): Int =
        percentAt(worstDistance(hashes, context))

    /** Measured on the farthest pair. A pair without enough common frames is left out, null when none is left. */
    fun percentOfFrames(
        signatures: List<FrameSignature>,
        context: CoroutineContext = EmptyCoroutineContext,
    ): Int? {
        var worst: Int? = null
        for (a in signatures.indices) {
            context.ensureActive()
            for (b in a + 1 until signatures.size) {
                val distance = signatures[a].distanceTo(signatures[b]) ?: continue
                worst = maxOf(worst ?: 0, distance)
            }
        }
        return worst?.let(::percentAt)
    }

    /**
     * Farthest pair among the members, not from the representative: members 20 bits from it can be 40 apart.
     * A cancelled [context] stops the pair loop.
     */
    fun worstDistance(hashes: List<PerceptualHash>, context: CoroutineContext = EmptyCoroutineContext): Int {
        val distinct = hashes.distinct()
        if (distinct.size < 2) return 0
        val pivot = distinct[0]
        var farthest = 0
        var second = 0
        for (index in 1 until distinct.size) {
            val distance = pivot.distanceTo(distinct[index])
            if (distance > farthest) {
                second = farthest
                farthest = distance
            } else if (distance > second) {
                second = distance
            }
        }
        // d(a, b) <= d(a, pivot) + d(pivot, b), so no pair exceeds the two largest pivot distances combined.
        val ceiling = minOf(PerceptualHash.BIT_COUNT, farthest + second)
        var worst = farthest
        if (worst == ceiling) return worst
        for (a in 1 until distinct.size) {
            if (a % CANCEL_STRIDE == 0) context.ensureActive()
            for (b in a + 1 until distinct.size) {
                val distance = distinct[a].distanceTo(distinct[b])
                if (distance > worst) {
                    worst = distance
                    if (worst == ceiling) return worst
                }
            }
        }
        return worst
    }
}
