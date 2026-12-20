package com.salawat.app.widget

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.util.DayLandscapeEngine
import com.salawat.app.util.DayLandscapeFrame
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class DayLandscapeWidgetModel(
    val frame: DayLandscapeFrame,
    val totalPointsToday: Int,
    val completedCount: Int,
    val statusPillText: String?,
    val emptyMessage: String?,
    val localClock: String,
    val groupId: String?,
    val needsNetworkRefresh: Boolean,
    val nextRefreshAtMillis: Long
)

object DayLandscapeWidgetStateResolver {
    private const val PERIODIC_STEP_MILLIS = 15L * 60_000L

    fun resolve(
        upcoming: UpcomingSchedule?,
        nowMillis: Long,
        isSignedIn: Boolean,
        fallbackZoneId: ZoneId = ZoneId.systemDefault()
    ): DayLandscapeWidgetModel {
        val nowInstant = Instant.ofEpochMilli(nowMillis)

        if (!isSignedIn) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            return DayLandscapeWidgetModel(
                frame = frame,
                totalPointsToday = 0,
                completedCount = 0,
                statusPillText = null,
                emptyMessage = "Tap to sign in to Salawat",
                localClock = DayLandscapeEngine.formatClock(frame.minutesOfDay),
                groupId = null,
                needsNetworkRefresh = false,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        if (upcoming == null || upcoming.days.isEmpty()) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            return DayLandscapeWidgetModel(
                frame = frame,
                totalPointsToday = 0,
                completedCount = 0,
                statusPillText = null,
                emptyMessage = "Tap to open Salawat and load schedule",
                localClock = DayLandscapeEngine.formatClock(frame.minutesOfDay),
                groupId = null,
                needsNetworkRefresh = true,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        val zone = safeZoneId(upcoming.timezone, fallbackZoneId)
        val todayLocal = nowInstant.atZone(zone).toLocalDate()
        val todayIso = todayLocal.format(DateTimeFormatter.ISO_LOCAL_DATE)

        val todaySchedule: DailySchedule? = upcoming.days.firstOrNull { it.date == todayIso }
        val chosenDay: DailySchedule = todaySchedule ?: upcoming.days.first()
        val needsRefresh = todaySchedule == null

        val prayers = chosenDay.prayers
        val anchors = DayLandscapeEngine.extractPrayerAnchors(prayers, zone)
        val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, zone)
        val frame = DayLandscapeEngine.computeFrame(minutes, anchors)

        val totalPointsToday = if (todaySchedule != null) {
            prayers.sumOf { it.log?.points ?: 0 }
        } else {
            0
        }
        val completedCount = if (todaySchedule != null) {
            prayers.count { it.log != null }
        } else {
            0
        }

        val statusPillText = if (todaySchedule != null) {
            DayLandscapeEngine.resolveActivePrayerStatus(prayers, nowInstant)
                ?: if (completedCount == 5) "All 5 prayers logged" else null
        } else {
            "Tap to sync today"
        }

        val nextRefresh = computeNextRefreshMillis(
            upcoming = upcoming,
            zone = zone,
            todayLocal = todayLocal,
            nowMillis = nowMillis
        )

        return DayLandscapeWidgetModel(
            frame = frame,
            totalPointsToday = totalPointsToday,
            completedCount = completedCount,
            statusPillText = statusPillText,
            emptyMessage = null,
            localClock = DayLandscapeEngine.formatClock(frame.minutesOfDay),
            groupId = upcoming.groupId,
            needsNetworkRefresh = needsRefresh,
            nextRefreshAtMillis = nextRefresh
        )
    }

    internal fun computeNextRefreshMillis(
        upcoming: UpcomingSchedule,
        zone: ZoneId,
        todayLocal: LocalDate,
        nowMillis: Long
    ): Long {
        val candidates = mutableListOf(nextQuarterHourMillis(nowMillis))

        val nextMidnight = ZonedDateTime.of(todayLocal.plusDays(1), LocalTime.of(0, 1), zone)
            .toInstant()
            .toEpochMilli()
        if (nextMidnight > nowMillis) {
            candidates.add(nextMidnight)
        }

        for (day in upcoming.days.take(2)) {
            for (item in day.prayers) {
                parseInstantMillis(item.windowStart)?.let { s ->
                    if (s > nowMillis + 5_000L) candidates.add(s)
                }
                parseInstantMillis(item.windowEnd)?.let { e ->
                    if (e > nowMillis + 5_000L) candidates.add(e)
                }
            }
        }

        val earliest = candidates.minOrNull() ?: nextQuarterHourMillis(nowMillis)
        return maxOf(nowMillis + 60_000L, earliest)
    }

    private fun nextQuarterHourMillis(nowMillis: Long): Long {
        val next = ((nowMillis / PERIODIC_STEP_MILLIS) + 1L) * PERIODIC_STEP_MILLIS
        return maxOf(nowMillis + 60_000L, next)
    }

    private fun parseInstantMillis(iso: String): Long? =
        try {
            Instant.parse(iso).toEpochMilli()
        } catch (_: Exception) {
            null
        }

    private fun safeZoneId(id: String, fallback: ZoneId): ZoneId =
        try {
            ZoneId.of(id)
        } catch (_: Exception) {
            fallback
        }
}
