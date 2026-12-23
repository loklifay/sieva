package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.GalleryIds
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

    private var accessibleIds: () -> Set<Long> = { (1L..9L).toSet() }

    private val host = object : ScanHost {
        override fun startService() = Unit

        override fun galleryAccess(kind: MediaKind): GalleryAccess = access

        override fun missingDeletePermission(): String? = null
    }

    @Test
    fun `a narrowed grant drops the photo, the pair it leaves and its selection`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), group(2, 3, 4, 5)) { controller, check ->
            listOf(1L, 2L, 4L).forEach(controller::toggle)
            accessibleIds = { setOf(1L, 3L, 4L, 5L) }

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
            accessibleIds = { setOf(4L, 5L) }
            check.dropInaccessible()

            val images = (controller.state.value as ScanState.Done).groups.single().items
            assertEquals(1, images.count { it.isBest })
        }
    }

    @Test
    fun `an unreadable skipped file loses its name too`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), skipped = listOf(image(7), image(8))) { controller, check ->
            accessibleIds = { setOf(1L, 2L, 8L) }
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
    fun `a failed listing keeps the results`() = runTest(dispatcher) {
        withResult(group(1, 1, 2)) { controller, check ->
            controller.toggle(2)
            val before = controller.state.value
            accessibleIds = { throw SecurityException("no grant") }

            assertTrue(check.dropInaccessible().isEmpty())
            assertSame(before, controller.state.value)
            assertEquals(setOf(2L), controller.selected.value)
        }
    }

    @Test
    fun `a revoked permission empties the results without listing`() = runTest(dispatcher) {
        withResult(group(1, 1, 2), skipped = listOf(image(7))) { controller, check ->
            controller.toggle(2)
            access = GalleryAccess.NONE
            accessibleIds = { error("listed without a permission") }

            assertEquals(listOf(1L, 2L, 7L), check.dropInaccessible().map { it.id })
            assertEquals(ScanState.Done(emptyList(), emptyList()), controller.state.value)
            assertEquals(emptySet<Long>(), controller.selected.value)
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
        val galleryIds = GalleryIds { accessibleIds() }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = ScanController(
                scanner, ScanCaches(dir), ExclusionStores(dir), source, galleryIds, settings, host,
                scope, dispatcher,
            )
            controller.start(ScanSettings())
            advanceUntilIdle()
            block(controller, GalleryAccessCheck(controller, galleryIds, host, dispatcher))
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
