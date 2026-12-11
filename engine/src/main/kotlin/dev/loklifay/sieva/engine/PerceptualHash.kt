package dev.loklifay.sieva.engine

import kotlin.math.PI
import kotlin.math.cos

/** A 256-bit perceptual hash. Distance between two is the Hamming distance of their bits. */
class PerceptualHash(val bits: LongArray) {
    init {
        require(bits.size == WORDS) { "a perceptual hash is $BIT_COUNT bits ($WORDS longs), got ${bits.size}" }
    }

    fun distanceTo(other: PerceptualHash): Int {
        var distance = 0
        for (i in 0 until WORDS) {
            distance += java.lang.Long.bitCount(bits[i] xor other.bits[i])
        }
        return distance
    }

    override fun equals(other: Any?): Boolean = other is PerceptualHash && bits.contentEquals(other.bits)

    override fun hashCode(): Int = bits.contentHashCode()

    companion object {
        const val BIT_COUNT = 256
        const val WORDS = BIT_COUNT / 64
    }
}

/**
 * DCT hash: 32×32 luma, top-left 16×16 coefficients, one bit each by side of the median.
 * No orthonormal scaling. Only each coefficient's side of the median matters.
 */
object PerceptualHasher {
    const val INPUT_SIDE = 32
    const val HASH_SIDE = 16

    private const val WORD_SHIFT = 6
    private const val WORD_MASK = 63

    private val cosTable: Array<DoubleArray> = Array(HASH_SIDE) { k ->
        DoubleArray(INPUT_SIDE) { n -> cos(PI * (2 * n + 1) * k / (2.0 * INPUT_SIDE)) }
    }

    /** [luma] is row-major 32×32 luminance on any consistent scale. */
    fun hash(luma: FloatArray): PerceptualHash {
        require(luma.size == INPUT_SIDE * INPUT_SIDE) {
            "expected a ${INPUT_SIDE}×$INPUT_SIDE grid (${INPUT_SIDE * INPUT_SIDE} values), got ${luma.size}"
        }

        // Separable DCT-II over the kept low frequencies. Changing the summation order breaks cached hashes.
        val rows = DoubleArray(INPUT_SIDE * HASH_SIDE)
        for (r in 0 until INPUT_SIDE) {
            val base = r * INPUT_SIDE
            for (k in 0 until HASH_SIDE) {
                val ck = cosTable[k]
                var sum = 0.0
                for (n in 0 until INPUT_SIDE) sum += luma[base + n] * ck[n]
                rows[r * HASH_SIDE + k] = sum
            }
        }
        val block = DoubleArray(PerceptualHash.BIT_COUNT)
        for (c in 0 until HASH_SIDE) {
            for (k in 0 until HASH_SIDE) {
                val ck = cosTable[k]
                var sum = 0.0
                for (n in 0 until INPUT_SIDE) sum += rows[n * HASH_SIDE + c] * ck[n]
                block[k * HASH_SIDE + c] = sum
            }
        }
        val median = median(block)

        val bits = LongArray(PerceptualHash.WORDS)
        for (b in 0 until PerceptualHash.BIT_COUNT) {
            if (block[b] > median) {
                bits[b ushr WORD_SHIFT] = bits[b ushr WORD_SHIFT] or (1L shl (b and WORD_MASK))
            }
        }
        return PerceptualHash(bits)
    }

    private fun median(values: DoubleArray): Double {
        val sorted = values.copyOf().apply { sort() }
        val middle = sorted.size / 2
        // Even count: average of the two central values.
        return (sorted[middle - 1] + sorted[middle]) / 2.0
    }
}
