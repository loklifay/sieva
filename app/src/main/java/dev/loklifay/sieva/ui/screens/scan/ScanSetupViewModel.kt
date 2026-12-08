package dev.loklifay.sieva.ui.screens.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.engine.GalleryImageSource
import dev.loklifay.sieva.engine.model.AlbumSelection
import dev.loklifay.sieva.engine.model.GalleryAlbum
import dev.loklifay.sieva.engine.model.HashMethod
import dev.loklifay.sieva.engine.model.ScanSettings
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScanSetupViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val controller: ScanController,
    private val imageSource: GalleryImageSource,
) : ViewModel() {

    private val _settings = MutableStateFlow<ScanSettings?>(null)

    /** The form's settings. Null until the stored ones are read, so defaults never replace them. */
    val settings: StateFlow<ScanSettings?> = _settings.asStateFlow()

    private val _albums = MutableStateFlow<List<GalleryAlbum>?>(null)
    val albums: StateFlow<List<GalleryAlbum>?> = _albums.asStateFlow()

    private var albumsJob: Job? = null

    /** While a scan runs, the primary action shows its progress instead of starting another one. */
    val scanState: StateFlow<ScanState> get() = controller.state

    init {
        viewModelScope.launch { _settings.value = settingsRepository.scanSettings.first() }
    }

    private fun edit(transform: (ScanSettings) -> ScanSettings) = _settings.update { it?.let(transform) }

    fun setMethod(method: HashMethod) = edit { it.copy(method = method) }

    fun setThreshold(threshold: Int) = edit {
        it.copy(similarityThreshold = threshold.coerceIn(ScanSettings.MIN_THRESHOLD, ScanSettings.MAX_THRESHOLD))
    }

    fun setMinFileSize(bytes: Long) = edit { it.copy(minFileSizeBytes = bytes.coerceAtLeast(0)) }

    // The MediaStore query may fail in many ways. The sheet then shows an empty list.
    @Suppress("TooGenericExceptionCaught")
    /** Loads the album list afresh on every sheet opening. A null list means "still loading". */
    fun loadAlbums() {
        albumsJob?.cancel()
        _albums.value = null
        albumsJob = viewModelScope.launch {
            _albums.value = try {
                imageSource.albums()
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

    fun start() {
        val current = _settings.value ?: return
        viewModelScope.launch { settingsRepository.save(current) }
        controller.start(current)
    }
}
