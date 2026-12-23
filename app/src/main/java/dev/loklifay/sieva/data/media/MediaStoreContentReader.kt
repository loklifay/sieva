package dev.loklifay.sieva.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import dev.loklifay.sieva.engine.ColorHistogram
import dev.loklifay.sieva.engine.ContentReader
import dev.loklifay.sieva.engine.FrameSignature
import dev.loklifay.sieva.engine.PerceptualHash
import dev.loklifay.sieva.engine.PerceptualHasher
import dev.loklifay.sieva.engine.XxHash64
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.util.SievaLog
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reads image content for the scanner from MediaStore content URIs. Exact hashing prefers the
 * un-redacted original (ACCESS_MEDIA_LOCATION) and falls back to the redacted URI when it cannot be opened.
 */
class MediaStoreContentReader(private val context: Context) : ContentReader {

    override suspend fun contentHash(item: MediaItem, onBytes: (Long) -> Unit): String? = withContext(Dispatchers.IO) {
        val original = originalUri(item)
        val plain = Uri.parse(item.uri)
        // Opening the original throws without ACCESS_MEDIA_LOCATION. The redacted bytes still match identical files.
        val hash = hashStream(original, onBytes) ?: if (original != plain) hashStream(plain, onBytes) else null
        if (hash == null) SievaLog.w("contentHash failed for ${item.displayName}")
        hash
    }

    override suspend fun perceptualHash(image: MediaItem): PerceptualHash? = withContext(Dispatchers.IO) {
        runCatching { decodeLumaGrid(image.uri)?.let { PerceptualHasher.hash(it) } }
            .onFailure { SievaLog.w("perceptualHash failed for ${image.displayName}", it) }
            .getOrNull()
    }

    override suspend fun colorHistogram(image: MediaItem): IntArray? = withContext(Dispatchers.IO) {
        runCatching { decodeHistogram(image.uri) }
            .onFailure { SievaLog.w("colorHistogram failed for ${image.displayName}", it) }
            .getOrNull()
    }

    override suspend fun pixelDigest(image: MediaItem): String? = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(image.uri)
            val bounds = decodeBounds(uri) ?: return@runCatching null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            // BitmapFactory decodes only the first frame, so different GIF animations could share a digest.
            if (bounds.outMimeType == GIF_MIME) return@runCatching null

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeForCap(bounds.outWidth, bounds.outHeight, PIXEL_CAP)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = context.contentResolver.openInputStream(uri)
                ?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@runCatching null

            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            bitmap.recycle()

