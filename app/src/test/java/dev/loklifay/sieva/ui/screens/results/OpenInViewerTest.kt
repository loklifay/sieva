package dev.loklifay.sieva.ui.screens.results

import android.app.Activity
import dev.loklifay.sieva.engine.model.GalleryImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
class OpenInViewerTest {
    private val image = GalleryImage(
        id = 1L,
        uri = "content://media/external/images/media/1",
        displayName = "broken.heic",
        sizeBytes = 1_000L,
        width = 100,
        height = 100,
        dateModifiedSeconds = 0L,
        bucketName = null,
    )

    @Test
    fun `without an image viewer the tap explains itself`() {
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        assertFalse(openInViewer(activity, image))
        assertEquals("No app can open this file", ShadowToast.getTextOfLatestToast())
    }
}
