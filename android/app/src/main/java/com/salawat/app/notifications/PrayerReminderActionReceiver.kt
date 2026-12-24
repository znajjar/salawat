package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.NotificationPrayerLogWorker

class PrayerReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PRAYED_NOW) return

        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 1001)

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        if (store.isPureSpectator || store.authToken.isNullOrBlank()) {
            PrayerReminderNotifications.dismiss(appContext, notificationId)
            return
        }

        val prayer = PrayerName.fromApi(prayerKey)
        NotificationPrayerLogWorker.enqueue(
            context = appContext,
            prayerDate = prayerDate,
            prayer = prayer,
            timezone = timezone,
            notificationId = notificationId,
            tappedAtMillis = System.currentTimeMillis()
        )
    }

    companion object {
        const val ACTION_PRAYED_NOW = "com.salawat.app.notifications.ACTION_PRAYED_NOW"
    }
}
