package dev.loklifay.sieva.ui.screens.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.MediaSource
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.MediaKind
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScanSetupViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val controller: ScanController,
    private val mediaSource: MediaSource,
) : ViewModel() {

    private val _settings = MutableStateFlow<ScanSettings?>(null)

    /** The form's settings. Null until the stored ones are read, so defaults never replace them. */
    val settings: StateFlow<ScanSettings?> = _settings.asStateFlow()

    private val _albums = MutableStateFlow<List<GalleryAlbum>?>(null)
    val albums: StateFlow<List<GalleryAlbum>?> = _albums.asStateFlow()

    private var albumsJob: Job? = null

    /** Changes only when a scan starts or ends, so progress does not recompose the screen. */
    val lastScan: StateFlow<LastScan> = controller.state
        .map { it.toLastScan() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, controller.state.value.toLastScan())

    init {
        viewModelScope.launch {
            _settings.value = settingsRepository.scanSettings.first()
            // Saved on every edit so a process death keeps them. The conflated flow skips intermediate ruler steps.
            _settings.filterNotNull().drop(1).collect { settingsRepository.save(it) }
        }
    }

    private fun edit(transform: (ScanSettings) -> ScanSettings) = _settings.update { it?.let(transform) }

    fun setMethod(method: HashMethod) = edit { it.copy(method = method) }

    fun setThreshold(threshold: Int) = edit {
        it.copy(similarityThreshold = threshold.coerceIn(ScanSettings.MIN_THRESHOLD, ScanSettings.MAX_THRESHOLD))
    }

    /** The last kind cannot be removed. */
    fun setKind(kind: MediaKind, wanted: Boolean) = edit {
        val kinds = if (wanted) it.kinds + kind else it.kinds - kind
        if (kinds.isEmpty()) it else it.copy(kinds = kinds)
    }

    fun setMinFileSize(bytes: Long) = edit { it.copy(minFileSizeBytes = bytes.coerceAtLeast(0)) }

    // The MediaStore query may fail in many ways. The sheet then shows an empty list.
    @Suppress("TooGenericExceptionCaught")
    /** A null list means "still loading". */
    fun loadAlbums(kinds: Set<MediaKind>) {
        albumsJob?.cancel()
        _albums.value = null
        albumsJob = viewModelScope.launch {
            _albums.value = try {
                mediaSource.albums(kinds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SievaLog.e("Album list could not be loaded", e)
                emptyList()
            }
        }
    }

    fun setAlbumMode(mode: AlbumSelection.Mode) = edit { it.copy(albums = it.albums.withMode(mode)) }

    fun toggleBucket(bucket: String) = edit { it.copy(albums = it.albums.toggled(bucket)) }

    fun clearAlbums() = edit { it.copy(albums = AlbumSelection()) }

    fun start(readable: Set<MediaKind>) {
        val current = _settings.value ?: return
        val kinds = current.kinds intersect readable
        if (kinds.isNotEmpty()) controller.start(current.copy(kinds = kinds))
    }
}

/** What the setup screen offers besides a new scan: the running one, its results or its error. */
enum class LastScan { IDLE, RUNNING, DONE, ERROR }

private fun ScanState.toLastScan(): LastScan = when (this) {
    is ScanState.Idle -> LastScan.IDLE
    is ScanState.Scanning -> LastScan.RUNNING
    is ScanState.Done -> LastScan.DONE
    is ScanState.Error -> LastScan.ERROR
}
