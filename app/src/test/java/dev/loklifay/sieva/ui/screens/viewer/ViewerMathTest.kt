package dev.loklifay.sieva.ui.screens.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ViewerMathTest {
    private val grid = 20
    private val window = 3

    @Test
    fun `flat grids align to zero`() {
        val flat = IntArray(grid * grid) { 100 }
        assertEquals(IntOffset.Zero, bestAlignment(flat, flat.copyOf(), grid, window))
    }

    @Test
    fun `periodic grids prefer the smallest shift among equal scores`() {
        val stripes = IntArray(grid * grid) { i -> if ((i % grid) % 2 == 0) 0 else 255 }
        assertEquals(IntOffset.Zero, bestAlignment(stripes, stripes.copyOf(), grid, window))
    }

    @Test
    fun `a shifted pattern is found`() {
        val a = IntArray(grid * grid) { i -> if (i % grid == 9) 255 else 0 }
        val b = IntArray(grid * grid) { i -> if (i % grid == 11) 255 else 0 }
        assertEquals(IntOffset(2, 0), bestAlignment(a, b, grid, window))
    }

    @Test
    fun `pan is clamped to the scaled overflow`() {
        assertEquals(Offset(100f, -50f), clampPan(Offset(500f, -500f), 2f, 200f, 100f))
        assertEquals(Offset.Zero, clampPan(Offset(10f, 10f), 1f, 200f, 100f))
    }
}
