package com.salawat.app.util

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val BAR_DATE_SAME_YEAR_FORMATTER = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val BAR_DATE_DIFF_YEAR_FORMATTER = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
private val SHORT_MONTH_FORMATTER = DateTimeFormatter.ofPattern("MMM", Locale.US)
private val EYEBROW_DATE_FORMATTER = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/**
 * Steps the Leaderboard date by [deltaDays], smoothly crossing month/year boundaries
 * (e.g. `Dec 1 - 1d -> Nov 30`) while strictly preventing any date after [todayDate].
 */
fun stepLeaderboardDay(
    currentDate: LocalDate,
    deltaDays: Long,
    todayDate: LocalDate
): LocalDate {
    if (deltaDays == 0L) {
        return if (currentDate.isAfter(todayDate)) todayDate else currentDate
    }
    val next = currentDate.plusDays(deltaDays)
    return if (next.isAfter(todayDate)) todayDate else next
}

/**
 * Jumps the Leaderboard by [deltaMonths], landing on the **last day** of the target month
 * (`YearMonth.atEndOfMonth()`), clamped to [todayDate] when landing in the current month,
 * and strictly preventing navigation into future months.
 */
fun stepLeaderboardMonth(
    currentDate: LocalDate,
    deltaMonths: Long,
    todayDate: LocalDate
): LocalDate {
    val clampedCurrent = if (currentDate.isAfter(todayDate)) todayDate else currentDate
    if (deltaMonths == 0L) return clampedCurrent

    val currentYm = YearMonth.from(clampedCurrent)
    val todayYm = YearMonth.from(todayDate)
    if (deltaMonths > 0L && !currentYm.isBefore(todayYm)) {
        return clampedCurrent
    }

    val targetYm = currentYm.plusMonths(deltaMonths)
    if (targetYm.isAfter(todayYm)) {
        return todayDate
    }
    val endOfMonth = targetYm.atEndOfMonth()
    return if (endOfMonth.isAfter(todayDate)) todayDate else endOfMonth
}

fun canStepLeaderboardNextDay(
    currentDate: LocalDate,
    todayDate: LocalDate
): Boolean = currentDate.isBefore(todayDate)

fun canStepLeaderboardNextMonth(
    currentDate: LocalDate,
    todayDate: LocalDate
): Boolean = YearMonth.from(currentDate).isBefore(YearMonth.from(todayDate))

fun formatLeaderboardBarDate(
    date: LocalDate,
    todayDate: LocalDate
): String = if (date.year == todayDate.year) {
    date.format(BAR_DATE_SAME_YEAR_FORMATTER)
} else {
    date.format(BAR_DATE_DIFF_YEAR_FORMATTER)
}

fun formatLeaderboardMonthRange(date: LocalDate): String {
    val monthShort = date.format(SHORT_MONTH_FORMATTER)
    return if (date.dayOfMonth <= 1) {
        "$monthShort 1"
    } else {
        "$monthShort 1\u2013${date.dayOfMonth}"
    }
}

fun formatLeaderboardEyebrowDate(date: LocalDate): String =
    date.format(EYEBROW_DATE_FORMATTER).uppercase(Locale.US)

fun formatLeaderboardFinalDateLabel(date: LocalDate): String =
    "Final \u00B7 ${date.format(EYEBROW_DATE_FORMATTER)}"

fun parseIsoLocalDateOrNull(raw: String?): LocalDate? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        LocalDate.parse(trimmed)
    } catch (_: Exception) {
        null
    }
}
