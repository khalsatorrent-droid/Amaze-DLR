package com.khalsatorrent.amazedlr.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Spacing scale. Screen gutters and card padding use [lg]; interactive controls stay at least [touch] tall. */
object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
    val huge = 40.dp
    val touch = 44.dp
}

/** Corner radius scale. Cards use [lg], sheets use [xl], pills are fully rounded. */
object Radius {
    val sm = 6.dp
    val md = 10.dp
    val lg = 14.dp
    val xl = 20.dp
}

/** Motion tokens: short, ease-out only. [LOOP] is the one repeating sweep on indeterminate bars. */
object Motion {
    const val PRESS = 120
    const val FAST = 150
    const val FOCUS = 180
    const val BASE = 220
    const val EXIT = 120
    const val LOOP = 1600
    const val PRESS_SCALE = 0.97f
    val EaseOut = FastOutSlowInEasing
}

/**
 * Flat colour roles. Surfaces are a solid fill with a 1px hairline border; there are no
 * elevation shadows or gradient surfaces.
 */
@Immutable
data class AmazePalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val border: Color,
    val controlBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val onAccent: Color,
    val download: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val violet: Color,
    val track: Color,
    val inputBackground: Color,
    val scrim: Color,
    val navBackground: Color
)

private val DarkPalette = AmazePalette(
    isDark = true,
    background = Color(0xFF06090F),
    surface = Color(0xFF0D121B),
    surfaceRaised = Color(0xFF151C28),
    border = Color(0xFF243044),
    controlBorder = Color(0xFF5B6B85),
    textPrimary = Color(0xFFF2F5FA),
    textSecondary = Color(0xFFA6B3C6),
    textTertiary = Color(0xFF8592A6),
    accent = Color(0xFF5EF2C2),
    onAccent = Color(0xFF041A15),
    download = Color(0xFF4CC9F0),
    success = Color(0xFF6CF0A8),
    warning = Color(0xFFFFC857),
    danger = Color(0xFFFF6B7A),
    violet = Color(0xFFA79BFF),
    track = Color(0xFF1B2535),
    inputBackground = Color(0xFF080D15),
    scrim = Color(0xFF020408),
    navBackground = Color(0xFF0B1018)
)

private val LightPalette = AmazePalette(
    isDark = false,
    background = Color(0xFFF3F5F9),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFEBF0F6),
    border = Color(0xFFD5DEEA),
    controlBorder = Color(0xFF74839A),
    textPrimary = Color(0xFF0C1424),
    textSecondary = Color(0xFF47566E),
    textTertiary = Color(0xFF5C6A80),
    accent = Color(0xFF0A7F62),
    onAccent = Color(0xFFFFFFFF),
    download = Color(0xFF0A6E9E),
    success = Color(0xFF12734A),
    warning = Color(0xFF8A5200),
    danger = Color(0xFFC42B3E),
    violet = Color(0xFF5A48D6),
    track = Color(0xFFDDE5EF),
    inputBackground = Color(0xFFF4F6FA),
    scrim = Color(0xFF0C1424),
    navBackground = Color(0xFFFFFFFF)
)

val LocalAmazePalette = staticCompositionLocalOf { DarkPalette }

private val AmazeTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-1.0).sp
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.8).sp
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.2).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.1).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.2.sp
    )
)

/** Telemetry style: file names, speeds, sizes and counts use a monospace face with tabular digits. */
val TnumStyle = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

@Composable
fun AmazeDlrTheme(
    themeMode: String = "dark",
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    val palette = if (dark) DarkPalette else LightPalette
    val colorScheme = if (dark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.surfaceRaised,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.download,
            onSecondary = Color(0xFF041A26),
            secondaryContainer = palette.surfaceRaised,
            onSecondaryContainer = palette.textPrimary,
            tertiary = palette.warning,
            onTertiary = Color(0xFF2B1B00),
            tertiaryContainer = palette.surfaceRaised,
            onTertiaryContainer = palette.textPrimary,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceRaised,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.controlBorder,
            outlineVariant = palette.border,
            error = palette.danger,
            onError = Color(0xFF2B060A),
            surfaceTint = palette.surface,
            surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surfaceRaised,
            surfaceContainerHighest = palette.surfaceRaised,
            surfaceContainerLow = palette.surface,
            surfaceContainerLowest = palette.background
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.surfaceRaised,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.download,
            onSecondary = Color.White,
            secondaryContainer = palette.surfaceRaised,
            onSecondaryContainer = palette.textPrimary,
            tertiary = palette.warning,
            onTertiary = Color.White,
            tertiaryContainer = palette.surfaceRaised,
            onTertiaryContainer = palette.textPrimary,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceRaised,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.controlBorder,
            outlineVariant = palette.border,
            error = palette.danger,
            onError = Color.White,
            surfaceTint = palette.surface,
            surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surfaceRaised,
            surfaceContainerHighest = palette.surfaceRaised,
            surfaceContainerLow = palette.surface,
            surfaceContainerLowest = palette.background
        )
    }
    CompositionLocalProvider(LocalAmazePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AmazeTypography,
            content = content
        )
    }
}
