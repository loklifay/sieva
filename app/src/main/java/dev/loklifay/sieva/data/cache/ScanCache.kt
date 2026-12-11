package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.ColorHistogram
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.util.SievaLog
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Hashes kept between scans, keyed by image id. An entry is reused only while `(dateModified, size)` match.
 * Thread-safe: reads and writes are lock-free, loading, persisting and clearing are serialized.
 */
class ScanCache(private val directory: File) {
    // Immutable and replaced whole through map.compute, so a persist snapshot never sees a half-updated entry.
    private class Entry(
        val dateModified: Long,
        val size: Long,
        val contentHash: String? = null,
        val pHash: LongArray? = null,
        val pixelDigest: String? = null,
        val histogram: IntArray? = null,
    ) {
        fun matches(image: GalleryImage): Boolean =
            dateModified == image.dateModifiedSeconds && size == image.sizeBytes

        fun copy(
            contentHash: String? = this.contentHash,
            pHash: LongArray? = this.pHash,
            pixelDigest: String? = this.pixelDigest,
            histogram: IntArray? = this.histogram,
        ) = Entry(dateModified, size, contentHash, pHash, pixelDigest, histogram)
    }

    // Replaced rather than cleared: ConcurrentHashMap.clear() misses entries while concurrent inserts resize it.
    @Volatile
    private var map = ConcurrentHashMap<Long, Entry>()
    private val lock = Any()

    // Set only after the whole file is in the map, so the lock-free fast path never sees a partial load.
    @Volatile
    private var loaded = false

    // Null until the setting is known: the cache then neither reads, writes nor deletes anything.
    @Volatile
    private var policy: Boolean? = null

    private val enabled: Boolean get() = policy == true

    /** Applies the user's setting. Only an explicit off clears memory and deletes the file. */
    fun setEnabled(value: Boolean) {
        synchronized(lock) {
            if (policy == value) return
            policy = value
            if (!value) clear()
        }
    }

    fun getContentHash(image: GalleryImage): String? = if (enabled) valid(image)?.contentHash else null

    fun putContentHash(image: GalleryImage, hash: String) = update(image) { it.copy(contentHash = hash) }

    fun getPerceptualHash(image: GalleryImage): PerceptualHash? =
        if (enabled) valid(image)?.pHash?.let { PerceptualHash(it.copyOf()) } else null

    fun putPerceptualHash(image: GalleryImage, hash: PerceptualHash) =
        update(image) { it.copy(pHash = hash.bits.copyOf()) }

    fun getPixelDigest(image: GalleryImage): String? = if (enabled) valid(image)?.pixelDigest else null

    fun putPixelDigest(image: GalleryImage, digest: String) = update(image) { it.copy(pixelDigest = digest) }

    fun getColorHistogram(image: GalleryImage): IntArray? = if (enabled) valid(image)?.histogram?.copyOf() else null

    fun putColorHistogram(image: GalleryImage, histogram: IntArray) =
        update(image) { it.copy(histogram = histogram.copyOf()) }

    /** Drops entries for files no longer in the gallery. */
    fun retainOnly(currentIds: Set<Long>) {
        if (!enabled || !loaded) return
        map.keys.retainAll(currentIds)
    }

    /** Forgets everything and removes the on-disk file. */
    fun clear() {
        synchronized(lock) {
            map = ConcurrentHashMap()
            loaded = true
            if (!file().deleteWithTemp()) SievaLog.w("scan cache file could not be deleted")
        }
    }

