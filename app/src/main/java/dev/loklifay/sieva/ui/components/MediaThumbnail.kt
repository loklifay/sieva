package dev.loklifay.sieva.ui.components

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.asImage
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import com.composables.icons.lucide.R as LucideR
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.ui.theme.sieva
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

@StringRes
fun MediaKind.labelRes(): Int = when (this) {
    MediaKind.PHOTO -> R.string.kind_photos
    MediaKind.VIDEO -> R.string.kind_videos
    MediaKind.AUDIO -> R.string.kind_audio
}

fun MediaKind.iconRes(): Int = when (this) {
    MediaKind.PHOTO -> LucideR.drawable.lucide_ic_image
    MediaKind.VIDEO -> LucideR.drawable.lucide_ic_film
    MediaKind.AUDIO -> LucideR.drawable.lucide_ic_music
}

/** The photo, a video frame or a track cover. Falls back to the glyph of the kind. */
@Composable
fun MediaThumbnail(
    item: MediaItem,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    glyphSize: Dp = 28.dp,
    glyphTint: Color = MaterialTheme.sieva.textMuted,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (item.kind != MediaKind.PHOTO) {
            Icon(
                painterResource(item.kind.iconRes()),
                contentDescription = null,
                tint = glyphTint,
                modifier = Modifier.size(glyphSize),
            )
        }
        AsyncImage(
            model = rememberGalleryImageRequest(item),
            contentDescription = item.displayName,
            contentScale = contentScale,
            modifier = Modifier.matchParentSize(),
        )
    }
}

/** The system's thumbnail of a video or track, which the image decoders cannot read. */
internal class ThumbnailFetcher(
    private val context: Context,
    private val item: MediaItem,
    private val options: Options,
) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val uri = Uri.parse(item.uri)
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val width = options.size.width.pxOrElse { FALLBACK_SIDE }
            val height = options.size.height.pxOrElse { FALLBACK_SIDE }
            context.contentResolver.loadThumbnail(uri, Size(width, height), null)
        } else {
            legacyThumbnail()
        }
        ImageFetchResult(bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    @Suppress("DEPRECATION")
    private fun legacyThumbnail() = when (item.kind) {
        MediaKind.VIDEO -> MediaStore.Video.Thumbnails.getThumbnail(
            context.contentResolver,
            item.id,
            MediaStore.Video.Thumbnails.MINI_KIND,
            null,
        )
        else -> null
    } ?: throw IOException("no thumbnail for ${item.displayName}")

    class Factory(private val item: MediaItem) : Fetcher.Factory<coil3.Uri> {
        override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher =
            ThumbnailFetcher(options.context, item, options)
    }

    private companion object {
        const val FALLBACK_SIDE = 512
    }
}
