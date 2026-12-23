package dev.loklifay.sieva.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.loklifay.sieva.engine.model.MediaKind

enum class GalleryAccess { FULL, PARTIAL, NONE }

/** The gallery-read permissions this OS version needs, and what access is currently granted. */
object GalleryPermission {

    fun required(kinds: Set<MediaKind>): Array<String> {
        val sdk = Build.VERSION.SDK_INT
        val permissions = LinkedHashSet<String>()
        val visual = kinds.any { it != MediaKind.AUDIO }
        when {
            sdk >= Build.VERSION_CODES.TIRAMISU -> {
                kinds.mapTo(permissions, ::readPermission)
                if (visual && sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    permissions += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                }
            }
            else -> {
                permissions += Manifest.permission.READ_EXTERNAL_STORAGE
                // Deleting another app's file before scoped storage needs the write grant, in the same group as read.
                if (sdk < Build.VERSION_CODES.Q) permissions += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }
        // Without ACCESS_MEDIA_LOCATION the redacted bytes are hashed instead of the original.
        if (visual && sdk >= Build.VERSION_CODES.Q) permissions += Manifest.permission.ACCESS_MEDIA_LOCATION
        return permissions.toTypedArray()
    }

    /** The permission deleting still needs before it can run, or null. Only before scoped storage. */
    fun missingForDelete(context: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return null
        return Manifest.permission.WRITE_EXTERNAL_STORAGE.takeUnless { context.granted(it) }
    }

    fun access(context: Context, kind: MediaKind): GalleryAccess {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val granted = context.granted(Manifest.permission.READ_EXTERNAL_STORAGE)
            return if (granted) GalleryAccess.FULL else GalleryAccess.NONE
        }
        return when {
            context.granted(readPermission(kind)) -> GalleryAccess.FULL
            kind != MediaKind.AUDIO && context.hasSelection() -> GalleryAccess.PARTIAL
            else -> GalleryAccess.NONE
        }
    }

    // A full grant for photos also reports USER_SELECTED as granted, without a single video selected.
    private fun Context.hasSelection(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) &&
            !granted(Manifest.permission.READ_MEDIA_IMAGES) &&
            !granted(Manifest.permission.READ_MEDIA_VIDEO)

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun readPermission(kind: MediaKind): String = when (kind) {
        MediaKind.PHOTO -> Manifest.permission.READ_MEDIA_IMAGES
        MediaKind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO
        MediaKind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
    }

    private fun Context.granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
