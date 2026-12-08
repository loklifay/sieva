package dev.loklifay.sieva.util

import android.content.Context
import android.text.format.Formatter

/** Human file size in the device's locale (e.g. "1.2 MB" / "1,2 МБ"). */
fun formatBytes(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