    /** Reads the file into memory if that has not happened yet. Blocking: call it off the main thread. */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            // Still empty here: writers wait in ensureLoaded and retainOnly skips an unloaded cache.
            map = readFile() ?: ConcurrentHashMap()
            loaded = true
        }
    }

    /** Writes the cache to disk atomically. Call once a scan settles. */
    fun persist() {
        synchronized(lock) {
            if (!enabled || !loaded) return
            val snapshot = map.entries.map { it.key to it.value }
            try {
                file().writeAtomically { output -> write(output, snapshot) }
            } catch (e: IOException) {
                SievaLog.w("scan cache could not be written", e)
            }
        }
    }

    private fun readFile(): ConcurrentHashMap<Long, Entry>? {
        val file = file()
        if (!file.exists()) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { read(it, file.length()) }
        } catch (e: IOException) {
            // Only a cache: the next scan rebuilds it.
            SievaLog.w("scan cache unreadable; starting empty", e)
            null
        }
    }

    private fun read(input: DataInputStream, length: Long): ConcurrentHashMap<Long, Entry> {
        requireFormat(input.readInt() == MAGIC) { "scan cache: bad magic" }
        val count = input.readInt()
        requireFormat(count >= 0 && count.toLong() * MIN_ENTRY_BYTES <= length - HEADER_BYTES) {
            "scan cache: $count entries do not fit in $length bytes"
        }
        val entries = ConcurrentHashMap<Long, Entry>(count)
        repeat(count) {
            val id = input.readLong()
            val dateModified = input.readLong()
            val size = input.readLong()
            val flags = input.readUnsignedByte()
            requireFormat(flags and KNOWN_FLAGS.inv() == 0) { "scan cache: unknown flags $flags" }
            val contentHash = if (flags and FLAG_CONTENT != 0) input.readUTF() else null
            val pHash = if (flags and FLAG_PHASH != 0) LongArray(PerceptualHash.WORDS) { input.readLong() } else null
            val pixelDigest = if (flags and FLAG_PIXELS != 0) input.readUTF() else null
            val histogram = if (flags and FLAG_HISTOGRAM != 0) readHistogram(input) else null
            val entry = Entry(dateModified, size, contentHash, pHash, pixelDigest, histogram)
            requireFormat(entries.put(id, entry) == null) { "scan cache: duplicate id $id" }
        }
        requireFormat(input.read() == -1) { "scan cache: trailing bytes after $count entries" }
        return entries
    }

    private fun readHistogram(input: DataInputStream): IntArray {
        val bins = input.readInt()
        requireFormat(bins == ColorHistogram.SIZE) { "scan cache: histogram of $bins bins" }
        return IntArray(bins) {
            input.readInt().also { requireFormat(it >= 0) { "scan cache: negative histogram bin $it" } }
        }
    }

    private fun write(output: DataOutputStream, snapshot: List<Pair<Long, Entry>>) {
        output.writeInt(MAGIC)
        output.writeInt(snapshot.size)
        for ((id, entry) in snapshot) {
            val contentHash = entry.contentHash
            val pHash = entry.pHash
            val pixelDigest = entry.pixelDigest
            val histogram = entry.histogram
            var flags = 0
            if (contentHash != null) flags = flags or FLAG_CONTENT
            if (pHash != null) flags = flags or FLAG_PHASH
            if (pixelDigest != null) flags = flags or FLAG_PIXELS
            if (histogram != null) flags = flags or FLAG_HISTOGRAM
            output.writeLong(id)
            output.writeLong(entry.dateModified)
            output.writeLong(entry.size)
            output.writeByte(flags)
            contentHash?.let(output::writeUTF)
            pHash?.forEach(output::writeLong)
            pixelDigest?.let(output::writeUTF)
            histogram?.let {
                output.writeInt(it.size)
                it.forEach(output::writeInt)
            }
        }
    }

    private fun valid(image: GalleryImage): Entry? {
        ensureLoaded()
        return map[image.id]?.takeIf { it.matches(image) }
    }

    private fun update(image: GalleryImage, change: (Entry) -> Entry) {
        if (!enabled) return
        ensureLoaded()
        val target = map
        target.compute(image.id) { _, existing ->
            change(existing?.takeIf { it.matches(image) } ?: Entry(image.dateModifiedSeconds, image.sizeBytes))
        }
        // A map read after a disable's swap must see the flag down, so the write cannot outlive the clear().
        if (!enabled) target.remove(image.id)
    }

    private fun file(): File = File(directory, FILE_NAME)

    private companion object {
        const val FILE_NAME = "scan-hash-cache.bin"
        const val MAGIC = 0x53564331 // "SVC1"
        const val FLAG_CONTENT = 1
        const val FLAG_PHASH = 2
        const val FLAG_PIXELS = 4
        const val FLAG_HISTOGRAM = 8
        const val KNOWN_FLAGS = FLAG_CONTENT or FLAG_PHASH or FLAG_PIXELS or FLAG_HISTOGRAM
        const val HEADER_BYTES = 2 * Int.SIZE_BYTES
        const val MIN_ENTRY_BYTES = 3 * Long.SIZE_BYTES + 1
    }
}
