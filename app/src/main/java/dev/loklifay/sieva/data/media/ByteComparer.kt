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

fun interface ByteComparer {
    /** False when the files differ or either cannot be read. [onBytes] receives the size of each chunk compared. */
    suspend fun sameBytes(a: MediaItem, b: MediaItem, onBytes: (Long) -> Unit): Boolean
}

class MediaStoreByteComparer(private val context: Context) : ByteComparer {
    override suspend fun sameBytes(a: MediaItem, b: MediaItem, onBytes: (Long) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            // Both sides are read the same way: an original never equals a redacted copy of itself.
            compare(originalUri(a), originalUri(b), onBytes)
                ?: compare(Uri.parse(a.uri), Uri.parse(b.uri), onBytes)
                ?: false
        }

    private suspend fun compare(a: Uri, b: Uri, onBytes: (Long) -> Unit): Boolean? = try {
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
