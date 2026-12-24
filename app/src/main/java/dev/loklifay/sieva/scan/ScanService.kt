package dev.loklifay.sieva.scan

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.composables.icons.lucide.R as LucideR
import dagger.hilt.android.AndroidEntryPoint
import dev.loklifay.sieva.MainActivity
import dev.loklifay.sieva.R
import dev.loklifay.sieva.engine.model.DuplicateGroup
import dev.loklifay.sieva.engine.model.MediaItem
import dev.loklifay.sieva.engine.model.ScanPhase
import dev.loklifay.sieva.util.SievaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground notification, wake lock and completion notification for a scan that runs in [ScanController].
 * Stops itself when the controller's state settles.
 */
@AndroidEntryPoint
class ScanService : Service() {

    @Inject
    lateinit var controller: ScanController

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notifications: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockRenewedAt = 0L
    private var observer: Job? = null
    private var finished = false
    private var shownProgress: Pair<Int, ScanPhase>? = null
    private var runIntents: RunIntents? = null

    // Below Android 13 AppCompat applies the in-app language to activities only.
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(ContextCompat.getContextForLanguage(base))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val run = intent.getLongExtra(EXTRA_RUN, NO_RUN)
            if (run != NO_RUN && controller.cancel(run)) {
                finish(result = null)
            } else if (observer?.isActive != true) {
                stopSelf()
            }
            return START_NOT_STICKY
        }
        finished = false
        shownProgress = null
        (controller.state.value as? ScanState.Scanning)?.let { intentsFor(it.run) }
        if (!startForegroundCompat(progressNotification(0, getString(R.string.scanning_phase_scanning)))) {
            stopSelf()
            return START_NOT_STICKY
        }
        renewWakeLock()
        observe()
        return START_NOT_STICKY
    }

    // Restarted on every start: a reused instance may still be finished from the previous run.
    private fun observe() {
        observer?.cancel()
        observer = scope.launch {
            controller.state.collect { state ->
                when (state) {
                    is ScanState.Scanning -> onProgress(state)
                    is ScanState.Done -> finish(resultNotification(state))
                    is ScanState.Error -> finish(errorNotification())
                    is ScanState.Idle -> finish(result = null)
                }
            }
        }
    }

    private fun onProgress(state: ScanState.Scanning) {
        if (finished) return
        if (runIntents?.run != state.run) {
            intentsFor(state.run)
            shownProgress = null
        }
        val shown = (state.overall * PERCENT).toInt() to state.progress.phase
        if (shown != shownProgress) {
            shownProgress = shown
            notifications.notify(PROGRESS_ID, progressNotification(shown.first, getString(shown.second.labelRes())))
        }
        if (SystemClock.elapsedRealtime() - wakeLockRenewedAt >= WAKELOCK_RENEW_MS) renewWakeLock()
    }

    /** Android 15+: the dataSync time budget is spent. The service must stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        SievaLog.w("scan service timed out (type $fgsType), stopping the scan")
        (controller.state.value as? ScanState.Scanning)?.let { controller.cancel(it.run) }
        finish(result = null)
    }

    private fun finish(result: Notification?) {
        if (finished) return
        finished = true
        runIntents?.cancel?.cancel()
        runIntents = null
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (result != null) notifications.notify(RESULT_ID, result)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        observer?.cancel()
        scope.cancel()
        releaseWakeLock()
    }

    /** False when the system refuses the foreground start. The scan then goes on without the service. */
    private fun startForegroundCompat(notification: Notification): Boolean {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(PROGRESS_ID, notification)
            }
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                SievaLog.w("foreground start not allowed, the scan runs without the service", e)
                return false
            }
            throw e
        }
        return true
    }

    // Each progress update renews the timeout, so a stalled scan lets the device sleep.
    private fun renewWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG)
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(WAKELOCK_TIMEOUT_MS)
        wakeLockRenewedAt = SystemClock.elapsedRealtime()
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
        wakeLock = null
    }

    private fun progressNotification(percent: Int, phase: String): Notification {
        val intents = runIntents
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(LucideR.drawable.lucide_ic_scan_search)
            .setContentTitle(getString(R.string.notif_scanning_title))
            .setContentText(phase)
            .setProgress(PERCENT, percent, percent <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(intents?.open ?: openScanIntent())
            .apply { if (intents != null) addAction(0, getString(R.string.scanning_cancel), intents.cancel) }
            .build()
    }

    private fun intentsFor(run: Long) {
        runIntents?.cancel?.cancel()
        runIntents = RunIntents(run, openScanIntent(), cancelIntent(run))
    }

    private fun resultNotification(done: ScanState.Done): Notification =
        NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(LucideR.drawable.lucide_ic_circle_check)
            .setContentTitle(getString(R.string.notif_done_title))
            .setContentText(doneText(resources, done.groups, done.skipped))
            .setAutoCancel(true)
            .setContentIntent(openScanIntent())
            .build()

    private fun errorNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(LucideR.drawable.lucide_ic_image_off)
            .setContentTitle(getString(R.string.scan_error_title))
            .setAutoCancel(true)
            .setContentIntent(openScanIntent())
            .build()

    // The app routes by the scan's current state, so a stale notification cannot open another run's screen.
    private fun openScanIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_SCAN, true)
        }
        return PendingIntent.getActivity(
            this,
            REQ_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    // The run in the data keeps each run's PendingIntent distinct: extras do not count in its identity.
    private fun cancelIntent(run: Long): PendingIntent {
        val intent = Intent(this, ScanService::class.java).apply {
            action = ACTION_CANCEL
            data = Uri.fromParts(RUN_SCHEME, run.toString(), null)
            putExtra(EXTRA_RUN, run)
        }
        return PendingIntent.getService(this, REQ_CANCEL, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private class RunIntents(val run: Long, val open: PendingIntent, val cancel: PendingIntent)

    private fun createChannels() {
        val progress = NotificationChannel(
            CHANNEL_PROGRESS,
            getString(R.string.notif_channel_progress_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        val result = NotificationChannel(
            CHANNEL_RESULT,
            getString(R.string.notif_channel_result_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        notifications.createNotificationChannel(progress)
        notifications.createNotificationChannel(result)
    }

    companion object {
        const val ACTION_START = "dev.loklifay.sieva.action.START_SCAN"
        const val ACTION_CANCEL = "dev.loklifay.sieva.action.CANCEL_SCAN"
        const val EXTRA_OPEN_SCAN = "dev.loklifay.sieva.extra.OPEN_SCAN"

        /** The completion line. Unread files are counted even when nothing was found: "none" is not "all checked". */
        internal fun doneText(resources: Resources, groups: List<DuplicateGroup>, skipped: List<MediaItem>): String {
            val duplicates = groups.sumOf { it.items.size - 1 }
            val found = if (groups.isEmpty()) {
                resources.getString(R.string.notif_done_none)
            } else {
                resources.getString(
                    R.string.notif_done_text,
                    resources.getQuantityString(R.plurals.results_groups, groups.size, groups.size),
                    resources.getQuantityString(R.plurals.results_duplicates, duplicates, duplicates),
                )
            }
            if (skipped.isEmpty()) return found
            return resources.getString(
                R.string.notif_done_text,
                found,
                resources.getQuantityString(R.plurals.results_skipped, skipped.size, skipped.size),
            )
        }

        /** Starts the foreground scan service. [ScanController.start] calls it after setting up the run. */
        fun start(context: Context) {
            // Cancelled here because a refused start never reaches onStartCommand.
            context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
            val intent = Intent(context, ScanService::class.java).apply { action = ACTION_START }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                // Background start not allowed. The scan runs without the service.
                SievaLog.w("scan service could not be started", e)
            }
        }

        private const val CHANNEL_PROGRESS = "scan_progress"
        private const val CHANNEL_RESULT = "scan_result"
        private const val PROGRESS_ID = 1001
        internal const val RESULT_ID = 1002
        private const val REQ_OPEN = 1
        private const val REQ_CANCEL = 3
        private const val EXTRA_RUN = "dev.loklifay.sieva.extra.RUN"
        private const val RUN_SCHEME = "sieva-scan-run"
        private const val NO_RUN = -1L
        private const val PERCENT = 100
        private const val WAKELOCK_TAG = "Sieva::ScanWakeLock"

        @Suppress("MagicNumber")
        private val WAKELOCK_TIMEOUT_MS = 10L * 60L * 1000L

        @Suppress("MagicNumber")
        private val WAKELOCK_RENEW_MS = 60L * 1000L
    }
}
