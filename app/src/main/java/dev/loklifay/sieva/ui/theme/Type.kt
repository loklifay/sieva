package dev.loklifay.sieva.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// System font (Roboto). Weights medium 500, semibold 600, bold 700. Titles track slightly tight, small labels open.
private val System = FontFamily.Default

private fun style(weight: FontWeight, size: Int, line: Int, tracking: Double): TextStyle =
    TextStyle(
        fontFamily = System,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = line.sp,
        letterSpacing = tracking.sp,
    )

val SievaTypography = Typography(
    headlineLarge = style(FontWeight.SemiBold, 32, 36, -0.8),
    headlineSmall = style(FontWeight.SemiBold, 24, 30, -0.4),
    titleLarge = style(FontWeight.SemiBold, 20, 26, -0.2),
    titleMedium = style(FontWeight.SemiBold, 16, 22, -0.1),
    bodyLarge = style(FontWeight.Normal, 15, 22, 0.0),
    bodyMedium = style(FontWeight.Normal, 13, 19, 0.1),
    labelLarge = style(FontWeight.Medium, 14, 18, 0.1),
    labelMedium = style(FontWeight.Medium, 12, 16, 0.2),
    labelSmall = style(FontWeight.Medium, 11, 14, 0.4),
)
