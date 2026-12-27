package dev.loklifay.sieva.ui

import androidx.activity.BackEventCompat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.loklifay.sieva.scan.ScanState
import dev.loklifay.sieva.ui.navigation.LicensesRoute
import dev.loklifay.sieva.ui.navigation.ResultsRoute
import dev.loklifay.sieva.ui.navigation.ScanRoute
import dev.loklifay.sieva.ui.navigation.ScanningRoute
import dev.loklifay.sieva.ui.navigation.SettingsRoute
import dev.loklifay.sieva.ui.navigation.ViewerRoute
import dev.loklifay.sieva.ui.screens.results.ResultsScreen
import dev.loklifay.sieva.ui.screens.scan.ScanSetupScreen
import dev.loklifay.sieva.ui.screens.scan.ScanningScreen
import dev.loklifay.sieva.ui.screens.settings.LicensesScreen
import dev.loklifay.sieva.ui.screens.settings.SettingsScreen
import dev.loklifay.sieva.ui.screens.viewer.ViewerScreen

private const val MOTION = 280
private const val PREVIEW_SCALE = 0.9f
private const val PREVIEW_DRIFT = 8
private const val PEEK_SCALE = 0.95f
private const val PEEK_ALPHA = 0.4f

/**
 * [openScan] is set when a scan notification was tapped. The destination follows [scanState] at that
 * moment, so a stale notification cannot open another run's screen.
 */
@Composable
fun SievaApp(
    openScan: Boolean = false,
    scanState: () -> ScanState = { ScanState.Idle },
    onConsumeOpenScan: () -> Unit = {},
) {
    val navController = rememberNavController()
    val currentScanState by rememberUpdatedState(scanState)
    val consumeOpenScan by rememberUpdatedState(onConsumeOpenScan)

    LaunchedEffect(openScan) {
        if (!openScan) return@LaunchedEffect
        when (currentScanState()) {
            // The scanning screen also shows a failed run, with its retry.
            is ScanState.Scanning, is ScanState.Error -> navController.openOverSetup(ScanningRoute)
            is ScanState.Done -> navController.openOverSetup(ResultsRoute)
            is ScanState.Idle -> Unit
        }
        consumeOpenScan()
    }

    NavHost(
        navController = navController,
        startDestination = ScanRoute,
        enterTransition = { slideInHorizontally(tween(MOTION)) { it / 6 } + fadeIn(tween(MOTION)) },
        exitTransition = { fadeOut(tween(MOTION / 2)) },
        popEnterTransition = { fadeIn(tween(MOTION)) },
        popExitTransition = { slideOutHorizontally(tween(MOTION)) { it / 6 } + fadeOut(tween(MOTION)) },
        predictivePopEnterTransition = {
            fadeIn(tween(MOTION), initialAlpha = PEEK_ALPHA) + scaleIn(tween(MOTION), initialScale = PEEK_SCALE)
        },
        predictivePopExitTransition = { swipeEdge ->
            val drift = if (swipeEdge == BackEventCompat.EDGE_LEFT) 1 else -1
            scaleOut(tween(MOTION), targetScale = PREVIEW_SCALE) +
                slideOutHorizontally(tween(MOTION)) { drift * it / PREVIEW_DRIFT } +
                fadeOut(tween(MOTION))
        },
    ) {
        composable<ScanRoute> {
            ScanSetupScreen(
                onOpenProgress = { navController.navigate(ScanningRoute) { launchSingleTop = true } },
                onOpenResults = { navController.openOverSetup(ResultsRoute) },
                onOpenSettings = { showUpdate -> navController.navigate(SettingsRoute(showUpdate)) },
            )
        }
        composable<SettingsRoute>(
            enterTransition = { slideInVertically(tween(MOTION)) { it / 4 } + fadeIn(tween(MOTION)) },
            popExitTransition = { slideOutVertically(tween(MOTION)) { it / 4 } + fadeOut(tween(MOTION)) },
        ) { entry ->
            SettingsScreen(
                showUpdate = entry.toRoute<SettingsRoute>().showUpdate,
                onBack = { navController.popBackStack<SettingsRoute>(inclusive = true) },
                onOpenLicenses = { navController.navigate(LicensesRoute) },
            )
        }
        composable<LicensesRoute> {
            LicensesScreen(onBack = { navController.popBackStack<LicensesRoute>(inclusive = true) })
        }
        composable<ScanningRoute> {
            ScanningScreen(
                onFinish = { navController.openOverSetup(ResultsRoute) },
                onCancel = { navController.returnToSetup() },
            )
        }
        composable<ResultsRoute> {
            ResultsScreen(
                onOpenGroup = { groupId, imageId -> navController.navigate(ViewerRoute(groupId, imageId ?: -1L)) },
                onRescan = {
                    navController.navigate(ScanRoute) {
                        popUpTo(ScanRoute) { inclusive = true }
                    }
                },
                onBack = { navController.returnToSetup() },
            )
        }
        composable<ViewerRoute>(
            enterTransition = { fadeIn(tween(MOTION)) },
            exitTransition = { fadeOut(tween(MOTION)) },
            popEnterTransition = { fadeIn(tween(MOTION)) },
            popExitTransition = { fadeOut(tween(MOTION)) },
        ) { entry ->
            val route = entry.toRoute<ViewerRoute>()
            ViewerScreen(
                groupId = route.groupId,
                imageId = route.imageId,
                onBack = { navController.popBackStack<ViewerRoute>(inclusive = true) },
            )
        }
    }
}

/** Does nothing on the setup screen, so a repeated call cannot empty the back stack. */
private fun NavController.returnToSetup() {
    popBackStack<ScanRoute>(inclusive = false)
}

/** Shows [route] directly above the setup screen, dropping whatever was stacked between them. */
private fun NavController.openOverSetup(route: Any) {
    navigate(route) {
        popUpTo(ScanRoute) { inclusive = false }
        launchSingleTop = true
    }
}
