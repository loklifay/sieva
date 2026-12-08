package dev.loklifay.sieva.ui.theme

import androidx.compose.ui.graphics.Color

// The accent is monochrome: the maximum-contrast neutral, not a colour.

internal object RinvaLight {
    val bgPrimary = Color(0xFFFFFFFF)
    val bgSecondary = Color(0xFFF5F5F5)
    val bgTertiary = Color(0xFFEBEBEB)
    val textPrimary = Color(0xFF1A1A1A)
    val textSecondary = Color(0xFF666666)
    val textMuted = Color(0xFF757575)
    val accent = Color(0xFF1A1A1A)
    val accentHover = Color(0xFF333333)
    val onAccent = Color(0xFFFFFFFF)
    val border = Color(0xFFE0E0E0)
    val borderStrong = Color(0xFF949494)
    val danger = Color(0xFFDC2626)
    val dangerHover = Color(0xFFB91C1C)
    val success = Color(0xFF15803D)
    val warning = Color(0xFFB45309)
}

// OLED dark: true-black background, near-black raised surfaces.
internal object RinvaDark {
    val bgPrimary = Color(0xFF000000)
    val bgSecondary = Color(0xFF0D0D0D)
    val bgTertiary = Color(0xFF1A1A1A)
    val textPrimary = Color(0xFFFFFFFF)
    val textSecondary = Color(0xFFA0A0A0)
    val textMuted = Color(0xFF8A8A8A)
    val accent = Color(0xFFFFFFFF)
    val accentHover = Color(0xFFE0E0E0)
    val onAccent = Color(0xFF000000)
    val border = Color(0xFF2A2A2A)
    val borderStrong = Color(0xFF5A5A5A)
    val danger = Color(0xFFEF4444)
    val dangerHover = Color(0xFFDC2626)
    val success = Color(0xFF22C55E)
    val warning = Color(0xFFF59E0B)
}
