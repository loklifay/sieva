package dev.loklifay.sieva.ui.screens.viewer

import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.ui.components.cacheVersion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class GalleryImageVersionTest {
    private val image = GalleryImage(1, "content://m/1", "a.jpg", 100, 10, 10, 1_700_000_000, null)

    @Test
    fun `cache version combines modification time and size`() {
        assertEquals("1700000000:100", image.cacheVersion())
        assertNotEquals(image.cacheVersion(), image.copy(dateModifiedSeconds = 1_700_000_001).cacheVersion())
        assertNotEquals(image.cacheVersion(), image.copy(sizeBytes = 101).cacheVersion())
    }
}
