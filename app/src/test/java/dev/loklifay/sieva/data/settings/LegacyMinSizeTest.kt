package dev.loklifay.sieva.data.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LegacyMinSizeTest {

    @Test
    fun `every preset saved by name maps to its decimal byte size`() {
        val expected = mapOf(
            "ANY" to 0L,
            "KB1" to 1_000L,
            "KB10" to 10_000L,
            "KB50" to 50_000L,
            "KB100" to 100_000L,
            "KB500" to 500_000L,
            "MB1" to 1_000_000L,
            "MB2" to 2_000_000L,
            "MB5" to 5_000_000L,
        )
        expected.forEach { (name, bytes) -> assertEquals(bytes, legacyMinSizeBytes(name), name) }
    }

    @Test
    fun `an unknown name falls back to nothing`() {
        assertNull(legacyMinSizeBytes("KB2"))
    }
}
