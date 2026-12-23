package com.salawat.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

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

/**
 * Extended semantic colors for Salawat's neutral cool slate-grey `Late` status
 * and the all-gold `#1` Leaderboard Leader card (WCAG AA+/AAA contrast verified).
 */
@Immutable
data class SalawatExtendedColors(
    val isDark: Boolean,
    // Dedicated neutral cool slate-grey tokens for `Late` (never greenish surfaceVariant)
    val lateContainer: Color,
    val lateBorder: Color,
    val lateOnContainer: Color,
    val lateAccent: Color,
    // Golden #1 Leaderboard card surface & chrome (zero teal/emerald inside #1)
    val goldCardSurface: Color,
    val goldCardBorder: Color,
    val goldDivider: Color,
    val goldEyebrowBg: Color,
    val goldEyebrowBorder: Color,
    val goldEyebrowInk: Color,
    val goldLeadInk: Color,
    val goldRankBadgeBg: Color,
    val goldRankBadgeBorder: Color,
    val goldRankBadgeInk: Color,
    val goldPointsInk: Color,
    val goldMutedInk: Color,
    val goldStreakActiveBg: Color,
    val goldStreakActiveBorder: Color,
    val goldStreakActiveInk: Color,
    val goldStreakZeroBg: Color,
    val goldStreakZeroBorder: Color,
    val goldStreakZeroInk: Color,
    val goldChipMutedBg: Color,
    val goldChipMutedInk: Color,
    // #1 Matrix tile fills & borders
    val goldTileGraceBg: Color,
    val goldTileGraceBorder: Color,
    val goldTileGraceInk: Color,
    val goldTileDecayBg: Color,
    val goldTileDecayBorder: Color,
    val goldTileDecayInk: Color,
    val goldTileLaterDayBg: Color,
    val goldTileLaterDayBorder: Color,
    val goldTileEmptyBg: Color,
    val goldTileEmptyBorder: Color,
    val goldTileEmptyInk: Color,
    val goldPastTileBg: Color,
    val goldPastTileBorder: Color,
    val goldPastTileInk: Color,
    // Standard #2+ On-Time decay fill (grace uses primaryContainer)
    val onTimeDecayBg: Color
)

private val LightExtendedColors = SalawatExtendedColors(
    isDark = false,
    lateContainer = Color(0xFFDCE2E6),
    lateBorder = Color(0xFF76848C),
    lateOnContainer = Color(0xFF1E282D),
    lateAccent = Color(0xFF56666E),
    goldCardSurface = lerp(LightColors.surface, LightColors.secondaryContainer, 0.36f),
    goldCardBorder = Color(0xFFBA861C).copy(alpha = 0.52f),
    goldDivider = Color(0xFFBA861C).copy(alpha = 0.24f),
    goldEyebrowBg = Color(0xFFC5932C).copy(alpha = 0.18f),
    goldEyebrowBorder = Color(0xFFBA861C).copy(alpha = 0.44f),
    goldEyebrowInk = Color(0xFF5C3C00),
    goldLeadInk = Color(0xFF765006),
    goldRankBadgeBg = Color(0xFFE8B84E),
    goldRankBadgeBorder = Color(0xFF9E6D0A).copy(alpha = 0.45f),
    goldRankBadgeInk = Color(0xFF281900),
    goldPointsInk = Color(0xFF8A5E08),
    goldMutedInk = Color(0xFF6B501B),
    goldStreakActiveBg = Color(0xFFC5932C).copy(alpha = 0.22f),
    goldStreakActiveBorder = Color(0xFFA87614).copy(alpha = 0.46f),
    goldStreakActiveInk = Color(0xFF4A3000),
    goldStreakZeroBg = Color(0xFFC5932C).copy(alpha = 0.12f),
    goldStreakZeroBorder = Color(0xFFA87614).copy(alpha = 0.28f),
    goldStreakZeroInk = Color(0xFF6B4C12),
    goldChipMutedBg = Color(0xFFC5932C).copy(alpha = 0.13f),
    goldChipMutedInk = Color(0xFF64470E),
    goldTileGraceBg = Color(0xFFF7D788),
    goldTileGraceBorder = Color(0xFFB68216).copy(alpha = 0.62f),
    goldTileGraceInk = Color(0xFF261700),
    goldTileDecayBg = Color(0xFFF7D788).copy(alpha = 0.64f),
    goldTileDecayBorder = Color(0xFFB68216).copy(alpha = 0.44f),
    goldTileDecayInk = Color(0xFF382300),
    goldTileLaterDayBg = Color(0xFFF9D4D1),
    goldTileLaterDayBorder = Color(0xFFB3261E).copy(alpha = 0.38f),
    goldTileEmptyBg = Color.White.copy(alpha = 0.58f),
    goldTileEmptyBorder = Color(0xFFA2761C).copy(alpha = 0.42f),
    goldTileEmptyInk = Color(0xFF7A5C22),
    goldPastTileBg = Color(0xFFF7D788).copy(alpha = 0.46f),
    goldPastTileBorder = Color(0xFFB68216).copy(alpha = 0.38f),
    goldPastTileInk = Color(0xFF382300),
    onTimeDecayBg = LightColors.primaryContainer.copy(alpha = 0.56f)
)

