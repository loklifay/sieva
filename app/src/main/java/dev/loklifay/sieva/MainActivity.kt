package dev.loklifay.sieva

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.loklifay.sieva.data.settings.ThemeMode
import dev.loklifay.sieva.scan.ScanController
import dev.loklifay.sieva.scan.ScanService
import dev.loklifay.sieva.ui.SievaApp
import dev.loklifay.sieva.ui.ThemeViewModel
import dev.loklifay.sieva.ui.theme.SievaTheme
import dev.loklifay.sieva.update.AppUpdates
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject
    lateinit var scanController: ScanController

    @Inject
    lateinit var appUpdates: AppUpdates

    // Set by a scan notification and saved until SievaApp has routed by the scan's state and cleared it.
    private val openScan = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A recreation keeps the same intent and must not navigate again, only finish a pending route.
        if (savedInstanceState == null) {
            consumeOpenScan(intent)
        } else {
            openScan.value = savedInstanceState.getBoolean(KEY_OPEN_SCAN)
        }
        setContent {
            val themeViewModel: ThemeViewModel = hiltViewModel()
            val mode by themeViewModel.mode.collectAsStateWithLifecycle()
            val darkTheme = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            SievaTheme(darkTheme = darkTheme) {
                SievaApp(
                    openScan = openScan.value,
                    scanState = { scanController.state.value },
                    onConsumeOpenScan = { openScan.value = false },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appUpdates.onStart()
    }

    override fun onStop() {
        appUpdates.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_OPEN_SCAN, openScan.value)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenScan(intent)
    }

    private fun consumeOpenScan(intent: Intent?) {
        if (intent?.getBooleanExtra(ScanService.EXTRA_OPEN_SCAN, false) != true) return
        intent.removeExtra(ScanService.EXTRA_OPEN_SCAN)
        openScan.value = true
    }

    private companion object {
        const val KEY_OPEN_SCAN = "open_scan"
    }
}
