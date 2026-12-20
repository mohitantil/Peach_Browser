package com.example.peachbrowser.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/**
 * Minimal high-contrast palette for Peach Browser.
 */
object PeachColors {
    val Background = Color(0xFFFAFAFA)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFF5F3F9)
    val Ink = Color(0xFF1E1E2E)
    val Muted = Color(0xFF6B6B76)
    val Border = Color(0xFFE5E3EC)
    val Accent = Color(0xFF6C4AB6)
    val AccentSoft = Color(0xFFF1ECFA)
    val ShieldActive = Color(0xFFE65100)
    val ShieldActiveBg = Color(0xFFFFF3E0)
    val ShieldActiveBorder = Color(0xFFFFCC80)
    val Safe = Color(0xFF2E7D32)
    val Danger = Color(0xFFC62828)
    val DangerBg = Color(0xFFFFEBEE)
    val DangerBorder = Color(0xFFFFCDD2)
}

private val PeachColorScheme = lightColorScheme(
    primary = PeachColors.Accent,
    onPrimary = Color.White,
    primaryContainer = PeachColors.AccentSoft,
    onPrimaryContainer = PeachColors.Ink,
    background = PeachColors.Background,
    onBackground = PeachColors.Ink,
    surface = PeachColors.Surface,
    onSurface = PeachColors.Ink,
    surfaceVariant = PeachColors.SurfaceMuted,
    onSurfaceVariant = PeachColors.Muted,
    outline = PeachColors.Border,
    error = PeachColors.Danger
)

val PeachTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif),
    displayMedium = TextStyle(fontFamily = FontFamily.SansSerif),
    displaySmall = TextStyle(fontFamily = FontFamily.SansSerif),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif)
)

@Composable
fun PeachTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PeachColorScheme,
        typography = PeachTypography,
        content = content
    )
}
