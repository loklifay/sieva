package dev.loklifay.sieva.ui.screens.scan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MinSizePickerTest {

    @Test
    fun `whole megabytes show as megabytes, the rest as kilobytes`() {
        assertEquals(WheelSize(1, SizeUnit.KB), wheelSizeOf(1_000, SizeUnit.MB))
        assertEquals(WheelSize(300, SizeUnit.KB), wheelSizeOf(300_000, SizeUnit.KB))
        assertEquals(WheelSize(5, SizeUnit.MB), wheelSizeOf(5_000_000, SizeUnit.KB))
        assertEquals(WheelSize(1, SizeUnit.MB), wheelSizeOf(1_000_000, SizeUnit.KB))
        assertEquals(WheelSize(1_500, SizeUnit.KB), wheelSizeOf(1_500_000, SizeUnit.MB))
    }

    @Test
    fun `units are decimal, as the file sizes the app shows`() {
        assertEquals(1_000L, SizeUnit.KB.bytes)
        assertEquals(1_000_000L, SizeUnit.MB.bytes)
    }

    @Test
    fun `zero keeps the unit the user last had`() {
        assertEquals(WheelSize(0, SizeUnit.MB), wheelSizeOf(0, SizeUnit.MB))
        assertEquals(WheelSize(0, SizeUnit.KB), wheelSizeOf(0, SizeUnit.KB))
    }

    @Test
    fun `a wheel size round-trips through bytes`() {
        listOf(0L, 1L, 75L, 100L, 9_999L).forEach { number ->
            SizeUnit.entries.forEach { unit ->
                val size = WheelSize(number, unit)
                assertEquals(size.bytes, wheelSizeOf(size.bytes, unit).bytes)
            }
        }
    }

    @Test
    fun `a typed number joins the presets in order, a preset is not doubled`() {
        assertEquals(listOf(0L, 1L, 2L, 3L, 5L, 10L, 15L, 20L, 25L, 50L, 75L, 100L), wheelNumbers(25))
        assertEquals(listOf(0L, 1L, 2L, 3L, 5L, 10L, 15L, 20L, 25L, 50L, 75L, 100L, 300L), wheelNumbers(300))
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L, 5L, 10L, 15L, 20L, 25L, 50L, 75L, 100L), wheelNumbers(4))
    }

    @Test
    fun `the field takes up to four digits and nothing else`() {
        assertTrue(isTypedSize(""))
        assertTrue(isTypedSize("9999"))
        assertFalse(isTypedSize("12345"))
        assertFalse(isTypedSize("1,5"))
        assertFalse(isTypedSize("-1"))
    }
}
