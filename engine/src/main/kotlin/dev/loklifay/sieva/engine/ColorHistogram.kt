package dev.loklifay.sieva.engine

/** Coarse RGB histogram (4×4×4 = 64 bins) for the SIMILAR-tier colour gate. The perceptual hash is luma-only. */
object ColorHistogram {
    const val BINS_PER_CHANNEL = 4
    const val SIZE = BINS_PER_CHANNEL * BINS_PER_CHANNEL * BINS_PER_CHANNEL
    private const val QUANTIZATION = 256 / BINS_PER_CHANNEL

    fun binIndex(r: Int, g: Int, b: Int): Int {
        val rb = (r / QUANTIZATION).coerceIn(0, BINS_PER_CHANNEL - 1)
        val gb = (g / QUANTIZATION).coerceIn(0, BINS_PER_CHANNEL - 1)
        val bb = (b / QUANTIZATION).coerceIn(0, BINS_PER_CHANNEL - 1)
        return (rb * BINS_PER_CHANNEL + gb) * BINS_PER_CHANNEL + bb
    }

    /** Normalized-intersection distance in 0..1, 0 for identical distributions. Histograms are normalized first. */
    fun distance(a: IntArray, b: IntArray): Double {
        if (a.size != b.size) return 1.0
        val totalA = a.sumOf { it.toLong() }
        val totalB = b.sumOf { it.toLong() }
        if (totalA == 0L || totalB == 0L) return if (totalA == totalB) 0.0 else 1.0
        // Σ min(a/A, b/B) scaled by A·B stays exact in a Double for realistic counts.
        var scaled = 0.0
        for (i in a.indices) {
            scaled += minOf(a[i].toDouble() * totalB, b[i].toDouble() * totalA)
        }
        return 1.0 - scaled / (totalA.toDouble() * totalB)
    }
}
