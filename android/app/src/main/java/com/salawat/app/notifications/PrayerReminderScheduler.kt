package com.salawat.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object PrayerReminderScheduler {
    const val EXTRA_PRAYER_DATE = "extra_prayer_date"
    const val EXTRA_PRAYER_API_KEY = "extra_prayer_api_key"
    const val EXTRA_WINDOW_START_MILLIS = "extra_window_start_millis"
    const val EXTRA_WINDOW_END_MILLIS = "extra_window_end_millis"
    const val EXTRA_TIMEZONE = "extra_timezone"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val EXTRA_REMINDER_MINUTES = "extra_reminder_minutes"
    const val EXTRA_ISHA_BEDTIME = "extra_isha_bedtime"
    const val EXTRA_TRIGGER_AT_MILLIS = "extra_trigger_at_millis"
    const val EXTRA_IS_PROGRESS_UPDATE = "extra_is_progress_update"
    const val EXTRA_IS_TEST_PREVIEW = "extra_is_test_preview"

    private const val DAILY_REFRESH_REQUEST_CODE = 990_001
    private const val MIN_REFRESH_DELAY_MS = 60L * 60L * 1000L

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    fun cancelAll(context: Context) {
        cancelScheduledAlarms(context)
        cancelAllProgressUpdates(context, dismissActiveNotifications = true)
    }

    private fun cancelScheduledAlarms(context: Context) {
        val store = SessionStore(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager != null) {
            for (codeStr in store.scheduledAlarmCodes) {
                val code = codeStr.toIntOrNull() ?: continue
                val pi = buildReminderPendingIntent(
                    context = context,
                    requestCode = code,
                    intent = Intent(context, PrayerReminderReceiver::class.java),
                    flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                DAILY_REFRESH_REQUEST_CODE,
                Intent(context, DailyReminderRefreshReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (refreshPi != null) {
                alarmManager.cancel(refreshPi)
                refreshPi.cancel()
            }
        }
        store.scheduledAlarmCodes = emptySet()
    }

    fun scheduleProgressUpdate(
        context: Context,
        notificationId: Int,
        prayerDate: String,
        prayer: PrayerName,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timezone: String,
        minutesBeforeEnd: Int,
        triggerAtMillis: Long,
        ishaBedtime: String? = null,
        initialTriggerAtMillis: Long = 0L
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, PrayerReminderReceiver::class.java).apply {
            putExtra(EXTRA_PRAYER_DATE, prayerDate)
            putExtra(EXTRA_PRAYER_API_KEY, prayer.apiKey)
            putExtra(EXTRA_WINDOW_START_MILLIS, windowStartMillis)
            putExtra(EXTRA_WINDOW_END_MILLIS, windowEndMillis)
            putExtra(EXTRA_TIMEZONE, timezone)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_REMINDER_MINUTES, clampReminderMinutes(minutesBeforeEnd))
            if (!ishaBedtime.isNullOrBlank()) {
                putExtra(EXTRA_ISHA_BEDTIME, ishaBedtime)
            }
            if (initialTriggerAtMillis > 0L) {
                putExtra(EXTRA_TRIGGER_AT_MILLIS, initialTriggerAtMillis)
            }
            putExtra(EXTRA_IS_PROGRESS_UPDATE, true)
            putExtra(EXTRA_IS_TEST_PREVIEW, false)
        }
        val pi = buildReminderPendingIntent(
            context = context,
            requestCode = progressUpdateRequestCode(notificationId),
            intent = intent,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) ?: return

        scheduleSingleAlarm(alarmManager, triggerAtMillis, pi, canScheduleExactAlarms(context))
        val store = SessionStore(context)
        store.activeProgressAlarmCodes = store.activeProgressAlarmCodes + notificationId.toString()
    }

    fun scheduleTestProgressUpdate(
        context: Context,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timezone: String,
        minutesBeforeEnd: Int,
        triggerAtMillis: Long
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val notificationId = PrayerReminderNotifications.TEST_NOTIFICATION_ID
        val intent = Intent(context, PrayerReminderReceiver::class.java).apply {
            putExtra(EXTRA_WINDOW_START_MILLIS, windowStartMillis)
            putExtra(EXTRA_WINDOW_END_MILLIS, windowEndMillis)
            putExtra(EXTRA_TIMEZONE, timezone)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_REMINDER_MINUTES, clampReminderMinutes(minutesBeforeEnd))
            putExtra(EXTRA_IS_PROGRESS_UPDATE, true)
            putExtra(EXTRA_IS_TEST_PREVIEW, true)
        }
        val pi = buildReminderPendingIntent(
            context = context,
            requestCode = progressUpdateRequestCode(notificationId),
            intent = intent,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) ?: return

        scheduleSingleAlarm(alarmManager, triggerAtMillis, pi, canScheduleExactAlarms(context))
        val store = SessionStore(context)
        store.activeProgressAlarmCodes = store.activeProgressAlarmCodes + notificationId.toString()
    }

    fun cancelProgressUpdate(context: Context, notificationId: Int) {
        if (notificationId <= 0) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager != null) {
            val pi = buildReminderPendingIntent(
                context = context,
                requestCode = progressUpdateRequestCode(notificationId),
                intent = Intent(context, PrayerReminderReceiver::class.java),
                flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
        val store = SessionStore(context)
        val current = store.activeProgressAlarmCodes
        val idKey = notificationId.toString()
        if (idKey in current) {
            store.activeProgressAlarmCodes = current - idKey
        }
    }

    fun cancelAllProgressUpdates(
        context: Context,
        dismissActiveNotifications: Boolean = false
    ) {
        val store = SessionStore(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val managerCompat = if (dismissActiveNotifications) {
            NotificationManagerCompat.from(context)
        } else {
            null
        }

        val idsToCancel = store.activeProgressAlarmCodes
            .mapNotNull { it.toIntOrNull() }
            .toMutableSet()
        idsToCancel.add(PrayerReminderNotifications.TEST_NOTIFICATION_ID)

        for (notificationId in idsToCancel) {
            if (alarmManager != null) {
                val pi = buildReminderPendingIntent(
                    context = context,
                    requestCode = progressUpdateRequestCode(notificationId),
                    intent = Intent(context, PrayerReminderReceiver::class.java),
                    flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            }
            managerCompat?.cancel(notificationId)
        }
        store.activeProgressAlarmCodes = emptySet()
    }

    fun rescheduleFromCache(context: Context): Int {
        val store = SessionStore(context)
        if (store.isPureSpectator || !store.remindersEnabled || store.authToken.isNullOrBlank()) {
            cancelAll(context)
            return 0
        }

        // Rebuild future trigger alarms without disrupting any currently active, unlogged
        // prayer notification's live progress refresh loop.
        cancelScheduledAlarms(context)
        PrayerReminderNotifications.ensureChannel(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return 0

        val rawJson = store.cachedUpcomingScheduleJson ?: return 0
        val upcoming = try {
            UpcomingSchedule.fromJson(JSONObject(rawJson))
        } catch (_: Exception) {
            return 0
        }

        if (!upcoming.locationConfigured) {
            return 0
        }

        // Clear any lingering notifications for prayers that are already logged in the schedule.
        for (day in upcoming.days) {
            val loggedPrayers = day.prayers.filter { it.log != null }.map { it.prayer }
            if (loggedPrayers.isNotEmpty()) {
                PrayerReminderNotifications.dismissLoggedPrayers(context, day.date, loggedPrayers)
            }
        }

        val nowMillis = System.currentTimeMillis()
        val minutesBeforeEnd = store.reminderMinutesBeforeEnd
        val planned = planUpcomingReminders(
            upcoming = upcoming,
            minutesBeforeEnd = minutesBeforeEnd,
            nowMillis = nowMillis,
            isPureSpectator = store.isPureSpectator,
            ishaBedtimeEnabled = store.ishaBedtimeEnabled,
            ishaBedtime = store.ishaBedtime
        )

        val exactAllowed = canScheduleExactAlarms(context)
        val scheduledCodes = mutableSetOf<String>()

        for (reminder in planned) {
            val intent = Intent(context, PrayerReminderReceiver::class.java).apply {
                putExtra(EXTRA_PRAYER_DATE, reminder.prayerDate)
                putExtra(EXTRA_PRAYER_API_KEY, reminder.prayer.apiKey)
                putExtra(EXTRA_WINDOW_START_MILLIS, reminder.windowStartMillis)
                putExtra(EXTRA_WINDOW_END_MILLIS, reminder.windowEndMillis)
                putExtra(EXTRA_TIMEZONE, reminder.timezone)
                putExtra(EXTRA_NOTIFICATION_ID, reminder.requestCode)
                putExtra(EXTRA_REMINDER_MINUTES, minutesBeforeEnd)
                putExtra(EXTRA_TRIGGER_AT_MILLIS, reminder.triggerAtMillis)
                if (reminder.usedBedtime && !reminder.bedtimeLabel.isNullOrBlank()) {
                    putExtra(EXTRA_ISHA_BEDTIME, reminder.bedtimeLabel)
                }
                putExtra(EXTRA_IS_PROGRESS_UPDATE, false)
            }
            val pi = buildReminderPendingIntent(
                context = context,
                requestCode = reminder.requestCode,
                intent = intent,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ) ?: continue

            scheduleSingleAlarm(alarmManager, reminder.triggerAtMillis, pi, exactAllowed)
            scheduledCodes.add(reminder.requestCode.toString())
        }

        store.scheduledAlarmCodes = scheduledCodes
        scheduleDailyRefresh(context, alarmManager, upcoming.timezone, nowMillis)
        return scheduledCodes.size
    }

    fun scheduleDailyRefresh(
        context: Context,
        alarmManager: AlarmManager? = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager,
        timezoneId: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (alarmManager == null) return
        val zone = try {
            if (!timezoneId.isNullOrBlank()) ZoneId.of(timezoneId) else ZoneId.systemDefault()
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }

        val nextMidnightPlus15 = ZonedDateTime.of(
            LocalDate.now(zone).plusDays(1),
            LocalTime.of(0, 15),
            zone
        ).toInstant().toEpochMilli()

        val refreshAt = maxOf(nowMillis + MIN_REFRESH_DELAY_MS, nextMidnightPlus15)
        val pi = PendingIntent.getBroadcast(
            context,
            DAILY_REFRESH_REQUEST_CODE,
            Intent(context, DailyReminderRefreshReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, refreshAt, pi)
    }

    private fun scheduleSingleAlarm(
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent,
        exactAllowed: Boolean
    ) {
        if (exactAllowed) {
            try {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
                return
            } catch (_: SecurityException) {
                // Fall back to inexact allow-while-idle below
            }
        }
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAtMillis,
            pendingIntent
        )
    }

    private fun buildReminderPendingIntent(
        context: Context,
        requestCode: Int,
        intent: Intent,
        flags: Int
    ): PendingIntent? = PendingIntent.getBroadcast(context, requestCode, intent, flags)
}
