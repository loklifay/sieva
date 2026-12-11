package dev.loklifay.sieva.engine.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AlbumSelectionTest {

    @Test
    fun `all mode allows everything and is inactive`() {
        val all = AlbumSelection()
        assertTrue(all.allows("Camera"))
        assertTrue(all.allows(null))
        assertFalse(all.isActive)
    }

    @Test
    fun `include allows only the chosen buckets`() {
        val selection = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf("Camera"))
        assertTrue(selection.allows("Camera"))
        assertFalse(selection.allows("Screenshots"))
        assertFalse(selection.allows(null))
        assertTrue(selection.isActive)
    }

    @Test
    fun `exclude allows everything but the chosen buckets`() {
        val selection = AlbumSelection(AlbumSelection.Mode.EXCLUDE, setOf("Screenshots"))
        assertFalse(selection.allows("Screenshots"))
        assertTrue(selection.allows("Camera"))
        assertTrue(selection.allows(null))
    }

    @Test
    fun `an empty include or exclude set is inactive`() {
        assertFalse(AlbumSelection(AlbumSelection.Mode.INCLUDE, emptySet()).isActive)
        assertFalse(AlbumSelection(AlbumSelection.Mode.EXCLUDE, emptySet()).isActive)
    }

    @Test
    fun `toggling a bucket from all switches to include`() {
        val toggled = AlbumSelection().toggled("Camera")
        assertEquals(AlbumSelection.Mode.INCLUDE, toggled.mode)
        assertEquals(setOf("Camera"), toggled.buckets)
    }

    @Test
    fun `toggling an already chosen bucket removes it`() {
        val selection = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf("Camera", "Trips"))
        assertEquals(setOf("Trips"), selection.toggled("Camera").buckets)
    }

    @Test
    fun `switching to all mode drops the chosen buckets`() {
        val selection = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf("Camera"))
        val reset = selection.withMode(AlbumSelection.Mode.ALL)
        assertTrue(reset.buckets.isEmpty())
        assertFalse(reset.isActive)
    }

    @Test
    fun `missing buckets are the chosen ones absent from the gallery, sorted`() {
        val selection = AlbumSelection(AlbumSelection.Mode.INCLUDE, setOf("Trips", "Camera", "Old", "Archive"))
        assertEquals(listOf("Archive", "Old", "Trips"), selection.missingFrom(listOf("Camera", "Screenshots")))
        assertEquals(emptyList<String>(), selection.missingFrom(listOf("Archive", "Camera", "Old", "Trips")))
        assertEquals(listOf("Archive", "Camera", "Old", "Trips"), selection.missingFrom(emptyList()))
        assertEquals(emptyList<String>(), AlbumSelection().missingFrom(emptyList()))
    }

    @Test
    fun `an empty include or exclude set allows the whole gallery`() {
        for (mode in listOf(AlbumSelection.Mode.INCLUDE, AlbumSelection.Mode.EXCLUDE)) {
            val selection = AlbumSelection(mode, emptySet())
            assertTrue(selection.allows("Camera"), "$mode")
            assertTrue(selection.allows(null), "$mode")
        }
    }
}
