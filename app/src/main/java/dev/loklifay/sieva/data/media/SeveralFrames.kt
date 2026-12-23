package dev.loklifay.sieva.data.media

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream

/**
 * Whether the header allows more frames than BitmapFactory decodes: animated WebP or PNG, HEIF or AVIF sequence.
 * A malformed header counts as one that does. Throws when the file ends early.
 */
internal fun mayHoldSeveralFrames(stream: InputStream): Boolean {
    val input = DataInputStream(BufferedInputStream(stream))
    val start = ByteArray(START_BYTES).also(input::readFully)
    return when {
        start.tagAt(0) == "RIFF" && start.tagAt(8) == "WEBP" -> isAnimatedWebp(input)
        start.copyOf(PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE) -> isAnimatedPng(input, start.intAt(8))
        start.tagAt(4) == "ftyp" -> isSequence(input, start.intAt(0), start.tagAt(8))
        else -> false
    }
}

/** The animation flag is in the first byte of VP8X, which only the extended format has. */
private fun isAnimatedWebp(input: DataInputStream): Boolean {
    if (input.readTag() != "VP8X") return false
    input.readInt()
    return input.readUnsignedByte() and WEBP_ANIMATION_FLAG != 0
}

/** An animated PNG has an acTL chunk before the first IDAT. */
private fun isAnimatedPng(input: DataInputStream, firstLength: Int): Boolean {
    var length = firstLength
    repeat(MAX_PNG_CHUNKS) {
        when (input.readTag()) {
            "acTL" -> return true
            "IDAT", "IEND" -> return false
        }
        if (length < 0) return true
        input.skipFully(length + PNG_CRC_BYTES)
        length = input.readInt()
    }
    return true
}

/** A sequence is declared by the main brand or a compatible one. Those fill the rest of the box. */
private fun isSequence(input: DataInputStream, boxBytes: Int, majorBrand: String): Boolean {
    if (boxBytes !in FTYP_MIN_BYTES..FTYP_MAX_BYTES) return true
    input.readInt()
    val compatible = List((boxBytes - FTYP_MIN_BYTES) / TAG_BYTES) { input.readTag() }
    return majorBrand in SEQUENCE_BRANDS || compatible.any { it in SEQUENCE_BRANDS }
}

private fun DataInputStream.skipFully(count: Long) {
    var left = count
    while (left > 0) {
        val skipped = skip(left)
        if (skipped > 0) {
            left -= skipped
        } else {
            readByte()
            left--
        }
    }
}

private fun DataInputStream.readTag(): String = ByteArray(TAG_BYTES).also(::readFully).tagAt(0)

private fun ByteArray.tagAt(offset: Int): String = String(this, offset, TAG_BYTES, Charsets.ISO_8859_1)

private fun ByteArray.intAt(offset: Int): Int =
    (0 until Int.SIZE_BYTES).fold(0) { value, i -> value shl Byte.SIZE_BITS or (this[offset + i].toInt() and 0xFF) }

private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
private val SEQUENCE_BRANDS = setOf("avis", "msf1", "hevc", "hevx")

private const val TAG_BYTES = 4

// Three words: the RIFF header, the PNG signature with the first chunk length, or the start of ftyp.
private const val START_BYTES = 12
private const val WEBP_ANIMATION_FLAG = 0x02
private const val PNG_CRC_BYTES = 4L

// Real files have tens of chunks before the pixels and tens of brands.
private const val MAX_PNG_CHUNKS = 1_000

// Size, type, main brand and its version.
private const val FTYP_MIN_BYTES = 16
private const val FTYP_MAX_BYTES = 1_024