private val DarkExtendedColors = SalawatExtendedColors(
    isDark = true,
    lateContainer = Color(0xFF343C40),
    lateBorder = Color(0xFF7F8E96),
    lateOnContainer = Color(0xFFE7EEF2),
    lateAccent = Color(0xFFA6B7BF),
    goldCardSurface = lerp(DarkColors.surface, DarkColors.secondaryContainer, 0.32f),
    goldCardBorder = Color(0xFFE9BA58).copy(alpha = 0.54f),
    goldDivider = Color(0xFFE9BA58).copy(alpha = 0.22f),
    goldEyebrowBg = Color(0xFFE9BA58).copy(alpha = 0.18f),
    goldEyebrowBorder = Color(0xFFE9BA58).copy(alpha = 0.46f),
    goldEyebrowInk = Color(0xFFFFE6B0),
    goldLeadInk = Color(0xFFE9BA58).copy(alpha = 0.92f),
    goldRankBadgeBg = DarkColors.secondary,
    goldRankBadgeBorder = Color(0xFFFFE5B4).copy(alpha = 0.36f),
    goldRankBadgeInk = Color(0xFF2A1C00),
    goldPointsInk = Color(0xFFF4C868),
    goldMutedInk = Color(0xFFD2BE94),
    goldStreakActiveBg = Color(0xFFE9BA58).copy(alpha = 0.20f),
    goldStreakActiveBorder = Color(0xFFE9BA58).copy(alpha = 0.46f),
    goldStreakActiveInk = Color(0xFFFFE6B0),
    goldStreakZeroBg = Color(0xFFE9BA58).copy(alpha = 0.11f),
    goldStreakZeroBorder = Color(0xFFE9BA58).copy(alpha = 0.28f),
    goldStreakZeroInk = Color(0xFFD8BE86),
    goldChipMutedBg = Color(0xFFE9BA58).copy(alpha = 0.12f),
    goldChipMutedInk = Color(0xFFE2CCA0),
    goldTileGraceBg = Color(0xFF74540C).copy(alpha = 0.88f),
    goldTileGraceBorder = Color(0xFFF4C868).copy(alpha = 0.56f),
    goldTileGraceInk = Color(0xFFFFF2CC),
    goldTileDecayBg = Color(0xFF5C430A).copy(alpha = 0.62f),
    goldTileDecayBorder = Color(0xFFE9BA58).copy(alpha = 0.40f),
    goldTileDecayInk = Color(0xFFF7E3AE),
    goldTileLaterDayBg = Color(0xFF8C1D18),
    goldTileLaterDayBorder = Color(0xFFF2B8B5).copy(alpha = 0.42f),
    goldTileEmptyBg = Color(0xFFFFE5B4).copy(alpha = 0.06f),
    goldTileEmptyBorder = Color(0xFFE9BA58).copy(alpha = 0.32f),
    goldTileEmptyInk = Color(0xFFBCA679),
    goldPastTileBg = Color(0xFF5C430A).copy(alpha = 0.48f),
    goldPastTileBorder = Color(0xFFE9BA58).copy(alpha = 0.34f),
    goldPastTileInk = Color(0xFFF7E3AE),
    onTimeDecayBg = DarkColors.primaryContainer.copy(alpha = 0.62f)
)

val LocalSalawatExtendedColors = staticCompositionLocalOf { LightExtendedColors }

@Composable
fun SalawatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalSalawatExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            content = content
        )
    }
}
