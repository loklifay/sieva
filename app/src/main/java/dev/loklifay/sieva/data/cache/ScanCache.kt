package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.engine.ColorHistogram
import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Hashes of one kind of file kept between scans. An entry is reused only while its `(dateModified, size)` match.
 * Thread-safe: reads and writes are lock-free, loading, persisting and clearing are serialized.
 */
class ScanCache(private val directory: File, private val fileName: String = FILE_NAME) {
    // Immutable and replaced whole through map.compute, so a persist snapshot never sees a half-updated entry.
    private class Entry(
        val dateModified: Long,
        val size: Long,
        val contentHash: String? = null,
        val pHash: LongArray? = null,
        val pixelDigest: String? = null,
        val histogram: IntArray? = null,
        val frames: FrameSignature? = null,
    ) {
        fun matches(image: MediaItem): Boolean =
            dateModified == image.dateModifiedSeconds && size == image.sizeBytes

        fun copy(
            contentHash: String? = this.contentHash,
            pHash: LongArray? = this.pHash,
            pixelDigest: String? = this.pixelDigest,
            histogram: IntArray? = this.histogram,
            frames: FrameSignature? = this.frames,
        ) = Entry(dateModified, size, contentHash, pHash, pixelDigest, histogram, frames)
    }

    // Replaced rather than cleared: ConcurrentHashMap.clear() misses entries while concurrent inserts resize it.
    @Volatile
    private var map = ConcurrentHashMap<Long, Entry>()
    private val lock = Any()

    // Set only after the whole file is in the map, so the lock-free fast path never sees a partial load.
    @Volatile
    private var loaded = false

    // Set after the map changes and cleared before a snapshot, so the next persist writes a racing change.
    @Volatile
    private var dirty = false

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

    fun getContentHash(image: MediaItem): String? = if (enabled) valid(image)?.contentHash else null

    fun putContentHash(image: MediaItem, hash: String) = update(image) { it.copy(contentHash = hash) }

    fun getPerceptualHash(image: MediaItem): PerceptualHash? =
        if (enabled) valid(image)?.pHash?.let { PerceptualHash(it.copyOf()) } else null

    fun putPerceptualHash(image: MediaItem, hash: PerceptualHash) =
        update(image) { it.copy(pHash = hash.bits.copyOf()) }

    fun getPixelDigest(image: MediaItem): String? = if (enabled) valid(image)?.pixelDigest else null

    fun putPixelDigest(image: MediaItem, digest: String) = update(image) { it.copy(pixelDigest = digest) }

    fun getColorHistogram(image: MediaItem): IntArray? = if (enabled) valid(image)?.histogram?.copyOf() else null

    fun putColorHistogram(image: MediaItem, histogram: IntArray) =
        update(image) { it.copy(histogram = histogram.copyOf()) }

    fun getFrameSignature(video: MediaItem): FrameSignature? = if (enabled) valid(video)?.frames else null

    /** Ignores an incomplete signature, so its failed frames are read again. */
    fun putFrameSignature(video: MediaItem, frames: FrameSignature) {
        if (frames.complete) update(video) { it.copy(frames = frames) }
    }

    /** Drops entries for files no longer in the gallery. */
    fun retainOnly(currentIds: Set<Long>) {
        if (!enabled || !loaded) return
        if (map.keys.retainAll(currentIds)) dirty = true
    }

    /** Forgets everything and removes the on-disk file. */
    fun clear() {
        synchronized(lock) {
            // Before the swap: a write to the new map must stay marked.
            dirty = false
            map = ConcurrentHashMap()
            loaded = true
            if (!file().deleteWithTemp()) {
                // The next persist then overwrites the old entries.
                dirty = true
                SievaLog.w("scan cache file could not be deleted")
            }
        }
    }

