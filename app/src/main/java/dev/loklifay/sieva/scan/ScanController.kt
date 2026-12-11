package dev.loklifay.sieva.scan

import dev.loklifay.sieva.data.cache.DuplicateExclusions
import dev.loklifay.sieva.data.cache.ScanCache
import dev.loklifay.sieva.data.media.GalleryIds
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.DuplicateScanner
import dev.loklifay.sieva.engine.GroupEditor
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.DuplicateImage
import dev.loklifay.sieva.engine.model.GalleryImage
import dev.loklifay.sieva.engine.model.MatchKind
import dev.loklifay.sieva.engine.model.ScanProgress
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.util.GalleryAccess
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
import kotlinx.coroutines.flow.updateAndGet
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

    /** [skipped] are the images no hashing method could read, carried through edits for the UI. */
    data class Done(val groups: List<DuplicateGroup>, val skipped: List<GalleryImage> = emptyList()) : ScanState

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
    private val cache: ScanCache,
    private val exclusions: DuplicateExclusions,
    private val source: GalleryImageSource,
    private val galleryIds: GalleryIds,
    private val settingsRepository: SettingsRepository,
    private val host: ScanHost,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    @Inject
    constructor(
        scanner: DuplicateScanner,
        cache: ScanCache,
        exclusions: DuplicateExclusions,
        source: GalleryImageSource,
        galleryIds: GalleryIds,
        settingsRepository: SettingsRepository,
        host: ScanHost,
    ) : this(
        scanner, cache, exclusions, source, galleryIds, settingsRepository, host,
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
                cache.setEnabled(enabled)
                cachePolicy.value = enabled
            }
        }
    }

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    /** Image ids marked for deletion. Shared across the results grid and the viewer. */
    private val _selected = MutableStateFlow<Set<Long>>(emptySet())
    val selected: StateFlow<Set<Long>> = _selected.asStateFlow()

    val exclusionsSaver = ExclusionsSaver(exclusions, scope, io)

    // Held for a whole run: a cancelled run keeps its blocking decodes until they return.
    private val runLock = Mutex()

    /** Begins a scan and starts the foreground service. Call from a foreground UI action. */
    fun start(settings: ScanSettings) {
        job?.cancel()
        selectAllJob?.cancel()
        lastSettings = settings
        _selected.value = emptySet()
        val run = runs.incrementAndGet()
        _state.value = ScanState.Scanning(ScanProgress.IDLE, run = run)
        SievaLog.d(
            "scan start: method=${settings.method}, threshold=${settings.similarityThreshold}, " +
                "minSize=${settings.minFileSizeBytes}B, albums=${settings.albums.mode}/${settings.albums.buckets.size}",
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
                cache.ensureLoaded()
                exclusions.ensureLoaded()
            }
            val result = scanner.scan(settings, colorGate = colorGate) { progress ->
                publish(run) { it.copy(progress = progress, overall = maxOf(it.overall, progress.overallFraction())) }
            }
            SievaLog.d(
                "scan done: ${result.groups.size} groups, " +
                    "${result.groups.sumOf { it.images.size }} images, ${result.skipped.size} skipped",
            )
            completed = publish(run) { ScanState.Done(result.groups, result.skipped) }
        } catch (cancellation: CancellationException) {
            publish(run) { ScanState.Idle }
            throw cancellation
        } catch (throwable: Throwable) {
            SievaLog.e("scan failed", throwable)
            publish(run) { ScanState.Error }
        } finally {
            // Persist even when the scan was stopped partway.
            housekeeping = scope.launch(io) {
                if (completed) prune()
                cache.persist()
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

    /**
     * Drops cache entries for files gone from MediaStore and reconciles the corrections with the gallery. Trashed
     * photos count as present, a restore brings them back. Only against a full listing: partial access hides photos.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun prune() {
        if (host.galleryAccess() != GalleryAccess.FULL) return
        val current = try {
            galleryIds.existingPhotos()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            SievaLog.w("gallery could not be listed, nothing pruned", e)
            return
        }
        if (current.isEmpty()) return
        cache.retainOnly(current.keys)
        exclusions.reconcile(current)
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

    fun reset() {
        job?.cancel()
        selectAllJob?.cancel()
        _selected.value = emptySet()
        _state.value = ScanState.Idle
    }

    private fun currentGroups(): List<DuplicateGroup> = (_state.value as? ScanState.Done)?.groups.orEmpty()

    fun toggle(imageId: Long) {
        _selected.update { if (imageId in it) it - imageId else it + imageId }
    }

    /** Selects every copy except the best and the favourites in each group, favourites re-read from the gallery. */
    fun selectAllButBest() {
        val ids = currentGroups().flatMap { group -> group.images.map { it.image.id } }
        if (ids.isEmpty()) return
        selectAllJob?.cancel()
        selectAllJob = scope.launch {
            val fresh = freshFavorites(ids)
            if (fresh.isNotEmpty()) markFavorites(fresh)
            _selected.value = currentGroups()
                .flatMap { group ->
                    group.images.filterNot { it.isBest || it.image.isFavorite || it.image.id in fresh }
                        .map { it.image.id }
                }
                .toSet()
        }
    }

    // A failed read falls back to the favourite flags from the scan.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun freshFavorites(ids: List<Long>): Set<Long> = try {
        withContext(io) { source.favoriteIds(ids) }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (e: Exception) {
        SievaLog.w("favourites could not be re-read, using the flags from the scan", e)
        emptySet()
    }

    private fun markFavorites(favorites: Set<Long>) = editGroups { groups ->
        groups.map { group ->
            if (group.images.none { it.image.id in favorites && !it.image.isFavorite }) return@map group
            group.copy(
                images = group.images.map {
                    if (it.image.id in favorites) it.copy(image = it.image.copy(isFavorite = true)) else it
                },
            )
        }
    }

    fun clearSelection() {
        selectAllJob?.cancel()
        _selected.value = emptySet()
    }

    /** The selection split into batches of at most [limit] photos, as the deletion confirms them. */
    fun selectionBatches(limit: Int): List<SelectionSummary> =
        deletionBatches(currentGroups(), _selected.value, limit)

    /** Drops [ids], photos gone from the device or out of reach, from the results and the selection. */
    fun removeDeleted(ids: Set<Long>) {
        if (ids.isEmpty()) return
        editGroups { GroupEditor.removing(it, ids) }
        _state.update { current ->
            if (current !is ScanState.Done) return@update current
            current.copy(skipped = current.skipped.filterNot { it.id in ids })
        }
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
        val image = group.images.find { it.image.id == imageId }?.image ?: return
        val others = group.images.map { it.image }.filter { it.id != imageId }
        if (others.isEmpty()) return
        others.forEach { exclusions.denyPair(image, it) }
        exclusionsSaver.save()
        editGroups { GroupEditor.removing(it, setOf(imageId)) }
    }

    /** Dismisses a SIMILAR group by its exact membership. It resurfaces if a copy is added or removed. */
    fun hideGroup(groupId: Int) {
        val group = similarGroup(groupId) ?: return
        exclusions.hideGroup(group.images.map { it.image })
        exclusionsSaver.save()
        editGroups { current -> current.filterNot { it.id == groupId } }
    }

    // Exclusions are SIMILAR-only: exact and pixel copies are the same photo.
    private fun similarGroup(groupId: Int): DuplicateGroup? =
        currentGroups().find { it.id == groupId }?.takeIf { it.matchKind == MatchKind.SIMILAR }

    /** Across every group, selects all copies but the newest for deletion (ties broken by id). */
    fun keepNewestAllGroups() = selectAcrossGroups { it.maxWithOrNull(byDateThenId) }

    /** Across every group, selects all copies but the oldest for deletion (ties broken by id). */
    fun keepOldestAllGroups() = selectAcrossGroups { it.minWithOrNull(byDateThenId) }

    private fun selectAcrossGroups(keep: (List<DuplicateImage>) -> DuplicateImage?) {
        _selected.value = currentGroups().flatMap { allButKept(it, keep) }.toSet()
    }

    // Clears the group's earlier marks so a previously kept copy does not stay selected.
    private fun selectKeeping(groupId: Int, keep: (List<DuplicateImage>) -> DuplicateImage?) {
        val group = currentGroups().find { it.id == groupId } ?: return
        val groupIds = group.images.map { it.image.id }.toSet()
        val toSelect = allButKept(group, keep)
        _selected.update { it - groupIds + toSelect }
    }

    /** Edits the groups of a completed scan and drops removed ids from the selection. */
    private fun editGroups(edit: (List<DuplicateGroup>) -> List<DuplicateGroup>) {
        val done = _state.updateAndGet { current ->
            if (current is ScanState.Done) current.copy(groups = edit(current.groups)) else current
        } as? ScanState.Done ?: return
        val present = done.groups.flatMapTo(HashSet()) { group -> group.images.map { it.image.id } }
        _selected.update { selected -> selected.filterTo(HashSet()) { it in present } }
    }

    private companion object {
        // Far above a normal settings read. Past it the scan runs uncached.
        const val CACHE_POLICY_WAIT_MS = 2_000L

        private val byDateThenId: Comparator<DuplicateImage> = compareBy(GalleryImage.OLDEST_FIRST) { it.image }

        private fun allButKept(group: DuplicateGroup, keep: (List<DuplicateImage>) -> DuplicateImage?): List<Long> {
            val keptId = keep(group.images)?.image?.id
            return group.images.map { it.image.id }.filter { it != keptId }
        }
    }
}
