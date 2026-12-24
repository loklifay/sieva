package dev.loklifay.sieva.data.media

import android.content.Context
import android.net.Uri
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext

enum class ByteMatch {
    SAME,

    /** The bytes are equal, but were read without the location, which may differ. */
    SAME_REDACTED,

    DIFFERENT,

    /** Either file could not be read. */
    UNREADABLE,
}

fun interface ByteComparer {
    /** [onBytes] receives the size of each chunk compared. */
    suspend fun compare(a: MediaItem, b: MediaItem, onBytes: (Long) -> Unit): ByteMatch
}

class MediaStoreByteComparer(private val context: Context) : ByteComparer {
    // Both sides are read the same way: an original never equals a redacted copy of itself.
    override suspend fun compare(a: MediaItem, b: MediaItem, onBytes: (Long) -> Unit): ByteMatch =
        withContext(Dispatchers.IO) {
            val redactable = mayBeRedacted(a) || mayBeRedacted(b)
            when (originalsEqual(a, b, onBytes)) {
                true -> ByteMatch.SAME
                false -> ByteMatch.DIFFERENT
                null -> when (contentEqual(Uri.parse(a.uri), Uri.parse(b.uri), onBytes)) {
                    true -> if (redactable) ByteMatch.SAME_REDACTED else ByteMatch.SAME
                    false -> ByteMatch.DIFFERENT
                    null -> ByteMatch.UNREADABLE
                }
            }
        }

    private suspend fun originalsEqual(a: MediaItem, b: MediaItem, onBytes: (Long) -> Unit): Boolean? {
        val first = originalUriOrNull(a) ?: return null
        val second = originalUriOrNull(b) ?: return null
        return contentEqual(first, second, onBytes)
    }

    /** Null when either cannot be read. */
    private suspend fun contentEqual(a: Uri, b: Uri, onBytes: (Long) -> Unit): Boolean? = try {
        context.contentResolver.openInputStream(a)?.use { first ->
            context.contentResolver.openInputStream(b)?.use { second -> streamsEqual(first, second, onBytes) }
        }
    } catch (e: IOException) {
        SievaLog.w("$a and $b could not be compared", e)
        null
    } catch (e: SecurityException) {
        SievaLog.w("$a and $b could not be compared", e)
        null
    } catch (e: UnsupportedOperationException) {
        SievaLog.w("$a and $b could not be compared", e)
        null
    }
}

/** Checks for cancellation before every chunk. */
internal suspend fun streamsEqual(a: InputStream, b: InputStream, onBytes: (Long) -> Unit = {}): Boolean {
    val left = ByteArray(COMPARE_BUFFER)
    val right = ByteArray(COMPARE_BUFFER)
    while (true) {
        coroutineContext.ensureActive()
        val read = a.fill(left)
        if (b.fill(right) != read) return false
        for (i in 0 until read) if (left[i] != right[i]) return false
        if (read > 0) onBytes(read.toLong())
        if (read < COMPARE_BUFFER) return true
    }
}

/** A single read may return less than is left. */
private fun InputStream.fill(buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

private const val COMPARE_BUFFER = 256 * 1024