    /** Blocking: call it off the main thread. */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded || !enabled) return
            // Still empty here: writers wait in ensureLoaded and retainOnly skips an unloaded cache.
            map = readFile() ?: ConcurrentHashMap()
            loaded = true
        }
    }

    /** Writes only if something changed since the last write. Call once a scan settles. */
    fun persist() {
        synchronized(lock) {
            if (!enabled || !loaded || !dirty) return
            dirty = false
            val snapshot = map.entries.map { it.key to it.value }
            try {
                file().writeAtomically { output -> write(output, snapshot) }
            } catch (e: IOException) {
                dirty = true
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
        val magic = input.readInt()
        requireFormat(magic == MAGIC || magic == MAGIC_LEGACY) { "scan cache: bad magic" }
        val legacy = magic == MAGIC_LEGACY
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
            val pixelDigest = if (flags and FLAG_PIXELS != 0) input.readUTF().takeUnless { legacy } else null
            val histogram = if (flags and FLAG_HISTOGRAM != 0) readHistogram(input) else null
            val frames = if (flags and FLAG_FRAMES != 0) {
                readFrames(input).takeUnless { legacy && null in it.frames }
            } else {
                null
            }
            val entry = Entry(dateModified, size, contentHash, pHash, pixelDigest, histogram, frames)
            requireFormat(entries.put(id, entry) == null) { "scan cache: duplicate id $id" }
        }
        requireFormat(input.read() == -1) { "scan cache: trailing bytes after $count entries" }
        dirty = legacy
        return entries
    }

    private fun readHistogram(input: DataInputStream): IntArray {
        val bins = input.readInt()
        requireFormat(bins == ColorHistogram.SIZE) { "scan cache: histogram of $bins bins" }
        return IntArray(bins) {
            input.readInt().also { requireFormat(it >= 0) { "scan cache: negative histogram bin $it" } }
        }
    }

    /** A byte with one bit per frame present, then the hashes of those frames. */
    private fun readFrames(input: DataInputStream): FrameSignature {
        val present = input.readUnsignedByte()
        return FrameSignature(
            List(FrameSignature.FRAME_COUNT) { frame ->
                if (present and (1 shl frame) == 0) return@List null
                PerceptualHash(LongArray(PerceptualHash.WORDS) { input.readLong() })
            },
        )
    }

    private fun writeFrames(output: DataOutputStream, signature: FrameSignature) {
        val present = signature.frames.foldIndexed(0) { index, bits, hash ->
            if (hash != null) bits or (1 shl index) else bits
        }
        output.writeByte(present)
        signature.frames.filterNotNull().forEach { it.bits.forEach(output::writeLong) }
    }

    private fun write(output: DataOutputStream, snapshot: List<Pair<Long, Entry>>) {
        output.writeInt(MAGIC)
        output.writeInt(snapshot.size)
        for ((id, entry) in snapshot) {
            val contentHash = entry.contentHash
            val pHash = entry.pHash
            val pixelDigest = entry.pixelDigest
            val histogram = entry.histogram
            val frames = entry.frames
            var flags = 0
            if (contentHash != null) flags = flags or FLAG_CONTENT
            if (pHash != null) flags = flags or FLAG_PHASH
            if (pixelDigest != null) flags = flags or FLAG_PIXELS
            if (histogram != null) flags = flags or FLAG_HISTOGRAM
            if (frames != null) flags = flags or FLAG_FRAMES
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
            frames?.let { writeFrames(output, it) }
        }
    }

    private fun valid(image: MediaItem): Entry? {
        ensureLoaded()
        return map[image.id]?.takeIf { it.matches(image) }
    }

    private fun update(image: MediaItem, change: (Entry) -> Entry) {
        if (!enabled) return
        ensureLoaded()
        val target = map
        target.compute(image.id) { _, existing ->
            change(existing?.takeIf { it.matches(image) } ?: Entry(image.dateModifiedSeconds, image.sizeBytes))
        }
        // A map read after a disable's swap must see the flag down, so the write cannot outlive the clear().
        if (enabled) dirty = true else target.remove(image.id)
    }

    private fun file(): File = File(directory, fileName)

    private companion object {
        const val FILE_NAME = "scan-hash-cache.bin"
        const val MAGIC = 0x53564332 // "SVC2"

        // "SVC1", read only. Its pixel digests may be of animations, its frame gaps may be failed reads.
        const val MAGIC_LEGACY = 0x53564331
        const val FLAG_CONTENT = 1
        const val FLAG_PHASH = 2
        const val FLAG_PIXELS = 4
        const val FLAG_HISTOGRAM = 8
        const val FLAG_FRAMES = 16
        const val KNOWN_FLAGS = FLAG_CONTENT or FLAG_PHASH or FLAG_PIXELS or FLAG_HISTOGRAM or FLAG_FRAMES
        const val HEADER_BYTES = 2 * Int.SIZE_BYTES
        const val MIN_ENTRY_BYTES = 3 * Long.SIZE_BYTES + 1
    }
}
