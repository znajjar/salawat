package com.salawat.app.util

import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.LeaderboardEntry
import com.salawat.app.data.PrayerName
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.TodayPrayerSlot
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class LeaderboardStripMode {
    TODAY_MATRIX,
    UNCONFIGURED_LOCATION,
    COMPLETED_MONTH_POINTS,
    NONE
}

enum class MatrixTileVisualState {
    ON_TIME_GRACE,
    ON_TIME_DECAY,
    LATE,
    LATER_DAY,
    OPEN,
    MISSED,
    UPCOMING,
    EMPTY
}

data class TodayMatrixProgress(
    val loggedCount: Int,
    val onTimeCount: Int,
    val allFiveOnTime: Boolean
)

/**
 * Authoritative trigger for the all-gold `#1` Leader card.
 * Never returns true on 0-pt ties where `winnerUserId == null`.
 */
fun isGoldLeaderEntry(winnerUserId: String?, entryUserId: String): Boolean =
    winnerUserId != null && winnerUserId == entryUserId

/**
 * Computes the point lead of [leaderEntry] over the runner-up, or null when fewer than 2 entries exist.
 */
fun computeLeaderMargin(
    entries: List<LeaderboardEntry>,
    leaderEntry: LeaderboardEntry
): Int? {
    if (entries.size < 2) return null
    val runnerUp = entries.firstOrNull { it.userId != leaderEntry.userId } ?: return null
    return (leaderEntry.totalPoints - runnerUp.totalPoints).coerceAtLeast(0)
}

/**
 * Formats the right-aligned lead margin readout inside the `#1` eyebrow bar.
 */
fun formatLeaderMarginLabel(
    leadMargin: Int?,
    isMonthComplete: Boolean
): String? {
    if (leadMargin == null) return null
    return if (isMonthComplete) {
        if (leadMargin > 0) {
            "Final \u00B7 +${formatLeaderboardPoints(leadMargin)} pts"
        } else {
            "Final \u00B7 Won on tie-break"
        }
    } else {
        if (leadMargin > 0) {
            "+${formatLeaderboardPoints(leadMargin)} pts ahead"
        } else {
            "Tied on points"
        }
    }
}

/**
 * Determines which bottom strip to render on a Leaderboard card:
 * - Completed past months -> finalized 5-column monthly points strip
 * - Active month with `todayPrayerDate != null` -> live 5-prayer Daily Matrix
 * - Active month with unconfigured member location -> calm muted caption
 * - Empty future months (or member whose timezone hasn't rolled into month yet) -> none
 */
fun resolveLeaderboardStripMode(
    entry: LeaderboardEntry,
    isMonthComplete: Boolean,
    anyEntryHasToday: Boolean,
    isCurrentMonth: Boolean
): LeaderboardStripMode = when {
    isMonthComplete -> LeaderboardStripMode.COMPLETED_MONTH_POINTS
    entry.todayPrayerDate != null -> LeaderboardStripMode.TODAY_MATRIX
    entry.memberTimezone == null && (anyEntryHasToday || isCurrentMonth) ->
        LeaderboardStripMode.UNCONFIGURED_LOCATION
    else -> LeaderboardStripMode.NONE
}

fun formatMatrixPrayerLabel(prayer: PrayerName, abbreviate: Boolean): String {
    if (!abbreviate) return prayer.label
    return when (prayer) {
        PrayerName.FAJR -> "Faj"
        PrayerName.DHUHR -> "Dhu"
        PrayerName.ASR -> "Asr"
        PrayerName.MAGHRIB -> "Mag"
        PrayerName.ISHA -> "Ish"
    }
}

fun hasTodayPrayerSlots(entries: List<LeaderboardEntry>): Boolean =
    entries.any { it.todayPrayerSlots.isNotEmpty() }

fun resolveMatrixTileState(
    log: GroupPrayerLogItem?,
    slot: TodayPrayerSlot? = null
): MatrixTileVisualState {
    if (log != null) {
        return when (log.timingStatus) {
            TimingStatus.ON_TIME ->
                if (log.inGracePeriod) MatrixTileVisualState.ON_TIME_GRACE else MatrixTileVisualState.ON_TIME_DECAY
            TimingStatus.LATE -> MatrixTileVisualState.LATE
            TimingStatus.LATER_DAY -> MatrixTileVisualState.LATER_DAY
        }
    }
    return when (slot?.state?.lowercase()) {
        TodayPrayerSlot.STATE_OPEN -> MatrixTileVisualState.OPEN
        TodayPrayerSlot.STATE_MISSED -> MatrixTileVisualState.MISSED
        TodayPrayerSlot.STATE_UPCOMING -> MatrixTileVisualState.UPCOMING
        else -> MatrixTileVisualState.EMPTY
    }
}

