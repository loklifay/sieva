package dev.loklifay.sieva.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AppReleaseTest {
    @Test
    fun `a tag gives the version code of its build date`() {
        assertEquals(20_261_213, versionCodeOfTag("v2026.12.13"))
        assertEquals(20_270_105, versionCodeOfTag("2027.1.5"))
    }

    @Test
    fun `a tag of another shape gives nothing`() {
        assertNull(versionCodeOfTag("v2026.12"))
        assertNull(versionCodeOfTag("v2026.12.13-beta"))
    }

    @Test
    fun `the APK is picked among the files of a release`() {
        val release = parseGitHubRelease(json(asset("sieva.mapping.txt.gz"), asset("sieva-2026.12.11.apk")))

        assertEquals("2026.12.11", release?.versionName)
        assertEquals("https://github.com/sieva-2026.12.11.apk", release?.apkUrl)
        assertEquals("abc", release?.sha256)
    }

    @Test
    fun `a release that cannot be verified is not offered`() {
        assertNull(parseGitHubRelease(json(asset("sieva.apk", digest = "null"))))
        assertNull(parseGitHubRelease(json(asset("sieva.apk", scheme = "http"))))
        assertNull(parseGitHubRelease(json(asset("a.apk"), asset("b.apk"))))
        assertNull(parseGitHubRelease(json()))
    }

    private fun json(vararg assets: String) =
        """{"tag_name":"v2026.12.11","body":"### New","draft":false,"assets":[${assets.joinToString()}]}"""

    private fun asset(name: String, digest: String = "\"sha256:abc\"", scheme: String = "https") =
        """{"name":"$name","size":7,"digest":$digest,"browser_download_url":"$scheme://github.com/$name","id":1}"""
}
