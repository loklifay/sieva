package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.util.GalleryAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class StorePrunerTest {
    @TempDir
    lateinit var dir: File

    private var access = GalleryAccess.FULL
    private var gallery: () -> List<MediaItem> = { emptyList() }
    private val queries = ArrayList<String>()

    private val host = object : ScanHost {
        override fun startService() = Unit

        override fun galleryAccess(kind: MediaKind): GalleryAccess = access

        override fun missingDeletePermission(): String? = null
    }

    private val galleryIds = object : GalleryIds {
        override suspend fun existingIds(kind: MediaKind): Set<Long> {
            queries += "ids"
            return gallery().mapTo(HashSet()) { it.id }
        }

        override suspend fun existingItems(kind: MediaKind): Map<Long, MediaFingerprint?> {
            queries += "items"
            return gallery().associate { it.id to MediaFingerprint.of(it) }
        }
    }

    private val caches by lazy { ScanCaches(dir).apply { setEnabled(true) } }
    private val exclusions by lazy { ExclusionStores(dir) }
    private val pruner by lazy { StorePruner(caches, exclusions, galleryIds, host) }

    @Test
    fun `without rules pruning lists ids only`() = runTest {
        cachePhotos(1, 2)
        gallery = { listOf(photo(1)) }

        pruner.prune(MediaKind.PHOTO)

        assertEquals(listOf("ids"), queries)
        assertEquals("1", cached(1))
        assertNull(cached(2))
    }

    @Test
    fun `rules still on disk are loaded and moved with a renumbered photo`() = runTest {
        ExclusionStores(dir).apply { denyPair(photo(1), photo(2)) }.persist()
        cachePhotos(1, 2)
        gallery = { listOf(photo(1), photo(2).copy(id = 102)) }

        pruner.prune(MediaKind.PHOTO)

        assertEquals(listOf("items"), queries)
        assertTrue(exclusions.isPairDenied(1, 102))
        assertNull(cached(2))
    }

    @Test
    fun `reconcileRules moves the rules and leaves the cache alone`() = runTest {
        exclusions.denyPair(photo(1), photo(2))
        cachePhotos(1, 2)
        gallery = { listOf(photo(1), photo(2).copy(id = 102)) }

        pruner.reconcileRules(MediaKind.PHOTO)

        assertTrue(exclusions.isPairDenied(1, 102))
        assertEquals("2", cached(2))
    }

    @Test
    fun `reconcileRules queries nothing without rules of that kind`() = runTest {
        exclusions.denyPair(photo(1), photo(2))

        pruner.reconcileRules(MediaKind.VIDEO)
        pruner.reconcileRules(MediaKind.AUDIO)

        assertTrue(queries.isEmpty())
    }

    @Test
    fun `a listing without full access throughout changes nothing`() = runTest {
        exclusions.denyPair(photo(1), photo(2))
        cachePhotos(1, 2)
        gallery = {
            access = GalleryAccess.PARTIAL
            listOf(photo(1))
        }

        for (run in listOf(pruner::prune, pruner::reconcileRules)) {
            access = GalleryAccess.FULL
            run(MediaKind.PHOTO)
        }
        assertEquals(2, queries.size)
        pruner.prune(MediaKind.PHOTO)
        assertEquals(2, queries.size)

        assertTrue(exclusions.isPairDenied(1, 2))
        assertEquals("2", cached(2))
    }

    @Test
    fun `an empty or failed listing changes nothing`() = runTest {
        exclusions.denyPair(photo(1), photo(2))
        cachePhotos(1, 2)

        for (listing in listOf<() -> List<MediaItem>>({ emptyList() }, { error("no provider") })) {
            gallery = listing
            pruner.prune(MediaKind.PHOTO)
            pruner.reconcileRules(MediaKind.PHOTO)
        }

        assertEquals(4, queries.size)
        assertTrue(exclusions.isPairDenied(1, 2))
        assertEquals("2", cached(2))
    }

    @Test
    fun `cancellation is not swallowed`() = runTest {
        exclusions.denyPair(photo(1), photo(2))
        gallery = { throw CancellationException("stopped") }

        val thrown = runCatching { pruner.reconcileRules(MediaKind.PHOTO) }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
    }

    private fun cachePhotos(vararg ids: Long) =
        ids.forEach { caches.of(MediaKind.PHOTO).putContentHash(photo(it), "$it") }

    private fun cached(id: Long): String? = caches.of(MediaKind.PHOTO).getContentHash(photo(id))

    private fun photo(id: Long) = MediaItem(id, "id://$id", "$id.jpg", 1_000 + id, 10, 10, id, null)
}
