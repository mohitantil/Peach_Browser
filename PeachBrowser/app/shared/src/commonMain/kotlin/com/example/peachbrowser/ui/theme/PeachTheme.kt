package com.example.peachbrowser.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.luminance
import com.example.peachbrowser.presentation.mvi.BrowserTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

object PeachColors {
    val Background @Composable get() = MaterialTheme.colorScheme.background
    val Surface @Composable get() = MaterialTheme.colorScheme.surface
    val SurfaceMuted @Composable get() = MaterialTheme.colorScheme.surfaceVariant
    val Ink @Composable get() = MaterialTheme.colorScheme.onSurface
    val Muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val Border @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val Accent @Composable get() = MaterialTheme.colorScheme.primary
    val OnAccent @Composable get() = MaterialTheme.colorScheme.onPrimary
    val AccentSoft @Composable get() = MaterialTheme.colorScheme.primaryContainer
    val ShieldActive @Composable get() = MaterialTheme.colorScheme.tertiary
    val ShieldActiveBg @Composable get() = MaterialTheme.colorScheme.tertiaryContainer
    val Safe @Composable get() = MaterialTheme.colorScheme.secondary
    val SafeBg @Composable get() = MaterialTheme.colorScheme.secondaryContainer
    val Danger @Composable get() = MaterialTheme.colorScheme.error
    val DangerBg @Composable get() = MaterialTheme.colorScheme.errorContainer
    val ShieldActiveBorder @Composable get() = ShieldActive.copy(alpha = 0.35f)
    val DangerBorder @Composable get() = Danger.copy(alpha = 0.35f)
    val isDark @Composable get() = Background.luminance() < 0.5f
}

private val day = lightColorScheme(
    primary = Color(0xFF6C4AB6), onPrimary = Color.White,
    primaryContainer = Color(0xFFF1ECFA), onPrimaryContainer = Color(0xFF382163),
    background = Color(0xFFFAFAFA), onBackground = Color(0xFF1E1E2E),
    surface = Color.White, onSurface = Color(0xFF1E1E2E),
    surfaceVariant = Color(0xFFF5F3F9), onSurfaceVariant = Color(0xFF676573),
    outlineVariant = Color(0xFFE5E3EC), outline = Color(0xFF777482),
    secondary = Color(0xFF2E7D32), secondaryContainer = Color(0xFFE8F5E9),
    tertiary = Color(0xFFB6450B), tertiaryContainer = Color(0xFFFFE9DA),
    error = Color(0xFFC62828), errorContainer = Color(0xFFFFEBEE)
)

private val night = darkColorScheme(
    primary = Color(0xFFCDB6FF), onPrimary = Color(0xFF301657),
    primaryContainer = Color(0xFF392A53), onPrimaryContainer = Color(0xFFF1EBFF),
    background = Color(0xFF141319), onBackground = Color(0xFFF4F0FC),
    surface = Color(0xFF211F29), onSurface = Color(0xFFF4F0FC),
    surfaceVariant = Color(0xFF302C3B), onSurfaceVariant = Color(0xFFC6C0D1),
    outlineVariant = Color(0xFF494454), outline = Color(0xFFA69EB6),
    secondary = Color(0xFF98DFAB), secondaryContainer = Color(0xFF173A2A),
    tertiary = Color(0xFFFFB78D), tertiaryContainer = Color(0xFF4A2A1F),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF512321)
)

private val black = night.copy(
    background = Color.Black, surface = Color.Black, surfaceVariant = Color(0xFF151517),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF101012), surfaceContainerHigh = Color(0xFF161619),
    surfaceContainerHighest = Color(0xFF202023), outlineVariant = Color(0xFF37363D)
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
fun PeachTheme(theme: BrowserTheme = BrowserTheme.LIGHT, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = when (theme) {
            BrowserTheme.LIGHT -> day
            BrowserTheme.DARK -> night
            BrowserTheme.AMOLED -> black
        },
        typography = PeachTypography,
        content = content
    )
}
