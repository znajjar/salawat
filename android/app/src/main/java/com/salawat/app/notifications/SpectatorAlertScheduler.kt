package com.salawat.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSpectatorAlerts
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

object SpectatorAlertScheduler {
    const val EXTRA_GROUP_ID = "extra_spectator_group_id"
    const val EXTRA_GROUP_NAME = "extra_spectator_group_name"
    const val EXTRA_PRAYER_DATE = "extra_spectator_prayer_date"
    const val EXTRA_PRAYER_API_KEY = "extra_spectator_prayer_api_key"
    const val EXTRA_WINDOW_START_MILLIS = "extra_spectator_window_start_millis"
    const val EXTRA_WINDOW_END_MILLIS = "extra_spectator_window_end_millis"
    const val EXTRA_MINUTES_BEFORE_END = "extra_spectator_minutes_before_end"
    const val EXTRA_ISHA_BEDTIME = "extra_spectator_isha_bedtime"
    const val EXTRA_TRIGGER_AT_MILLIS = "extra_spectator_trigger_at_millis"
    const val EXTRA_TIMEZONE = "extra_spectator_timezone"
    const val EXTRA_PARTICIPANT_IDS = "extra_spectator_participant_ids"
    const val EXTRA_PARTICIPANT_NAMES = "extra_spectator_participant_names"
    const val EXTRA_NOTIFICATION_ID = "extra_spectator_notification_id"
    const val EXTRA_IS_PROGRESS_UPDATE = "extra_spectator_is_progress_update"
    const val EXTRA_IS_TEST_PREVIEW = "extra_spectator_is_test_preview"

    private const val MIN_REFRESH_DELAY_MS = 60L * 60L * 1000L

    fun cancelAll(context: Context) {
        cancelScheduledAlarms(context)
        cancelAllProgressUpdates(context, dismissActiveNotifications = true)
    }

