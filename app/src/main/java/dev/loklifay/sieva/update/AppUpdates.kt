package dev.loklifay.sieva.update

import dev.loklifay.sieva.BuildConfig
import dev.loklifay.sieva.data.settings.SettingsRepository
import dev.loklifay.sieva.scan.DeletionCoordinator
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.scan.isActive
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UpdateStage {
    data object Available : UpdateStage
    data class Downloading(val fraction: Float) : UpdateStage
    data object Downloaded : UpdateStage
}

enum class UpdateProblem { CHECK, DOWNLOAD, INSTALL }

/** [release] is newer than this build, or null. [upToDate] holds after a check in this process found nothing. */
data class UpdateState(
    val release: AppRelease? = null,
    val stage: UpdateStage = UpdateStage.Available,
    val checking: Boolean = false,
    val upToDate: Boolean = false,
    val problem: UpdateProblem? = null,
)

/** Self-updates from GitHub releases. Goes online only for the opt-in daily check or on the user's request. */
@Singleton
class AppUpdates internal constructor(
    private val server: ReleaseServer,
    private val settings: SettingsRepository,
    private val downloader: UpdateDownloader,
    private val installer: UpdateInstaller,
    /** True while a scan or a deletion runs. Installing ends the process. */
    val busy: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
) {
    @Inject
    constructor(
        server: ReleaseServer,
        settings: SettingsRepository,
        downloader: UpdateDownloader,
        installer: UpdateInstaller,
        scans: ScanController,
        deletions: DeletionCoordinator,
    ) : this(
        server, settings, downloader, installer,
        combine(scans.state, deletions.state) { scan, deletion -> scan is ScanState.Scanning || deletion.isActive }
            .distinctUntilChanged(),
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        Dispatchers.IO,
        System::currentTimeMillis,
    )

    val isSupported: Boolean get() = installer.isAllowed

    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val checks = Mutex()
    private var download: Job? = null
    private var lastAttemptMs: Long? = null

    @Volatile
    private var visible = false

    private val restoring = scope.launch(start = CoroutineStart.LAZY) { restore() }

    fun onStart() {
        visible = true
        if (isSupported) scope.launch { checkIfDue() }
    }

    fun onStop() {
        visible = false
    }

    fun setAutoCheck(enabled: Boolean) {
        scope.launch {
            settings.saveUpdateAutoCheck(enabled)
            if (enabled) checkIfDue()
        }
    }

    fun check() {
        if (_state.value.checking) return
        scope.launch {
            checks.withLock {
                restoring.join()
                fetchLatest()
            }
        }
    }

    /** Downloads the found release and opens the system's confirmation if the app is still on screen. */
    fun download() {
        val release = _state.value.release ?: return
        if (_state.value.stage != UpdateStage.Available) return
        _state.update { it.copy(stage = UpdateStage.Downloading(0f), problem = null) }
        val previous = download
        download = scope.launch {
            previous?.join()
            try {
                downloader.download(release) { fraction -> onProgress(release, fraction) }
            } catch (e: IOException) {
                SievaLog.w("Downloading ${release.versionName} failed", e)
                setStage(release, UpdateStage.Available, UpdateProblem.DOWNLOAD)
                return@launch
            }
            setStage(release, UpdateStage.Downloaded)
            // Android does not let an app in the background open the confirmation.
            if (visible) handToSystem(release)
        }
    }

    fun cancelDownload() {
        download?.cancel()
        _state.update { if (it.stage is UpdateStage.Downloading) it.copy(stage = UpdateStage.Available) else it }
    }

    fun install() {
        val release = _state.value.release ?: return
        _state.update { it.copy(problem = null) }
        scope.launch { handToSystem(release) }
    }

    fun onInstallRefused() = _state.update { it.copy(problem = UpdateProblem.INSTALL) }

    private suspend fun handToSystem(release: AppRelease) {
        if (busy.first()) return
        val apk = downloader.downloaded(release)
        if (apk == null) {
            // The system may empty the cache at any time.
            setStage(release, UpdateStage.Available, UpdateProblem.DOWNLOAD)
            return
        }
        try {
            installer.install(apk)
        } catch (e: IOException) {
            SievaLog.w("Handing ${release.versionName} to the system failed", e)
            onInstallRefused()
        } catch (e: SecurityException) {
            SievaLog.w("Installing ${release.versionName} is not allowed", e)
            onInstallRefused()
        }
    }

    private suspend fun checkIfDue() = checks.withLock {
        restoring.join()
        if (!settings.updateAutoCheck.first()) return@withLock
        val time = now()
        val lastCheck = settings.updateLastCheckMs.first()
        val checked = lastCheck != null && time - lastCheck in 0 until CHECK_INTERVAL_MS
        val attempted = lastAttemptMs?.let { time - it in 0 until RETRY_INTERVAL_MS } == true
        if (!checked && !attempted) fetchLatest()
    }

    private suspend fun restore() {
        val stored = settings.foundUpdate.first() ?: return
        val release = try {
            updateJson.decodeFromString<AppRelease>(stored)
        } catch (e: SerializationException) {
            SievaLog.w("The stored update is unreadable", e)
            null
        }
        adopt(release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE })
    }

    private suspend fun fetchLatest() {
        lastAttemptMs = now()
        _state.update { it.copy(checking = true, upToDate = false, problem = null) }
        val latest = try {
            parseGitHubRelease(withContext(io) { server.latestRelease() })
        } catch (e: IOException) {
            SievaLog.w("Update check failed", e)
            null
        } catch (e: SerializationException) {
            SievaLog.w("GitHub answered the update check in another shape", e)
            null
        }
        if (latest == null) {
            _state.update { it.copy(checking = false, problem = UpdateProblem.CHECK) }
            return
        }
        val newer = latest.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        adopt(newer)
        settings.saveUpdateCheck(now(), newer?.let { updateJson.encodeToString(it) })
        _state.update { it.copy(checking = false, upToDate = newer == null) }
    }

    private suspend fun adopt(release: AppRelease?) {
        if (release != null && release == _state.value.release) return
        download?.cancelAndJoin()
        val apk = release?.let { downloader.downloaded(it) }
        if (apk == null) downloader.clear()
        val stage = if (apk != null) UpdateStage.Downloaded else UpdateStage.Available
        _state.update { it.copy(release = release, stage = stage) }
    }

    private fun onProgress(release: AppRelease, fraction: Float) = _state.update {
        val current = it.release == release && it.stage is UpdateStage.Downloading
        if (current) it.copy(stage = UpdateStage.Downloading(fraction)) else it
    }

    private fun setStage(release: AppRelease, stage: UpdateStage, problem: UpdateProblem? = null) =
        _state.update { if (it.release == release) it.copy(stage = stage, problem = problem) else it }

    private companion object {
        val CHECK_INTERVAL_MS = TimeUnit.DAYS.toMillis(1)
        val RETRY_INTERVAL_MS = TimeUnit.HOURS.toMillis(1)
    }
}
