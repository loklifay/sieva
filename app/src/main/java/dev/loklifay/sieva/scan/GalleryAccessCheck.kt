package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Keeps finished results within what the app can read now, such as after a partial grant is narrowed in Settings. */
class GalleryAccessCheck internal constructor(
    private val controller: ScanController,
    private val galleryIds: GalleryIds,
    private val host: ScanHost,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(controller: ScanController, galleryIds: GalleryIds, host: ScanHost) :
        this(controller, galleryIds, host, Dispatchers.IO)

    /** Returns the files that can no longer be read. A failed listing keeps all. */
    suspend fun dropInaccessible(): List<MediaItem> {
        val done = controller.state.value as? ScanState.Done ?: return emptyList()
        val shown = done.groups.flatMap { group -> group.items.map { it.media } } + done.skipped
        val gone = shown.groupBy { it.kind }.flatMap { (kind, items) ->
            val accessible = accessibleIds(kind) ?: return@flatMap emptyList()
            items.filter { it.id !in accessible }
        }
        if (gone.isNotEmpty()) {
            controller.removeDeleted(gone.mapTo(HashSet()) { it.id })
            SievaLog.d("${gone.size} files no longer accessible, dropped from the results")
        }
        return gone
    }

    /** Null when the gallery could not be listed. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun accessibleIds(kind: MediaKind): Set<Long>? {
        if (host.galleryAccess(kind) == GalleryAccess.NONE) return emptySet()
        return try {
            withContext(io) { galleryIds.existingIds(kind) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be listed, results kept", e)
            null
        }
    }
}
