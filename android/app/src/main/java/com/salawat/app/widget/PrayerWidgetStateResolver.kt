package com.salawat.app.widget

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.PrayerName
import com.salawat.app.data.UpcomingSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class WidgetPrayerSlot(
    val prayer: PrayerName,
    val label: String,
    val formattedTime: String,
    val isHighlighted: Boolean,
    val isLogged: Boolean
)

data class WidgetRowModel(
    val slots: List<WidgetPrayerSlot>,
    val emptyMessage: String?,
    val timezone: String?,
    val needsNetworkRefresh: Boolean,
    val nextRefreshAtMillis: Long?
)

object PrayerWidgetStateResolver {
    private val fmt24 = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun resolve(
        upcoming: UpcomingSchedule?,
        config: PrayerWidgetConfig,
        nowMillis: Long,
        isSignedIn: Boolean,
        defaultIs24Hour: Boolean = true,
        isPureSpectator: Boolean = false
    ): WidgetRowModel {
        if (!isSignedIn) {
            return WidgetRowModel(
                slots = emptyList(),
                emptyMessage = "Tap to sign in to Salawat",
                timezone = null,
                needsNetworkRefresh = false,
                nextRefreshAtMillis = null
            )
        }

        if (isPureSpectator) {
            return WidgetRowModel(
                slots = emptyList(),
                emptyMessage = "Spectator mode \u2014 tap to view your group",
                timezone = null,
                needsNetworkRefresh = false,
                nextRefreshAtMillis = null
            )
        }

        if (upcoming == null) {
            return WidgetRowModel(
                slots = emptyList(),
                emptyMessage = "Tap to open Salawat and load prayer times",
                timezone = null,
                needsNetworkRefresh = true,
                nextRefreshAtMillis = null
            )
        }

        if (!upcoming.locationConfigured) {
            return WidgetRowModel(
                slots = emptyList(),
                emptyMessage = "Tap to set your prayer location",
                timezone = null,
                needsNetworkRefresh = false,
                nextRefreshAtMillis = null
            )
        }

        if (upcoming.days.isEmpty()) {
            return WidgetRowModel(
                slots = emptyList(),
                emptyMessage = "Tap to open Salawat and load prayer times",
                timezone = upcoming.timezone,
                needsNetworkRefresh = true,
                nextRefreshAtMillis = null
            )
        }

        val zone = safeZoneId(upcoming.timezone)
        val todayLocal = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val todayIso = todayLocal.format(DateTimeFormatter.ISO_LOCAL_DATE)

        val todaySchedule: DailySchedule? = upcoming.days.firstOrNull { it.date == todayIso }
        val chosenDay: DailySchedule = todaySchedule ?: upcoming.days.first()
        val needsRefresh = todaySchedule == null

        val itemsByPrayer = chosenDay.prayers.associateBy { it.prayer }
        val startMillisMap = mutableMapOf<PrayerName, Long>()
        val endMillisMap = mutableMapOf<PrayerName, Long>()

        for (prayer in PrayerName.entries) {
            val item = itemsByPrayer[prayer] ?: continue
            parseInstantMillis(item.windowStart)?.let { startMillisMap[prayer] = it }
            parseInstantMillis(item.windowEnd)?.let { endMillisMap[prayer] = it }
        }

        val highlightedPrayer: PrayerName? = if (config.highlightActivePrayer) {
            // 1. Prefer the prayer whose allowed window currently contains nowMillis.
            val active = PrayerName.entries.firstOrNull { p ->
                val s = startMillisMap[p] ?: return@firstOrNull false
                val e = endMillisMap[p] ?: return@firstOrNull false
                nowMillis in s until e
            }
            // 2. Otherwise highlight the next upcoming prayer today (e.g. between Sunrise and Dhuhr).
            active ?: PrayerName.entries.firstOrNull { p ->
                val s = startMillisMap[p] ?: return@firstOrNull false
                s > nowMillis
            }
        } else {
            null
        }

        val slots = PrayerName.entries.map { prayer ->
            val item = itemsByPrayer[prayer]
            val startMs = startMillisMap[prayer]
            val isLogged = item?.log != null
            val baseLabel = formatPrayerLabel(prayer, config.compactLabels)
            val label = if (config.showLoggedStatus && isLogged) "$baseLabel ✓" else baseLabel
            val timeText = if (startMs != null) {
                formatPrayerTime(startMs, zone, config.timeFormat, defaultIs24Hour)
            } else {
                "--:--"
            }

            WidgetPrayerSlot(
                prayer = prayer,
                label = label,
                formattedTime = timeText,
                isHighlighted = prayer == highlightedPrayer,
                isLogged = isLogged
            )
        }

        val nextRefresh = computeNextRefreshMillis(
            upcoming = upcoming,
            zone = zone,
            todayLocal = todayLocal,
            nowMillis = nowMillis
        )

        return WidgetRowModel(
            slots = slots,
            emptyMessage = null,
            timezone = chosenDay.timezone?.takeIf { it.isNotBlank() } ?: upcoming.timezone,
            needsNetworkRefresh = needsRefresh,
            nextRefreshAtMillis = nextRefresh
        )
    }