            val hasher = XxHash64()
            val header = ByteArray(8)
            writeIntLe(header, 0, width)
            writeIntLe(header, 4, height)
            hasher.update(header)
            hashPixels(hasher, pixels)
            hasher.digestHex()
        }.onFailure { SievaLog.w("pixelDigest failed for ${image.displayName}", it) }.getOrNull()
    }

    // Boundary: one unreadable file must not fail the scan.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun hashStream(uri: Uri, onBytes: (Long) -> Unit): String? = try {
        context.contentResolver.openInputStream(uri)?.use { XxHash64().update(it, onBytes = onBytes).digestHex() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SievaLog.d("hashStream failed for $uri: $e")
        null
    }

    // Boundary: a damaged video must not fail the scan.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun frameSignature(video: MediaItem): FrameSignature? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(video.uri))
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: video.durationMs
            var decoded = 0
            val frames = List(FrameSignature.FRAME_COUNT) { index ->
                ensureActive()
                val frame = retriever.frameAt(FrameSignature.frameTimeUs(index, durationMs)) ?: return@List null
                decoded++
                FrameSignature.frameHash(lumaGridOf(frame))
            }
            if (decoded > 0) return@withContext FrameSignature(frames)
            SievaLog.w("no frame could be decoded from ${video.displayName}")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SievaLog.w("frameSignature failed for ${video.displayName}", e)
            null
        } finally {
            retriever.release()
        }
    }

    // Keyframes sit elsewhere in a re-encoded copy, so the nearest one would show another moment.
    private fun MediaMetadataRetriever.frameAt(timeUs: Long): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, FRAME_SIDE, FRAME_SIDE)
        } else {
            getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }

    private fun decodeLumaGrid(uriString: String): FloatArray? {
        val uri = Uri.parse(uriString)
        val bounds = decodeBounds(uri)?.takeIf { it.outWidth > 0 && it.outHeight > 0 } ?: return null
        val orientation = readOrientation(uri) ?: return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeForMinSide(minOf(bounds.outWidth, bounds.outHeight), DECODE_TARGET)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)
            ?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null

        return orient(lumaGridOf(decoded), PerceptualHasher.INPUT_SIDE, orientation)
    }

    /** Recycles [decoded]. */
    private fun lumaGridOf(decoded: Bitmap): FloatArray {
        val side = PerceptualHasher.INPUT_SIDE
        val scaled = Bitmap.createScaledBitmap(decoded, side, side, true)
        if (scaled !== decoded) decoded.recycle()
        return lumaOf(scaled, side).also { scaled.recycle() }
    }

    private fun decodeHistogram(uriString: String): IntArray? {
        val uri = Uri.parse(uriString)
        val bounds = decodeBounds(uri) ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeForMinSide(minOf(bounds.outWidth, bounds.outHeight), DECODE_TARGET)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)
            ?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null

        // A global colour distribution is rotation-invariant, so EXIF orientation is irrelevant here.
        val scaled = Bitmap.createScaledBitmap(decoded, HIST_SIDE, HIST_SIDE, true)
        if (scaled !== decoded) decoded.recycle()
        val pixels = IntArray(HIST_SIDE * HIST_SIDE)
        scaled.getPixels(pixels, 0, HIST_SIDE, 0, 0, HIST_SIDE, HIST_SIDE)
        scaled.recycle()

        val histogram = IntArray(ColorHistogram.SIZE)
        for (pixel in pixels) {
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            histogram[ColorHistogram.binIndex(r, g, b)]++
        }
        return histogram
    }

    private fun decodeBounds(uri: Uri): BitmapFactory.Options? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // decodeStream always returns null with inJustDecodeBounds. Only outWidth/outHeight are set.
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, options) }
        return options
    }

    /** Null when the file cannot be opened. A missing or unparsable EXIF block reads as normal. */
    private fun readOrientation(uri: Uri): Int? = try {
        context.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    } catch (e: IOException) {
        SievaLog.w("orientation unreadable for $uri", e)
        null
    } catch (e: SecurityException) {
        SievaLog.w("orientation unreadable for $uri", e)
        null
    }

    private fun lumaOf(bitmap: Bitmap, side: Int): FloatArray {
        val pixels = IntArray(side * side)
        bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
        return FloatArray(side * side) { i ->
            val pixel = pixels[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            0.299f * r + 0.587f * g + 0.114f * b
        }
    }

    private fun orient(grid: FloatArray, side: Int, orientation: Int): FloatArray {
        if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
            return grid
        }
        val out = FloatArray(side * side)
        for (y in 0 until side) {
            for (x in 0 until side) {
                val source = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> y to (side - 1 - x)
                    ExifInterface.ORIENTATION_ROTATE_180 -> (side - 1 - x) to (side - 1 - y)
                    ExifInterface.ORIENTATION_ROTATE_270 -> (side - 1 - y) to x
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> (side - 1 - x) to y
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> x to (side - 1 - y)
                    ExifInterface.ORIENTATION_TRANSPOSE -> y to x
                    ExifInterface.ORIENTATION_TRANSVERSE -> (side - 1 - y) to (side - 1 - x)
                    else -> x to y
                }
                out[y * side + x] = grid[source.second * side + source.first]
            }
        }
        return out
    }

    private fun sampleSizeForMinSide(minSide: Int, target: Int): Int {
        var sample = 1
        while (minSide / (sample * 2) >= target) sample *= 2
        return sample
    }

    private fun sampleSizeForCap(width: Int, height: Int, cap: Long): Int {
        var sample = 1
        while ((width.toLong() / sample) * (height.toLong() / sample) > cap) sample *= 2
        return sample
    }

    private fun hashPixels(hasher: XxHash64, pixels: IntArray) {
        val buffer = ByteArray(PIXEL_CHUNK * 4)
        var i = 0
        while (i < pixels.size) {
            val count = minOf(PIXEL_CHUNK, pixels.size - i)
            var b = 0
            for (j in 0 until count) {
                writeIntLe(buffer, b, pixels[i + j])
                b += 4
            }
            hasher.update(buffer, 0, count * 4)
            i += count
        }
    }

    private fun writeIntLe(data: ByteArray, offset: Int, value: Int) {
        data[offset] = value.toByte()
        data[offset + 1] = (value ushr 8).toByte()
        data[offset + 2] = (value ushr 16).toByte()
        data[offset + 3] = (value ushr 24).toByte()
    }

    private companion object {
        const val GIF_MIME = "image/gif"
        const val DECODE_TARGET = 64
        const val FRAME_SIDE = 256
        const val HIST_SIDE = 16
        const val PIXEL_CAP = 4_000_000L
        const val PIXEL_CHUNK = 8_192
    }
}
