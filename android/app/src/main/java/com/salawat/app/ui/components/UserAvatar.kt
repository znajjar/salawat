package com.salawat.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.data.AvatarLoader
import kotlin.math.abs

private val FALLBACK_COLORS = listOf(
    Color(0xFF0F6B56),
    Color(0xFF1D6F8A),
    Color(0xFFB57C1F),
    Color(0xFF5C4B99),
    Color(0xFF9E4747),
    Color(0xFF2E6F40)
)

@Composable
fun UserAvatar(
    displayName: String,
    avatarUrl: String?,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    showEditBadge: Boolean = false,
    borderColor: Color? = null,
    borderWidth: Dp = 1.5.dp,
    onClick: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var bitmap by remember(avatarUrl) {
        mutableStateOf<Bitmap?>(avatarUrl?.let { AvatarLoader.getCachedBitmap(it) })
    }

    LaunchedEffect(avatarUrl) {
        if (avatarUrl.isNullOrBlank()) {
            bitmap = null
        } else {
            val cached = AvatarLoader.getCachedBitmap(avatarUrl)
            if (cached != null) {
                bitmap = cached
            } else {
                bitmap = AvatarLoader.loadBitmap(context, avatarUrl)
            }
        }
    }

    val initials = remember(displayName) { computeInitials(displayName) }
    val fallbackBg = remember(displayName) {
        val idx = abs(displayName.trim().lowercase().hashCode()) % FALLBACK_COLORS.size
        FALLBACK_COLORS[idx]
    }
    val resolvedBorder = borderColor ?: MaterialTheme.colorScheme.outlineVariant

    val containerModifier = modifier
        .size(size)
        .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }

    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape),
            shape = CircleShape,
            color = if (bitmap != null) MaterialTheme.colorScheme.surfaceVariant else fallbackBg,
            border = BorderStroke(borderWidth, resolvedBorder)
        ) {
            val loaded = bitmap
            if (loaded != null) {
                Image(
                    bitmap = loaded.asImageBitmap(),
                    contentDescription = "$displayName avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = initials,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = (size.value * 0.36f).coerceIn(11f, 36f).sp
                    )
                }
            }
        }

        if (showEditBadge) {
            val badgeSize = (size.value * 0.36f).coerceIn(18f, 28.dp.value).dp
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(badgeSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(3.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Customize avatar",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private fun computeInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(1).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}
