package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.engine.model.GalleryImage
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

    /** Drops the images the app can no longer read from the results and returns them. A failed listing keeps all. */
    suspend fun dropInaccessible(): List<GalleryImage> {
        val done = controller.state.value as? ScanState.Done ?: return emptyList()
        val shown = done.groups.flatMap { group -> group.images.map { it.image } } + done.skipped
        if (shown.isEmpty()) return emptyList()
        val accessible = accessibleIds() ?: return emptyList()
        val gone = shown.filter { it.id !in accessible }
        if (gone.isNotEmpty()) {
            controller.removeDeleted(gone.mapTo(HashSet()) { it.id })
            SievaLog.d("${gone.size} images no longer accessible, dropped from the results")
        }
        return gone
    }

    /** The ids the app can read now, or null when the gallery could not be listed. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun accessibleIds(): Set<Long>? {
        if (host.galleryAccess() == GalleryAccess.NONE) return emptySet()
        return try {
            withContext(io) { galleryIds.existingIds() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be listed, results kept", e)
            null
        }
    }
}
