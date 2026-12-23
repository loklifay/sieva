package dev.loklifay.sieva.data.media

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.annotation.RequiresApi
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class MediaStoreSource(private val context: Context) : MediaSource, GalleryIds, CurrentFiles {
    override suspend fun items(kind: MediaKind, minSizeBytes: Long): List<MediaItem> = withContext(Dispatchers.IO) {
        val collection = collectionOf(kind)
        val projection = listOfNotNull(
            MediaColumns._ID,
            MediaColumns.DISPLAY_NAME,
            MediaColumns.SIZE,
            MediaColumns.DATE_MODIFIED,
            folderColumn(),
            WIDTH.takeIf { kind != MediaKind.AUDIO },
            HEIGHT.takeIf { kind != MediaKind.AUDIO },
            // An unknown column throws, so each is asked for only where it exists.
            ORIENTATION.takeIf { hasOrientation(kind) },
            BUCKET.takeIf { hasBucket(kind) },
            DURATION.takeIf { kind != MediaKind.PHOTO },
            FAVORITE.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.R },
        ).toTypedArray()
        val selection = if (minSizeBytes > 0) "${MediaColumns.SIZE} >= ?" else null
        val arguments = if (minSizeBytes > 0) arrayOf(minSizeBytes.toString()) else null

        val results = ArrayList<MediaItem>()
        query(collection, projection, selection, arguments).use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaColumns._ID)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaColumns.SIZE)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaColumns.DISPLAY_NAME)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaColumns.DATE_MODIFIED)
            val folderColumn = cursor.getColumnIndexOrThrow(folderColumn())
            // -1 where the column was not asked for.
            val widthColumn = cursor.getColumnIndex(WIDTH)
            val heightColumn = cursor.getColumnIndex(HEIGHT)
            val orientationColumn = cursor.getColumnIndex(ORIENTATION)
            val bucketColumn = cursor.getColumnIndex(BUCKET)
            val durationColumn = cursor.getColumnIndex(DURATION)
            val favoriteColumn = cursor.getColumnIndex(FAVORITE)

            cursor.forEachRow {
                val size = cursor.getLong(sizeColumn)
                if (size <= 0) return@forEachRow
                val id = cursor.getLong(idColumn)
                val folder = folderOf(cursor.getString(folderColumn))
                val (width, height) = displayedSize(
                    cursor.intOrZero(widthColumn),
                    cursor.intOrZero(heightColumn),
                    cursor.intOrZero(orientationColumn),
                )
                results.add(
                    MediaItem(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        displayName = cursor.getString(nameColumn) ?: id.toString(),
                        sizeBytes = size,
                        width = width,
                        height = height,
                        dateModifiedSeconds = cursor.getLong(modifiedColumn),
                        bucketName = cursor.bucketName(bucketColumn, folder),
                        relativePath = folder,
                        isFavorite = cursor.intOrZero(favoriteColumn) != 0,
                        kind = kind,
                        durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0,
                    ),
                )
            }
        }
        results
    }

    override suspend fun albums(kinds: Set<MediaKind>): List<GalleryAlbum> = withContext(Dispatchers.IO) {
        val tallies = LinkedHashMap<String, AlbumTally>()
        // Photos and videos come first, so an album they share with audio keeps a picture for its cover.
        kinds.sorted().forEach { tallyAlbums(it, tallies) }
        tallies.entries
            .map { (name, tally) ->
                GalleryAlbum(name, tally.count, tally.coverUri, tally.coverDateModifiedSeconds, tally.coverSizeBytes)
            }
            .sortedByDescending { it.count }
    }

    // MediaStore does not support GROUP BY. Rows arrive newest first, so the first id per bucket is the cover.
    private suspend fun tallyAlbums(kind: MediaKind, tallies: MutableMap<String, AlbumTally>) {
        val collection = collectionOf(kind)
        val bucketSource = if (hasBucket(kind)) BUCKET else folderColumn()
        val order = "${MediaColumns.DATE_MODIFIED} DESC"
        val projection = arrayOf(MediaColumns._ID, bucketSource, MediaColumns.DATE_MODIFIED, MediaColumns.SIZE)
        query(collection, projection, order = order).use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaColumns._ID)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaColumns.DATE_MODIFIED)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaColumns.SIZE)
            val sourceColumn = cursor.getColumnIndexOrThrow(bucketSource)
            cursor.forEachRow {
                val source = cursor.getString(sourceColumn)
                val bucket = (if (hasBucket(kind)) source else bucketOf(folderOf(source))) ?: return@forEachRow
                val tally = tallies.getOrPut(bucket) {
                    val uri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn)).toString()
                    AlbumTally(
                        coverUri = uri.takeIf { kind == MediaKind.PHOTO },
                        coverDateModifiedSeconds = cursor.getLong(modifiedColumn),
                        coverSizeBytes = cursor.getLong(sizeColumn),
                    )
                }
                tally.count++
            }
        }
    }

    override suspend fun favoriteIds(kind: MediaKind, ids: Collection<Long>): Set<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || ids.isEmpty()) return emptySet()
        return withContext(Dispatchers.IO) {
            val favourites = HashSet<Long>()
            queryByIds(kind, ids, arrayOf(MediaColumns._ID), "$FAVORITE = 1") { cursor ->
                favourites.add(cursor.getLong(cursor.getColumnIndexOrThrow(MediaColumns._ID)))
            }
            favourites
        }
    }

    override suspend fun fingerprints(kind: MediaKind, ids: Collection<Long>): Map<Long, MediaFingerprint> =
        withContext(Dispatchers.IO) {
            val found = HashMap<Long, MediaFingerprint>()
            // A plain query leaves trashed and pending files out.
            queryByIds(kind, ids, FINGERPRINT_COLUMNS) { cursor ->
                val (id, fingerprint) = cursor.fingerprint()
                found[id] = fingerprint
            }
            found
        }

    override suspend fun existingIds(kind: MediaKind): Set<Long> = withContext(Dispatchers.IO) {
        val ids = HashSet<Long>()
        queryEverything(kind, arrayOf(MediaColumns._ID)) { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaColumns._ID)
            cursor.forEachRow { ids.add(cursor.getLong(idColumn)) }
        }
        ids
    }

    override suspend fun existingItems(kind: MediaKind): Map<Long, MediaFingerprint?> = withContext(Dispatchers.IO) {
        val items = HashMap<Long, MediaFingerprint?>()
        queryEverything(kind, FINGERPRINT_COLUMNS) { cursor ->
            cursor.forEachRow {
                val (id, fingerprint) = cursor.fingerprint()
                items[id] = fingerprint
            }
        }
        items
    }

    private fun Cursor.fingerprint(): Pair<Long, MediaFingerprint> {
        val id = getLong(getColumnIndexOrThrow(MediaColumns._ID))
        return id to MediaFingerprint(
            sizeBytes = getLong(getColumnIndexOrThrow(MediaColumns.SIZE)),
            dateModifiedSeconds = getLong(getColumnIndexOrThrow(MediaColumns.DATE_MODIFIED)),
            // Same fallback as in items(), so the fingerprints compare equal.
            displayName = getString(getColumnIndexOrThrow(MediaColumns.DISPLAY_NAME)) ?: id.toString(),
        )
    }

    private suspend fun queryByIds(
        kind: MediaKind,
        ids: Collection<Long>,
        projection: Array<String>,
        condition: String? = null,
        read: (Cursor) -> Unit,
    ) {
        ids.distinct().chunked(ID_BATCH).forEach { batch ->
            val among = "${MediaColumns._ID} IN (${batch.joinToString(",") { "?" }})"
            val selection = listOfNotNull(condition, among).joinToString(" AND ")
            query(collectionOf(kind), projection, selection, batch.map { it.toString() }.toTypedArray()).use { cursor ->
                cursor.forEachRow { read(cursor) }
            }
        }
    }

    /** Includes trashed and pending files on Android 11+. */
    private suspend fun queryEverything(kind: MediaKind, projection: Array<String>, read: suspend (Cursor) -> Unit) {
        val collection = collectionOf(kind)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.contentResolver.query(collection, projection, includeTrashedAndPending(), null)
                ?: error(NULL_CURSOR)
        } else {
            query(collection, projection)
        }
        cursor.use { read(it) }
    }

    // A null cursor means the provider is unavailable. An empty list would make callers prune user state.
    private fun query(
        collection: Uri,
        projection: Array<String>,
        selection: String? = null,
        arguments: Array<String>? = null,
        order: String? = null,
    ): Cursor = context.contentResolver.query(collection, projection, selection, arguments, order)
        ?: error(NULL_CURSOR)

    @RequiresApi(Build.VERSION_CODES.R)
    private fun includeTrashedAndPending(): Bundle = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    }

    private class AlbumTally(
        val coverUri: String?,
        val coverDateModifiedSeconds: Long,
        val coverSizeBytes: Long,
    ) {
        var count = 0
    }

    private companion object {
        // Below SQLite's default limit of 999 bound arguments.
        const val ID_BATCH = 500
        const val NULL_CURSOR = "MediaStore returned a null cursor"

        // The constants sit in different classes by API level, the column names are the same everywhere.
        const val WIDTH = MediaStore.Images.Media.WIDTH
        const val HEIGHT = MediaStore.Images.Media.HEIGHT
        const val ORIENTATION = MediaStore.Images.Media.ORIENTATION
        const val BUCKET = MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        const val DURATION = MediaStore.Video.Media.DURATION
        const val FAVORITE = "is_favorite"

        val FINGERPRINT_COLUMNS = arrayOf(
            MediaColumns._ID,
            MediaColumns.SIZE,
            MediaColumns.DATE_MODIFIED,
            MediaColumns.DISPLAY_NAME,
        )
    }
}

