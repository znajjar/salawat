package com.salawat.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.salawat.app.ui.theme.LocalSalawatExtendedColors

/**
 * Non-blocking 104dp vertical fade-to-background scrim rendered behind flat, shadowless
 * bottom floating date/month pills (12dp bottom inset + 64dp pill + 28dp soft top feather).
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
            .height(104.dp)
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

/**
 * Option 3 primary circular stepper button (46dp visual circle, r = 23dp, concentric 9dp inset
 * inside the 64dp / r = 32dp floating dock pill) shared identically across Today, Leaderboard,
 * and Group Prayer Log bottom bars.
 * Uses 48x48dp touch target on Today/Month bars and 46x48dp on Leaderboard (zero horizontal
 * hit-area bleed into the 10dp gap between Month and Day buttons).
 */
@Composable
fun ConcentricDayCircleButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    touchWidth: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val isDark = LocalSalawatExtendedColors.current.isDark
    val circleFill = if (enabled) {
        MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.17f else 0.15f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.06f else 0.05f)
    }
    val iconTint = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
    }

    Box(
        modifier = modifier
            .width(touchWidth)
            .height(48.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(circleFill),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * Option 3 secondary bare outer month chevron button (« / ») for Leaderboard's floating pill:
 * transparent unboxed 36x48dp touch slot (24dp pill ripple only on press).
 */
@Composable
fun BareMonthChevronButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalSalawatExtendedColors.current.isDark
    val iconTint = if (enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.66f else 0.68f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
    }

    Box(
        modifier = modifier
            .width(36.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
    }
}
