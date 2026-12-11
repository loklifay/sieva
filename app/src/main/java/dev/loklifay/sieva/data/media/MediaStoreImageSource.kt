package dev.loklifay.sieva.data.media

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.GalleryImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lists the gallery's images through MediaStore, applying the minimum size in the query. */
class MediaStoreImageSource(private val context: Context) : GalleryImageSource, GalleryIds {
    override suspend fun images(minSizeBytes: Long): List<GalleryImage> = withContext(Dispatchers.IO) {
        val collection = imagesCollection()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.ORIENTATION,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            folderColumn(),
            // IS_FAVORITE exists only on R+. An unknown column throws.
        ).let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it + MediaStore.MediaColumns.IS_FAVORITE else it
        }
        val selection = if (minSizeBytes > 0) "${MediaStore.Images.Media.SIZE} >= ?" else null
        val arguments = if (minSizeBytes > 0) arrayOf(minSizeBytes.toString()) else null

        val results = ArrayList<GalleryImage>()
        // A null cursor means the provider is unavailable. An empty list would make callers prune user state.
        val cursor = context.contentResolver.query(collection, projection, selection, arguments, null)
            ?: error("MediaStore returned a null cursor for the images query")
        cursor.use {
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val widthColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val heightColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            val orientationColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.ORIENTATION)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val bucketColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val folderColumn = cursor.getColumnIndexOrThrow(folderColumn())
            // -1 before R.
            val favoriteColumn = cursor.getColumnIndex(MediaStore.MediaColumns.IS_FAVORITE)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val size = cursor.getLong(sizeColumn)
                if (size <= 0) continue
                val (width, height) = displayedSize(
                    cursor.getInt(widthColumn),
                    cursor.getInt(heightColumn),
                    cursor.getInt(orientationColumn),
                )
                results.add(
                    GalleryImage(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id).toString(),
                        displayName = cursor.getString(nameColumn) ?: id.toString(),
                        sizeBytes = size,
                        width = width,
                        height = height,
                        dateModifiedSeconds = cursor.getLong(modifiedColumn),
                        bucketName = if (cursor.isNull(bucketColumn)) null else cursor.getString(bucketColumn),
                        relativePath = folderOf(cursor.getString(folderColumn)),
                        isFavorite = favoriteColumn >= 0 && cursor.getInt(favoriteColumn) != 0,
                    ),
                )
            }
        }
        results
    }

    override suspend fun albums(): List<GalleryAlbum> = withContext(Dispatchers.IO) {
        val collection = imagesCollection()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
        )

        // MediaStore does not support GROUP BY. Rows arrive newest first, so the first id per bucket is the cover.
        val tallies = LinkedHashMap<String, AlbumTally>()
        val cursor = context.contentResolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_MODIFIED} DESC",
        ) ?: error("MediaStore returned a null cursor for the albums query")
        cursor.use {
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val bucket = if (cursor.isNull(bucketColumn)) continue else cursor.getString(bucketColumn)
                val tally = tallies.getOrPut(bucket) {
                    AlbumTally(ContentUris.withAppendedId(collection, cursor.getLong(idColumn)).toString())
                }
                tally.count++
            }
        }
        tallies.entries
            .map { (name, tally) -> GalleryAlbum(name, tally.count, tally.cover) }
            .sortedByDescending { it.count }
    }

    override suspend fun favoriteIds(ids: Collection<Long>): Set<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || ids.isEmpty()) return emptySet()
        return withContext(Dispatchers.IO) {
            val collection = imagesCollection()
            val projection = arrayOf(MediaStore.Images.Media._ID)
            val favourites = HashSet<Long>()
            ids.distinct().chunked(FAVORITES_BATCH).forEach { batch ->
                val selection = "${MediaStore.MediaColumns.IS_FAVORITE} = 1 AND " +
                    "${MediaStore.Images.Media._ID} IN (${batch.joinToString(",") { "?" }})"
                val arguments = batch.map { it.toString() }.toTypedArray()
                val cursor = context.contentResolver.query(collection, projection, selection, arguments, null)
                    ?: error("MediaStore returned a null cursor for the favourites query")
                cursor.use {
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    while (cursor.moveToNext()) favourites.add(cursor.getLong(idColumn))
                }
            }
            favourites
        }
    }

    override suspend fun existingIds(): Set<Long> = withContext(Dispatchers.IO) {
        val ids = HashSet<Long>()
        queryEveryImage(arrayOf(MediaStore.Images.Media._ID)) { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            while (cursor.moveToNext()) ids.add(cursor.getLong(idColumn))
        }
        ids
    }

    override suspend fun existingPhotos(): Map<Long, PhotoFingerprint?> = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.DISPLAY_NAME,
        )
        val photos = HashMap<Long, PhotoFingerprint?>()
        queryEveryImage(projection) { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                photos[id] = PhotoFingerprint(
                    sizeBytes = cursor.getLong(sizeColumn),
                    dateModifiedSeconds = cursor.getLong(modifiedColumn),
                    // The fallback of images(), so a fingerprint taken from a GalleryImage compares equal.
                    displayName = cursor.getString(nameColumn) ?: id.toString(),
                )
            }
        }
        photos
    }

    /** Runs [read] over every image row, trashed and pending ones included on Android 11+. */
    private fun queryEveryImage(projection: Array<String>, read: (Cursor) -> Unit) {
        val collection = imagesCollection()
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.contentResolver.query(collection, projection, includeTrashedAndPending(), null)
        } else {
            context.contentResolver.query(collection, projection, null, null, null)
        } ?: error("MediaStore returned a null cursor for the gallery listing")
        cursor.use(read)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun includeTrashedAndPending(): Bundle = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    }

    private fun imagesCollection(): Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private class AlbumTally(val cover: String) {
        var count = 0
    }

    private companion object {
        // Below SQLite's default limit of 999 bound arguments.
        const val FAVORITES_BATCH = 500
    }
}

/** RELATIVE_PATH exists from Q. Below it the absolute DATA column is used. */
@Suppress("DEPRECATION")
private fun folderColumn(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    MediaStore.MediaColumns.RELATIVE_PATH
} else {
    MediaStore.MediaColumns.DATA
}

/** The folder part of [folderColumn]'s value: RELATIVE_PATH as is, or DATA's parent directory. */
private fun folderOf(raw: String?): String? = when {
    raw.isNullOrEmpty() -> null
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> raw
    else -> raw.substringBeforeLast('/', missingDelimiterValue = "").ifEmpty { null }?.plus('/')
}

/**
 * MediaStore WIDTH/HEIGHT are the stored raster. Swaps them for a 90/270 degree ORIENTATION
 * to match the EXIF-oriented hash.
 */
internal fun displayedSize(width: Int, height: Int, orientationDegrees: Int): Pair<Int, Int> =
    if (orientationDegrees % 180 == 90 || orientationDegrees % 180 == -90) height to width else width to height
