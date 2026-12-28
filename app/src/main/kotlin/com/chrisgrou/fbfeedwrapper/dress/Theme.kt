package com.chrisgrou.fbfeedwrapper.dress

import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Every surface role is set: what is left out comes from Material's defaults, which tint
// menus and cards purple.
private val LightColors = lightColorScheme(
    onPrimary = Color.White,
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

// The same as those dress.js paints the page with.
private val DarkColors = darkColorScheme(
    onPrimary = Color(0xFF101418),
    background = Color(0xFF0A0C0E),
    surface = Color(0xFF0A0C0E),
    surfaceTint = Color.Transparent,
    surfaceVariant = Color(0xFF232930),
    surfaceContainerLowest = Color(0xFF15191D),
    surfaceContainerLow = Color(0xFF15191D),
    surfaceContainer = Color(0xFF15191D),
    surfaceContainerHigh = Color(0xFF15191D),
    surfaceContainerHighest = Color(0xFF232930),
    onSurface = Color(0xFFE4E6EB),
    onSurfaceVariant = Color(0xFFA3AAB2),
    outlineVariant = Color(0xFF232930),
)

private val LocalAccent = staticCompositionLocalOf { Accent.Blue }

/** The bar on top, a step apart from the background. */
val ColorScheme.bar: Color
    @Composable get() = if (background.luminance() < 0.5f) surfaceContainerHigh else LocalAccent.current.lightBar

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)

// Tighter than Material's, which spaces letters out.
private val Type = Typography().run {
    copy(
        titleLarge = style(21, 28, FontWeight.SemiBold),
        titleMedium = style(16, 22, FontWeight.SemiBold),
        titleSmall = style(15, 20, FontWeight.SemiBold),
        bodyLarge = style(16, 22),
        bodyMedium = style(14, 20),
        bodySmall = style(13, 18),
        labelLarge = style(14, 20, FontWeight.Medium),
        labelMedium = style(13, 18),
        labelSmall = style(11, 14, FontWeight.SemiBold),
    )
}

@Composable
fun SaneBookTheme(dark: Boolean, accent: Accent, content: @Composable () -> Unit) {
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

/** The phone's own bars in the app's colours, or as they were when [dressed] is off. */
@Composable
fun SystemBars(dressed: Boolean) {
    val window = (LocalContext.current as? Activity)?.window ?: return
    val original = remember { window.statusBarColor to window.navigationBarColor }
    val top = MaterialTheme.colorScheme.bar
    val bottom = MaterialTheme.colorScheme.background
    LaunchedEffect(dressed, top, bottom) {
        window.statusBarColor = if (dressed) top.toArgb() else original.first
        window.navigationBarColor = if (dressed) bottom.toArgb() else original.second
        WindowCompat.getInsetsController(window, window.decorView).run {
            isAppearanceLightStatusBars = dressed && top.luminance() > 0.5f
            isAppearanceLightNavigationBars = dressed && bottom.luminance() > 0.5f
        }
    }
}
