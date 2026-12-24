package dev.loklifay.sieva.data.media

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.SievaLog

/** Only photos and videos carry a location to redact. */
internal fun mayBeRedacted(item: MediaItem): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && item.kind != MediaKind.AUDIO

/** Null when the URI cannot be built. */
internal fun originalUriOrNull(item: MediaItem): Uri? {
    val uri = Uri.parse(item.uri)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !mayBeRedacted(item)) return uri
    return runCatching { MediaStore.setRequireOriginal(uri) }
        .onFailure { SievaLog.w("no original URI for $uri", it) }
        .getOrNull()
}

internal fun originalUri(item: MediaItem): Uri = originalUriOrNull(item) ?: Uri.parse(item.uri)
