package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.GalleryAccess
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException

internal class StorePruner(
    private val caches: ScanCaches,
    private val exclusions: ExclusionStores,
    private val galleryIds: GalleryIds,
    private val host: ScanHost,
) {
    /** Trashed files count as present. Needs a full listing: partial access hides files. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun prune(kind: MediaKind) {
        if (host.galleryAccess(kind) != GalleryAccess.FULL) return
        val current = try {
            galleryIds.existingItems(kind)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be listed, nothing pruned", e)
            return
        }
        if (current.isEmpty()) return
        caches.of(kind).retainOnly(current.keys)
        exclusions.of(kind)?.reconcile(current)
    }
}
