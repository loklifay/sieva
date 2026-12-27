package dev.loklifay.sieva.update

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject

/** Keeps one APK in the cache. A file without the `.part` suffix has passed the digest check. */
class UpdateDownloader internal constructor(
    cacheDir: File,
    private val server: ReleaseServer,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(@ApplicationContext context: Context, server: ReleaseServer) :
        this(context.cacheDir, server, Dispatchers.IO)

    private val directory = File(cacheDir, "updates")

    suspend fun downloaded(release: AppRelease): File? =
        withContext(io) { fileOf(release).takeIf { it.length() == release.sizeBytes } }

    /** [onProgress] receives 0..1. */
    @Throws(IOException::class)
    suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): Unit = withContext(io) {
        clear()
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create $directory")
        val target = fileOf(release)
        val partial = File(directory, "${target.name}.part")
        try {
            val digest = fetch(release, partial, onProgress)
            if (!digest.equals(release.sha256, ignoreCase = true)) throw IOException("SHA-256 of the APK is $digest")
            if (!partial.renameTo(target)) throw IOException("Cannot rename $partial")
        } finally {
            partial.delete()
        }
    }

    suspend fun clear() {
        withContext(io) { directory.listFiles().orEmpty().forEach { it.delete() } }
    }

    private suspend fun fetch(release: AppRelease, partial: File, onProgress: (Float) -> Unit): String =
        withContext(io) {
            val digest = MessageDigest.getInstance("SHA-256")
            server.openApk(release.apkUrl).use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var received = 0L
                    var reported = 0L
                    while (true) {
                        val read = input.read(buffer)
                        ensureActive()
                        if (read < 0) break
                        received += read
                        if (received > release.sizeBytes) throw IOException("The APK is longer than announced")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        val percent = received * PERCENT / release.sizeBytes
                        if (percent > reported) {
                            reported = percent
                            onProgress(percent / PERCENT.toFloat())
                        }
                    }
                }
            }
            digest.digest().toHexString()
        }

    private fun fileOf(release: AppRelease) =
        File(directory, "sieva-${release.versionCode}-${release.sha256.take(DIGEST_CHARS)}.apk")

    private companion object {
        const val PERCENT = 100L
        const val DIGEST_CHARS = 8
    }
}
