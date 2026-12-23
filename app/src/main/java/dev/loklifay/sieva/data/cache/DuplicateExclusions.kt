package dev.loklifay.sieva.data.cache

import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.engine.ExclusionRules
import dev.loklifay.sieva.engine.XxHash64
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.UTFDataFormatException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Pairs of files of one kind declared "not the same shot" and dismissed groups, keyed by MediaStore id. Thread-safe.
 * [denyPair] and [hideGroup] touch memory only. Every id a rule names keeps its [MediaFingerprint] for [reconcile].
 */
class DuplicateExclusions internal constructor(
    private val directory: File,
    private val fileName: String = FILE_NAME,
    private val openFile: (File) -> InputStream,
) : ExclusionRules {
    constructor(directory: File, fileName: String = FILE_NAME) : this(directory, fileName, { it.inputStream() })

    private data class PairKey(val low: Long, val high: Long)

    /** [members] holds the sorted ids of a hidden group by its hash. Groups from the first format have none. */
    private class Contents(
        val pairs: List<PairKey>,
        val hidden: List<Long>,
        val members: Map<Long, List<Long>>,
        val fingerprints: Map<Long, MediaFingerprint>,
    )

    private sealed interface ReadResult {
        data object Absent : ReadResult

        class Read(val contents: Contents) : ReadResult

        data object Unavailable : ReadResult
    }

    private val deniedPairs = ConcurrentHashMap.newKeySet<PairKey>()
    private val hiddenGroups = ConcurrentHashMap.newKeySet<Long>()

    // Guarded by rulesLock, as is every write to the two sets above. Reads of the sets stay lock-free.
    private val hiddenMembers = HashMap<Long, List<Long>>()
    private val fingerprints = HashMap<Long, MediaFingerprint>()

    // Serializes the file. Taken before rulesLock when both are held.
    private val lock = Any()

    // Never held across file IO, so an edit from the main thread does not wait on the disk.
    private val rulesLock = Any()

    // Set only after the merge, so the lock-free fast path never sees a partial load.
    @Volatile
    private var loaded = false

    // Guarded by lock. True while the file exists but could neither be read nor set aside.
    private var writeBlocked = false

    /** Reflects only what [ensureLoaded] has read. */
    val hasRules: Boolean get() = deniedPairs.isNotEmpty() || hiddenGroups.isNotEmpty()

    override val hasDeniedPairs: Boolean
        get() {
            ensureLoaded()
            return deniedPairs.isNotEmpty()
        }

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
    fun denyPair(a: MediaItem, b: MediaItem) {
        if (a.id == b.id) return
        synchronized(rulesLock) {
            fingerprints[a.id] = MediaFingerprint.of(a)
            fingerprints[b.id] = MediaFingerprint.of(b)
            deniedPairs.add(keyOf(a.id, b.id))
        }
    }

    /** Dismisses the exact set [images]. The group resurfaces if its membership changes. In memory only. */
    fun hideGroup(images: List<MediaItem>) {
        val members = images.map { it.id }.sorted()
        val hash = groupHash(members)
        synchronized(rulesLock) {
            images.forEach { fingerprints[it.id] = MediaFingerprint.of(it) }
            hiddenMembers[hash] = members
            hiddenGroups.add(hash)
        }
    }

    /**
     * Matches the rules against [current], the whole gallery. A rule whose id is gone or names another photo moves
     * to the only unclaimed photo with its fingerprint, or is dropped. An unknown fingerprint keeps the id. Blocking.
     */
    fun reconcile(current: Map<Long, MediaFingerprint?>) {
        ensureLoaded()
        val idsByFingerprint = HashMap<MediaFingerprint, MutableList<Long>>()
        for ((id, fingerprint) in current) {
            if (fingerprint != null) idsByFingerprint.getOrPut(fingerprint) { ArrayList(1) }.add(id)
        }
        synchronized(rulesLock) {
            val moves = idMoves(current, idsByFingerprint)
            if (moves.isNotEmpty()) {
                movePairs(moves)
                moveHiddenGroups(moves)
                // A moved rule needs its fingerprint under the new id for the next renumbering.
                moves.values.filterNotNull().forEach { id -> current[id]?.let { fingerprints[id] = it } }
            }
            fingerprints.keys.retainAll(referencedIds())
        }
    }

    /** Old id to new id, or to null when its rules are dropped. Ids not in the map keep their rules. */
    private fun idMoves(
        current: Map<Long, MediaFingerprint?>,
        idsByFingerprint: Map<MediaFingerprint, List<Long>>,
    ): Map<Long, Long?> {
        val referenced = referencedIds()
        val moves = HashMap<Long, Long?>()
        val absent = ArrayList<Long>()
        for (id in referenced) {
            val now = current[id]
            val stored = fingerprints[id]
            when {
                id !in current -> absent += id
                now == null -> Unit
                // A rule without a fingerprint, as read from the first format, adopts the photo now under its id.
                stored == null || stored.sameContent(now) -> fingerprints[id] = now
                else -> moves[id] = null
            }
        }
        val absentPerFingerprint = absent.groupingBy { fingerprints[it] }.eachCount()
        for (id in absent) {
            val stored = fingerprints[id]
            val target = stored?.let { idsByFingerprint[it] }?.singleOrNull { it !in referenced }
            moves[id] = target?.takeIf { absentPerFingerprint[stored] == 1 }
        }
        return moves
    }

    // A moved rule is added before the old one is removed, so a concurrent reader never misses both.
    private fun movePairs(moves: Map<Long, Long?>) {
        for (pair in deniedPairs.toList()) {
            if (pair.low !in moves && pair.high !in moves) continue
            val low = moved(pair.low, moves)
            val high = moved(pair.high, moves)
            if (low != null && high != null) deniedPairs.add(keyOf(low, high))
            deniedPairs.remove(pair)
        }
    }

    private fun moveHiddenGroups(moves: Map<Long, Long?>) {
        for ((hash, members) in hiddenMembers.entries.toList()) {
            if (members.none { it in moves }) continue
            val movedMembers = members.mapNotNull { moved(it, moves) }.sorted()
            if (movedMembers.size == members.size) {
                val movedHash = groupHash(movedMembers)
                hiddenMembers[movedHash] = movedMembers
                hiddenGroups.add(movedHash)
            }
            hiddenMembers.remove(hash)
            hiddenGroups.remove(hash)
        }
    }

    private fun moved(id: Long, moves: Map<Long, Long?>): Long? = if (id in moves) moves[id] else id

    private fun referencedIds(): Set<Long> = HashSet<Long>().apply {
        deniedPairs.forEach {
            add(it.low)
            add(it.high)
        }
        hiddenMembers.values.forEach(::addAll)
    }

    /** Forgets everything and removes the on-disk file. */
    fun clear() {
        synchronized(lock) {
            synchronized(rulesLock) {
                deniedPairs.clear()
                hiddenGroups.clear()
                hiddenMembers.clear()
                fingerprints.clear()
            }
            loaded = true
            writeBlocked = false
            if (!file().deleteWithTemp()) SievaLog.w("exclusions file could not be deleted")
        }
    }

    /** Reads the file into memory if that has not happened yet. Blocking: call it off the main thread. */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            merge(readFile())
            loaded = true
        }
    }

    /**
     * Merges the file into memory and writes the result atomically. Returns false when the corrections stay in memory
     * only. Blocking. A file that cannot be read or set aside is never overwritten.
     */
    fun persist(): Boolean {
        ensureLoaded()
        synchronized(lock) {
            if (writeBlocked) merge(readFile())
            if (writeBlocked) {
                SievaLog.w("exclusions file still unreadable; corrections kept in memory only")
                return false
            }
            val snapshot = synchronized(rulesLock) {
                Contents(deniedPairs.toList(), hiddenGroups.toList(), HashMap(hiddenMembers), HashMap(fingerprints))
            }
            return try {
                file().writeAtomically { write(it, snapshot) }
                true
            } catch (e: IOException) {
                SievaLog.w("exclusions file could not be written", e)
                false
            }
        }
    }

    // What is in memory is newer than the file, so it wins where both hold an entry.
    private fun merge(result: ReadResult) {
        if (result is ReadResult.Read) {
            val contents = result.contents
            synchronized(rulesLock) {
                contents.fingerprints.forEach(fingerprints::putIfAbsent)
                contents.members.forEach(hiddenMembers::putIfAbsent)
                deniedPairs.addAll(contents.pairs)
                hiddenGroups.addAll(contents.hidden)
            }
        }
        writeBlocked = result == ReadResult.Unavailable
    }

    private fun readFile(): ReadResult {
        val file = file()
        if (!file.exists()) return ReadResult.Absent
        return try {
            ReadResult.Read(read(openFile(file).use { it.readBytes() }))
        } catch (e: IOException) {
            when (e) {
                is CorruptStoreException, is EOFException, is UTFDataFormatException ->
                    if (quarantine(file, e)) ReadResult.Absent else ReadResult.Unavailable
                else -> {
                    SievaLog.w("exclusions file could not be read; keeping it", e)
                    ReadResult.Unavailable
                }
            }
        }
    }

    private fun write(output: DataOutputStream, contents: Contents) {
        output.writeInt(MAGIC)
        output.writeInt(contents.fingerprints.size)
        for ((id, fingerprint) in contents.fingerprints) {
            output.writeLong(id)
            output.writeLong(fingerprint.sizeBytes)
            output.writeLong(fingerprint.dateModifiedSeconds)
            output.writeUTF(fingerprint.displayName)
        }
        output.writeInt(contents.pairs.size)
        for (pair in contents.pairs) {
            output.writeLong(pair.low)
            output.writeLong(pair.high)
        }
        output.writeInt(contents.hidden.size)
        for (hash in contents.hidden) {
            val members = contents.members[hash].orEmpty()
            output.writeLong(hash)
            output.writeInt(members.size)
            members.forEach(output::writeLong)
        }
    }

    /** Every count is checked against the bytes left before anything is allocated for it. */
    private fun read(bytes: ByteArray): Contents {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val contents = when (val magic = input.readInt()) {
            MAGIC -> readFingerprinted(input)
            MAGIC_IDS_ONLY -> readIdsOnly(input)
            else -> throw CorruptStoreException("exclusions: bad magic $magic")
        }
        requireFormat(input.available() == 0) { "exclusions: ${input.available()} bytes after the last entry" }
        return contents
    }

    private fun readIdsOnly(input: DataInputStream): Contents {
        val pairs = readPairs(input)
        val hiddenCount = readCount(input, Long.SIZE_BYTES, "groups")
        return Contents(pairs, List(hiddenCount) { input.readLong() }, emptyMap(), emptyMap())
    }

    private fun readFingerprinted(input: DataInputStream): Contents {
        val fingerprintCount = readCount(input, FINGERPRINT_MIN_BYTES, "fingerprints")
        val fingerprints = HashMap<Long, MediaFingerprint>(fingerprintCount)
        repeat(fingerprintCount) {
            val id = input.readLong()
            fingerprints[id] = MediaFingerprint(input.readLong(), input.readLong(), input.readUTF())
        }
        val pairs = readPairs(input)
        val hiddenCount = readCount(input, HIDDEN_MIN_BYTES, "groups")
        val members = HashMap<Long, List<Long>>()
        val hidden = List(hiddenCount) {
            val hash = input.readLong()
            val memberCount = readCount(input, Long.SIZE_BYTES, "members")
            if (memberCount > 0) {
                val ids = List(memberCount) { input.readLong() }
                requireFormat(groupHash(ids) == hash) { "exclusions: group members do not match their hash" }
                members[hash] = ids.sorted()
            }
            hash
        }
        return Contents(pairs, hidden, members, fingerprints)
    }

    private fun readPairs(input: DataInputStream): List<PairKey> {
        val pairCount = readCount(input, PAIR_BYTES, "pairs")
        return List(pairCount) { PairKey(input.readLong(), input.readLong()) }
    }

    private fun readCount(input: DataInputStream, minBytesEach: Int, what: String): Int {
        val count = input.readInt()
        requireFormat(count >= 0 && count.toLong() * minBytesEach <= input.available()) {
            "exclusions: $count $what do not fit in ${input.available()} bytes"
        }
        return count
    }

    /** Moves a malformed file to the first free `.corrupt` slot, reusing the last one when all are taken. */
    private fun quarantine(file: File, cause: IOException): Boolean {
        val slots = (1..CORRUPT_SLOTS).map { n ->
            File(file.parentFile, file.name + CORRUPT_SUFFIX + if (n == 1) "" else ".$n")
        }
        val aside = slots.firstOrNull { !it.exists() } ?: slots.last()
        return try {
            Files.move(file.toPath(), aside.toPath(), StandardCopyOption.REPLACE_EXISTING)
            SievaLog.w("exclusions file malformed; moved to ${aside.name}, starting empty", cause)
            true
        } catch (e: IOException) {
            e.addSuppressed(cause)
            SievaLog.e("exclusions file malformed and could not be set aside; keeping it", e)
            false
        }
    }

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

    private fun file(): File = File(directory, fileName)

    private companion object {
        const val FILE_NAME = "duplicate-exclusions.bin"
        const val CORRUPT_SUFFIX = ".corrupt"
        const val CORRUPT_SLOTS = 5
        const val MAGIC = 0x53564532 // "SVE2"
        const val MAGIC_IDS_ONLY = 0x53564531 // "SVE1", read only
        const val PAIR_BYTES = 2 * Long.SIZE_BYTES

        // Id, size and date, then the name's two-byte length.
        const val FINGERPRINT_MIN_BYTES = 3 * Long.SIZE_BYTES + Short.SIZE_BYTES
        const val HIDDEN_MIN_BYTES = Long.SIZE_BYTES + Int.SIZE_BYTES
        const val BYTE_MASK = 0xFFL
        const val BITS_PER_BYTE = 8
    }
}
