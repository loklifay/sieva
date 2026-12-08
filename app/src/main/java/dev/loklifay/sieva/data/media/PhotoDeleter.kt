package dev.loklifay.sieva.data.media

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.loklifay.sieva.util.SievaLog

/** What happened to one photo deleted directly (below Android 11). */
sealed interface SingleDelete {
    data object Deleted : SingleDelete

    data object NotDeleted : SingleDelete

    /** Android 10: the user must allow changing this one photo. After an OK result, delete it again. */
    data class NeedsConsent(val intentSender: IntentSender) : SingleDelete
}

/**
 * Removes photos through MediaStore. Android 11+ uses a system request ([createRequest]). Below it every
 * photo is a direct delete ([deleteOne]), which on Android 10 may need per-photo consent. Run off the main thread.
 */
class PhotoDeleter(private val context: Context, private val sdkInt: Int = Build.VERSION.SDK_INT) {

    /** Whether the system confirms a whole batch ([createRequest]). Otherwise [deleteOne] runs per photo. */
    val usesSystemRequest: Boolean get() = sdkInt >= Build.VERSION_CODES.R

    /** The OS trash exists from Android 11. Below it every deletion is permanent. */
    val trashSupported: Boolean get() = usesSystemRequest

    /** The most photos one [createRequest] may carry. */
    val maxPerRequest: Int get() = if (usesSystemRequest) MAX_URIS_PER_REQUEST else Int.MAX_VALUE

    /**
     * The system request for [uris]. An OK result means done.
     * Throws [IllegalArgumentException] if the system refuses it.
     */
    fun createRequest(uris: List<String>, permanent: Boolean): IntentSender {
        check(usesSystemRequest) { "system delete requests need Android 11" }
        val resolver = context.contentResolver
        val parsed = uris.map(Uri::parse)
        val pending = if (permanent) {
            MediaStore.createDeleteRequest(resolver, parsed)
        } else {
            MediaStore.createTrashRequest(resolver, parsed, true)
        }
        return pending.intentSender
    }

    /** A trash request without an OS trash becomes a permanent delete. */
    fun effectivePermanent(permanent: Boolean): Boolean {
        if (permanent || trashSupported) return permanent
        SievaLog.w("trash requested on API $sdkInt, which has none; deleting permanently")
        return true
    }

    // Boundary: one failing photo must not abort the deletion.
    @Suppress("TooGenericExceptionCaught")
    fun deleteOne(uri: String): SingleDelete = try {
        if (context.contentResolver.delete(Uri.parse(uri), null, null) > 0) {
            SingleDelete.Deleted
        } else {
            SievaLog.w("delete removed nothing for $uri")
            SingleDelete.NotDeleted
        }
    } catch (securityException: SecurityException) {
        if (sdkInt >= Build.VERSION_CODES.Q && securityException is RecoverableSecurityException) {
            SingleDelete.NeedsConsent(securityException.userAction.actionIntent.intentSender)
        } else {
            SievaLog.w("delete refused for $uri", securityException)
            SingleDelete.NotDeleted
        }
    } catch (e: Exception) {
        SievaLog.w("delete failed for $uri", e)
        SingleDelete.NotDeleted
    }

    companion object {
        // Android 16 rejects a createTrashRequest/createDeleteRequest carrying more URIs than this.
        const val MAX_URIS_PER_REQUEST = 2000
    }
}
