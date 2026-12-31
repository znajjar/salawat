package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

class PrayerReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val isProgressUpdate = intent.getBooleanExtra(PrayerReminderScheduler.EXTRA_IS_PROGRESS_UPDATE, false)
        val isTestPreview = intent.getBooleanExtra(PrayerReminderScheduler.EXTRA_IS_TEST_PREVIEW, false)
        val windowStartMillis = intent.getLongExtra(PrayerReminderScheduler.EXTRA_WINDOW_START_MILLIS, 0L)
        val windowEndMillis = intent.getLongExtra(PrayerReminderScheduler.EXTRA_WINDOW_END_MILLIS, 0L)
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 1001)
        val minutesBeforeEnd = intent.getIntExtra(
            PrayerReminderScheduler.EXTRA_REMINDER_MINUTES,
            store.reminderMinutesBeforeEnd
        )
        val ishaBedtime = intent.getStringExtra(PrayerReminderScheduler.EXTRA_ISHA_BEDTIME)
            ?.takeIf { it.isNotBlank() }
        val customTriggerMillis = intent.getLongExtra(PrayerReminderScheduler.EXTRA_TRIGGER_AT_MILLIS, 0L)
            .takeIf { it > 0L }

        if (isTestPreview) {
            handleTestPreviewUpdate(
                appContext = appContext,
                store = store,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                timezone = timezone,
                minutesBeforeEnd = minutesBeforeEnd
            )
            return
        }

        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        if (windowEndMillis <= 0L) return

        val token = store.authToken
        if (store.isPureSpectator || !store.remindersEnabled || token.isNullOrBlank()) {
            if (isProgressUpdate) {
                PrayerReminderNotifications.dismiss(appContext, notificationId)
            }
            return
        }

        val prayer = PrayerName.fromApi(prayerKey)
        val nowMillis = System.currentTimeMillis()
        if (windowEndMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            if (isProgressUpdate) {
                PrayerReminderNotifications.dismiss(appContext, notificationId)
            }
            return
        }

        if (isProgressUpdate) {
            handleSilentProgressUpdate(
                appContext = appContext,
                store = store,
                notificationId = notificationId,
                prayerDate = prayerDate,
                prayer = prayer,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                timezone = timezone,
                minutesBeforeEnd = minutesBeforeEnd,
                ishaBedtime = ishaBedtime,
                customTriggerMillis = customTriggerMillis,
                nowMillis = nowMillis
            )
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Best-effort check against the server so prayers already logged on another
                // device (e.g., iPad/Web) are silently skipped. Falls back to showing if offline.
                val alreadyLogged = ApiClient(TokenManager.getInstance(appContext)).isPrayerLoggedQuick(
                    baseUrl = store.serverUrl,
                    token = token,
                    date = prayerDate,
                    prayer = prayer
                )
                if (alreadyLogged == true) {
                    return@launch
                }

                val currentNow = System.currentTimeMillis()
                if (windowEndMillis - currentNow < MIN_REMAINING_MILLIS_TO_NOTIFY) {
                    return@launch
                }

                val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
                val hasValidWindow = windowStartMillis > 0L && windowEndMillis > windowStartMillis
                val title = if (hasValidWindow || (prayer == PrayerName.ISHA && !ishaBedtime.isNullOrBlank())) {
                    formatLiveReminderTitle(
                        prayer = prayer,
                        windowEndMillis = windowEndMillis,
                        timezone = timezone,
                        use24Hour = use24Hour,
                        ishaBedtime = ishaBedtime
                    )
                } else {
                    formatReminderTitle(prayer, computeRemainingMinutes(windowEndMillis, currentNow))
                }
                val body = formatLiveReminderBody(
                    prayer = prayer,
                    windowStartMillis = windowStartMillis,
                    windowEndMillis = windowEndMillis,
                    timezone = timezone,
                    use24Hour = use24Hour,
                    includeWindowRange = Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA,
                    ishaBedtime = ishaBedtime
                )

                val shown = PrayerReminderNotifications.showPrayerReminder(
                    context = appContext,
                    notificationId = notificationId,
                    prayerDate = prayerDate,
                    prayer = prayer,
                    timezone = timezone,
                    title = title,
                    body = body,
                    silent = false,
                    windowStartMillis = windowStartMillis,
                    windowEndMillis = windowEndMillis,
                    minutesBeforeEnd = minutesBeforeEnd,
                    nowMillis = currentNow,
                    use24Hour = use24Hour,
                    isProgressUpdate = false,
                    customTriggerMillis = customTriggerMillis
                )

                if (shown && hasValidWindow) {
                    val nextDelay = computeNextProgressUpdateDelayMillis(
                        windowStartMillis = windowStartMillis,
                        windowEndMillis = windowEndMillis,
                        nowMillis = currentNow
                    )
                    if (nextDelay != null) {
                        PrayerReminderScheduler.scheduleProgressUpdate(
                            context = appContext,
                            notificationId = notificationId,
                            prayerDate = prayerDate,
                            prayer = prayer,
                            windowStartMillis = windowStartMillis,
                            windowEndMillis = windowEndMillis,
                            timezone = timezone,
                            minutesBeforeEnd = minutesBeforeEnd,
                            triggerAtMillis = currentNow + nextDelay,
                            ishaBedtime = ishaBedtime,
                            initialTriggerAtMillis = customTriggerMillis ?: 0L
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleSilentProgressUpdate(
        appContext: Context,
        store: SessionStore,
        notificationId: Int,
        prayerDate: String,
        prayer: PrayerName,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timezone: String,
        minutesBeforeEnd: Int,
        ishaBedtime: String?,
        customTriggerMillis: Long?,
        nowMillis: Long
    ) {
        // Never re-post a notification that the user already swiped away or cleared.
        if (!PrayerReminderNotifications.isNotificationActive(appContext, notificationId)) {
            PrayerReminderScheduler.cancelProgressUpdate(appContext, notificationId)
            return
        }

        // Stop immediately if the prayer is already marked logged in local cache.
        val cachedJson = store.cachedUpcomingScheduleJson
        if (!cachedJson.isNullOrBlank()) {
            try {
                val upcoming = UpcomingSchedule.fromJson(JSONObject(cachedJson))
                if (isPrayerLoggedInUpcomingSchedule(upcoming, prayerDate, prayer)) {
                    PrayerReminderNotifications.dismiss(appContext, notificationId)
                    return
                }
            } catch (_: Exception) {
                // Ignore malformed cache and continue updating active notification
            }
        }

        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        val title = formatLiveReminderTitle(
            prayer = prayer,
            windowEndMillis = windowEndMillis,
            timezone = timezone,
            use24Hour = use24Hour,
            ishaBedtime = ishaBedtime
        )
        val body = formatLiveReminderBody(
            prayer = prayer,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            timezone = timezone,
            use24Hour = use24Hour,
            includeWindowRange = Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA,
            ishaBedtime = ishaBedtime
        )

        val shown = PrayerReminderNotifications.showPrayerReminder(
            context = appContext,
            notificationId = notificationId,
            prayerDate = prayerDate,
            prayer = prayer,
            timezone = timezone,
            title = title,
            body = body,
            silent = true,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            minutesBeforeEnd = minutesBeforeEnd,
            nowMillis = nowMillis,
            use24Hour = use24Hour,
            isProgressUpdate = true,
            customTriggerMillis = customTriggerMillis
        )

        val nextDelay = if (shown) {
            computeNextProgressUpdateDelayMillis(
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                nowMillis = nowMillis
            )
        } else {
            null
        }
        if (nextDelay != null) {
            PrayerReminderScheduler.scheduleProgressUpdate(
                context = appContext,
                notificationId = notificationId,
                prayerDate = prayerDate,
                prayer = prayer,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                timezone = timezone,
                minutesBeforeEnd = minutesBeforeEnd,
                triggerAtMillis = nowMillis + nextDelay,
                ishaBedtime = ishaBedtime,
                initialTriggerAtMillis = customTriggerMillis ?: 0L
            )
        } else {
            PrayerReminderScheduler.cancelProgressUpdate(appContext, notificationId)
        }
    }

    private fun handleTestPreviewUpdate(
        appContext: Context,
        store: SessionStore,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timezone: String,
        minutesBeforeEnd: Int
    ) {
        val testId = PrayerReminderNotifications.TEST_NOTIFICATION_ID
        if (!PrayerReminderNotifications.isNotificationActive(appContext, testId)) {
            PrayerReminderScheduler.cancelProgressUpdate(appContext, testId)
            return
        }
        val nowMillis = System.currentTimeMillis()
        if (windowStartMillis <= 0L || windowEndMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            PrayerReminderNotifications.dismiss(appContext, testId)
            return
        }
        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        PrayerReminderNotifications.showTestNotification(
            context = appContext,
            minutesBeforeEnd = minutesBeforeEnd,
            use24Hour = use24Hour,
            timezone = timezone,
            nowMillis = nowMillis,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            isProgressUpdate = true
        )
    }
}
