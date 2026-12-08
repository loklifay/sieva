package dev.loklifay.sieva.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.math.sin

class PerceptualHashTest {

    private val side = PerceptualHasher.INPUT_SIDE

    private fun hex(hash: PerceptualHash): String =
        hash.bits.joinToString("") { java.lang.Long.toUnsignedString(it, 16).padStart(16, '0') }

    private fun noiseGrid(seed: Int): FloatArray {
        var state = seed
        return FloatArray(side * side) {
            state = state * 1_103_515_245 + 12_345
            ((state ushr 16) and 0xFF).toFloat()
        }
    }

    private fun waveGrid(): FloatArray = FloatArray(side * side) {
        val x = it % side
        val y = it / side
        (128 + 60 * sin(x * 0.4) + 50 * sin(y * 0.7 + x * 0.1)).toFloat()
    }

    private fun gradientGrid(): FloatArray = FloatArray(side * side) { (it % side) * 8f }

    // Pinned values: persisted hashes must keep matching fresh ones.
    @Test
    fun `hash bits are stable for fixed inputs`() {
        assertEquals(
            "1c2f8ed53e82f7ef129d17cf7ae24a032ea8af1c841770b1360224f3b2ce65c6",
            hex(PerceptualHasher.hash(noiseGrid(1))),
        )
        assertEquals(
            "b6627972fa69306f0c1ee98625b9af1b4ba1021b8b7f36d5e22e875aad4e0419",
            hex(PerceptualHasher.hash(noiseGrid(2))),
        )
        assertEquals(
            "0aa9000302a9554baaa900032aa900035556fffc5556fffc5556fffc5556fffc",
            hex(PerceptualHasher.hash(waveGrid())),
        )
        assertEquals(
            "512cbb3e4c234441bbbe44414441bb8ebbbe4041bbbebbbebbbe44414203bbbe",
            hex(PerceptualHasher.hash(gradientGrid())),
        )
    }
}
