package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.ExclusionRules
import dev.loklifay.sieva.engine.XxHash64
import dev.loklifay.sieva.util.SievaLog
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Pairs of images declared "not the same shot" and dismissed groups, keyed by MediaStore id. Thread-safe.
 * Independent of the hash cache.
 *
 * [denyPair] and [hideGroup] only add to memory, so they are safe on the main thread. Loading merges the
 * file into what was added, and [persist] loads before writing.
 */
class DuplicateExclusions(private val directory: File) : ExclusionRules {
    private data class PairKey(val low: Long, val high: Long)

    private class Contents(val pairs: List<PairKey>, val hidden: List<Long>)

    private val deniedPairs = ConcurrentHashMap.newKeySet<PairKey>()
    private val hiddenGroups = ConcurrentHashMap.newKeySet<Long>()
    private val lock = Any()

    // Set only after the merge, so the lock-free fast path never sees a partial load.
    @Volatile
    private var loaded = false

    override fun isPairDenied(a: Long, b: Long): Boolean {
        if (a == b) return false
        ensureLoaded()
        return keyOf(a, b) in deniedPairs
    }

    override fun isGroupHidden(memberIds: List<Long>): Boolean {
        ensureLoaded()
        return groupHash(memberIds) in hiddenGroups
    }

    /** Records that [a] and [b] are not the same shot. Order-independent. In memory only. See [persist]. */
    fun denyPair(a: Long, b: Long) {
        if (a == b) return
        deniedPairs.add(keyOf(a, b))
    }

    /** Dismisses the exact set [memberIds]. The group resurfaces if its membership changes. In memory only. */
    fun hideGroup(memberIds: List<Long>) {
        hiddenGroups.add(groupHash(memberIds))
    }

    /** Drops denied pairs that mention an image no longer in the gallery. Blocking: loads the file first. */
    fun retainOnly(currentIds: Set<Long>) {
        ensureLoaded()
        deniedPairs.removeIf { it.low !in currentIds || it.high !in currentIds }
    }

    /** Forgets everything and removes the on-disk file. */
    fun clear() {
        synchronized(lock) {
            deniedPairs.clear()
            hiddenGroups.clear()
            loaded = true
            val file = file()
            if (!file.delete() && file.exists()) SievaLog.w("exclusions file could not be deleted")
        }
    }

    /** Reads the file into memory if that has not happened yet. Blocking: call it off the main thread. */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            readFile()?.let { contents ->
                deniedPairs.addAll(contents.pairs)
                hiddenGroups.addAll(contents.hidden)
            }
            loaded = true
        }
    }

    /** Writes the corrections to disk atomically. Blocking: call it off the main thread. */
    fun persist() {
        ensureLoaded()
        synchronized(lock) {
            val pairs = deniedPairs.toList()
            val hidden = hiddenGroups.toList()
            try {
                file().writeAtomically { output ->
                    output.writeInt(MAGIC)
                    output.writeInt(pairs.size)
                    for (pair in pairs) {
                        output.writeLong(pair.low)
                        output.writeLong(pair.high)
                    }
                    output.writeInt(hidden.size)
                    for (hash in hidden) output.writeLong(hash)
                }
            } catch (e: IOException) {
                SievaLog.w("exclusions file could not be written", e)
            }
        }
    }

    private fun readFile(): Contents? {
        val file = file()
        if (!file.exists()) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { read(it, file.length()) }
        } catch (e: IOException) {
            quarantine(file, e)
            null
        }
    }

    private fun read(input: DataInputStream, length: Long): Contents {
        requireFormat(input.readInt() == MAGIC) { "exclusions: bad magic" }
        val pairCount = input.readInt()
        requireFormat(pairCount >= 0 && sizeOf(pairCount, 0) <= length) {
            "exclusions: $pairCount pairs do not fit in $length bytes"
        }
        val pairs = List(pairCount) { PairKey(input.readLong(), input.readLong()) }
        val hiddenCount = input.readInt()
        requireFormat(hiddenCount >= 0 && sizeOf(pairCount, hiddenCount) == length) {
            "exclusions: $pairCount pairs and $hiddenCount groups do not make $length bytes"
        }
        return Contents(pairs, List(hiddenCount) { input.readLong() })
    }

    // Set the file aside so the next persist does not overwrite the user's data.
    private fun quarantine(file: File, cause: IOException) {
        val aside = File(file.parentFile, file.name + CORRUPT_SUFFIX)
        try {
            Files.move(file.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING)
            SievaLog.w("exclusions file unreadable; moved to ${aside.name}, starting empty", cause)
        } catch (e: IOException) {
            e.addSuppressed(cause)
            SievaLog.e("exclusions file unreadable and could not be set aside; starting empty", e)
        }
    }

    private fun sizeOf(pairs: Int, groups: Int): Long =
        HEADER_BYTES + pairs.toLong() * PAIR_BYTES + groups.toLong() * Long.SIZE_BYTES

    private fun keyOf(a: Long, b: Long): PairKey = if (a < b) PairKey(a, b) else PairKey(b, a)

    private fun groupHash(ids: List<Long>): Long {
        val sorted = ids.sorted()
        val bytes = ByteArray(sorted.size * Long.SIZE_BYTES)
        var p = 0
        for (value in sorted) {
            var x = value
            repeat(Long.SIZE_BYTES) {
                bytes[p++] = (x and BYTE_MASK).toByte()
                x = x ushr BITS_PER_BYTE
            }
        }
        return XxHash64.hash(bytes)
    }

    private fun file(): File = File(directory, FILE_NAME)

    private companion object {
        const val FILE_NAME = "duplicate-exclusions.bin"
        const val CORRUPT_SUFFIX = ".corrupt"
        const val MAGIC = 0x53564531 // "SVE1"
        const val HEADER_BYTES = 3 * Int.SIZE_BYTES
        const val PAIR_BYTES = 2 * Long.SIZE_BYTES
        const val BYTE_MASK = 0xFFL
        const val BITS_PER_BYTE = 8
    }
}
