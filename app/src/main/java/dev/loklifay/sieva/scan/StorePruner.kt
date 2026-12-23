package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.DuplicateExclusions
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
    /** Also reconciles the corrections. Trashed files count as present. */
    suspend fun prune(kind: MediaKind) {
        val rules = rulesOf(kind)
        if (rules == null) {
            val ids = listed(kind, galleryIds::existingIds) ?: return
            if (ids.isNotEmpty()) caches.of(kind).retainOnly(ids)
            return
        }
        val current = listed(kind, galleryIds::existingItems) ?: return
        if (current.isEmpty()) return
        caches.of(kind).retainOnly(current.keys)
        rules.reconcile(current)
    }

    /** Queries nothing when there are no corrections. */
    suspend fun reconcileRules(kind: MediaKind) {
        val rules = rulesOf(kind) ?: return
        val current = listed(kind, galleryIds::existingItems) ?: return
        if (current.isNotEmpty()) rules.reconcile(current)
    }

    /** Null when there are no corrections to reconcile. */
    private fun rulesOf(kind: MediaKind): DuplicateExclusions? {
        val store = exclusions.of(kind) ?: return null
        store.ensureLoaded()
        return store.takeIf { it.hasRules }
    }

    /**
     * Null when the listing failed or may be partial.
     * Access is checked again afterwards because it can narrow during the query.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T : Any> listed(kind: MediaKind, list: suspend (MediaKind) -> T): T? {
        if (host.galleryAccess(kind) != GalleryAccess.FULL) return null
        val current = try {
            list(kind)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be listed, stores left as they are", e)
            return null
        }
        return current.takeIf { host.galleryAccess(kind) == GalleryAccess.FULL }
    }
}
