package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.MediaItem
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class ScanCacheTest {

    @TempDir
    lateinit var dir: File

    private fun image(id: Long, dateModified: Long = 100, size: Long = 2000) =
        MediaItem(id, "id://$id", "$id.jpg", size, 100, 100, dateModified, null)

    private fun enabledCache() = ScanCache(dir).apply { setEnabled(true) }

    @Test
    fun `before the setting is known the cache neither reads, writes nor deletes`() {
        enabledCache().apply {
            putContentHash(image(1), "abc")
            persist()
        }
        val file = File(dir, "scan-hash-cache.bin")
        val stored = file.readBytes()

        val cache = ScanCache(dir)
        assertNull(cache.getContentHash(image(1)))
        cache.putContentHash(image(2), "def")
        cache.retainOnly(emptySet())
        cache.persist()
        assertArrayEquals(stored, file.readBytes())

        cache.setEnabled(true)
        assertEquals("abc", cache.getContentHash(image(1)))
        assertNull(cache.getContentHash(image(2)))
    }

    @Test
    fun `stores and returns a content hash for an unchanged file`() {
        val cache = enabledCache()
        val img = image(1)
        assertNull(cache.getContentHash(img))
        cache.putContentHash(img, "abc")
        assertEquals("abc", cache.getContentHash(img))
    }

    @Test
    fun `a changed file invalidates its cached hash`() {
        val cache = enabledCache()
        cache.putContentHash(image(1, dateModified = 100, size = 2000), "abc")

        assertNull(cache.getContentHash(image(1, dateModified = 200, size = 2000)))
        assertNull(cache.getContentHash(image(1, dateModified = 100, size = 3000)))
    }

    @Test
    fun `survives persist and reload`() {
        val first = enabledCache()
        val img = image(1)
        first.putContentHash(img, "abc")
        first.putPixelDigest(img, "pix")
        val bits = LongArray(PerceptualHash.WORDS) { it.toLong() + 1 }
        first.putPerceptualHash(img, PerceptualHash(bits))
        first.persist()

        val second = enabledCache()
        assertEquals("abc", second.getContentHash(img))
        assertEquals("pix", second.getPixelDigest(img))
        assertArrayEquals(bits, second.getPerceptualHash(img)?.bits)
    }

    @Test
    fun `caches a colour histogram across persist and reload`() {
        val first = enabledCache()
        val img = image(1)
        val histogram = IntArray(64) { it }
        first.putColorHistogram(img, histogram)
        assertArrayEquals(histogram, first.getColorHistogram(img))
        first.persist()

        val second = enabledCache()
        assertArrayEquals(histogram, second.getColorHistogram(img))
    }

    @Test
    fun `disabling the cache clears it, deletes the file, and stops storing`() {
        val cache = enabledCache()
        cache.putContentHash(image(1), "abc")
        cache.persist()
        val file = File(dir, "scan-hash-cache.bin")
        assertTrue(file.exists())

        cache.setEnabled(false)
        assertFalse(file.exists())
        assertNull(cache.getContentHash(image(1)))

        cache.putContentHash(image(1), "xyz")
        cache.persist()
        assertFalse(file.exists())
    }

    @Test
    fun `disabling the cache deletes a temp file left by an interrupted write`() {
        val temp = File(dir, "scan-hash-cache.bin.tmp")
        temp.writeBytes(byteArrayOf(1, 2, 3))

        ScanCache(dir).setEnabled(false)

        assertFalse(temp.exists())
    }

    @Test
    fun `retainOnly drops entries for ids no longer present`() {
        val cache = enabledCache()
        cache.putContentHash(image(1), "a")
        cache.putContentHash(image(2), "b")

        cache.retainOnly(setOf(2L))

        assertNull(cache.getContentHash(image(1)))
        assertEquals("b", cache.getContentHash(image(2)))
    }

    @Test
    fun `persist before any load is a no-op and does not erase the file`() {
        val seed = enabledCache()
        seed.putContentHash(image(1), "abc")
        seed.persist()

        enabledCache().persist()

        assertEquals("abc", enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `concurrent persists and updates leave a readable file with every entry`() {
        val cache = enabledCache()
        val start = CountDownLatch(1)
        val writers = (0 until 4).map { worker ->
            thread {
                start.await()
                repeat(ENTRIES_PER_WORKER) { i ->
                    val img = image(worker * ENTRIES_PER_WORKER + i.toLong())
                    cache.putContentHash(img, "c$i")
                    cache.putPixelDigest(img, "p$i")
                    cache.putColorHistogram(img, IntArray(64) { i })
                }
            }
        }
        val persisters = (0 until 3).map {
            thread {
                start.await()
                repeat(PERSISTS) { cache.persist() }
            }
        }
        start.countDown()
        (writers + persisters).forEach { it.join() }
        cache.persist()

        val reloaded = enabledCache()
        repeat(4 * ENTRIES_PER_WORKER) { id ->
            val i = id % ENTRIES_PER_WORKER
            val img = image(id.toLong())
            assertEquals("c$i", reloaded.getContentHash(img))
            assertEquals("p$i", reloaded.getPixelDigest(img))
            assertArrayEquals(IntArray(64) { i }, reloaded.getColorHistogram(img))
        }
        assertFalse(File(dir, "scan-hash-cache.bin.tmp").exists())
    }

    @Test
    fun `a clear racing a persist never brings the cleared entries back`() {
        repeat(RACES) {
            val cache = enabledCache()
            cache.putContentHash(image(1), "abc")
            cache.persist()
            cache.putContentHash(image(2), "def")

            val start = CountDownLatch(1)
            val persister = thread { start.await(); cache.persist() }
            val clearer = thread { start.await(); cache.clear() }
            start.countDown()
            persister.join()
            clearer.join()

            val reloaded = enabledCache()
            assertNull(reloaded.getContentHash(image(1)))
            assertNull(reloaded.getContentHash(image(2)))
        }
    }

    @Test
    fun `disabling during a persist leaves no file behind`() {
        repeat(RACES) {
            val cache = enabledCache()
            cache.putContentHash(image(1), "abc")

            val start = CountDownLatch(1)
            val persister = thread { start.await(); cache.persist() }
            val disabler = thread { start.await(); cache.setEnabled(false) }
            start.countDown()
            persister.join()
            disabler.join()

            assertFalse(File(dir, "scan-hash-cache.bin").exists())
        }
    }

    @Test
    fun `a write racing a disable never survives it`() {
        repeat(RACES) {
            val cache = enabledCache()
            val writing = CountDownLatch(4)
            val stop = AtomicBoolean(false)
            val writers = (0 until 4).map { worker ->
                thread {
                    var i = 0L
                    while (!stop.get()) {
                        val img = image(worker * WRITES_PER_WORKER + i % WRITES_PER_WORKER)
                        cache.putContentHash(img, "c")
                        cache.putColorHistogram(img, IntArray(64))
                        if (i++ == 0L) writing.countDown()
                    }
                }
            }
            writing.await()
            cache.setEnabled(false)
            stop.set(true)
            writers.forEach { it.join() }
            cache.setEnabled(true)

            repeat(4 * WRITES_PER_WORKER) { id ->
                assertNull(cache.getContentHash(image(id.toLong())))
                assertNull(cache.getColorHistogram(image(id.toLong())))
            }
            cache.persist()
            assertNull(enabledCache().getContentHash(image(0)))
            // Written only when a racing write marked the cache as changed.
            val file = File(dir, "scan-hash-cache.bin")
            assertTrue(!file.exists() || file.length() == HEADER_BYTES)
            cache.clear()
        }
    }

    @Test
    fun `a clear before the first load is not undone by loading`() {
        enabledCache().apply {
            putContentHash(image(1), "abc")
            persist()
        }

        val cache = enabledCache()
        cache.clear()
        cache.ensureLoaded()

        assertNull(cache.getContentHash(image(1)))
        assertFalse(File(dir, "scan-hash-cache.bin").exists())
    }

    @Test
    fun `a loaded cache takes updates and persists them with the loaded entries`() {
        enabledCache().apply {
            putContentHash(image(1), "abc")
            persist()
        }

        enabledCache().apply {
            putContentHash(image(2), "def")
            persist()
        }

        val reloaded = enabledCache()
        assertEquals("abc", reloaded.getContentHash(image(1)))
        assertEquals("def", reloaded.getContentHash(image(2)))
    }

    @Test
    fun `a truncated file starts empty`() {
        val cache = enabledCache()
        cache.putContentHash(image(1), "abc")
        cache.putColorHistogram(image(1), IntArray(64))
        cache.persist()
        val file = File(dir, "scan-hash-cache.bin")
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() - 10))

        val reloaded = enabledCache()
        assertNull(reloaded.getContentHash(image(1)))
        reloaded.putContentHash(image(2), "def")
        assertEquals("def", reloaded.getContentHash(image(2)))
    }

    @Test
    fun `an entry count beyond the file size is rejected before allocating`() {
        writeCacheFile { output ->
            output.writeInt(CACHE_MAGIC)
            output.writeInt(Int.MAX_VALUE)
        }

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `a histogram with the wrong bin count is rejected`() {
        writeCacheFile { output ->
            output.writeInt(CACHE_MAGIC)
            output.writeInt(1)
            output.writeLong(1)
            output.writeLong(100)
            output.writeLong(2000)
            output.writeByte(1 or 8)
            output.writeUTF("abc")
            output.writeInt(Int.MAX_VALUE)
        }

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `a histogram with a negative bin is rejected`() {
        writeCacheFile { output ->
            output.writeInt(CACHE_MAGIC)
            output.writeInt(1)
            output.writeLong(1)
            output.writeLong(100)
            output.writeLong(2000)
            output.writeByte(1 or 8)
            output.writeUTF("abc")
            output.writeInt(64)
            repeat(64) { output.writeInt(if (it == 5) -1 else 0) }
        }

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `a file listing an id twice is rejected`() {
        writeCacheFile { output ->
            output.writeInt(CACHE_MAGIC)
            output.writeInt(2)
            repeat(2) {
                output.writeLong(1)
                output.writeLong(100)
                output.writeLong(2000)
                output.writeByte(1)
                output.writeUTF("abc")
            }
        }

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `bytes after the declared entries are rejected`() {
        val seed = enabledCache()
        seed.putContentHash(image(1), "abc")
        seed.persist()
        assertEquals("abc", enabledCache().getContentHash(image(1)))
        File(dir, "scan-hash-cache.bin").appendBytes(byteArrayOf(0))

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `unknown entry flags are rejected`() {
        writeCacheFile { output ->
            output.writeInt(CACHE_MAGIC)
            output.writeInt(1)
            output.writeLong(1)
            output.writeLong(100)
            output.writeLong(2000)
            output.writeByte(1 or 64)
            output.writeUTF("abc")
        }

        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `a cache in the first format drops what it cannot vouch for and is rewritten`() {
        val hash = LongArray(PerceptualHash.WORDS) { it + 1L }
        writeCacheFile { output ->
            output.writeInt(LEGACY_MAGIC)
            output.writeInt(2)
            for ((id, present) in listOf(1L to 0xFF, 2L to 0xFE)) {
                output.writeLong(id)
                output.writeLong(100)
                output.writeLong(2000)
                output.writeByte(1 or 2 or 4 or 8 or 16)
                output.writeUTF("content")
                hash.forEach(output::writeLong)
                output.writeUTF("pixels")
                output.writeInt(64)
                repeat(64) { output.writeInt(it) }
                output.writeByte(present)
                repeat(Integer.bitCount(present)) { hash.forEach(output::writeLong) }
            }
        }

        fun check(cache: ScanCache) {
            for (id in 1L..2L) {
                assertEquals("content", cache.getContentHash(image(id)))
                assertArrayEquals(hash, cache.getPerceptualHash(image(id))?.bits)
                assertArrayEquals(IntArray(64) { it }, cache.getColorHistogram(image(id)))
                assertNull(cache.getPixelDigest(image(id)))
            }
            assertEquals(true, cache.getFrameSignature(image(1))?.frames?.none { it == null })
            assertNull(cache.getFrameSignature(image(2)))
        }
        val migrated = enabledCache()
        check(migrated)
        migrated.persist()

        val magic = DataInputStream(File(dir, "scan-hash-cache.bin").inputStream()).use { it.readInt() }
        assertEquals(CACHE_MAGIC, magic)
        check(enabledCache())
    }

    @Test
    fun `an unchanged cache is not written again`() {
        val file = File(dir, "scan-hash-cache.bin")
        val cache = enabledCache()
        cache.putContentHash(image(1), "abc")
        cache.persist()
        assertTrue(file.delete())

        cache.persist()
        cache.retainOnly(setOf(1L))
        cache.persist()
        assertFalse(file.exists())

        cache.retainOnly(emptySet())
        cache.persist()
        assertEquals(HEADER_BYTES, file.length())
    }

    @Test
    fun `a failed write is repeated by the next persist`() {
        val file = File(dir, "scan-hash-cache.bin")
        val cache = enabledCache()
        cache.putContentHash(image(1), "abc")
        // A directory in place of the temp file fails the write.
        val temp = File(dir, "scan-hash-cache.bin.tmp")
        val blocker = File(temp, "blocker")
        assertTrue(temp.mkdirs() && blocker.createNewFile())
        cache.persist()
        assertFalse(file.exists())

        assertTrue(blocker.delete() && temp.delete())
        cache.persist()
        assertEquals("abc", enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `turning the cache off and on again forgets the pending write`() {
        val cache = enabledCache()
        cache.putContentHash(image(1), "abc")
        cache.setEnabled(false)
        cache.setEnabled(true)
        cache.persist()
        assertFalse(File(dir, "scan-hash-cache.bin").exists())

        cache.putContentHash(image(2), "def")
        cache.persist()
        assertEquals("def", enabledCache().getContentHash(image(2)))
        assertNull(enabledCache().getContentHash(image(1)))
    }

    @Test
    fun `the file is not read before the setting is known`() {
        val cache = ScanCache(dir)
        cache.ensureLoaded()
        enabledCache().apply {
            putContentHash(image(1), "abc")
            persist()
        }

        cache.setEnabled(true)
        assertEquals("abc", cache.getContentHash(image(1)))
    }

    private fun writeCacheFile(write: (DataOutputStream) -> Unit) {
        DataOutputStream(File(dir, "scan-hash-cache.bin").outputStream()).use(write)
    }

    private companion object {
        const val CACHE_MAGIC = 0x53564332
        const val LEGACY_MAGIC = 0x53564331
        const val ENTRIES_PER_WORKER = 200
        const val PERSISTS = 20
        const val RACES = 50
        const val WRITES_PER_WORKER = 50
        const val HEADER_BYTES = 8L
    }
}
