package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Limits finished results to files that are still readable, unedited and out of the trash. */
class GalleryAccessCheck internal constructor(
    private val controller: ScanController,
    private val currentFiles: CurrentFiles,
    private val host: ScanHost,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(controller: ScanController, currentFiles: CurrentFiles, host: ScanHost) :
        this(controller, currentFiles, host, Dispatchers.IO)

    /**
     * Returns the dropped files, also when newer results came up meanwhile: their cached decodes are outdated too.
     * A renamed file stays. A failed query keeps all.
     */
    suspend fun dropInaccessible(): List<MediaItem> {
        val done = controller.state.value as? ScanState.Done ?: return emptyList()
        val shown = done.groups.flatMap { group -> group.items.map { it.media } } + done.skipped
        val gone = shown.groupBy { it.kind }.flatMap { (kind, items) ->
            val current = fingerprints(kind, items) ?: return@flatMap emptyList()
            items.filterNot { current[it.id]?.sameContent(MediaFingerprint.of(it)) == true }
        }
        if (gone.isNotEmpty()) {
            controller.removeStale(gone.mapTo(HashSet()) { it.id }, done.run)
            SievaLog.d("${gone.size} shown files are gone, changed or out of reach")
        }
        return gone
    }

    /** Null when the gallery could not be queried. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun fingerprints(kind: MediaKind, items: List<MediaItem>): Map<Long, MediaFingerprint>? {
        if (host.galleryAccess(kind) == GalleryAccess.NONE) return emptyMap()
        return try {
            withContext(io) { currentFiles.fingerprints(kind, items.map { it.id }) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be queried, results kept", e)
            null
        }
    }
}
