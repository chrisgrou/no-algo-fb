package com.chrisgrou.sanebook

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The colours of the chosen mock-ups. Every surface role is set: what is left out comes
// from Material's defaults, which tint menus and cards purple.
private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFDCEFE8),
    onSecondaryContainer = Color(0xFF1F6F5C),
    background = Color(0xFFFBFCFA),
    surface = Color(0xFFFBFCFA),
    surfaceTint = Color.Transparent,
    surfaceVariant = Color(0xFFEEF1EE),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEEF1EE),
    onSurface = Color(0xFF1A1D1B),
    onSurfaceVariant = Color(0xFF66706A),
    outlineVariant = Color(0xFFE3E7E3),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD1BA),
    onPrimary = Color(0xFF111413),
    secondaryContainer = Color(0xFF1F4A3E),
    onSecondaryContainer = Color(0xFF7FD1BA),
    background = Color(0xFF111413),
    surface = Color(0xFF111413),
    surfaceTint = Color.Transparent,
    surfaceVariant = Color(0xFF1D2220),
    surfaceContainerLowest = Color(0xFF262B29),
    surfaceContainerLow = Color(0xFF262B29),
    surfaceContainer = Color(0xFF262B29),
    surfaceContainerHigh = Color(0xFF262B29),
    surfaceContainerHighest = Color(0xFF1D2220),
    onSurface = Color(0xFFE6EAE7),
    onSurfaceVariant = Color(0xFF98A29C),
    outlineVariant = Color(0xFF2A302D),
)

private val LocalAccent = staticCompositionLocalOf { Accent.Green }

/** The bars on top, a step apart from the background. */
val ColorScheme.bar: Color
    @Composable get() = if (background.luminance() < 0.5f) surfaceContainerHigh else LocalAccent.current.lightBar

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)

// Tighter than Material's, which spaces letters out.
private val Type = Typography().run {
    copy(
        titleLarge = style(22, 28, FontWeight.SemiBold),
        titleMedium = style(16, 22, FontWeight.SemiBold),
        titleSmall = style(15, 20, FontWeight.SemiBold),
        bodyLarge = style(16, 22),
        bodyMedium = style(15, 20),
        bodySmall = style(13, 18),
        labelLarge = style(14, 20, FontWeight.Medium),
        labelMedium = style(13, 18),
        labelSmall = style(11, 14, FontWeight.SemiBold),
    )
}

@Composable
fun SaneBookTheme(dark: Boolean, accent: Accent = Accent.Green, content: @Composable () -> Unit) {
    val colors = remember(dark, accent) {
        if (dark) {
            DarkColors.copy(primary = accent.dark, secondaryContainer = accent.darkContainer, onSecondaryContainer = accent.dark)
        } else {
            LightColors.copy(primary = accent.light, secondaryContainer = accent.lightContainer, onSecondaryContainer = accent.light)
        }
    }
    CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = colors, typography = Type, content = content)
    }
}
