package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class MediaStoresTest {
    @TempDir
    lateinit var dir: File

    private fun item(id: Long, kind: MediaKind) =
        MediaItem(id, "id://$id", "$id", 2_000, 100, 100, 100, null, kind = kind, durationMs = 5_000)

    private fun hash(seed: Long) = PerceptualHash(LongArray(PerceptualHash.WORDS) { seed * (it + 1) })

    @Test
    fun `frame signatures survive a reload with their gaps`() {
        val frames = FrameSignature(List(FrameSignature.FRAME_COUNT) { if (it % 3 == 1) null else hash(it + 7L) })
        val video = item(1, MediaKind.VIDEO)
        ScanCache(dir).apply {
            setEnabled(true)
            putContentHash(video, "abc")
            putFrameSignature(video, frames)
            putFrameSignature(item(2, MediaKind.VIDEO), FrameSignature(List(FrameSignature.FRAME_COUNT) { null }))
            persist()
        }

        val reloaded = ScanCache(dir).apply { setEnabled(true) }
        assertEquals(frames, reloaded.getFrameSignature(video))
        assertEquals("abc", reloaded.getContentHash(video))
        assertTrue(reloaded.getFrameSignature(item(2, MediaKind.VIDEO))?.frames?.all { it == null } == true)
        assertNull(reloaded.getFrameSignature(video.copy(sizeBytes = 1)))
    }

    @Test
    fun `turning the cache off clears every kind`() {
        val caches = ScanCaches(dir)
        caches.setEnabled(true)
        MediaKind.entries.forEach { caches.of(it).putContentHash(item(1, it), it.name) }
        caches.persist(MediaKind.entries.toSet())
        assertEquals(MediaKind.entries.size, dir.listFiles().orEmpty().size)
        assertEquals("AUDIO", caches.of(MediaKind.AUDIO).getContentHash(item(1, MediaKind.AUDIO)))

        caches.setEnabled(false)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `pruning photos leaves the corrections of videos alone`() {
        val stores = ExclusionStores(dir)
        stores.denyPair(item(1, MediaKind.PHOTO), item(2, MediaKind.PHOTO))
        stores.denyPair(item(3, MediaKind.VIDEO), item(4, MediaKind.VIDEO))
        stores.hideGroup(listOf(item(5, MediaKind.VIDEO), item(6, MediaKind.VIDEO)))
        assertTrue(stores.persist())

        val reloaded = ExclusionStores(dir)
        val photo = MediaFingerprint.of(item(9, MediaKind.PHOTO))
        reloaded.of(MediaKind.PHOTO)?.reconcile(mapOf(9L to photo.copy(displayName = "other")))

        assertFalse(reloaded.isPairDenied(1, 2))
        assertTrue(reloaded.isPairDenied(4, 3))
        assertTrue(reloaded.isGroupHidden(listOf(6, 5)))
    }
}
