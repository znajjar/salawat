package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.ApiClient
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PrayerReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val groupId = intent.getStringExtra(PrayerReminderScheduler.EXTRA_GROUP_ID) ?: return
        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        val windowEndMillis = intent.getLongExtra(PrayerReminderScheduler.EXTRA_WINDOW_END_MILLIS, 0L)
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 1001)

        if (windowEndMillis <= 0L) return

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (!store.remindersEnabled || token.isNullOrBlank()) return

        val nowMillis = System.currentTimeMillis()
        if (windowEndMillis - nowMillis < 10_000L) return

        val prayer = PrayerName.fromApi(prayerKey)
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Best-effort check against the server so prayers already logged on another
                // device (e.g., iPad/Web) are silently skipped. Falls back to showing if offline.
                val alreadyLogged = ApiClient().isPrayerLoggedQuick(
                    baseUrl = store.serverUrl,
                    token = token,
                    groupId = groupId,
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
                val body = formatReminderBody(prayer, windowEndMillis, timezone)

                PrayerReminderNotifications.showPrayerReminder(
                    context = appContext,
                    notificationId = notificationId,
                    groupId = groupId,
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
