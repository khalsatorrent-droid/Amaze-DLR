package com.khalsatorrent.amazedlr.ui.theme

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
import androidx.compose.ui.unit.sp

@Immutable
data class AmazePalette(
    val isDark: Boolean,
    val background: Color,
    val backgroundAlt: Color,
    val glowMint: Color,
    val glowBlue: Color,
    val glowViolet: Color,
    val grid: Color,
    val cardTop: Color,
    val cardBottom: Color,
    val cardBorderTop: Color,
    val cardBorderBottom: Color,
    val accentMint: Color,
    val accentCyan: Color,
    val accentAmber: Color,
    val accentViolet: Color,
    val accentRed: Color,
    val accentGreen: Color,
    val onAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val track: Color,
    val chip: Color,
    val chipSelected: Color,
    val chipSelectedText: Color,
    val navBackground: Color,
    val navBorder: Color,
    val heroTop: Color,
    val heroBottom: Color,
    val inputBackground: Color,
    val scrim: Color,
    val gradientPrimary: List<Color>,
    val gradientAurora: List<Color>,
    val gradientWarm: List<Color>
)

private val DarkPalette = AmazePalette(
    isDark = true,
    background = Color(0xFF060A13),
    backgroundAlt = Color(0xFF0A1120),
    glowMint = Color(0x405EF2C2),
    glowBlue = Color(0x3D4CC9F0),
    glowViolet = Color(0x3A7C6CFF),
    grid = Color(0x0DFFFFFF),
    cardTop = Color(0xFF151F33),
    cardBottom = Color(0xFF0C1425),
    cardBorderTop = Color(0x33FFFFFF),
    cardBorderBottom = Color(0x0AFFFFFF),
    accentMint = Color(0xFF5EF2C2),
    accentCyan = Color(0xFF4CC9F0),
    accentAmber = Color(0xFFFFC857),
    accentViolet = Color(0xFF9385FF),
    accentRed = Color(0xFFFF6B7A),
    accentGreen = Color(0xFF6CF0A8),
    onAccent = Color(0xFF041A15),
    textPrimary = Color(0xFFF4F8FF),
    textSecondary = Color(0xFFA7B5CD),
    textTertiary = Color(0xFF6E7E9A),
    track = Color(0xFF1B2842),
    chip = Color(0xFF121C2F),
    chipSelected = Color(0xFF5EF2C2),
    chipSelectedText = Color(0xFF04211A),
    navBackground = Color(0xF20C1424),
    navBorder = Color(0x1FFFFFFF),
    heroTop = Color(0xFF16253C),
    heroBottom = Color(0xFF0A1626),
    inputBackground = Color(0xFF0C1424),
    scrim = Color(0xFF02050B),
    gradientPrimary = listOf(Color(0xFF5EF2C2), Color(0xFF4CC9F0)),
    gradientAurora = listOf(Color(0xFF5EF2C2), Color(0xFF4CC9F0), Color(0xFF8B7CFF)),
    gradientWarm = listOf(Color(0xFFFFC857), Color(0xFFFF9F5A))
)

private val LightPalette = AmazePalette(
    isDark = false,
    background = Color(0xFFEEF3FB),
    backgroundAlt = Color(0xFFE4ECF9),
    glowMint = Color(0x4D1BC79A),
    glowBlue = Color(0x4038A7E8),
    glowViolet = Color(0x337A68F0),
    grid = Color(0x0D0D1930),
    cardTop = Color(0xFFFFFFFF),
    cardBottom = Color(0xFFF7FAFF),
    cardBorderTop = Color(0xFFFFFFFF),
    cardBorderBottom = Color(0xFFC7D5EC),
    accentMint = Color(0xFF0C9C78),
    accentCyan = Color(0xFF0A7FB3),
    accentAmber = Color(0xFFC57C00),
    accentViolet = Color(0xFF6353E8),
    accentRed = Color(0xFFD83A4B),
    accentGreen = Color(0xFF198F5B),
    onAccent = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0D1930),
    textSecondary = Color(0xFF4B5C79),
    textTertiary = Color(0xFF7F8DA6),
    track = Color(0xFFD9E4F4),
    chip = Color(0xFFFFFFFF),
    chipSelected = Color(0xFF0D1930),
    chipSelectedText = Color(0xFFFFFFFF),
    navBackground = Color(0xF7FFFFFF),
    navBorder = Color(0x1F0D1930),
    heroTop = Color(0xFFFFFFFF),
    heroBottom = Color(0xFFEAF4FF),
    inputBackground = Color(0xFFF2F6FD),
    scrim = Color(0xFF0D1930),
    gradientPrimary = listOf(Color(0xFF12B58B), Color(0xFF22A7D6)),
    gradientAurora = listOf(Color(0xFF12B58B), Color(0xFF22A7D6), Color(0xFF6C5CE7)),
    gradientWarm = listOf(Color(0xFFE39A1C), Color(0xFFE07A3C))
)

val LocalAmazePalette = staticCompositionLocalOf { DarkPalette }

private val AmazeTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 44.sp,
        lineHeight = 48.sp,
        letterSpacing = (-1.2).sp
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 38.sp,
        lineHeight = 42.sp,
        letterSpacing = (-1.0).sp
    ),
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.8).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 29.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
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
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp
    )
)

val TnumStyle = TextStyle(fontFeatureSettings = "tnum")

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
            primary = palette.accentMint,
            onPrimary = palette.onAccent,
            primaryContainer = Color(0xFF164A43),
            onPrimaryContainer = Color(0xFFB8FFE9),
            secondary = palette.accentCyan,
            onSecondary = Color(0xFF05202B),
            secondaryContainer = Color(0xFF143849),
            onSecondaryContainer = Color(0xFFC5F1FF),
            tertiary = palette.accentAmber,
            onTertiary = Color(0xFF2B1B00),
            tertiaryContainer = Color(0xFF4A3410),
            onTertiaryContainer = Color(0xFFFFE2AF),
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.cardBottom,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.cardBorderTop,
            outlineVariant = palette.track,
            error = palette.accentRed,
            onError = Color(0xFF2B060A),
            surfaceContainer = palette.cardTop,
            surfaceContainerHigh = palette.cardTop,
            surfaceContainerHighest = palette.cardTop,
            surfaceContainerLow = palette.cardBottom,
            surfaceContainerLowest = palette.background
        )
    } else {
        lightColorScheme(
            primary = palette.accentMint,
            onPrimary = palette.onAccent,
            primaryContainer = Color(0xFFC9F5E8),
            onPrimaryContainer = Color(0xFF043B2D),
            secondary = palette.accentCyan,
            onSecondary = palette.onAccent,
            secondaryContainer = Color(0xFFCDEBF8),
            onSecondaryContainer = Color(0xFF043042),
            tertiary = palette.accentAmber,
            onTertiary = palette.onAccent,
            tertiaryContainer = Color(0xFFFFE5B8),
            onTertiaryContainer = Color(0xFF3D2600),
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.cardTop,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.chip,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.cardBorderBottom,
            outlineVariant = palette.track,
            error = palette.accentRed,
            onError = Color.White,
            surfaceContainer = palette.cardTop,
            surfaceContainerHigh = palette.cardTop,
            surfaceContainerHighest = palette.cardTop,
            surfaceContainerLow = palette.cardBottom,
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
