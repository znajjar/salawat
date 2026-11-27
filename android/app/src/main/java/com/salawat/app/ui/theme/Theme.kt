package com.salawat.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F6B56),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA7F2D9),
    onPrimaryContainer = Color(0xFF002119),
    secondary = Color(0xFFC5932C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFFE5B4),
    onSecondaryContainer = Color(0xFF281900),
    background = Color(0xFFF6FAF8),
    onBackground = Color(0xFF141E1B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141E1B),
    surfaceVariant = Color(0xFFE3ECE8),
    onSurfaceVariant = Color(0xFF3E4E48),
    error = Color(0xFFB3261E)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6CD9BC),
    onPrimary = Color(0xFF00382B),
    primaryContainer = Color(0xFF005140),
    onPrimaryContainer = Color(0xFFA7F2D9),
    secondary = Color(0xFFE9BA58),
    onSecondary = Color(0xFF3F2D00),
    secondaryContainer = Color(0xFF5B4300),
    onSecondaryContainer = Color(0xFFFFE5B4),
    background = Color(0xFF0F1513),
    onBackground = Color(0xFFE0E7E4),
    surface = Color(0xFF171E1B),
    onSurface = Color(0xFFE0E7E4),
    surfaceVariant = Color(0xFF29342F),
    onSurfaceVariant = Color(0xFFBCC9C3)
)

@Composable
fun SalawatTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