fun formatMatrixTileStatusLine(
    log: GroupPrayerLogItem?,
    slot: TodayPrayerSlot? = null
): String {
    if (log != null) {
        return when (log.timingStatus) {
            TimingStatus.ON_TIME -> "+${formatLeaderboardPoints(log.points)}"
            TimingStatus.LATE -> "Late"
            TimingStatus.LATER_DAY -> "Later"
        }
    }
    return when (slot?.state?.lowercase()) {
        TodayPrayerSlot.STATE_OPEN -> "Open"
        TodayPrayerSlot.STATE_MISSED -> "Missed"
        TodayPrayerSlot.STATE_UPCOMING -> "\u2014"
        else -> "\u2014"
    }
}

fun formatMatrixTileTimeLine(
    log: GroupPrayerLogItem?,
    memberZoneId: ZoneId,
    use24Hour: Boolean
): String = formatMatrixTileTimeLine(
    log = log,
    slot = null,
    memberZoneId = memberZoneId,
    use24Hour = use24Hour
)

fun formatMatrixTileTimeLine(
    log: GroupPrayerLogItem?,
    slot: TodayPrayerSlot?,
    memberZoneId: ZoneId,
    use24Hour: Boolean
): String {
    if (log != null) {
        return when (log.timingStatus) {
            TimingStatus.ON_TIME, TimingStatus.LATE ->
                formatCompactInstantTime(log.prayedAt, memberZoneId, use24Hour)
            TimingStatus.LATER_DAY -> formatMatrixLaterDayLabel(log, memberZoneId)
        }
    }
    val windowEnd = slot?.windowEnd
    if (slot != null && slot.state.equals(TodayPrayerSlot.STATE_OPEN, ignoreCase = true) && !windowEnd.isNullOrBlank()) {
        val compact = formatCompactInstantTime(windowEnd, memberZoneId, use24Hour)
        if (compact.isNotEmpty()) {
            return "\u2192$compact"
        }
    }
    return ""
}

private fun formatMatrixLaterDayLabel(
    log: GroupPrayerLogItem,
    memberZoneId: ZoneId
): String {
    val prayedInstant = parseIsoInstantOrNull(log.prayedAt) ?: return "Next day"
    val prayedLocalDate = prayedInstant.atZone(memberZoneId).toLocalDate()
    val prayerLocalDate = try {
        LocalDate.parse(log.prayerDate)
    } catch (_: Exception) {
        null
    }
    return if (prayerLocalDate != null && prayedLocalDate == prayerLocalDate.plusDays(1)) {
        "Next day"
    } else {
        prayedLocalDate.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    }
}

/**
 * Formats the conditional timezone + cross-date chip beside `"Today"`:
 * - Only shows timezone when it differs from [viewerTimezone].
 * - Appends short prayer date when [todayPrayerDate] differs from [viewerLocalDate].
 */
fun formatTodayContextChip(
    memberTimezone: String?,
    viewerTimezone: String?,
    todayPrayerDate: String?,
    viewerLocalDate: LocalDate
): String? {
    val showTz = isDifferentTimezone(memberTimezone, viewerTimezone)
    val shortTz = if (showTz && !memberTimezone.isNullOrBlank()) {
        formatShortTimezoneLabel(memberTimezone).takeIf { it.isNotEmpty() }
    } else {
        null
    }
    val crossDate = todayPrayerDate
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != viewerLocalDate.toString() }
        ?.let { formatPrayerDateShort(it) }

    return when {
        shortTz != null && crossDate != null -> "$shortTz \u00B7 $crossDate"
        shortTz != null -> shortTz
        crossDate != null -> crossDate
        else -> null
    }
}

fun computeTodayMatrixProgress(todayPrayers: List<GroupPrayerLogItem>): TodayMatrixProgress {
    val byPrayer = todayPrayers.associateBy { it.prayer }
    val loggedCount = byPrayer.size
    val onTimeCount = byPrayer.values.count { it.timingStatus == TimingStatus.ON_TIME }
    return TodayMatrixProgress(
        loggedCount = loggedCount,
        onTimeCount = onTimeCount,
        allFiveOnTime = loggedCount == PrayerName.entries.size && onTimeCount == PrayerName.entries.size
    )
}

fun computeOnTimePercentage(onTimeCount: Int, prayersLogged: Int): Int {
    if (prayersLogged <= 0) return 0
    return ((onTimeCount.coerceIn(0, prayersLogged) * 100.0) / prayersLogged.toDouble()).roundToInt()
}

fun formatCompletedMonthPointsHeader(monthApi: String?, fallbackMonth: YearMonth): String {
    val ym = monthApi?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
        try {
            YearMonth.parse(raw)
        } catch (_: Exception) {
            null
        }
    } ?: fallbackMonth
    val monthName = ym.format(DateTimeFormatter.ofPattern("MMMM", Locale.US))
    return "$monthName points"
}

fun formatLeaderboardPoints(points: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(points)
