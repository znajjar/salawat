package com.salawat.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.data.formatZoneSummary
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import com.salawat.app.util.PrayerWindowBarMetrics
import com.salawat.app.util.computeWindowBarMetrics
import com.salawat.app.util.formatBackdatedDelayNote
import com.salawat.app.util.formatInstantDateTime
import com.salawat.app.util.formatInstantTime
import com.salawat.app.util.formatLogTimingOffset
import com.salawat.app.util.formatPrayerDateFull
import com.salawat.app.util.formatPrayerDateShort
import com.salawat.app.util.formatRelativeLoggedAt
import com.salawat.app.util.isDifferentTimezone
import com.salawat.app.util.safeZoneIdOrDefault
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@Immutable
data class TimingStatusStyle(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color? = null
)

/**
 * Shared 3-tier timing status palette used across Leaderboard detail sheet and Group Prayer Log.
 * `Late` uses dedicated neutral cool slate-grey tokens (never greenish `surfaceVariant` or warm gold).
 */
@Composable
fun timingStatusStyle(status: TimingStatus): TimingStatusStyle {
    val extended = LocalSalawatExtendedColors.current
    return when (status) {
        TimingStatus.ON_TIME -> TimingStatusStyle(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        TimingStatus.LATE -> TimingStatusStyle(
            containerColor = extended.lateContainer,
            contentColor = extended.lateOnContainer,
            borderColor = extended.lateBorder
        )
        TimingStatus.LATER_DAY -> TimingStatusStyle(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
fun TimingStatusPill(
    status: TimingStatus,
    modifier: Modifier = Modifier
) {
    val style = timingStatusStyle(status)
    Surface(
        modifier = modifier,
        color = style.containerColor,
        border = style.borderColor?.let { BorderStroke(1.dp, it.copy(alpha = 0.72f)) },
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = status.label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = style.contentColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrayerLogDetailSheet(
    item: GroupPrayerLogItem,
    isMe: Boolean,
    scoringRule: PrayerScoringRule?,
    viewerTimezone: String,
    viewerZoneId: ZoneId,
    fallbackZoneId: ZoneId,
    use24Hour: Boolean,
    now: Instant,
    onDismiss: () -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val memberZoneId = remember(item.memberTimezone, fallbackZoneId) {
        safeZoneIdOrDefault(item.memberTimezone, fallbackZoneId)
    }
    val differentTz = remember(item.memberTimezone, viewerTimezone) {
        isDifferentTimezone(item.memberTimezone, viewerTimezone)
    }
    val windowStartLocal = remember(item.windowStart, memberZoneId, use24Hour) {
        formatInstantTime(item.windowStart, memberZoneId, use24Hour)
    }
    val windowEndLocal = remember(item.windowEnd, memberZoneId, use24Hour) {
        formatInstantTime(item.windowEnd, memberZoneId, use24Hour)
    }
    val prayedMemberDateTime = remember(item.prayedAt, memberZoneId, use24Hour) {
        formatInstantDateTime(item.prayedAt, memberZoneId, use24Hour)
    }
    val prayedViewerDateTime = remember(item.prayedAt, viewerZoneId, use24Hour) {
        formatInstantDateTime(item.prayedAt, viewerZoneId, use24Hour)
    }
    val loggedViewerDateTime = remember(item.loggedAt, viewerZoneId, use24Hour) {
        formatInstantDateTime(item.loggedAt, viewerZoneId, use24Hour)
    }
    val relativeLogged = remember(item.loggedAt, now, viewerZoneId) {
        formatRelativeLoggedAt(item.loggedAt, now, viewerZoneId)
    }
    val timingOffset = remember(item) { formatLogTimingOffset(item) }
    val barMetrics = remember(item, scoringRule) {
        computeWindowBarMetrics(item, scoringRule)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header: Member + Prayer + 3-tier status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UserAvatar(
                    displayName = item.displayName,
                    avatarUrl = item.avatarUrl,
                    size = 44.dp,
                    borderColor = if (isMe) MaterialTheme.colorScheme.primary else null
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isMe) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "You",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                    Text(
                        text = "${item.prayer.label} \u00B7 ${formatPrayerDateFull(item.prayerDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TimingStatusPill(status = item.timingStatus)
            }

            // Visual Prayer Window Bar
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Prayer Window",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (item.inGracePeriod) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "Grace Period",
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Text(
                                text = timingOffset,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = when (item.timingStatus) {
                                    TimingStatus.ON_TIME -> MaterialTheme.colorScheme.primary
                                    TimingStatus.LATE -> extended.lateAccent
                                    TimingStatus.LATER_DAY -> MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }

                    PrayerWindowBar(
                        metrics = barMetrics,
                        timingStatus = item.timingStatus,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = windowStartLocal,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (barMetrics.graceMinutes != null) {
                            Text(
                                text = "Grace ${barMetrics.graceMinutes}m",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = if (barMetrics.isLate) {
                                "$windowEndLocal \u00B7 ${item.timingStatus.label}"
                            } else {
                                windowEndLocal
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Timing Details (Prayed time in member tz + viewer equivalent if different + logged time + calm backdate hint)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Timestamps",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    DetailKeyValueRow(
                        label = "Prayed at",
                        value = prayedMemberDateTime,
                        secondary = formatZoneSummary(memberZoneId.id)
                    )
                    if (differentTz) {
                        DetailKeyValueRow(
                            label = "Your local time",
                            value = prayedViewerDateTime,
                            secondary = formatZoneSummary(viewerZoneId.id)
                        )
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                    DetailKeyValueRow(
                        label = "Logged at",
                        value = if (relativeLogged.isNotEmpty()) {
                            "$loggedViewerDateTime ($relativeLogged)"
                        } else {
                            loggedViewerDateTime
                        }
                    )
                    if (item.isBackdated) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = formatBackdatedDelayNote(item.loggedDelayMinutes),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Scoring Breakdown
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Scoring Breakdown",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "+${formatSheetNumber(item.points)} pts",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    DetailKeyValueRow(
                        label = "Base points",
                        value = "${formatSheetNumber(item.basePoints)} pts"
                    )
                    DetailKeyValueRow(
                        label = "Weekly streak multiplier",
                        value = formatMultiplierPct(item.multiplierPct)
                    )
                    if (item.multiplierPct > 100 && item.basePoints > 0) {
                        Text(
                            text = "${formatSheetNumber(item.basePoints)} \u00D7 ${formatMultiplierPct(item.multiplierPct)} = +${formatSheetNumber(item.points)} pts",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Day Progress & Day-Completion Bonus
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Day Progress (${formatPrayerDateShort(item.prayerDate)})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${item.dayLoggedCount}/5 prayers",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = "${item.dayLoggedCount} of 5 prayers logged \u00B7 ${item.dayOnTimeCount} on-time",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.dayIsCompleted) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            val bonusText = if (item.dayCompletionBonus > 0) {
                                "5/5 Complete \u00B7 +${formatSheetNumber(item.dayCompletionBonus)} day bonus \u2605"
                            } else {
                                "5/5 Complete \u2605"
                            }
                            Text(
                                text = bonusText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (item.dayCompletionBonus > 0) {
                            Text(
                                text = "Awarded once per completed day and included in monthly standings totals.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (item.dayIsPreserved) {
                        Surface(
                            color = extended.lateContainer,
                            border = BorderStroke(1.dp, extended.lateBorder.copy(alpha = 0.72f)),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Streak preserved (5/5 same-day)",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = extended.lateOnContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DetailKeyValueRow(
    label: String,
    value: String,
    secondary: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End
            )
            if (!secondary.isNullOrBlank()) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End
                )
            }
        }
    }
}

@Composable
fun PrayerWindowBar(
    metrics: PrayerWindowBarMetrics,
    timingStatus: TimingStatus,
    modifier: Modifier = Modifier
) {
    val extended = LocalSalawatExtendedColors.current
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val graceColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val onTimeColor = MaterialTheme.colorScheme.primary
    val lateTrackColor = when (timingStatus) {
        TimingStatus.LATER_DAY -> MaterialTheme.colorScheme.errorContainer
        else -> extended.lateContainer
    }
    val markerColor = when (timingStatus) {
        TimingStatus.ON_TIME -> MaterialTheme.colorScheme.primary
        TimingStatus.LATE -> extended.lateAccent
        TimingStatus.LATER_DAY -> MaterialTheme.colorScheme.error
    }
    val ringColor = MaterialTheme.colorScheme.surface
    val dividerColor = MaterialTheme.colorScheme.outline

    Canvas(modifier = modifier) {
        val barHeight = 10.dp.toPx()
        val cy = size.height / 2f
        val top = cy - barHeight / 2f
        val corner = CornerRadius(barHeight / 2f, barHeight / 2f)
        val totalWidth = size.width
        val windowEndX = totalWidth * metrics.windowEndFraction

        // Base window track
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, top),
            size = Size(windowEndX, barHeight),
            cornerRadius = corner
        )

        // Grace zone overlay
        if (metrics.graceFraction > 0f) {
            val graceWidth = (totalWidth * metrics.graceFraction).coerceIn(0f, windowEndX)
            drawRoundRect(
                color = graceColor,
                topLeft = Offset(0f, top),
                size = Size(graceWidth, barHeight),
                cornerRadius = corner
            )
        }

        if (!metrics.isLate) {
            val fillWidth = (totalWidth * metrics.markerFraction).coerceIn(barHeight, windowEndX)
            drawRoundRect(
                color = onTimeColor.copy(alpha = 0.55f),
                topLeft = Offset(0f, top),
                size = Size(fillWidth, barHeight),
                cornerRadius = corner
            )
        } else {
            // Late extension zone after window end
            val lateStartX = windowEndX + 2.dp.toPx()
            val lateWidth = (totalWidth - lateStartX).coerceAtLeast(0f)
            if (lateWidth > 0f) {
                drawRoundRect(
                    color = lateTrackColor,
                    topLeft = Offset(lateStartX, top),
                    size = Size(lateWidth, barHeight),
                    cornerRadius = corner
                )
            }
            // Subtle vertical divider at window_end
            drawLine(
                color = dividerColor,
                start = Offset(windowEndX, top - 3.dp.toPx()),
                end = Offset(windowEndX, top + barHeight + 3.dp.toPx()),
                strokeWidth = 1.5.dp.toPx()
            )
        }

        // Prayed-at marker dot
        val markerRadius = 7.dp.toPx()
        val markerX = (totalWidth * metrics.markerFraction).coerceIn(markerRadius, totalWidth - markerRadius)
        drawCircle(
            color = ringColor,
            radius = markerRadius + 2.dp.toPx(),
            center = Offset(markerX, cy)
        )
        drawCircle(
            color = markerColor,
            radius = markerRadius,
            center = Offset(markerX, cy)
        )
    }
}

private fun formatSheetNumber(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(value)
