package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanResult
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.GalleryAccess
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryAccessCheckTest {
    @TempDir
    lateinit var dir: File

    private val dispatcher = StandardTestDispatcher()
    private var access = GalleryAccess.PARTIAL

    private var gallery: suspend () -> List<MediaItem> = { photos(1, 2, 3, 4, 5, 6, 7, 8, 9) }

    private val asked = HashMap<MediaKind, List<Long>>()

    private val host = object : ScanHost {
        override fun startService() = Unit

        override fun galleryAccess(kind: MediaKind): GalleryAccess = access

        override fun missingDeletePermission(): String? = null
    }

    @Test
    fun `a narrowed grant drops the photo, the pair it leaves and its selection`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), group(2, 3, 4, 5)) { controller, check ->
            listOf(1L, 2L, 4L).forEach(controller::toggle)
            gallery = { photos(1, 3, 4, 5) }

            val dropped = check.dropInaccessible()

            assertEquals(listOf(2L), dropped.map { it.id })
            val groups = (controller.state.value as ScanState.Done).groups
            assertEquals(listOf(listOf(3L, 4L, 5L)), groups.map { group -> group.items.map { it.media.id } })
            assertEquals(setOf(4L), controller.selected.value)
        }
    }

    @Test
    fun `a removed best copy hands the role to a remaining one`() = runTest(dispatcher) {
        withResult(group(1, 3, 4, 5)) { controller, check ->
            gallery = { photos(4, 5) }
            check.dropInaccessible()

            val images = (controller.state.value as ScanState.Done).groups.single().items
            assertEquals(1, images.count { it.isBest })
        }
    }

    @Test
    fun `an unreadable skipped file loses its name too`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), skipped = listOf(image(7), image(8))) { controller, check ->
            gallery = { photos(1, 2, 8) }
            check.dropInaccessible()

            assertEquals(listOf(8L), (controller.state.value as ScanState.Done).skipped.map { it.id })
        }
    }

    @Test
    fun `an unchanged grant leaves the results untouched`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), group(2, 3, 4)) { controller, check ->
            controller.toggle(2)
            val before = controller.state.value

            assertTrue(check.dropInaccessible().isEmpty())
            assertSame(before, controller.state.value)
            assertEquals(setOf(2L), controller.selected.value)
        }
    }

    @Test
    fun `a failed query keeps the results`() = runTest(dispatcher) {
        withResult(group(1, 1, 2)) { controller, check ->
            controller.toggle(2)
            val before = controller.state.value
            gallery = { throw SecurityException("no grant") }

            assertTrue(check.dropInaccessible().isEmpty())
            assertSame(before, controller.state.value)
            assertEquals(setOf(2L), controller.selected.value)
        }
    }

    @Test
    fun `a revoked permission empties the results without a query`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), skipped = listOf(image(7))) { controller, check ->
            controller.toggle(2)
            access = GalleryAccess.NONE
            gallery = { error("queried without a permission") }

            assertEquals(listOf(1L, 2L, 7L), check.dropInaccessible().map { it.id })
            assertEquals(ScanState.Done(emptyList(), emptyList(), run = 1), controller.state.value)
            assertEquals(emptySet<Long>(), controller.selected.value)
        }
    }

    @Test
    fun `an edited file leaves the results and a renamed one stays`() = runTest(dispatcher) {
        withResult(group(1, 1, 2, 3, 4), skipped = listOf(image(7), image(8))) { controller, check ->
            gallery = {
                listOf(
                    image(1),
                    image(2).copy(sizeBytes = 1_001),
                    image(3).copy(dateModifiedSeconds = 1),
                    image(4).copy(displayName = "renamed.jpg"),
                    image(7).copy(sizeBytes = 1),
                    image(8),
                )
            }

            assertEquals(listOf(2L, 3L, 7L), check.dropInaccessible().map { it.id })
            val done = controller.state.value as ScanState.Done
            assertEquals(listOf(1L, 4L), done.groups.single().items.map { it.media.id })
            assertEquals(listOf(8L), done.skipped.map { it.id })
        }
    }

    @Test
    fun `results of a scan that finished during the query are left alone`() = runTest(dispatcher) {
        withResult(group(1, 1, 2)) { controller, check ->
            gallery = {
                controller.start(ScanSettings())
                controller.state.first { it is ScanState.Done && it.run == 2L }
                photos(1)
            }

            assertEquals(listOf(2L), check.dropInaccessible().map { it.id })
            val images = (controller.state.value as ScanState.Done).groups.single().items
            assertEquals(listOf(1L, 2L), images.map { it.media.id })
        }
    }

    @Test
    fun `each kind is asked only for its own files`() = runTest(dispatcher) {
        val video = image(5).copy(kind = MediaKind.VIDEO)
        withResult(group(1, 1, 2), skipped = listOf(video)) { _, check ->
            check.dropInaccessible()

            assertEquals(mapOf(MediaKind.PHOTO to listOf(1L, 2L), MediaKind.VIDEO to listOf(5L)), asked)
        }
    }

    private suspend fun TestScope.withResult(
        vararg groups: DuplicateGroup,
        skipped: List<MediaItem> = emptyList(),
        block: suspend TestScope.(ScanController, GalleryAccessCheck) -> Unit,
    ) {
        val settings = mockk<SettingsRepository> {
            every { colorGateEnabled } returns flowOf(false)
            every { cacheEnabled } returns flowOf(true)
        }
        val scanner = mockk<DuplicateScanner> {
            coEvery { scan(any(), any(), any()) } returns ScanResult(groups.toList(), skipped)
        }
        val source = mockk<MediaSource>()
        val currentFiles = CurrentFiles { kind, ids ->
            asked[kind] = ids.toList()
            gallery().filter { it.id in ids }.associate { it.id to MediaFingerprint.of(it) }
        }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = ScanController(
                scanner, ScanCaches(dir), ExclusionStores(dir), source, GalleryIds { emptySet() }, settings, host,
                scope, dispatcher,
            )
            controller.start(ScanSettings())
            advanceUntilIdle()
            block(controller, GalleryAccessCheck(controller, currentFiles, host, dispatcher))
        } finally {
            scope.cancel()
        }
    }

    private fun group(id: Int, vararg ids: Long) = DuplicateGroup(
        id = id,
        items = ids.mapIndexed { index, imageId -> DuplicateItem(image(imageId), isBest = index == 0) },
        matchKind = MatchKind.EXACT,
        similarityPercent = 100,
    )

    private fun photos(vararg ids: Long) = ids.map(::image)

    private fun image(id: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/media/$id",
        displayName = "$id.jpg",
        sizeBytes = 1_000,
        width = 10,
        height = 10,
        dateModifiedSeconds = 0,
        bucketName = null,
    )
}
