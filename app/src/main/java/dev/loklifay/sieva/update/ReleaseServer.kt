package dev.loklifay.sieva.update

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject

/** Calls block. A seam for JVM tests. */
interface ReleaseServer {
    @Throws(IOException::class)
    fun latestRelease(): String

    @Throws(IOException::class)
    fun openApk(url: String): InputStream
}

/** The app's only network access. */
class GitHubReleases @Inject constructor() : ReleaseServer {
    // GitHub leaves drafts and prereleases out of "latest".
    override fun latestRelease(): String =
        open(LATEST_RELEASE, "application/vnd.github+json").bufferedReader().use { it.readText() }

    override fun openApk(url: String): InputStream = open(url, "application/octet-stream")

    private fun open(url: String, accept: String): InputStream {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("Accept", accept)
        // The default names the phone model and the Android build.
        connection.setRequestProperty("User-Agent", "Sieva")
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("HTTP $code for $url")
        }
        return connection.inputStream
    }

    private companion object {
        const val LATEST_RELEASE = "https://api.github.com/repos/loklifay/sieva/releases/latest"
        const val TIMEOUT_MS = 20_000
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class UpdateModule {
    @Binds
    abstract fun releaseServer(server: GitHubReleases): ReleaseServer
}
