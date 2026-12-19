package com.salawat.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F7F4),
    surfaceContainer = Color(0xFFECF2EF),
    surfaceContainerHigh = Color(0xFFE6EEEA),
    surfaceContainerHighest = Color(0xFFE0E9E5),
    outline = Color(0xFF6F7E78),
    outlineVariant = Color(0xFFBFC9C4),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF2A322F),
    inverseOnSurface = Color(0xFFEBF2EE),
    inversePrimary = Color(0xFF6CD9BC)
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
    onSurfaceVariant = Color(0xFFBCC9C3),
    surfaceContainerLowest = Color(0xFF0A0F0E),
    surfaceContainerLow = Color(0xFF151C19),
    surfaceContainer = Color(0xFF1A221F),
    surfaceContainerHigh = Color(0xFF222B27),
    surfaceContainerHighest = Color(0xFF26302B),
    outline = Color(0xFF86948E),
    outlineVariant = Color(0xFF3D4A45),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    inverseSurface = Color(0xFFE0E7E4),
    inverseOnSurface = Color(0xFF1A221F),
    inversePrimary = Color(0xFF0F6B56)
)

@Composable
fun SalawatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
