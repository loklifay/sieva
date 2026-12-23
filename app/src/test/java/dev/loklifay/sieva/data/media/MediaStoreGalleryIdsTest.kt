package dev.loklifay.sieva.data.media

import dev.loklifay.sieva.engine.model.MediaKind
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class MediaStoreGalleryIdsTest {
    @Test
    @Config(sdk = [30])
    fun `existingIds asks MediaStore for trashed and pending photos too`() = runTest {
        val provider = Robolectric.setupContentProvider(RecordingProvider::class.java, MediaStore.AUTHORITY)

        val ids = MediaStoreSource(RuntimeEnvironment.getApplication()).existingIds(MediaKind.PHOTO)

        assertEquals(setOf(7L, 9L), ids)
        val arguments = requireNotNull(provider.queryArgs) { "the query carried no arguments" }
        assertEquals(MediaStore.MATCH_INCLUDE, arguments.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED))
        assertEquals(MediaStore.MATCH_INCLUDE, arguments.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
    }

    @Test
    @Config(sdk = [29])
    fun `existingIds below Android 11 runs a plain query`() = runTest {
        val provider = Robolectric.setupContentProvider(RecordingProvider::class.java, MediaStore.AUTHORITY)

        val ids = MediaStoreSource(RuntimeEnvironment.getApplication()).existingIds(MediaKind.PHOTO)

        assertEquals(setOf(7L, 9L), ids)
        assertFalse(provider.queryArgs?.containsKey(MediaStore.QUERY_ARG_MATCH_TRASHED) == true)
    }

    @Test
    @Config(sdk = [30])
    fun `existingItems lists fingerprints from the same query`() = runTest {
        val provider = Robolectric.setupContentProvider(RecordingProvider::class.java, MediaStore.AUTHORITY)

        val photos = MediaStoreSource(RuntimeEnvironment.getApplication()).existingItems(MediaKind.PHOTO)

        assertEquals(
            mapOf(
                7L to MediaFingerprint(sizeBytes = 700, dateModifiedSeconds = 70, displayName = "7.jpg"),
                9L to MediaFingerprint(sizeBytes = 900, dateModifiedSeconds = 90, displayName = "9"),
            ),
            photos,
        )
        val arguments = requireNotNull(provider.queryArgs) { "the query carried no arguments" }
        assertEquals(MediaStore.MATCH_INCLUDE, arguments.getInt(MediaStore.QUERY_ARG_MATCH_TRASHED))
        assertEquals(MediaStore.MATCH_INCLUDE, arguments.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
    }

    @Test
    fun `an album carries the date and size of its newest photo`() = runTest {
        Robolectric.setupContentProvider(RecordingProvider::class.java, MediaStore.AUTHORITY)

        val album = MediaStoreSource(RuntimeEnvironment.getApplication()).albums(setOf(MediaKind.PHOTO)).single()

        assertEquals(2, album.count)
        assertEquals("7", album.coverUri?.substringAfterLast('/'))
        assertEquals(70L, album.coverDateModifiedSeconds)
        assertEquals(700L, album.coverSizeBytes)
    }

    @Test
    @Config(sdk = [30])
    fun `a cancelled listing stops within a few dozen rows`() = runTest {
        Robolectric.setupContentProvider(EndlessProvider::class.java, MediaStore.AUTHORITY)
        val source = MediaStoreSource(RuntimeEnvironment.getApplication())
        val listings = listOf<suspend () -> Unit>(
            { source.items(MediaKind.PHOTO, 0) },
            { source.albums(setOf(MediaKind.PHOTO)) },
            { source.existingIds(MediaKind.PHOTO) },
            { source.fingerprints(MediaKind.PHOTO, listOf(1L)) },
        )
        for (listing in listings) {
            var lastRow = 0
            val job = launch(start = CoroutineStart.LAZY) { listing() }
            onRow = { row ->
                lastRow = row
                if (row == CANCELLED_AT) job.cancel()
            }
            job.join()
            assertTrue("read up to row $lastRow", lastRow in CANCELLED_AT..CANCELLED_AT + 64)
        }
    }

    class EndlessProvider : RecordingProvider() {
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor {
            val columns = projection?.let { arrayOf(*it) } ?: arrayOf(MediaStore.Images.Media._ID)
            return object : MatrixCursor(columns) {
                override fun onMove(oldPosition: Int, newPosition: Int): Boolean {
                    onRow(newPosition)
                    return super.onMove(oldPosition, newPosition)
                }
            }.apply { repeat(ROWS) { addRow(columns.map { 1L }) } }
        }
    }

    private companion object {
        const val ROWS = 1_000
        const val CANCELLED_AT = 100

        @Volatile
        var onRow: (Int) -> Unit = {}
    }

    open class RecordingProvider : ContentProvider() {
        var queryArgs: Bundle? = null

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor {
            this.queryArgs = queryArgs
            val columns = projection?.let { arrayOf(*it) } ?: arrayOf(MediaStore.Images.Media._ID)
            return MatrixCursor(columns).apply {
                addRow(columns.map { row(it, id = 7L, name = "7.jpg") })
                // A null name falls back to the id, as in images().
                addRow(columns.map { row(it, id = 9L, name = null) })
            }
        }

        private fun row(column: String, id: Long, name: String?): Any? = when (column) {
            MediaStore.Images.Media._ID -> id
            MediaStore.Images.Media.SIZE -> id * 100
            MediaStore.Images.Media.DATE_MODIFIED -> id * 10
            MediaStore.Images.Media.DISPLAY_NAME -> name
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME -> "Camera"
            else -> null
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = query(uri, projection, null as Bundle?, null)

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }
}
