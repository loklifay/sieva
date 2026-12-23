package dev.loklifay.sieva.data.media

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind

/** Only photos and videos carry a location to redact. */
internal fun originalUri(item: MediaItem): Uri {
    val uri = Uri.parse(item.uri)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || item.kind == MediaKind.AUDIO) return uri
    return runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
}
