package dev.loklifay.sieva.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

enum class GalleryAccess { FULL, PARTIAL, NONE }

/** The gallery-read permissions this OS version needs, and what access is currently granted. */
object GalleryPermission {

    fun required(): Array<String> {
        val base = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> listOf(
                Manifest.permission.READ_MEDIA_IMAGES,
            )
            // Deleting another app's photo before scoped storage needs the write grant, in the same group as read.
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> listOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )
            else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        // ACCESS_MEDIA_LOCATION lets hashing read the un-redacted original. Without it the redacted bytes are hashed.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (base + Manifest.permission.ACCESS_MEDIA_LOCATION).toTypedArray()
        } else {
            base.toTypedArray()
        }
    }

    /** The permission deleting still needs before it can run, or null. Only before scoped storage. */
    fun missingForDelete(context: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return null
        val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
        val granted = ContextCompat.checkSelfPermission(context, write) == PackageManager.PERMISSION_GRANTED
        return write.takeUnless { granted }
    }

    fun access(context: Context): GalleryAccess {
        val granted = { permission: String ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> when {
                granted(Manifest.permission.READ_MEDIA_IMAGES) -> GalleryAccess.FULL
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> GalleryAccess.PARTIAL
                else -> GalleryAccess.NONE
            }
            granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> GalleryAccess.FULL
            else -> GalleryAccess.NONE
        }
    }
}
