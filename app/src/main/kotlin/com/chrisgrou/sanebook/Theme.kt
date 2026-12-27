package com.chrisgrou.sanebook

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    secondaryContainer = Color(0xFFD5EBE3),
    onSecondaryContainer = Color(0xFF0B3D31),
    background = Color(0xFFFBFCFA),
    surface = Color(0xFFFBFCFA),
    onSurface = Color(0xFF1A1D1B),
    onSurfaceVariant = Color(0xFF5C6460),
    outlineVariant = Color(0xFFDFE4E0),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD1BA),
    secondaryContainer = Color(0xFF1F4A3E),
    onSecondaryContainer = Color(0xFFCDEBE1),
    background = Color(0xFF111413),
    surface = Color(0xFF111413),
    onSurface = Color(0xFFE4E8E5),
    onSurfaceVariant = Color(0xFF9CA5A0),
    outlineVariant = Color(0xFF2B312E),
)

@Composable
fun SaneBookTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