    private fun cancelScheduledAlarms(context: Context) {
        val store = SessionStore(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager != null) {
            for (codeStr in store.scheduledSpectatorAlarmCodes) {
                val code = codeStr.toIntOrNull() ?: continue
                val pi = buildPendingIntent(
                    context = context,
                    requestCode = code,
                    intent = Intent(context, SpectatorAlertReceiver::class.java),
                    flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                SPECTATOR_DAILY_REFRESH_REQUEST_CODE,
                Intent(context, DailyReminderRefreshReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (refreshPi != null) {
                alarmManager.cancel(refreshPi)
                refreshPi.cancel()
            }
        }
        store.scheduledSpectatorAlarmCodes = emptySet()
    }

    fun scheduleProgressUpdate(
        context: Context,
        notificationId: Int,
        groupId: String,
        groupName: String,
        prayerDate: String,
        prayer: PrayerName,
        participantNames: List<String>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        minutesBeforeEnd: Int,
        triggerAtMillis: Long,
        ishaBedtime: String? = null,
        initialTriggerAtMillis: Long = 0L
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, SpectatorAlertReceiver::class.java).apply {
            putExtra(EXTRA_GROUP_ID, groupId)
            putExtra(EXTRA_GROUP_NAME, groupName)
            putExtra(EXTRA_PRAYER_DATE, prayerDate)
            putExtra(EXTRA_PRAYER_API_KEY, prayer.apiKey)
            putStringArrayListExtra(EXTRA_PARTICIPANT_NAMES, ArrayList(participantNames))
            putExtra(EXTRA_WINDOW_START_MILLIS, windowStartMillis)
            putExtra(EXTRA_WINDOW_END_MILLIS, windowEndMillis)
            putExtra(EXTRA_MINUTES_BEFORE_END, clampReminderMinutes(minutesBeforeEnd))
            if (!ishaBedtime.isNullOrBlank()) {
                putExtra(EXTRA_ISHA_BEDTIME, ishaBedtime)
            }
            if (initialTriggerAtMillis > 0L) {
                putExtra(EXTRA_TRIGGER_AT_MILLIS, initialTriggerAtMillis)
            }
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_IS_PROGRESS_UPDATE, true)
            putExtra(EXTRA_IS_TEST_PREVIEW, false)
        }
        val pi = buildPendingIntent(
            context = context,
            requestCode = spectatorProgressUpdateRequestCode(notificationId),
            intent = intent,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) ?: return

        scheduleSingleAlarm(
            alarmManager = alarmManager,
            triggerAtMillis = triggerAtMillis,
            pendingIntent = pi,
            exactAllowed = PrayerReminderScheduler.canScheduleExactAlarms(context)
        )
        val store = SessionStore(context)
        store.activeSpectatorProgressAlarmCodes =
            store.activeSpectatorProgressAlarmCodes + notificationId.toString()
    }

    fun scheduleTestProgressUpdate(
        context: Context,
        groupId: String,
        groupName: String,
        participantNames: List<String>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        minutesBeforeEnd: Int,
        triggerAtMillis: Long
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val notificationId = SPECTATOR_TEST_NOTIFICATION_ID
        val intent = Intent(context, SpectatorAlertReceiver::class.java).apply {
            putExtra(EXTRA_GROUP_ID, groupId)
            putExtra(EXTRA_GROUP_NAME, groupName)
            putStringArrayListExtra(EXTRA_PARTICIPANT_NAMES, ArrayList(participantNames))
            putExtra(EXTRA_WINDOW_START_MILLIS, windowStartMillis)
            putExtra(EXTRA_WINDOW_END_MILLIS, windowEndMillis)
            putExtra(EXTRA_MINUTES_BEFORE_END, clampReminderMinutes(minutesBeforeEnd))
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            putExtra(EXTRA_IS_PROGRESS_UPDATE, true)
            putExtra(EXTRA_IS_TEST_PREVIEW, true)
        }
        val pi = buildPendingIntent(
            context = context,
            requestCode = spectatorProgressUpdateRequestCode(notificationId),
            intent = intent,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) ?: return

        scheduleSingleAlarm(
            alarmManager = alarmManager,
            triggerAtMillis = triggerAtMillis,
            pendingIntent = pi,
            exactAllowed = PrayerReminderScheduler.canScheduleExactAlarms(context)
        )
        val store = SessionStore(context)
        store.activeSpectatorProgressAlarmCodes =
            store.activeSpectatorProgressAlarmCodes + notificationId.toString()
    }

    fun cancelProgressUpdate(context: Context, notificationId: Int) {
        if (notificationId <= 0) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager != null) {
            val pi = buildPendingIntent(
                context = context,
                requestCode = spectatorProgressUpdateRequestCode(notificationId),
                intent = Intent(context, SpectatorAlertReceiver::class.java),
                flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
        val store = SessionStore(context)
        val current = store.activeSpectatorProgressAlarmCodes
        val key = notificationId.toString()
        if (key in current) {
            store.activeSpectatorProgressAlarmCodes = current - key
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
        val ids = store.activeSpectatorProgressAlarmCodes
            .mapNotNull { it.toIntOrNull() }
            .toMutableSet()
        ids.add(SPECTATOR_TEST_NOTIFICATION_ID)

        for (notificationId in ids) {
            if (alarmManager != null) {
                val pi = buildPendingIntent(
                    context = context,
                    requestCode = spectatorProgressUpdateRequestCode(notificationId),
                    intent = Intent(context, SpectatorAlertReceiver::class.java),
                    flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                if (pi != null) {
                    alarmManager.cancel(pi)
                    pi.cancel()
                }
            }
            managerCompat?.cancel(notificationId)
        }
        store.activeSpectatorProgressAlarmCodes = emptySet()
    }

    /**
     * Schedules local AlarmManager triggers for the cached 7-day rolling spectator alert windows.
     * Intentionally allows pure spectators (does NOT check `store.isPureSpectator`).
     */
    fun rescheduleFromCache(context: Context): Int {
        val store = SessionStore(context)
        if (!store.spectatorAlertsEnabledAny || store.authToken.isNullOrBlank()) {
            cancelAll(context)
            return 0
        }

        cancelScheduledAlarms(context)
        SpectatorAlertNotifications.ensureChannel(context)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            ?: return 0

        val rawJson = store.cachedUpcomingSpectatorAlertsJson
        val nowMillis = System.currentTimeMillis()
        if (rawJson.isNullOrBlank()) {
            scheduleDailyRefresh(context, alarmManager, nowMillis)
            return 0
        }

        val upcoming = try {
            UpcomingSpectatorAlerts.fromJson(JSONObject(rawJson))
        } catch (_: Exception) {
            scheduleDailyRefresh(context, alarmManager, nowMillis)
            return 0
        }

        val planned = planUpcomingSpectatorAlerts(upcoming, nowMillis)
        val exactAllowed = PrayerReminderScheduler.canScheduleExactAlarms(context)
        val scheduledCodes = mutableSetOf<String>()

        for (alert in planned) {
            val intent = Intent(context, SpectatorAlertReceiver::class.java).apply {
                putExtra(EXTRA_GROUP_ID, alert.groupId)
                putExtra(EXTRA_GROUP_NAME, alert.groupName)
                putExtra(EXTRA_PRAYER_DATE, alert.prayerDate)
                putExtra(EXTRA_PRAYER_API_KEY, alert.prayer.apiKey)
                putExtra(EXTRA_WINDOW_START_MILLIS, alert.windowStartMillis)
                putExtra(EXTRA_WINDOW_END_MILLIS, alert.windowEndMillis)
                putExtra(EXTRA_MINUTES_BEFORE_END, alert.minutesBeforeEnd)
                putExtra(EXTRA_TRIGGER_AT_MILLIS, alert.triggerAtMillis)
                if (alert.usedBedtime && !alert.ishaBedtimeLabel.isNullOrBlank()) {
                    putExtra(EXTRA_ISHA_BEDTIME, alert.ishaBedtimeLabel)
                }
                putExtra(EXTRA_TIMEZONE, alert.timezone)
                putStringArrayListExtra(
                    EXTRA_PARTICIPANT_IDS,
                    ArrayList(alert.participants.map { it.userId })
                )
                putStringArrayListExtra(
                    EXTRA_PARTICIPANT_NAMES,
                    ArrayList(alert.participants.map { it.displayName })
                )
                putExtra(EXTRA_NOTIFICATION_ID, alert.requestCode)
                putExtra(EXTRA_IS_PROGRESS_UPDATE, false)
                putExtra(EXTRA_IS_TEST_PREVIEW, false)
            }
            val pi = buildPendingIntent(
                context = context,
                requestCode = alert.requestCode,
                intent = intent,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ) ?: continue

            scheduleSingleAlarm(alarmManager, alert.triggerAtMillis, pi, exactAllowed)
            scheduledCodes.add(alert.requestCode.toString())
        }

        store.scheduledSpectatorAlarmCodes = scheduledCodes
        scheduleDailyRefresh(context, alarmManager, nowMillis)
        return scheduledCodes.size
    }

    fun scheduleDailyRefresh(
        context: Context,
        alarmManager: AlarmManager? = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (alarmManager == null) return
        val zone = ZoneId.systemDefault()
        val nextMidnightPlus15 = ZonedDateTime.of(
            LocalDate.now(zone).plusDays(1),
            LocalTime.of(0, 15),
            zone
        ).toInstant().toEpochMilli()

        val refreshAt = maxOf(nowMillis + MIN_REFRESH_DELAY_MS, nextMidnightPlus15)
        val pi = PendingIntent.getBroadcast(
            context,
            SPECTATOR_DAILY_REFRESH_REQUEST_CODE,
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

    private fun buildPendingIntent(
        context: Context,
        requestCode: Int,
        intent: Intent,
        flags: Int
    ): PendingIntent? = PendingIntent.getBroadcast(context, requestCode, intent, flags)
}
