package dev.loklifay.sieva.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import dev.loklifay.sieva.engine.model.GalleryImage

/**
 * A `content://` URI alone is the memory-cache key, so an edited file would show a stale bitmap.
 * The key adds modification time and size.
 */
internal fun GalleryImage.cacheVersion(): String = "$dateModifiedSeconds:$sizeBytes"

fun galleryImageRequestBuilder(context: Context, image: GalleryImage): ImageRequest.Builder =
    ImageRequest.Builder(context).data(image.uri).memoryCacheKeyExtra("v", image.cacheVersion())

@Composable
fun rememberGalleryImageRequest(image: GalleryImage): ImageRequest {
    val context = LocalContext.current
    return remember(context, image.uri, image.dateModifiedSeconds, image.sizeBytes) {
        galleryImageRequestBuilder(context, image).build()
    }
}