private const val ROWS_PER_CANCELLATION_CHECK = 64

/** Throws once the coroutine is cancelled. */
private suspend inline fun Cursor.forEachRow(read: () -> Unit) {
    val coroutineContext = currentCoroutineContext()
    var row = 0
    while (moveToNext()) {
        if (row++ % ROWS_PER_CANCELLATION_CHECK == 0) coroutineContext.ensureActive()
        read()
    }
}

private fun collectionOf(kind: MediaKind): Uri {
    val volumes = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    return when (kind) {
        MediaKind.PHOTO -> if (volumes) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        MediaKind.VIDEO -> if (volumes) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        MediaKind.AUDIO -> if (volumes) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
    }
}

/** Below Android 10 only the images table has the column. */
private fun hasOrientation(kind: MediaKind): Boolean =
    kind == MediaKind.PHOTO || kind == MediaKind.VIDEO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/** Below Android 10 the audio table has no buckets and the folder name is used. */
private fun hasBucket(kind: MediaKind): Boolean =
    kind != MediaKind.AUDIO || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

private fun Cursor.bucketName(column: Int, folder: String?): String? =
    if (column >= 0) getString(column) else bucketOf(folder)

private fun Cursor.intOrZero(column: Int): Int = if (column >= 0) getInt(column) else 0

private fun bucketOf(folder: String?): String? =
    folder?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { null }

/** RELATIVE_PATH exists from Q. Below it the absolute DATA column is used. */
@Suppress("DEPRECATION")
private fun folderColumn(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    MediaColumns.RELATIVE_PATH
} else {
    MediaColumns.DATA
}

private fun folderOf(raw: String?): String? = when {
    raw.isNullOrEmpty() -> null
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> raw
    else -> raw.substringBeforeLast('/', missingDelimiterValue = "").ifEmpty { null }?.plus('/')
}

/** Swaps the stored WIDTH/HEIGHT for a 90/270 degree ORIENTATION, to match the picture as shown and hashed. */
internal fun displayedSize(width: Int, height: Int, orientationDegrees: Int): Pair<Int, Int> =
    if (orientationDegrees % 180 == 90 || orientationDegrees % 180 == -90) height to width else width to height
