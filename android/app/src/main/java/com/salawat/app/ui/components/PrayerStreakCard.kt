package com.salawat.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.data.StreakStatus
import com.salawat.app.data.StreakWeekDay
import com.salawat.app.data.UserStreakSummary
import com.salawat.app.data.WeekDayStatus
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Strictly personal, group-agnostic Prayer Streak card displayed on the Today tab.
 * Never shows group points, bonuses, or multipliers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrayerStreakCard(
    streak: UserStreakSummary,
    selectedDate: LocalDate,
    now: Instant,
    onSelectDate: (LocalDate) -> Unit,
    showOpenActiveDayHint: Boolean = false,
    modifier: Modifier = Modifier
) {
    val selectedDateStr = remember(selectedDate) {
        selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }
    val activeDay = remember(streak.weekDays) {
        streak.weekDays.firstOrNull { it.isActivePrayerDay }
    }
    val activePrayerLocalDate = remember(streak.activePrayerDate) {
        parseLocalDateOrNull(streak.activePrayerDate)
    }

    val showHeldToday = streak.activeDayPreserved && streak.activeStreak > 0
    val isWarmAccent = streak.streakAtRisk || showHeldToday
    val flameBg = when {
        isWarmAccent -> MaterialTheme.colorScheme.secondaryContainer
        streak.activeStreak > 0 -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val flameTint = when {
        isWarmAccent -> MaterialTheme.colorScheme.secondary
        streak.activeStreak > 0 -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top header row: Flame + Active Streak + Status pill | X/7 completed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(flameBg),
                        contentAlignment = Alignment.Center
                    ) {
                        StreakFlameIcon(
                            color = flameTint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "${streak.activeStreak}-Day Streak",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            when {
                                streak.streakAtRisk -> {
                                    StatusPill(
                                        text = "At Risk",
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                showHeldToday -> {
                                    StatusPill(
                                        text = "Held Today",
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                                streak.activeDayCompleted -> {
                                    StatusPill(
                                        text = "Done Today",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        if (streak.activeStreak == 0) {
                            Text(
                                text = "Complete all 5 on time to start a streak",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.size(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "${streak.weekCompletedDays}/7 completed",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Sun -> Sat 7-day strip
            if (streak.weekDays.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    streak.weekDays.forEach { day ->
                        val parsedDate = remember(day.date) { parseLocalDateOrNull(day.date) }
                        val isClickable = parsedDate != null &&
                            day.status != WeekDayStatus.UPCOMING &&
                            day.status != WeekDayStatus.BEFORE_SIGNUP
                        WeekDayCell(
                            day = day,
                            parsedDate = parsedDate,
                            isSelected = day.date == selectedDateStr,
                            onClick = if (isClickable) {
                                { onSelectDate(parsedDate) }
                            } else {
                                null
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Conditional At-Risk banner: ONLY in final window before Isha ends when unlogged prayer(s) remain
            if (streak.streakAtRisk) {
                val remainingLabel = remember(streak.activeDayIshaEnd, now, streak.atRiskWindowMinutes) {
                    formatAtRiskCountdown(
                        ishaEndIso = streak.activeDayIshaEnd,
                        now = now,
                        fallbackWindowMinutes = streak.atRiskWindowMinutes
                    )
                }
                val bodyText = remember(streak, activeDay) {
                    buildAtRiskMessage(streak = streak, activeDay = activeDay)
                }
                val showJumpToActive = activePrayerLocalDate != null && selectedDate != activePrayerLocalDate

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Streak at risk",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = remainingLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = bodyText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f)
                            )
                            if (showJumpToActive) {
                                TextButton(
                                    onClick = { onSelectDate(activePrayerLocalDate) },
                                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "Open ${formatWeekdayLabel(activeDay?.weekday) ?: "Active Day"}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (showOpenActiveDayHint && activePrayerLocalDate != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectDate(activePrayerLocalDate) },
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatWeekdayLabel(activeDay?.weekday) ?: "Yesterday"}'s Isha window is still open until Fajr",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Open",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun WeekDayCell(
    day: StreakWeekDay,
    parsedDate: LocalDate?,
    isSelected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val labelColor = when {
        day.isActivePrayerDay && day.status == WeekDayStatus.AT_RISK -> MaterialTheme.colorScheme.secondary
        day.isActivePrayerDay -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val displayWeekday = formatWeekdayLabel(day.weekday) ?: ""
    val cellModifier = modifier
        .clip(RoundedCornerShape(10.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(vertical = 2.dp)
        .semantics {
            contentDescription = "$displayWeekday ${day.status.apiKey}"
        }

    Column(
        modifier = cellModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = displayWeekday,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (day.isActivePrayerDay || isSelected) FontWeight.Bold else FontWeight.Medium,
            color = labelColor,
            maxLines = 1
        )

        WeekDayCircle(
            day = day,
            dayOfMonth = parsedDate?.dayOfMonth
        )

        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent
                )
        )
    }
}

@Composable
private fun WeekDayCircle(
    day: StreakWeekDay,
    dayOfMonth: Int?
) {
    val size = 34.dp
    when (day.status) {
        WeekDayStatus.COMPLETED -> {
            val haloColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            Box(
                modifier = Modifier
                    .size(size)
                    .then(
                        if (day.isActivePrayerDay) {
                            Modifier.border(2.dp, haloColor, CircleShape).padding(2.dp)
                        } else {
                            Modifier
                        }
                    )
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Completed",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        WeekDayStatus.PRESERVED -> {
            val holdColor = MaterialTheme.colorScheme.onSecondaryContainer
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .border(1.5.dp, MaterialTheme.colorScheme.secondary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                HoldPauseGlyph(
                    color = holdColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        WeekDayStatus.MISSED -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Missed",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        WeekDayStatus.IN_PROGRESS -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${day.sameDayCount}/5",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1
                )
            }
        }
        WeekDayStatus.AT_RISK -> {
            val borderColor = MaterialTheme.colorScheme.secondary
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.matchParentSize()) {
                    val strokePx = 1.75.dp.toPx()
                    drawCircle(
                        color = borderColor,
                        radius = (this.size.minDimension - strokePx) / 2f,
                        style = Stroke(
                            width = strokePx,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        )
                    )
                }
                Text(
                    text = "${day.sameDayCount}/5",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1
                )
            }
        }
        WeekDayStatus.UPCOMING -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = dayOfMonth?.toString() ?: "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1
                )
            }
        }
        WeekDayStatus.BEFORE_SIGNUP -> {
            Box(
                modifier = Modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "–",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Compact inline streak badge for Leaderboard participant rows (right of name).
 * When [isGoldLeader] is true, switches all states (active, at-risk, and zero) to harmonious
 * warm gold tokens so zero teal/emerald chrome appears inside the `#1` leader card.
 */
@Composable
fun StreakInlineBadge(
    activeStreak: Int,
    streakStatus: StreakStatus,
    isGoldLeader: Boolean = false,
    modifier: Modifier = Modifier
) {
    val extended = LocalSalawatExtendedColors.current
    val isActive = activeStreak > 0
    val isAtRisk = isActive && streakStatus == StreakStatus.AT_RISK
    val containerColor = when {
        isGoldLeader && isActive -> extended.goldStreakActiveBg
        isGoldLeader -> extended.goldStreakZeroBg
        isAtRisk -> MaterialTheme.colorScheme.secondaryContainer
        isActive -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        isGoldLeader && isActive -> extended.goldStreakActiveInk
        isGoldLeader -> extended.goldStreakZeroInk
        isAtRisk -> MaterialTheme.colorScheme.onSecondaryContainer
        isActive -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconColor = when {
        isGoldLeader && isActive -> extended.goldStreakActiveInk
        isGoldLeader -> extended.goldStreakZeroInk
        isAtRisk -> MaterialTheme.colorScheme.secondary
        isActive -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    }
    val borderStroke = if (isGoldLeader) {
        BorderStroke(
            width = 1.dp,
            color = if (isActive) extended.goldStreakActiveBorder else extended.goldStreakZeroBorder
        )
    } else {
        null
    }

    Surface(
        modifier = modifier,
        color = containerColor,
        border = borderStroke,
        shape = RoundedCornerShape(999.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StreakFlameIcon(
                color = iconColor,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = "${activeStreak}d",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Crisp custom Canvas flame glyph (avoids needing material-icons-extended).
 */
@Composable
fun StreakFlameIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.52f, h * 0.06f)
            cubicTo(w * 0.56f, h * 0.25f, w * 0.78f, h * 0.34f, w * 0.83f, h * 0.56f)
            cubicTo(w * 0.88f, h * 0.78f, w * 0.72f, h * 0.95f, w * 0.50f, h * 0.95f)
            cubicTo(w * 0.27f, h * 0.95f, w * 0.13f, h * 0.77f, w * 0.18f, h * 0.55f)
            cubicTo(w * 0.21f, h * 0.41f, w * 0.30f, h * 0.33f, w * 0.34f, h * 0.26f)
            cubicTo(w * 0.33f, h * 0.37f, w * 0.39f, h * 0.43f, w * 0.43f, h * 0.41f)
            cubicTo(w * 0.39f, h * 0.27f, w * 0.44f, h * 0.14f, w * 0.52f, h * 0.06f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun HoldPauseGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barWidth = size.width * 0.24f
        val barHeight = size.height * 0.76f
        val top = (size.height - barHeight) / 2f
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.2f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width * 0.56f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius
        )
    }
}

internal fun formatAtRiskCountdown(
    ishaEndIso: String?,
    now: Instant,
    fallbackWindowMinutes: Int
): String {
    val endInstant = ishaEndIso?.let { parseInstantSafe(it) }
    if (endInstant != null) {
        val secondsLeft = Duration.between(now, endInstant).seconds
        if (secondsLeft <= 0L) {
            return "Streak at risk · ending now"
        }
        val minutesLeft = ((secondsLeft + 59L) / 60L).toInt()
        if (minutesLeft <= 1) {
            return "Streak at risk · <1m left before Fajr"
        }
        val hours = minutesLeft / 60
        val mins = minutesLeft % 60
        val formatted = if (hours > 0) {
            if (mins > 0) "${hours}h ${mins}m" else "${hours}h"
        } else {
            "${mins}m"
        }
        return "Streak at risk · $formatted left before Fajr"
    }
    return "Streak at risk · final ${fallbackWindowMinutes}m before Fajr"
}

internal fun buildAtRiskMessage(
    streak: UserStreakSummary,
    activeDay: StreakWeekDay?
): String {
    val remaining = (5 - (activeDay?.sameDayCount ?: 0)).coerceAtLeast(1)
    return when {
        remaining == 1 && !streak.activeDayIshaLogged ->
            "Log Isha before Fajr to keep your ${streak.activeStreak}-day streak alive."
        remaining == 1 ->
            "Log your remaining prayer before Fajr to keep your ${streak.activeStreak}-day streak alive."
        else ->
            "Log your $remaining remaining prayers before Fajr to keep your ${streak.activeStreak}-day streak alive."
    }
}

internal fun formatWeekdayLabel(raw: String?): String? {
    val trimmed = raw?.trim()?.take(3)?.lowercase(Locale.US) ?: return null
    if (trimmed.isEmpty()) return null
    return trimmed.replaceFirstChar { it.titlecase(Locale.US) }
}

private fun parseLocalDateOrNull(raw: String): LocalDate? =
    try {
        if (raw.isBlank()) null else LocalDate.parse(raw)
    } catch (_: Exception) {
        null
    }

private fun parseInstantSafe(raw: String): Instant? =
    try {
        Instant.parse(raw)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(raw).toInstant()
        } catch (_: Exception) {
            null
        }
    }
