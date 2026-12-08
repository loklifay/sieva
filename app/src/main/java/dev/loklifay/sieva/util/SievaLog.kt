package dev.loklifay.sieva.util

import android.util.Log

/** Single logging seam for the app. */
object SievaLog {
    private const val TAG = "Sieva"

    fun d(message: String) {
        Log.d(TAG, message)
    }

    fun w(message: String, throwable: Throwable? = null) {
        Log.w(TAG, message, throwable)
    }

    fun e(message: String, throwable: Throwable? = null) {
        Log.e(TAG, message, throwable)
    }
}
