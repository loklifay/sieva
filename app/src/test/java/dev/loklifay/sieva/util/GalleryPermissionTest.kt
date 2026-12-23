package dev.loklifay.sieva.util

import android.Manifest.permission.ACCESS_MEDIA_LOCATION
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_AUDIO
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import dev.loklifay.sieva.engine.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GalleryPermissionTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun access() = MediaKind.entries.map { GalleryPermission.access(app, it) }

    private fun required(vararg kinds: MediaKind) = GalleryPermission.required(kinds.toSet()).toSet()

    @Test
    @Config(sdk = [34])
    fun `each kind asks for its own permission`() {
        assertEquals(
            setOf(READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED, ACCESS_MEDIA_LOCATION),
            required(MediaKind.VIDEO),
        )
        assertEquals(setOf(READ_MEDIA_AUDIO), required(MediaKind.AUDIO))
    }

    @Test
    @Config(sdk = [34])
    fun `full access to photos is not a selection of videos`() {
        shadowOf(app).grantPermissions(READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(listOf(GalleryAccess.FULL, GalleryAccess.NONE, GalleryAccess.NONE), access())
    }

    @Test
    @Config(sdk = [34])
    fun `a selection covers photos and videos but not audio`() {
        shadowOf(app).grantPermissions(READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(listOf(GalleryAccess.PARTIAL, GalleryAccess.PARTIAL, GalleryAccess.NONE), access())
    }

    @Test
    @Config(sdk = [30])
    fun `one storage permission covers everything below Android 13`() {
        assertEquals(setOf(READ_EXTERNAL_STORAGE), required(MediaKind.AUDIO))
        shadowOf(app).grantPermissions(READ_EXTERNAL_STORAGE)
        assertEquals(List(3) { GalleryAccess.FULL }, access())
    }
}
