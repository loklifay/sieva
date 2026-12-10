package dev.loklifay.sieva.data.cache

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** A store file whose contents do not match its format. The reader rejects it as a whole. */
internal class CorruptStoreException(message: String) : IOException(message)

/**
 * Replaces this file with what [write] produces, so a reader sees the old contents or the new ones,
 * never a torn mix. The temp name is fixed, so callers must serialize writes to the same file.
 */
internal fun File.writeAtomically(write: (DataOutputStream) -> Unit) {
    val temp = atomicTempFile()
    try {
        parentFile?.mkdirs()
        FileOutputStream(temp).use { stream ->
            val output = DataOutputStream(BufferedOutputStream(stream))
            write(output)
            output.flush()
            stream.fd.sync()
        }
        try {
            Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        temp.delete()
    }
}

internal fun File.atomicTempFile(): File = File(parentFile, "$name.tmp")

/** Deletes this file and a temp left by an interrupted [writeAtomically]. Returns false if either remains. */
internal fun File.deleteWithTemp(): Boolean {
    val temp = atomicTempFile()
    val deleted = delete() || !exists()
    return (temp.delete() || !temp.exists()) && deleted
}

internal fun requireFormat(condition: Boolean, message: () -> String) {
    if (!condition) throw CorruptStoreException(message())
}
