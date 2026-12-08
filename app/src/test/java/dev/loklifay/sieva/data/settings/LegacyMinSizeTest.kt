package dev.loklifay.sieva.data.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LegacyMinSizeTest {

    @Test
    fun `every preset saved by name maps to its byte size`() {
        val expected = mapOf(
            "ANY" to 0L,
            "KB1" to 1_024L,
            "KB10" to 10_240L,
            "KB50" to 51_200L,
            "KB100" to 102_400L,
            "KB500" to 512_000L,
            "MB1" to 1_048_576L,
            "MB2" to 2_097_152L,
            "MB5" to 5_242_880L,
        )
        expected.forEach { (name, bytes) -> assertEquals(bytes, legacyMinSizeBytes(name), name) }
    }

    @Test
    fun `an unknown name falls back to nothing`() {
        assertNull(legacyMinSizeBytes("KB2"))
    }
}
