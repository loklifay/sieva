package dev.loklifay.sieva.data.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DisplayedSizeTest {
    @Test
    fun `quarter turns swap the dimensions`() {
        assertEquals(300 to 400, displayedSize(400, 300, 90))
        assertEquals(300 to 400, displayedSize(400, 300, 270))
    }

    @Test
    fun `upright and half turn keep the dimensions`() {
        assertEquals(400 to 300, displayedSize(400, 300, 0))
        assertEquals(400 to 300, displayedSize(400, 300, 180))
    }
}
