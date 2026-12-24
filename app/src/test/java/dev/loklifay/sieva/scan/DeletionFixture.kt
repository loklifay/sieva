package dev.loklifay.sieva.scan

import dev.loklifay.sieva.engine.model.MediaKind
import android.content.IntentSender
import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.ByteMatch
import dev.loklifay.sieva.data.media.CurrentFiles
import dev.loklifay.sieva.data.media.MediaFingerprint
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.media.PhotoDeleter
import dev.loklifay.sieva.data.media.SingleDelete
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
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import java.io.File

/** A real [ScanController] holding [groups] and a [DeletionCoordinator] over it, both on [dispatcher]. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun TestScope.withDeletion(
    dir: File,
    dispatcher: TestDispatcher,
    groups: List<DuplicateGroup>,
    deleter: PhotoDeleter,
    host: FakeDeletionHost = FakeDeletionHost(),
    check: DeletionCheck = DeletionCheck(unchanged(groups)) { _, _, _ -> ByteMatch.SAME },
    warnAboutLocation: Boolean = false,
    favorites: suspend (MediaKind, Collection<Long>) -> Set<Long> = { _, _ -> emptySet() },
    block: suspend TestScope.(ScanController, DeletionCoordinator) -> Unit,
) {
    val scanner = mockk<DuplicateScanner> {
        coEvery { scan(any(), any(), any()) } returns ScanResult(groups, emptyList())
    }
    val source = mockk<MediaSource> {
        coEvery { favoriteIds(any(), any()) } coAnswers { favorites(firstArg(), secondArg()) }
    }
    val settings = mockk<SettingsRepository> {
        every { colorGateEnabled } returns flowOf(false)
        every { cacheEnabled } returns flowOf(true)
        every { locationWarningEnabled } returns flowOf(warnAboutLocation)
    }
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    try {
        val controller = ScanController(
            scanner, ScanCaches(dir), ExclusionStores(dir), source, GalleryIds { emptySet() }, settings, host,
            scope, dispatcher,
        )
        controller.start(ScanSettings())
        advanceUntilIdle()
        val coordinator = DeletionCoordinator(controller, deleter, host, check, settings, scope, dispatcher)
        advanceUntilIdle()
        block(controller, coordinator)
    } finally {
        scope.cancel()
    }
}

internal class FakeDeletionHost(var missing: String? = null) : ScanHost {
    override fun startService() = Unit

    override fun galleryAccess(kind: MediaKind): GalleryAccess = GalleryAccess.FULL

    override fun missingDeletePermission(): String? = missing
}

/** The gallery still holding every file of [groups] as scanned, but for [changed] and [missing] ones. */
internal fun unchanged(
    groups: List<DuplicateGroup>,
    changed: Set<Long> = emptySet(),
    missing: Set<Long> = emptySet(),
) = CurrentFiles { kind, ids ->
    groups.flatMap { group -> group.items.map { it.media } }
        .filter { it.kind == kind && it.id in ids && it.id !in missing }
        .associate { item ->
            val date = item.dateModifiedSeconds + if (item.id in changed) 1 else 0
            item.id to MediaFingerprint.of(item).copy(dateModifiedSeconds = date)
        }
}

/** Android 11+: every request returns [sender]. */
internal fun systemDeleter(sender: IntentSender, limit: Int = PhotoDeleter.MAX_URIS_PER_REQUEST): PhotoDeleter =
    mockk {
        every { usesSystemRequest } returns true
        every { trashSupported } returns true
        every { maxPerRequest } returns limit
        every { effectivePermanent(any()) } answers { firstArg() }
        every { createRequest(any(), any()) } returns sender
    }

/** Android 8-10: each URI answers with its listed outcomes in turn, unlisted ones are deleted. */
internal fun legacyDeleter(vararg outcomes: Pair<Long, List<SingleDelete>>): PhotoDeleter = mockk {
    every { usesSystemRequest } returns false
    every { trashSupported } returns false
    every { maxPerRequest } returns Int.MAX_VALUE
    every { effectivePermanent(any()) } returns true
    every { deleteOne(any()) } returns SingleDelete.Deleted
    outcomes.forEach { (id, results) -> every { deleteOne(testUri(id)) } returnsMany results }
}

internal fun testUri(id: Long) = "content://media/external/images/media/$id"

internal fun testGroup(
    id: Int,
    ids: List<Long>,
    kind: MediaKind = MediaKind.PHOTO,
    matchKind: MatchKind = MatchKind.EXACT,
) = DuplicateGroup(
    id = id,
    items = ids.mapIndexed { index, imageId ->
        DuplicateItem(
            MediaItem(
                id = imageId,
                uri = testUri(imageId),
                displayName = "$imageId.jpg",
                sizeBytes = 1_000,
                width = 10,
                height = 10,
                dateModifiedSeconds = imageId,
                bucketName = null,
                kind = kind,
            ),
            isBest = index == 0,
        )
    },
    matchKind = matchKind,
    similarityPercent = 100,
)

internal fun DuplicateGroup.ids(): List<Long> = items.map { it.media.id }

internal fun ScanController.groupIds(): List<List<Long>> =
    (state.value as? ScanState.Done)?.groups.orEmpty().map { it.ids() }

internal fun DeletionCoordinator.confirmShown() {
    val confirming = state.value as DeletionState.Confirming
    confirm(confirming.session)
}

/** Launches the pending system dialog the way the screen does and reports [result]. */
internal fun DeletionCoordinator.answer(result: ConfirmResult) {
    val awaiting = state.value as DeletionState.AwaitingSystem
    check(markLaunched(awaiting.session, awaiting.step)) { "the dialog was already launched" }
    onSystemResult(awaiting.session, awaiting.step, result)
}
