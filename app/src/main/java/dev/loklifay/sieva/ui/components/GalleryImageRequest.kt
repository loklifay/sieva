package dev.loklifay.sieva.ui.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.ImageLoader
import coil3.request.ImageRequest
import dev.loklifay.sieva.engine.model.GalleryImage

/**
 * A `content://` URI alone is the memory-cache key, so an edited file would show a stale bitmap.
 * The key adds modification time and size.
 */
internal fun GalleryImage.cacheVersion(): String = "$dateModifiedSeconds:$sizeBytes"

fun galleryImageRequestBuilder(context: Context, image: GalleryImage): ImageRequest.Builder =
    ImageRequest.Builder(context).data(image.uri).memoryCacheKeyExtra("v", image.cacheVersion())

/**
 * Drops every memory-cached decode of [images], at any size or version. Content URIs never reach the disk cache:
 * only Coil's network fetcher writes it.
 */
fun ImageLoader.evictGalleryImages(images: Collection<GalleryImage>) {
    val cache = memoryCache ?: return
    val uris = images.mapTo(HashSet()) { it.uri }
    if (uris.isEmpty()) return
    cache.keys.filter { it.key in uris }.forEach(cache::remove)
}

@Composable
fun rememberGalleryImageRequest(image: GalleryImage): ImageRequest {
    val context = LocalContext.current
    return remember(context, image.uri, image.cacheVersion()) {
        galleryImageRequestBuilder(context, image).build()
    }
}
