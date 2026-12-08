package dev.loklifay.sieva.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ColorHistogramTest {

    private fun histogram(vararg counts: Pair<Int, Int>): IntArray =
        IntArray(ColorHistogram.SIZE).also { bins -> counts.forEach { (bin, count) -> bins[bin] = count } }

    @Test
    fun `the same distribution at different totals is at distance zero`() {
        assertEquals(0.0, ColorHistogram.distance(histogram(0 to 1), histogram(0 to 2)))
        assertEquals(0.0, ColorHistogram.distance(histogram(0 to 1, 5 to 3), histogram(0 to 10, 5 to 30)))
    }

    @Test
    fun `different totals compare their shares, not their counts`() {
        // a = 50% / 50%, b = 75% / 25%: the shared mass is 50% + 25%.
        assertEquals(0.25, ColorHistogram.distance(histogram(0 to 2, 1 to 2), histogram(0 to 30, 1 to 10)), 1e-12)
    }

    @Test
    fun `equal totals keep the plain intersection over the total`() {
        val a = histogram(0 to 100, 1 to 56, 2 to 100)
        val b = histogram(0 to 50, 1 to 106, 3 to 100)
        assertEquals(1.0 - (50 + 56).toDouble() / 256, ColorHistogram.distance(a, b))
    }

    @Test
    fun `disjoint and empty histograms`() {
        assertEquals(1.0, ColorHistogram.distance(histogram(0 to 5), histogram(1 to 5)))
        assertEquals(0.0, ColorHistogram.distance(histogram(), histogram()))
        assertEquals(1.0, ColorHistogram.distance(histogram(), histogram(0 to 1)))
    }
}
