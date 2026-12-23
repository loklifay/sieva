package dev.loklifay.sieva.util

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter

/** Human file size in the device's locale (e.g. "1.2 MB" / "1,2 МБ"). */
fun formatBytes(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/** A media length as `mm:ss` or `h:mm:ss`. */
fun formatDuration(milliseconds: Long): String = DateUtils.formatElapsedTime(milliseconds / MS_PER_SECOND)

private const val MS_PER_SECOND = 1_000L
