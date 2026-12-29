package com.salawat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

/**
 * Non-blocking 96dp vertical fade-to-background scrim rendered behind flat, shadowless
 * bottom floating date/month pills (12dp bottom inset + 56dp pill + 28dp soft top feather).
 * Uses a plain Box with no pointer/click modifiers so scrolls and taps pass straight through.
 */
@Composable
fun BottomFadeScrim(
    modifier: Modifier = Modifier
) {
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(
                Brush.verticalGradient(
                    0.00f to bg.copy(alpha = 0f),
                    0.28f to bg.copy(alpha = 0.58f),
                    0.58f to bg.copy(alpha = 0.92f),
                    0.80f to bg,
                    1.00f to bg
                )
            )
    )
}