    fun sampleSlots(
        config: PrayerWidgetConfig,
        defaultIs24Hour: Boolean = true
    ): List<WidgetPrayerSlot> {
        val sampleTimes24 = listOf("05:14", "12:32", "15:24", "17:46", "19:08")
        val sampleTimes12 = listOf("5:14a", "12:32p", "3:24p", "5:46p", "7:08p")
        val times = if (config.timeFormat.is24Hour(defaultIs24Hour)) sampleTimes24 else sampleTimes12

        return PrayerName.entries.mapIndexed { idx, prayer ->
            val isLogged = idx < 2
            val isHighlighted = config.highlightActivePrayer && idx == 2
            val baseLabel = formatPrayerLabel(prayer, config.compactLabels)
            val label = if (config.showLoggedStatus && isLogged) "$baseLabel ✓" else baseLabel
            WidgetPrayerSlot(
                prayer = prayer,
                label = label,
                formattedTime = times[idx],
                isHighlighted = isHighlighted,
                isLogged = isLogged
            )
        }
    }

    fun formatPrayerLabel(prayer: PrayerName, compact: Boolean): String =
        if (!compact) {
            prayer.label
        } else {
            when (prayer) {
                PrayerName.FAJR -> "Fajr"
                PrayerName.DHUHR -> "Dhr"
                PrayerName.ASR -> "Asr"
                PrayerName.MAGHRIB -> "Mgh"
                PrayerName.ISHA -> "Isha"
            }
        }

    fun formatPrayerTime(
        epochMillis: Long,
        zone: ZoneId,
        format: WidgetTimeFormat,
        defaultIs24Hour: Boolean = true
    ): String {
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return if (format.is24Hour(defaultIs24Hour)) {
            zdt.format(fmt24)
        } else {
            val hour12 = when (val h = zdt.hour % 12) {
                0 -> 12
                else -> h
            }
            val suffix = if (zdt.hour < 12) "a" else "p"
            String.format(Locale.US, "%d:%02d%s", hour12, zdt.minute, suffix)
        }
    }

    private fun computeNextRefreshMillis(
        upcoming: UpcomingSchedule,
        zone: ZoneId,
        todayLocal: LocalDate,
        nowMillis: Long
    ): Long {
        val candidates = mutableListOf<Long>()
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

        val earliest = candidates.minOrNull() ?: (nowMillis + 30L * 60_000L)
        return maxOf(nowMillis + 60_000L, earliest)
    }

    private fun parseInstantMillis(iso: String): Long? =
        try {
            Instant.parse(iso).toEpochMilli()
        } catch (_: Exception) {
            null
        }

    private fun safeZoneId(id: String?): ZoneId =
        try {
            if (!id.isNullOrBlank()) ZoneId.of(id) else ZoneId.systemDefault()
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
}
