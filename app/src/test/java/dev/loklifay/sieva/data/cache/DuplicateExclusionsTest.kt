package dev.loklifay.sieva.data.cache

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class DuplicateExclusionsTest {

    @Test
    fun `denied pairs survive a reload and are order-independent`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(2L, 1L)
            persist()
        }

        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isPairDenied(1L, 2L))
        assertTrue(reloaded.isPairDenied(2L, 1L))
        assertFalse(reloaded.isPairDenied(1L, 3L))
    }

    @Test
    fun `hidden groups survive a reload and ignore member order`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            hideGroup(listOf(3L, 1L, 2L))
            persist()
        }

        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isGroupHidden(listOf(1L, 2L, 3L)))
        assertFalse(reloaded.isGroupHidden(listOf(1L, 2L)))
    }

    @Test
    fun `retainOnly drops pairs that mention a removed image`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        exclusions.denyPair(1L, 2L)
        exclusions.denyPair(1L, 3L)

        exclusions.retainOnly(setOf(1L, 3L))

        assertFalse(exclusions.isPairDenied(1L, 2L))
        assertTrue(exclusions.isPairDenied(1L, 3L))
    }

    @Test
    fun `clear forgets everything and deletes the file`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        exclusions.denyPair(1L, 2L)
        exclusions.persist()

        exclusions.clear()

        assertFalse(exclusions.isPairDenied(1L, 2L))
        assertFalse(File(dir, "duplicate-exclusions.bin").exists())
    }

    @Test
    fun `clear deletes a temp file left by an interrupted write`(@TempDir dir: File) {
        val temp = File(dir, "duplicate-exclusions.bin.tmp")
        temp.writeBytes(byteArrayOf(1, 2, 3))

        DuplicateExclusions(dir).clear()

        assertFalse(temp.exists())
    }

    @Test
    fun `corrections made before the first load are merged with the file`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(1L, 2L)
            persist()
        }

        DuplicateExclusions(dir).apply {
            denyPair(3L, 4L)
            hideGroup(listOf(5L, 6L))
            persist()
        }

        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isPairDenied(1L, 2L))
        assertTrue(reloaded.isPairDenied(3L, 4L))
        assertTrue(reloaded.isGroupHidden(listOf(5L, 6L)))
    }

    @Test
    fun `concurrent corrections and persists keep every correction`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        val start = CountDownLatch(1)
        val workers = (0 until 4).map { worker ->
            thread {
                start.await()
                repeat(PAIRS_PER_WORKER) { i ->
                    val base = (worker * PAIRS_PER_WORKER + i) * 2L
                    exclusions.denyPair(base, base + 1)
                    exclusions.persist()
                }
            }
        }
        start.countDown()
        workers.forEach { it.join() }

        val reloaded = DuplicateExclusions(dir)
        repeat(4 * PAIRS_PER_WORKER) { n -> assertTrue(reloaded.isPairDenied(n * 2L, n * 2L + 1)) }
        assertFalse(File(dir, "duplicate-exclusions.bin.tmp").exists())
    }

    @Test
    fun `a clear racing a persist never brings the cleared corrections back`(@TempDir dir: File) {
        repeat(RACES) {
            val exclusions = DuplicateExclusions(dir)
            exclusions.denyPair(1L, 2L)
            exclusions.persist()
            exclusions.denyPair(3L, 4L)

            val start = CountDownLatch(1)
            val persister = thread { start.await(); exclusions.persist() }
            val clearer = thread { start.await(); exclusions.clear() }
            start.countDown()
            persister.join()
            clearer.join()

            val reloaded = DuplicateExclusions(dir)
            assertFalse(reloaded.isPairDenied(1L, 2L))
            assertFalse(reloaded.isPairDenied(3L, 4L))
        }
    }

    @Test
    fun `an unreadable file is set aside rather than overwritten`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(1L, 2L)
            hideGroup(listOf(3L, 4L))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        val truncated = file.readBytes().copyOf(file.length().toInt() - 3)
        file.writeBytes(truncated)

        val exclusions = DuplicateExclusions(dir)
        assertFalse(exclusions.isPairDenied(1L, 2L))
        exclusions.denyPair(5L, 6L)
        exclusions.persist()

        assertArrayEquals(truncated, File(dir, "duplicate-exclusions.bin.corrupt").readBytes())
        assertTrue(DuplicateExclusions(dir).isPairDenied(5L, 6L))
    }

    @Test
    fun `counts beyond the file size are rejected before allocating`(@TempDir dir: File) {
        DataOutputStream(File(dir, "duplicate-exclusions.bin").outputStream()).use { output ->
            output.writeInt(EXCLUSIONS_MAGIC)
            output.writeInt(Int.MAX_VALUE)
        }

        assertFalse(DuplicateExclusions(dir).isPairDenied(1L, 2L))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    @Test
    fun `a foreign file is set aside too`(@TempDir dir: File) {
        File(dir, "duplicate-exclusions.bin").writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))

        assertFalse(DuplicateExclusions(dir).isGroupHidden(listOf(1L)))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    private companion object {
        const val EXCLUSIONS_MAGIC = 0x53564531
        const val PAIRS_PER_WORKER = 50
        const val RACES = 50
    }
}
