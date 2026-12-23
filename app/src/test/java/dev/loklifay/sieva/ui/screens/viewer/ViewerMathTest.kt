package dev.loklifay.sieva.ui.screens.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.concurrent.CancellationException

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

    @Test
    fun `a photo keeps its identity when an earlier one is removed`() {
        assertEquals(1, remapIndex(id = 30, previousIndex = 2, ids = listOf(10L, 30L, 40L)))
    }

    @Test
    fun `a removed photo is replaced by the one that slid into its position`() {
        assertEquals(1, remapIndex(id = 20, previousIndex = 1, ids = listOf(10L, 30L, 40L)))
    }

    @Test
    fun `a removed last photo falls back to the new last position`() {
        assertEquals(1, remapIndex(id = 30, previousIndex = 2, ids = listOf(10L, 20L)))
    }

    @Test
    fun `pages cycle through the copies in both directions`() {
        assertEquals(listOf(2, 0, 1, 2, 0), (49_999..50_003).map { copyIndex(it, shift = -50_000, count = 3) })
    }

    @Test
    fun `an item inside the viewport needs no scroll`() {
        assertEquals(0, revealDistance(start = 0, end = 68, viewportStart = 0, viewportEnd = 68))
    }

    @Test
    fun `an item cut off at either edge is scrolled by the hidden part`() {
        assertEquals(-20, revealDistance(start = -20, end = 48, viewportStart = 0, viewportEnd = 300))
        assertEquals(14, revealDistance(start = 246, end = 314, viewportStart = 0, viewportEnd = 300))
    }

    @Test
    fun `equal scores away from zero prefer the smaller shift`() {
        val a = IntArray(grid * grid) { i -> if (i % grid == 9) 255 else 0 }
        val b = IntArray(grid * grid) { i -> if (i % grid == 7 || i % grid == 10) 255 else 0 }
        assertEquals(IntOffset(1, 0), bestAlignment(a, b, grid, window))
    }

    @Test
    fun `equal grids are not searched`() {
        val flat = IntArray(grid * grid) { 100 }
        bestAlignment(flat, flat.copyOf(), grid, window) { error("searched") }
    }

    @Test
    fun `a cancelled search stops at the next row of shifts`() {
        val a = IntArray(grid * grid) { it % 7 }
        val b = IntArray(grid * grid) { it % 5 }
        var rows = 0
        assertThrows(CancellationException::class.java) {
            bestAlignment(a, b, grid, window) { if (++rows == 2) throw CancellationException() }
        }
        assertEquals(2, rows)
    }
}
