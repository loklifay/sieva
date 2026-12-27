package dev.loklifay.sieva.update

import dev.loklifay.sieva.util.SievaLog
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** [notes] is Markdown. */
@Serializable
data class AppRelease(
    val versionName: String,
    val versionCode: Int,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    val sha256: String,
)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val body: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

/** [digest] is `sha256:<hex>`. */
@Serializable
private data class GitHubAsset(
    val name: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)

internal val updateJson = Json { ignoreUnknownKeys = true }

/**
 * Reads GitHub's answer. Null when the release has no single APK with a SHA-256 digest.
 * https://docs.github.com/en/rest/releases/releases#get-the-latest-release
 */
internal fun parseGitHubRelease(json: String): AppRelease? {
    val release = updateJson.decodeFromString<GitHubRelease>(json)
    val versionCode = versionCodeOfTag(release.tagName)
    val apk = release.assets.singleOrNull { it.name.endsWith(".apk") }
        ?.takeIf { it.downloadUrl.startsWith("https://") && it.size > 0 }
    val sha256 = apk?.digest?.takeIf { it.startsWith(SHA256_PREFIX) }?.removePrefix(SHA256_PREFIX)
    if (versionCode == null || apk == null || sha256 == null) {
        SievaLog.w("Release ${release.tagName} holds no APK that can be verified")
        return null
    }
    return AppRelease(
        versionName = release.tagName.removePrefix("v"),
        versionCode = versionCode,
        notes = release.body.orEmpty(),
        apkUrl = apk.downloadUrl,
        sizeBytes = apk.size,
        sha256 = sha256,
    )
}

/** Must match `versionCode` in `app/build.gradle.kts`. */
internal fun versionCodeOfTag(tag: String): Int? {
    val (year, month, day) = RELEASE_TAG.matchEntire(tag)?.destructured ?: return null
    return year.toInt() * YEAR_FACTOR + month.toInt() * MONTH_FACTOR + day.toInt()
}

private val RELEASE_TAG = Regex("""v?(\d{4})\.(\d{1,2})\.(\d{1,2})""")
private const val SHA256_PREFIX = "sha256:"
private const val YEAR_FACTOR = 10_000
private const val MONTH_FACTOR = 100
