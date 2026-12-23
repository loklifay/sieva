package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.XxHash64
import dev.loklifay.sieva.engine.model.MediaItem
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class DuplicateExclusionsTest {

    @Test
    fun `denied pairs survive a reload and are order-independent`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(photo(2), photo(1))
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
            hideGroup(photos(3, 1, 2))
            persist()
        }

        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isGroupHidden(listOf(1L, 2L, 3L)))
        assertFalse(reloaded.isGroupHidden(listOf(1L, 2L)))
    }

    @Test
    fun `reconcile drops pairs that mention a removed image`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        exclusions.denyPair(photo(1), photo(2))
        exclusions.denyPair(photo(1), photo(3))

        exclusions.reconcile(mapOf(1L to null, 3L to null))

        assertFalse(exclusions.isPairDenied(1L, 2L))
        assertTrue(exclusions.isPairDenied(1L, 3L))
    }

    @Test
    fun `a present photo with the same fingerprint keeps its pair`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(gallery(photo(1), photo(2)))

        assertTrue(exclusions.isPairDenied(1, 2))
    }

    @Test
    fun `a renamed photo keeps its pair`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(gallery(photo(1, name = "renamed.jpg"), photo(2)))

        assertTrue(exclusions.isPairDenied(1, 2))
    }

    @Test
    fun `an id that now names another photo loses its rules and only those`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            denyPair(photo(3), photo(4))
            hideGroup(photos(1, 3))
        }

        exclusions.reconcile(gallery(photo(1, size = 5), photo(2), photo(3), photo(4)))

        assertFalse(exclusions.isPairDenied(1, 2))
        assertFalse(exclusions.isGroupHidden(listOf(1L, 3L)))
        assertTrue(exclusions.isPairDenied(3, 4))
    }

    @Test
    fun `an edited photo loses its rules`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(gallery(photo(1, date = 99), photo(2)))

        assertFalse(exclusions.isPairDenied(1, 2))
    }

    @Test
    fun `a renumbered photo carries its pair to the new id`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(gallery(photo(1), photo(2).copy(id = 102)))

        assertTrue(exclusions.isPairDenied(1, 102))
        assertFalse(exclusions.isPairDenied(1, 2))
    }

    @Test
    fun `a volume renumbered as a whole keeps its pairs and hidden groups`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            hideGroup(photos(1, 2, 3))
        }

        exclusions.reconcile(gallery(photo(1).copy(id = 101), photo(2).copy(id = 102), photo(3).copy(id = 103)))

        assertTrue(exclusions.isPairDenied(101, 102))
        assertTrue(exclusions.isGroupHidden(listOf(103L, 101L, 102L)))
        assertFalse(exclusions.isPairDenied(1, 2))
        assertFalse(exclusions.isGroupHidden(listOf(1L, 2L, 3L)))
    }

    @Test
    fun `two photos with the old fingerprint make the rebind ambiguous`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(gallery(photo(1), photo(2).copy(id = 102), photo(2).copy(id = 202)))

        assertFalse(exclusions.isPairDenied(1, 102))
        assertFalse(exclusions.isPairDenied(1, 202))
        assertFalse(exclusions.isPairDenied(1, 2))
    }

    @Test
    fun `two missing ids with one fingerprint are not rebound`(@TempDir dir: File) {
        // Same name, size and date: a copy of one file in another folder.
        val twin = photo(2).copy(id = 3)
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            denyPair(photo(1), twin)
        }

        exclusions.reconcile(gallery(photo(1), photo(2).copy(id = 102)))

        assertFalse(exclusions.isPairDenied(1, 102))
        assertFalse(exclusions.isPairDenied(1, 2))
        assertFalse(exclusions.isPairDenied(1, 3))
    }

    @Test
    fun `a photo another rule already names is never claimed by a rebind`(@TempDir dir: File) {
        val lookalike = photo(4).copy(sizeBytes = photo(2).sizeBytes, dateModifiedSeconds = 2, displayName = "2.jpg")
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            denyPair(photo(3), lookalike)
        }

        exclusions.reconcile(gallery(photo(1), photo(3), lookalike))

        assertFalse(exclusions.isPairDenied(1, 4))
        assertFalse(exclusions.isPairDenied(1, 2))
        assertTrue(exclusions.isPairDenied(3, 4))
    }

    @Test
    fun `a photo renumbered twice across a reload keeps its rules`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            hideGroup(photos(2, 3))
            reconcile(gallery(photo(1), photo(2).copy(id = 102), photo(3)))
            persist()
        }

        val reloaded = DuplicateExclusions(dir)
        reloaded.reconcile(gallery(photo(1), photo(2).copy(id = 202), photo(3)))

        assertTrue(reloaded.isPairDenied(1, 202))
        assertTrue(reloaded.isGroupHidden(listOf(202L, 3L)))
    }

    @Test
    fun `a moved rule does not stick to another photo that takes its new id`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            hideGroup(photos(2, 3))
            reconcile(gallery(photo(1), photo(2).copy(id = 102), photo(3)))
        }

        exclusions.reconcile(gallery(photo(1), photo(3), photo(102)))

        assertFalse(exclusions.isPairDenied(1, 102))
        assertFalse(exclusions.isGroupHidden(listOf(102L, 3L)))
    }

    @Test
    fun `denied pairs are reported from the file and not for a hidden group alone`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        assertFalse(exclusions.hasDeniedPairs)
        exclusions.hideGroup(photos(1, 2))
        assertFalse(exclusions.hasDeniedPairs)
        assertTrue(exclusions.hasRules)
        exclusions.denyPair(photo(1), photo(3))
        exclusions.persist()

        assertTrue(DuplicateExclusions(dir).hasDeniedPairs)
        assertTrue(ExclusionStores(dir).hasDeniedPairs)
    }

    @Test
    fun `reconciling twice changes nothing more`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            denyPair(photo(1), photo(3))
        }
        val current = gallery(photo(1), photo(2).copy(id = 102))

        exclusions.reconcile(current)
        exclusions.reconcile(current)

        assertTrue(exclusions.isPairDenied(1, 102))
        assertFalse(exclusions.isPairDenied(1, 3))
    }

    @Test
    fun `a listing without fingerprints keeps present ids and their fingerprints`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        exclusions.reconcile(mapOf(1L to null, 2L to null))
        exclusions.reconcile(gallery(photo(1).copy(id = 101), photo(2).copy(id = 102)))

        assertTrue(exclusions.isPairDenied(101, 102))
    }

    @Test
    fun `fingerprints and group members survive a reload in the new format`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2, name = "café 2.jpg"))
            hideGroup(photos(3, 4))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        assertEquals(EXCLUSIONS_MAGIC, DataInputStream(file.inputStream()).use { it.readInt() })

        val reloaded = DuplicateExclusions(dir)
        reloaded.reconcile(
            gallery(
                photo(1).copy(id = 101),
                photo(2, name = "café 2.jpg").copy(id = 102),
                photo(3).copy(id = 103),
                photo(4).copy(id = 104),
            ),
        )

        assertTrue(reloaded.isPairDenied(101, 102))
        assertTrue(reloaded.isGroupHidden(listOf(103L, 104L)))
    }

    @Test
    fun `a file in the ids-only format is read`(@TempDir dir: File) {
        writeIdsOnlyFile(dir, pairs = listOf(1L to 2L), hidden = listOf(groupHash(5, 6)))

        val exclusions = DuplicateExclusions(dir)

        assertTrue(exclusions.isPairDenied(2, 1))
        assertTrue(exclusions.isGroupHidden(listOf(6L, 5L)))
    }

    @Test
    fun `an ids-only rule adopts the photo under its id and is guarded from then on`(@TempDir dir: File) {
        writeIdsOnlyFile(dir, pairs = listOf(1L to 2L), hidden = emptyList())
        val exclusions = DuplicateExclusions(dir)

        exclusions.reconcile(gallery(photo(1), photo(2)))
        exclusions.persist()
        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isPairDenied(1, 2))
        reloaded.reconcile(gallery(photo(1), photo(2, size = 7)))

        assertFalse(reloaded.isPairDenied(1, 2))
    }

    @Test
    fun `an ids-only rule on a missing id is dropped rather than rebound`(@TempDir dir: File) {
        writeIdsOnlyFile(dir, pairs = listOf(1L to 2L), hidden = listOf(groupHash(5, 6)))
        val exclusions = DuplicateExclusions(dir)

        exclusions.reconcile(gallery(photo(1), photo(2).copy(id = 102)))

        assertFalse(exclusions.isPairDenied(1, 2))
        assertFalse(exclusions.isPairDenied(1, 102))
        assertTrue(exclusions.isGroupHidden(listOf(5L, 6L)))
    }

    @Test
    fun `an ids-only file is rewritten in the new format`(@TempDir dir: File) {
        writeIdsOnlyFile(dir, pairs = listOf(1L to 2L), hidden = listOf(groupHash(5, 6)))

        assertTrue(DuplicateExclusions(dir).persist())

        val file = File(dir, "duplicate-exclusions.bin")
        assertEquals(EXCLUSIONS_MAGIC, DataInputStream(file.inputStream()).use { it.readInt() })
        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isPairDenied(1, 2))
        assertTrue(reloaded.isGroupHidden(listOf(5L, 6L)))
    }

    @Test
    fun `corrections made during a reconcile are never lost`(@TempDir dir: File) {
        repeat(RACES) {
            val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }
            val added = (1_000L until 1_000L + PAIRS_PER_WORKER).map { photo(it * 2) to photo(it * 2 + 1) }
            val current = gallery(*(added.flatMap { listOf(it.first, it.second) } + photo(1) + photo(2).copy(id = 102))
                .toTypedArray())

            val start = CountDownLatch(1)
            val reconciler = thread {
                start.await()
                repeat(RECONCILES) { exclusions.reconcile(current) }
            }
            val editor = thread {
                start.await()
                added.forEach { (a, b) -> exclusions.denyPair(a, b) }
            }
            start.countDown()
            reconciler.join()
            editor.join()

            assertTrue(exclusions.isPairDenied(1, 102))
            added.forEach { (a, b) -> assertTrue(exclusions.isPairDenied(a.id, b.id)) }
            exclusions.clear()
        }
    }

    @Test
    fun `clear forgets everything and deletes the file`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir)
        exclusions.denyPair(photo(1), photo(2))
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
            denyPair(photo(1), photo(2))
            persist()
        }

        DuplicateExclusions(dir).apply {
            denyPair(photo(3), photo(4))
            hideGroup(photos(5, 6))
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
                    exclusions.denyPair(photo(base), photo(base + 1))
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
            exclusions.denyPair(photo(1), photo(2))
            exclusions.persist()
            exclusions.denyPair(photo(3), photo(4))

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
            denyPair(photo(1), photo(2))
            hideGroup(photos(3, 4))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        val truncated = file.readBytes().copyOf(file.length().toInt() - 3)
        file.writeBytes(truncated)

        val exclusions = DuplicateExclusions(dir)
        assertFalse(exclusions.isPairDenied(1L, 2L))
        exclusions.denyPair(photo(5), photo(6))
        exclusions.persist()

        assertArrayEquals(truncated, File(dir, "duplicate-exclusions.bin.corrupt").readBytes())
        assertTrue(DuplicateExclusions(dir).isPairDenied(5L, 6L))
    }

    @Test
    fun `counts beyond the file size are rejected before allocating`(@TempDir dir: File) {
        DataOutputStream(File(dir, "duplicate-exclusions.bin").outputStream()).use { output ->
            output.writeInt(IDS_ONLY_MAGIC)
            output.writeInt(Int.MAX_VALUE)
        }

        assertFalse(DuplicateExclusions(dir).isPairDenied(1L, 2L))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    @Test
    fun `fingerprint counts beyond the file size are rejected before allocating`(@TempDir dir: File) {
        DataOutputStream(File(dir, "duplicate-exclusions.bin").outputStream()).use { output ->
            output.writeInt(EXCLUSIONS_MAGIC)
            output.writeInt(Int.MAX_VALUE)
            output.writeLong(0)
        }

        assertFalse(DuplicateExclusions(dir).isPairDenied(1L, 2L))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    @Test
    fun `hidden group members that do not match their hash are rejected`(@TempDir dir: File) {
        DataOutputStream(File(dir, "duplicate-exclusions.bin").outputStream()).use { output ->
            output.writeInt(EXCLUSIONS_MAGIC)
            output.writeInt(0)
            output.writeInt(0)
            output.writeInt(1)
            output.writeLong(groupHash(1, 2))
            output.writeInt(2)
            output.writeLong(1)
            output.writeLong(3)
        }

        assertFalse(DuplicateExclusions(dir).isGroupHidden(listOf(1L, 2L)))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    @Test
    fun `a foreign file is set aside too`(@TempDir dir: File) {
        File(dir, "duplicate-exclusions.bin").writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))

        assertFalse(DuplicateExclusions(dir).isGroupHidden(listOf(1L)))
        assertTrue(File(dir, "duplicate-exclusions.bin.corrupt").exists())
    }

    @Test
    fun `a second malformed file does not overwrite the first one set aside`(@TempDir dir: File) {
        val file = File(dir, "duplicate-exclusions.bin")
        file.writeBytes(byteArrayOf(1, 2, 3))
        DuplicateExclusions(dir).ensureLoaded()
        file.writeBytes(byteArrayOf(4, 5, 6))
        DuplicateExclusions(dir).ensureLoaded()

        assertArrayEquals(byteArrayOf(1, 2, 3), File(dir, "duplicate-exclusions.bin.corrupt").readBytes())
        assertArrayEquals(byteArrayOf(4, 5, 6), File(dir, "duplicate-exclusions.bin.corrupt.2").readBytes())
    }

    @Test
    fun `a malformed file that cannot be set aside is never overwritten`(@TempDir dir: File) {
        val truncated = writeTruncatedFile(dir)
        // A non-empty directory in every slot makes the move fail.
        corruptSlots(dir).forEach { slot ->
            slot.mkdirs()
            File(slot, "keep").writeText("x")
        }

        val exclusions = DuplicateExclusions(dir)
        exclusions.denyPair(photo(5), photo(6))
        exclusions.persist()

        assertTrue(exclusions.isPairDenied(5L, 6L))
        assertArrayEquals(truncated, File(dir, "duplicate-exclusions.bin").readBytes())
    }

    @Test
    fun `a file that keeps failing to open is neither set aside nor overwritten`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        val original = file.readBytes()

        val exclusions = DuplicateExclusions(dir) { throw IOException("unreadable") }
        exclusions.denyPair(photo(5), photo(6))
        assertFalse(exclusions.persist())

        assertTrue(exclusions.isPairDenied(5L, 6L))
        assertArrayEquals(original, file.readBytes())
        assertTrue(corruptSlots(dir).none { it.exists() })
    }

    @Test
    fun `a transient read error is retried and merged before the next write`(@TempDir dir: File) {
        DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        val original = file.readBytes()
        var opens = 0
        val exclusions = DuplicateExclusions(dir) { target ->
            opens++
            if (opens == 1) throw IOException("transient") else target.inputStream()
        }

        assertFalse(exclusions.isPairDenied(1L, 2L))
        assertArrayEquals(original, file.readBytes())
        exclusions.denyPair(photo(5), photo(6))
        assertTrue(exclusions.persist())

        assertEquals(2, opens)
        assertTrue(corruptSlots(dir).none { it.exists() })
        val reloaded = DuplicateExclusions(dir)
        assertTrue(reloaded.isPairDenied(1L, 2L))
        assertTrue(reloaded.isPairDenied(5L, 6L))
    }

    @Test
    fun `persist reports a written file`(@TempDir dir: File) {
        val exclusions = DuplicateExclusions(dir).apply { denyPair(photo(1), photo(2)) }

        assertTrue(exclusions.persist())
        assertTrue(DuplicateExclusions(dir).isPairDenied(1L, 2L))
    }

    @Test
    fun `persist reports a failed write and keeps the correction in memory`(@TempDir dir: File) {
        val notADirectory = File(dir, "store").apply { writeText("") }
        val exclusions = DuplicateExclusions(notADirectory).apply { denyPair(photo(1), photo(2)) }

        assertFalse(exclusions.persist())
        assertTrue(exclusions.isPairDenied(1L, 2L))
    }

    private fun photo(id: Long, size: Long = 1_000 + id, date: Long = id, name: String = "$id.jpg") = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = name,
        sizeBytes = size,
        width = 10,
        height = 10,
        dateModifiedSeconds = date,
        bucketName = null,
    )

    private fun photos(vararg ids: Long): List<MediaItem> = ids.map { photo(it) }

    private fun gallery(vararg images: MediaItem): Map<Long, MediaFingerprint?> =
        images.associate { it.id to MediaFingerprint.of(it) }

    private fun groupHash(vararg ids: Long): Long {
        val bytes = ByteArray(ids.size * Long.SIZE_BYTES)
        ids.sorted().forEachIndexed { index, id ->
            repeat(Long.SIZE_BYTES) { byte -> bytes[index * Long.SIZE_BYTES + byte] = (id ushr (byte * 8)).toByte() }
        }
        return XxHash64.hash(bytes)
    }

    private fun writeIdsOnlyFile(dir: File, pairs: List<Pair<Long, Long>>, hidden: List<Long>) {
        DataOutputStream(File(dir, "duplicate-exclusions.bin").outputStream()).use { output ->
            output.writeInt(IDS_ONLY_MAGIC)
            output.writeInt(pairs.size)
            pairs.forEach { (low, high) ->
                output.writeLong(low)
                output.writeLong(high)
            }
            output.writeInt(hidden.size)
            hidden.forEach(output::writeLong)
        }
    }

    private fun writeTruncatedFile(dir: File): ByteArray {
        DuplicateExclusions(dir).apply {
            denyPair(photo(1), photo(2))
            persist()
        }
        val file = File(dir, "duplicate-exclusions.bin")
        val truncated = file.readBytes().copyOf(file.length().toInt() - 3)
        file.writeBytes(truncated)
        return truncated
    }

    private fun corruptSlots(dir: File): List<File> =
        listOf(File(dir, "duplicate-exclusions.bin.corrupt")) +
            (2..CORRUPT_SLOTS).map { File(dir, "duplicate-exclusions.bin.corrupt.$it") }

    private companion object {
        const val EXCLUSIONS_MAGIC = 0x53564532
        const val IDS_ONLY_MAGIC = 0x53564531
        const val CORRUPT_SLOTS = 5
        const val PAIRS_PER_WORKER = 50
        const val RACES = 50
        const val RECONCILES = 20
    }
}
