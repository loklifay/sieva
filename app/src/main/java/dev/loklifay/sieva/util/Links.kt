package dev.loklifay.sieva.util

import androidx.compose.ui.platform.UriHandler

object Links {
    const val REPOSITORY = "https://github.com/loklifay/sieva"
    const val GPL = "https://www.gnu.org/licenses/gpl-3.0.html"
    const val APACHE = "https://www.apache.org/licenses/LICENSE-2.0"
    const val LUCIDE_LICENSE = "https://lucide.dev/license"
}

/** Opens [url] in a browser. Logs only when none is available. */
fun UriHandler.openSafely(url: String) {
    try {
        openUri(url)
    } catch (e: IllegalArgumentException) {
        SievaLog.w("No app can open $url", e)
    }
}
