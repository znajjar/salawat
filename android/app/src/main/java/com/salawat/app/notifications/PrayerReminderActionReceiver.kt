package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PrayerReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PRAYED_NOW) return

        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 1001)

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        val prayer = PrayerName.fromApi(prayerKey)

        if (store.isPureSpectator || token.isNullOrBlank()) {
            PrayerReminderNotifications.dismiss(appContext, notificationId)
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = ApiClient(TokenManager.getInstance(appContext))
                val log = api.logPrayer(
                    baseUrl = store.serverUrl,
                    token = token,
                    date = prayerDate,
                    prayer = prayer,
                    prayedAtIso = null
                )

                val title = formatLoggedNotificationTitle(prayer, log.isLate)
                val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
                val body = formatLoggedNotificationBody(log.prayedAt, timezone, use24Hour = use24Hour)
                PrayerReminderNotifications.showLoggedConfirmation(
                    context = appContext,
                    notificationId = notificationId,
                    prayerDate = prayerDate,
                    title = title,
                    body = body
                )

                // Keep cached 7-day schedule, alarms, and home screen widgets synchronized.
                try {
                    val upcoming = api.getUpcomingSchedule(store.serverUrl, token, days = 7)
                    store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
                    if (store.remindersEnabled) {
                        PrayerReminderScheduler.rescheduleFromCache(appContext)
                    }
                } catch (_: Exception) {
                    // Best-effort refresh
                }
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)

                // Notify active UI (if running) so Today's Prayers refreshes immediately.
                val uiRefreshIntent = Intent(PrayerReminderNotifications.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION).apply {
                    setPackage(appContext.packageName)
                    putExtra(PrayerReminderNotifications.EXTRA_OPEN_PRAYER_DATE, prayerDate)
                }
                appContext.sendBroadcast(uiRefreshIntent)
            } catch (e: Exception) {
                val errorBody = e.message?.takeIf { it.isNotBlank() }
                    ?: "Check your connection and tap Prayed Now to retry."
                PrayerReminderNotifications.showPrayerReminder(
                    context = appContext,
                    notificationId = notificationId,
                    prayerDate = prayerDate,
                    prayer = prayer,
                    timezone = timezone,
                    title = "Couldn't log ${prayer.label}",
                    body = errorBody,
                    silent = true
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_PRAYED_NOW = "com.salawat.app.notifications.ACTION_PRAYED_NOW"
    }
}
