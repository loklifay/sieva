package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ScanServiceDoneTextTest {
    private val resources = RuntimeEnvironment.getApplication().resources

    private fun image(id: Long) = GalleryImage(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = "img$id.jpg",
        sizeBytes = 1_000L,
        width = 100,
        height = 100,
        dateModifiedSeconds = 0L,
        bucketName = null,
    )

    private val pair = DuplicateGroup(
        id = 1,
        images = listOf(DuplicateImage(image(1), isBest = true), DuplicateImage(image(2), isBest = false)),
        matchKind = MatchKind.EXACT,
        similarityPercent = 100,
    )

    @Test
    fun `nothing found and nothing skipped says none`() {
        assertEquals("No duplicates found", ScanService.doneText(resources, emptyList(), emptyList()))
    }

    @Test
    fun `nothing found with unread files names them`() {
        assertEquals(
            "No duplicates found · 3 files couldn't be read",
            ScanService.doneText(resources, emptyList(), listOf(image(7), image(8), image(9))),
        )
    }

    @Test
    fun `found groups with an unread file names both`() {
        assertEquals(
            "1 group · 1 duplicate · 1 file couldn't be read",
            ScanService.doneText(resources, listOf(pair), listOf(image(7))),
        )
    }
}
