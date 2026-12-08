package dev.loklifay.sieva.ui.theme

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Tokens Material3's scheme has no slot for — carried alongside it. */
data class SievaColors(
    val textMuted: Color,
    val border: Color,
    val borderStrong: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val surfaceSunken: Color,
)

val LocalSievaColors = staticCompositionLocalOf<SievaColors> {
    error("SievaColors not provided")
}

/** The design tokens, read from anywhere under [SievaTheme] as `MaterialTheme.sieva`. */
val MaterialTheme.sieva: SievaColors
    @Composable get() = LocalSievaColors.current

/**
 * Lets an always-dark screen (the photo viewer) request light system-bar icons. [SievaTheme] applies them
 * where it applies its own, and releasing restores the theme's choice.
 */
object SystemBarIcons {
    internal var lightRequests by mutableIntStateOf(0)
        private set

    fun acquire() {
        lightRequests++
    }

    fun release() {
        lightRequests--
    }
}

/** Forces light system-bar icons while the caller is in the composition. */
@Composable
fun LightSystemBarIcons() {
    DisposableEffect(Unit) {
        SystemBarIcons.acquire()
        onDispose { SystemBarIcons.release() }
    }
}

private val LightScheme = lightColorScheme(
    primary = RinvaLight.accent,
    onPrimary = RinvaLight.onAccent,
    secondary = RinvaLight.accent,
    onSecondary = RinvaLight.onAccent,
    secondaryContainer = RinvaLight.bgTertiary,
    onSecondaryContainer = RinvaLight.textPrimary,
    background = RinvaLight.bgPrimary,
    onBackground = RinvaLight.textPrimary,
    surface = RinvaLight.bgPrimary,
    onSurface = RinvaLight.textPrimary,
    surfaceVariant = RinvaLight.bgSecondary,
    onSurfaceVariant = RinvaLight.textSecondary,
    surfaceContainer = RinvaLight.bgSecondary,
    surfaceContainerHigh = RinvaLight.bgTertiary,
    surfaceContainerHighest = RinvaLight.bgTertiary,
    outline = RinvaLight.borderStrong,
    outlineVariant = RinvaLight.border,
    error = RinvaLight.danger,
    onError = Color.White,
)

private val DarkScheme = darkColorScheme(
    primary = RinvaDark.accent,
    onPrimary = RinvaDark.onAccent,
    secondary = RinvaDark.accent,
    onSecondary = RinvaDark.onAccent,
    secondaryContainer = RinvaDark.bgTertiary,
    onSecondaryContainer = RinvaDark.textPrimary,
    background = RinvaDark.bgPrimary,
    onBackground = RinvaDark.textPrimary,
    surface = RinvaDark.bgPrimary,
    onSurface = RinvaDark.textPrimary,
    surfaceVariant = RinvaDark.bgSecondary,
    onSurfaceVariant = RinvaDark.textSecondary,
    surfaceContainer = RinvaDark.bgSecondary,
    surfaceContainerHigh = RinvaDark.bgTertiary,
    surfaceContainerHighest = RinvaDark.bgTertiary,
    outline = RinvaDark.borderStrong,
    outlineVariant = RinvaDark.border,
    error = RinvaDark.danger,
    onError = Color.White,
)

private val LightExtras = SievaColors(
    textMuted = RinvaLight.textMuted,
    border = RinvaLight.border,
    borderStrong = RinvaLight.borderStrong,
    success = RinvaLight.success,
    warning = RinvaLight.warning,
    danger = RinvaLight.danger,
    surfaceSunken = RinvaLight.bgTertiary,
)

private val DarkExtras = SievaColors(
    textMuted = RinvaDark.textMuted,
    border = RinvaDark.border,
    borderStrong = RinvaDark.borderStrong,
    success = RinvaDark.success,
    warning = RinvaDark.warning,
    danger = RinvaDark.danger,
    surfaceSunken = RinvaDark.bgTertiary,
)

private const val THEME_ANIM_MS = 350

@Composable
private fun animatedColor(target: Color, label: String): Color =
    animateColorAsState(target, tween(THEME_ANIM_MS), label = label).value

@Composable
private fun ColorScheme.animated(): ColorScheme = copy(
    primary = animatedColor(primary, "primary"),
    onPrimary = animatedColor(onPrimary, "onPrimary"),
    secondary = animatedColor(secondary, "secondary"),
    onSecondary = animatedColor(onSecondary, "onSecondary"),
    secondaryContainer = animatedColor(secondaryContainer, "secondaryContainer"),
    onSecondaryContainer = animatedColor(onSecondaryContainer, "onSecondaryContainer"),
    background = animatedColor(background, "background"),
    onBackground = animatedColor(onBackground, "onBackground"),
    surface = animatedColor(surface, "surface"),
    onSurface = animatedColor(onSurface, "onSurface"),
    surfaceVariant = animatedColor(surfaceVariant, "surfaceVariant"),
    onSurfaceVariant = animatedColor(onSurfaceVariant, "onSurfaceVariant"),
    surfaceContainer = animatedColor(surfaceContainer, "surfaceContainer"),
    surfaceContainerHigh = animatedColor(surfaceContainerHigh, "surfaceContainerHigh"),
    surfaceContainerHighest = animatedColor(surfaceContainerHighest, "surfaceContainerHighest"),
    outline = animatedColor(outline, "outline"),
    outlineVariant = animatedColor(outlineVariant, "outlineVariant"),
    error = animatedColor(error, "error"),
)

@Composable
private fun SievaColors.animated(): SievaColors = SievaColors(
    textMuted = animatedColor(textMuted, "textMuted"),
    border = animatedColor(border, "sievaBorder"),
    borderStrong = animatedColor(borderStrong, "sievaBorderStrong"),
    success = animatedColor(success, "sievaSuccess"),
    warning = animatedColor(warning, "sievaWarning"),
    danger = animatedColor(danger, "sievaDanger"),
    surfaceSunken = animatedColor(surfaceSunken, "sievaSunken"),
)

@Composable
fun SievaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    // Colors cross-fade when the theme changes, so switching light/dark/OLED glides instead of snapping.
    val scheme = (if (darkTheme) DarkScheme else LightScheme).animated()
    val extras = (if (darkTheme) DarkExtras else LightExtras).animated()

    val view = LocalView.current
    val darkIcons = !darkTheme && SystemBarIcons.lightRequests == 0
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = darkIcons
                isAppearanceLightNavigationBars = darkIcons
            }
        }
    }

    CompositionLocalProvider(LocalSievaColors provides extras) {
        MaterialTheme(
            colorScheme = scheme,
            typography = SievaTypography,
            content = content,
        )
    }
}
