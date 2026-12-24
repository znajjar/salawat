package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PrayerReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        val windowEndMillis = intent.getLongExtra(PrayerReminderScheduler.EXTRA_WINDOW_END_MILLIS, 0L)
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 1001)

        if (windowEndMillis <= 0L) return

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (store.isPureSpectator || !store.remindersEnabled || token.isNullOrBlank()) return

        val nowMillis = System.currentTimeMillis()
        if (windowEndMillis - nowMillis < 10_000L) return

        val prayer = PrayerName.fromApi(prayerKey)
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
                if (windowEndMillis - currentNow < 10_000L) {
                    return@launch
                }

                val remainingMinutes = computeRemainingMinutes(windowEndMillis, currentNow)
                val title = formatReminderTitle(prayer, remainingMinutes)
                val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
                val body = formatReminderBody(prayer, windowEndMillis, timezone, use24Hour = use24Hour)

                PrayerReminderNotifications.showPrayerReminder(
                    context = appContext,
                    notificationId = notificationId,
                    prayerDate = prayerDate,
                    prayer = prayer,
                    timezone = timezone,
                    title = title,
                    body = body
                )
            } finally {
                pendingResult.finish()
            }
        }
    }
}
