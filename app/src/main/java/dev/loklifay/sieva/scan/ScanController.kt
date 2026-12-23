package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.ExclusionStores
import dev.loklifay.sieva.data.cache.ScanCaches
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.GroupEditor
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateItem
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ScanState {
    data object Idle : ScanState

    /** [overall] is the run's 0..1 position and never moves back. [run] ties the state to the scan that wrote it. */
    data class Scanning(
        val progress: ScanProgress,
        val overall: Float = 0f,
        internal val run: Long = 0,
    ) : ScanState

    /** [skipped] are the files no hashing method could read. */
    data class Done(
        val groups: List<DuplicateGroup>,
        val skipped: List<MediaItem> = emptyList(),
        internal val run: Long = 0,
    ) : ScanState

    /** The details are in the log only: a provider's message may carry URIs or text in the OS language. */
    data object Error : ScanState
}

/**
 * Holds one scan while its results are on screen. Screens share progress, groups and selection through it.
 * Application-scoped, cancelled explicitly. State writes from a run are guarded by its id, so a superseded
 * run cannot overwrite the next one.
 */
@Singleton
class ScanController internal constructor(
    private val scanner: DuplicateScanner,
    private val caches: ScanCaches,
    private val exclusions: ExclusionStores,
    private val source: MediaSource,
    galleryIds: GalleryIds,
    private val settingsRepository: SettingsRepository,
    private val host: ScanHost,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(
        scanner: DuplicateScanner,
        caches: ScanCaches,
        exclusions: ExclusionStores,
        source: MediaSource,
        galleryIds: GalleryIds,
        settingsRepository: SettingsRepository,
        host: ScanHost,
    ) : this(
        scanner, caches, exclusions, source, galleryIds, settingsRepository, host,
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        Dispatchers.IO,
    )

    private var job: Job? = null
    private var housekeeping: Job? = null
    private var selectAllJob: Job? = null
    private var lastSettings: ScanSettings? = null
    private val runs = AtomicLong()

    // The collector below is the only writer of the cache setting. Null until it has applied the first value.
    private val cachePolicy = MutableStateFlow<Boolean?>(null)

    init {
        scope.launch(io) {
            settingsRepository.cacheEnabled.collect { enabled ->
                caches.setEnabled(enabled)
                cachePolicy.value = enabled
            }
        }
    }

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    /** Shared by the results grid and the viewer. */
    private val selection = MediaSelection()
    val selected: StateFlow<Set<Long>> = selection.ids

    private val _permanentDeletion = MutableStateFlow(true)

    /** Resets to permanent with a new scan. */
    val permanentDeletion: StateFlow<Boolean> = _permanentDeletion.asStateFlow()

    fun setPermanentDeletion(value: Boolean) {
        _permanentDeletion.value = value
    }

    private val pruner = StorePruner(caches, exclusions, galleryIds, host)

    val exclusionsSaver = ExclusionsSaver(exclusions, scope, io)

    // Held for a whole run: a cancelled run keeps its blocking decodes until they return.
    private val runLock = Mutex()

    /** Begins a scan and starts the foreground service. Call from a foreground UI action. */
    fun start(settings: ScanSettings) {
        job?.cancel()
        selectAllJob?.cancel()
        lastSettings = settings
        val run = runs.incrementAndGet()
        selection.change {
            _state.value = ScanState.Scanning(ScanProgress.IDLE, run = run)
            emptySet()
        }
        _permanentDeletion.value = true
        SievaLog.d(
            "scan start: method=${settings.method}, threshold=${settings.similarityThreshold}, " +
                "minSize=${settings.minFileSizeBytes}B, kinds=${settings.kinds}, " +
                "albums=${settings.albums.mode}/${settings.albums.buckets.size}",
        )
        host.startService()
        job = scope.launch {
            runLock.withLock {
                housekeeping?.join()
                execute(settings, run)
            }
        }
    }

    // The scan boundary must not crash the app: any failure becomes an Error state the UI can show.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun execute(settings: ScanSettings, run: Long) {
        var completed = false
        try {
            val colorGate = settingsRepository.colorGateEnabled.first()
            val cachePolicyKnown = withTimeoutOrNull(CACHE_POLICY_WAIT_MS) { cachePolicy.filterNotNull().first() }
            if (cachePolicyKnown == null) SievaLog.w("cache setting not read yet, scanning without the cache")
            // Loads both stores before the workers read them from many threads.
            withContext(io) {
                caches.ensureLoaded(settings.kinds)
                exclusions.ensureLoaded()
                // The scan matches corrections by id, and the gallery may have renumbered its files.
                settings.kinds.forEach { pruner.reconcileRules(it) }
            }
            val result = scanner.scan(settings, colorGate = colorGate) { progress ->
                publish(run) { it.copy(progress = progress, overall = maxOf(it.overall, progress.overallFraction())) }
            }
            SievaLog.d(
                "scan done: ${result.groups.size} groups, " +
                    "${result.groups.sumOf { it.items.size }} images, ${result.skipped.size} skipped",
            )
            completed = publish(run) { ScanState.Done(result.groups, result.skipped, run) }
        } catch (cancellation: CancellationException) {
            publish(run) { ScanState.Idle }
            throw cancellation
        } catch (throwable: Throwable) {
            SievaLog.e("scan failed", throwable)
            publish(run) { ScanState.Error }
        } finally {
            // Persist even when the scan was stopped partway.
            housekeeping = scope.launch(io) {
                if (completed) settings.kinds.forEach { pruner.prune(it) }
                caches.persist(settings.kinds)
                exclusionsSaver.saveAfterScan()
            }
        }
    }

    /** Replaces the state with [next] only while [run] is the scan in progress. Returns whether it did. */
    private fun publish(run: Long, next: (ScanState.Scanning) -> ScanState): Boolean {
        var applied = false
        _state.update { current ->
            applied = current is ScanState.Scanning && current.run == run
            if (current is ScanState.Scanning && applied) next(current) else current
        }
        return applied
    }

    /** Stops [run] if it is the scan in progress. Returns whether it did: a finished or superseded run is kept. */
    fun cancel(run: Long): Boolean {
        val cancelled = publish(run) { ScanState.Idle }
        if (cancelled) job?.cancel()
        return cancelled
    }

    /** Re-runs the last scan with the same settings. */
    fun retry() {
        lastSettings?.let { start(it) }
    }

    fun toggle(imageId: Long) = selection.change { if (imageId in it) it - imageId else it + imageId }

    /** A null [kind] means all groups. */
    private fun groupsOf(kind: MediaKind? = null): List<DuplicateGroup> =
        (_state.value as? ScanState.Done)?.groups.orEmpty().filter { kind == null || it.kind == kind }

    /**
     * Favourites are re-read from the gallery and stay unselected.
     * Has no effect if another command changes the selection before the gallery answers.
     */
    fun selectAllButBest(kind: MediaKind? = null) {
        val ids = groupsOf(kind).groupBy({ it.kind }, { group -> group.items.map { it.media.id } })
            .mapValues { it.value.flatten() }
        if (ids.isEmpty()) return
        selectAllJob?.cancel()
        val command = selection.begin()
        selectAllJob = scope.launch {
            val fresh = source.freshFavorites(ids, io)
            if (fresh.isNotEmpty()) markFavorites(fresh)
            selection.finish(command) { marks ->
                marks.replacedIn(groupsOf(kind)) { group ->
                    group.items.filterNot { it.isBest || it.media.isFavorite || it.media.id in fresh }
                        .map { it.media.id }
                }
            }
        }
    }

    private fun markFavorites(favorites: Set<Long>) = editGroups { groups ->
        groups.map { group ->
            if (group.items.none { it.media.id in favorites && !it.media.isFavorite }) return@map group
            group.copy(
                items = group.items.map {
                    if (it.media.id in favorites) it.copy(media = it.media.copy(isFavorite = true)) else it
                },
            )
        }
    }

    fun clearSelection(kind: MediaKind? = null) {
        selectAllJob?.cancel()
        selection.change { marks -> marks.replacedIn(groupsOf(kind)) { emptyList() } }
    }

    fun deletionSnapshot(kind: MediaKind? = null): DeletionSnapshot {
        val done = _state.value as? ScanState.Done
        val groups = done?.groups.orEmpty().filter { kind == null || it.kind == kind }
        return DeletionSnapshot(groups, selected.value, done?.run ?: 0)
    }

    /** Applies to whatever results are shown, unlike [removeStale]. */
    fun removeDeleted(ids: Set<Long>) {
        if (ids.isNotEmpty()) editResults { it.without(ids) }
    }

    /** Applies only to the results of scan [run]. */
    internal fun removeStale(ids: Set<Long>, run: Long) {
        if (ids.isNotEmpty()) editResults { if (it.run == run) it.without(ids) else it }
    }

    /** Selects every copy in [groupId] for deletion except the newest one (ties broken by id). */
    fun keepNewest(groupId: Int) = selectKeeping(groupId) { images ->
        images.maxWithOrNull(byDateThenId)
    }

    /** Selects every copy in [groupId] for deletion except the oldest one (ties broken by id). */
    fun keepOldest(groupId: Int) = selectKeeping(groupId) { images ->
        images.minWithOrNull(byDateThenId)
    }

    /** Removes [imageId] from a SIMILAR group and denies it against the other members, so a rescan keeps them apart. */
    fun notDuplicate(groupId: Int, imageId: Long) {
        val group = similarGroup(groupId) ?: return
        val image = group.items.find { it.media.id == imageId }?.media ?: return
        val others = group.items.map { it.media }.filter { it.id != imageId }
        if (others.isEmpty()) return
        others.forEach { exclusions.denyPair(image, it) }
        exclusionsSaver.save()
        editGroups { GroupEditor.removing(it, setOf(imageId)) }
    }

    /** Dismisses a SIMILAR group by its exact membership. It resurfaces if a copy is added or removed. */
    fun hideGroup(groupId: Int) {
        val group = similarGroup(groupId) ?: return
        exclusions.hideGroup(group.items.map { it.media })
        exclusionsSaver.save()
        editGroups { current -> current.filterNot { it.id == groupId } }
    }

    // Exclusions are SIMILAR-only: exact and pixel copies are the same photo.
    private fun similarGroup(groupId: Int): DuplicateGroup? =
        groupsOf().find { it.id == groupId }?.takeIf { it.matchKind == MatchKind.SIMILAR }

    /** Ties are broken by id. */
    fun keepNewestAllGroups(kind: MediaKind? = null) = selectAcrossGroups(kind) { it.maxWithOrNull(byDateThenId) }

    /** Ties are broken by id. */
    fun keepOldestAllGroups(kind: MediaKind? = null) = selectAcrossGroups(kind) { it.minWithOrNull(byDateThenId) }

    private fun selectAcrossGroups(kind: MediaKind?, keep: (List<DuplicateItem>) -> DuplicateItem?) =
        selection.change { marks -> marks.replacedIn(groupsOf(kind)) { allButKept(it, keep) } }

    // Clears the group's earlier marks so a previously kept copy does not stay selected.
    private fun selectKeeping(groupId: Int, keep: (List<DuplicateItem>) -> DuplicateItem?) {
        val group = groupsOf().find { it.id == groupId } ?: return
        selection.change { marks -> marks.replacedIn(listOf(group)) { allButKept(it, keep) } }
    }

    private fun editGroups(edit: (List<DuplicateGroup>) -> List<DuplicateGroup>) =
        editResults { it.copy(groups = edit(it.groups)) }

    /** Also drops removed ids from the selection. */
    private fun editResults(edit: (ScanState.Done) -> ScanState.Done) {
        _state.update { current -> if (current is ScanState.Done) edit(current) else current }
        selection.retain { groupsOf().mediaIds() }
    }

    private companion object {
        // Far above a normal settings read. Past it the scan runs uncached.
        const val CACHE_POLICY_WAIT_MS = 2_000L

        private val byDateThenId: Comparator<DuplicateItem> = compareBy(MediaItem.OLDEST_FIRST) { it.media }

        private fun allButKept(group: DuplicateGroup, keep: (List<DuplicateItem>) -> DuplicateItem?): List<Long> {
            val keptId = keep(group.items)?.media?.id
            return group.items.map { it.media.id }.filter { it != keptId }
        }
    }
}

private fun List<DuplicateGroup>.mediaIds(): Set<Long> =
    flatMapTo(HashSet()) { group -> group.items.map { it.media.id } }

/** Marks outside [groups] are kept. */
private fun Set<Long>.replacedIn(groups: List<DuplicateGroup>, choose: (DuplicateGroup) -> List<Long>): Set<Long> =
    this - groups.mediaIds() + groups.flatMap(choose)

private fun ScanState.Done.without(ids: Set<Long>) =
    copy(groups = GroupEditor.removing(groups, ids), skipped = skipped.filterNot { it.id in ids })

// A kind whose read failed falls back to the favourite flags from the scan.
@Suppress("TooGenericExceptionCaught")
private suspend fun MediaSource.freshFavorites(
    ids: Map<MediaKind, List<Long>>,
    io: CoroutineDispatcher,
): Set<Long> = withContext(io) {
    ids.flatMapTo(HashSet()) { (kind, some) ->
        try {
            favoriteIds(kind, some)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("$kind favourites could not be re-read, using the flags from the scan", e)
            emptySet()
        }
    }
}
