package com.salawat.app.widget

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.util.CurrentPrayerBannerInfo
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
    val bannerInfo: CurrentPrayerBannerInfo,
    val completedCount: Int,
    val scheduleDate: String?,
    val staleMessage: String?,
    val emptyMessage: String?,
    val needsNetworkRefresh: Boolean,
    val nextRefreshAtMillis: Long
) {
    val loggableActivePrayer: PrayerName?
        get() = if (emptyMessage == null && staleMessage == null) {
            bannerInfo.loggableActivePrayer
        } else {
            null
        }
}

object DayLandscapeWidgetStateResolver {
    private const val PERIODIC_STEP_MILLIS = 15L * 60_000L

    fun resolve(
        upcoming: UpcomingSchedule?,
        nowMillis: Long,
        isSignedIn: Boolean,
        fallbackZoneId: ZoneId = ZoneId.systemDefault(),
        use24Hour: Boolean = true,
        isPureSpectator: Boolean = false
    ): DayLandscapeWidgetModel {
        val nowInstant = Instant.ofEpochMilli(nowMillis)

        if (!isSignedIn) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
                prayers = null,
                now = nowInstant,
                zoneId = fallbackZoneId,
                use24Hour = use24Hour,
                isToday = true
            )
            return DayLandscapeWidgetModel(
                frame = frame,
                bannerInfo = bannerInfo,
                completedCount = 0,
                scheduleDate = null,
                staleMessage = null,
                emptyMessage = "Tap to sign in to Salawat",
                needsNetworkRefresh = false,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        if (isPureSpectator) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
                prayers = null,
                now = nowInstant,
                zoneId = fallbackZoneId,
                use24Hour = use24Hour,
                isToday = true
            )
            return DayLandscapeWidgetModel(
                frame = frame,
                bannerInfo = bannerInfo,
                completedCount = 0,
                scheduleDate = null,
                staleMessage = null,
                emptyMessage = "Spectator mode \u2014 tap to view your group",
                needsNetworkRefresh = false,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        if (upcoming == null) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
                prayers = null,
                now = nowInstant,
                zoneId = fallbackZoneId,
                use24Hour = use24Hour,
                isToday = true
            )
            return DayLandscapeWidgetModel(
                frame = frame,
                bannerInfo = bannerInfo,
                completedCount = 0,
                scheduleDate = null,
                staleMessage = null,
                emptyMessage = "Tap to open Salawat and load schedule",
                needsNetworkRefresh = true,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        if (!upcoming.locationConfigured) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
                prayers = null,
                now = nowInstant,
                zoneId = fallbackZoneId,
                use24Hour = use24Hour,
                isToday = true
            )
            return DayLandscapeWidgetModel(
                frame = frame,
                bannerInfo = bannerInfo,
                completedCount = 0,
                scheduleDate = null,
                staleMessage = null,
                emptyMessage = "Tap to set your prayer location",
                needsNetworkRefresh = false,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        if (upcoming.days.isEmpty()) {
            val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, fallbackZoneId)
            val frame = DayLandscapeEngine.computeFrame(minutes, DayLandscapeEngine.CANONICAL_ANCHORS)
            val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
                prayers = null,
                now = nowInstant,
                zoneId = fallbackZoneId,
                use24Hour = use24Hour,
                isToday = true
            )
            return DayLandscapeWidgetModel(
                frame = frame,
                bannerInfo = bannerInfo,
                completedCount = 0,
                scheduleDate = null,
                staleMessage = null,
                emptyMessage = "Tap to open Salawat and load schedule",
                needsNetworkRefresh = true,
                nextRefreshAtMillis = nextQuarterHourMillis(nowMillis)
            )
        }

        val zone = safeZoneId(upcoming.timezone, fallbackZoneId)
        val todayLocal = nowInstant.atZone(zone).toLocalDate()
        val todayIso = todayLocal.format(DateTimeFormatter.ISO_LOCAL_DATE)

        val todaySchedule: DailySchedule? = upcoming.days.firstOrNull { it.date == todayIso }
        val chosenDay: DailySchedule = todaySchedule ?: upcoming.days.first()
        val isStale = todaySchedule == null

        val prayers = chosenDay.prayers
        val anchors = DayLandscapeEngine.extractPrayerAnchors(prayers, zone)
        val minutes = DayLandscapeEngine.getMinutesOfDay(nowInstant, zone)
        val frame = DayLandscapeEngine.computeFrame(minutes, anchors)

        val chosenDate = try {
            LocalDate.parse(chosenDay.date)
        } catch (_: Exception) {
            null
        }
        val bannerInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = prayers,
            now = nowInstant,
            zoneId = zone,
            use24Hour = use24Hour,
            isToday = !isStale,
            selectedDate = if (isStale) chosenDate else todayLocal
        )

        val completedCount = if (!isStale) {
            prayers.count { it.log != null }
        } else {
            0
        }

        val nextRefresh = computeNextRefreshMillis(
            upcoming = upcoming,
            zone = zone,
            todayLocal = todayLocal,
            nowMillis = nowMillis
        )

        return DayLandscapeWidgetModel(
            frame = frame,
            bannerInfo = bannerInfo,
            completedCount = completedCount,
            scheduleDate = todaySchedule?.date,
            staleMessage = if (isStale) "Tap to sync today" else null,
            emptyMessage = null,
            needsNetworkRefresh = isStale,
            nextRefreshAtMillis = nextRefresh
        )
    }

    /**
     * Optimistically patches a newly logged prayer into the cached [UpcomingSchedule]
     * so widgets and reminders immediately reflect the logged state even if a follow-up
     * 7-day sync is delayed or fails transiently.
     */
    fun applyLoggedPrayer(
        upcoming: UpcomingSchedule,
        prayerDate: String,
        log: PrayerLog
    ): UpcomingSchedule {
        val updatedDays = upcoming.days.map { day ->
            if (day.date != prayerDate) {
                day
            } else {
                day.copy(
                    prayers = day.prayers.map { item ->
                        if (item.prayer == log.prayer) item.copy(log = log) else item
                    }
                )
            }
        }
        return upcoming.copy(days = updatedDays)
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

    private fun safeZoneId(id: String?, fallback: ZoneId): ZoneId =
        try {
            if (!id.isNullOrBlank()) ZoneId.of(id) else fallback
        } catch (_: Exception) {
            fallback
        }
}
