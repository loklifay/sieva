package dev.loklifay.sieva.data.media

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException

class SeveralFramesTest {
    @Test
    fun `an extended WebP is animated only with the animation flag`() {
        assertTrue(check(webp("VP8X", flags = 0x02)))
        assertTrue(check(webp("VP8X", flags = 0x3E)))
        // Every other flag: ICC profile, alpha, EXIF and XMP.
        assertFalse(check(webp("VP8X", flags = 0x3C)))
        assertFalse(check(webp("VP8 ", flags = 0x02)))
        assertFalse(check(webp("VP8L", flags = 0x02)))
    }

    @Test
    fun `a PNG is animated with acTL before the pixels`() {
        assertTrue(check(png("IHDR" to 13, "tEXt" to 40_000, "acTL" to 8, "IDAT" to 10)))
        assertFalse(check(png("IHDR" to 13, "tEXt" to 40_000, "IDAT" to 10, "acTL" to 8)))
        assertFalse(check(png("IHDR" to 13, "PLTE" to 0, "IDAT" to 10)))
    }

    @Test
    fun `a PNG that cannot be walked to its pixels is not taken for a still`() {
        assertTrue(check(png(*Array(2_000) { "tEXt" to 1 })))
        assertTrue(check(PNG_SIGNATURE + bytes { writeInt(-1); writeBytes("IHDR") }))
        assertThrows(EOFException::class.java) { check(png("IHDR" to 13)) }
    }

    @Test
    fun `HEIF and AVIF sequences are told by any of their brands`() {
        assertFalse(check(ftyp("heic", "mif1", "heic", "miaf")))
        assertFalse(check(ftyp("avif", "mif1", "miaf")))
        assertTrue(check(ftyp("avis", "avif", "miaf")))
        assertTrue(check(ftyp("avif", "mif1", "avis")))
        assertTrue(check(ftyp("hevc", "mif1")))
        assertTrue(check(ftyp("heic", "mif1", "msf1")))
    }

    @Test
    fun `an ftyp box of an unusable size is not taken for a still`() {
        assertTrue(check(bytes { writeInt(1); writeBytes("ftypheic"); writeLong(24) }))
    }

    @Test
    fun `other formats are stills`() {
        assertFalse(check(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(20)))
    }

    private fun check(file: ByteArray): Boolean = mayHoldSeveralFrames(ByteArrayInputStream(file))

    private fun webp(chunk: String, flags: Int) = bytes {
        writeBytes("RIFF")
        writeInt(0)
        writeBytes("WEBP$chunk")
        writeInt(0)
        writeByte(flags)
    }

    private fun png(vararg chunks: Pair<String, Int>) = PNG_SIGNATURE + bytes {
        for ((type, length) in chunks) {
            writeInt(length)
            writeBytes(type)
            write(ByteArray(length + CRC_BYTES))
        }
    }

    private fun ftyp(major: String, vararg compatible: String) = bytes {
        writeInt(16 + 4 * compatible.size)
        writeBytes("ftyp$major")
        writeInt(0)
        compatible.forEach(::writeBytes)
    }

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        const val CRC_BYTES = 4
    }
}
