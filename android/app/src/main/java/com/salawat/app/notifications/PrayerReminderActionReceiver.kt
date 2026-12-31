package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.NotificationPrayerLogWorker

class PrayerReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val notificationId = intent.getIntExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, 0)

        if (intent.action == ACTION_DISMISS_REMINDER) {
            if (notificationId > 0) {
                PrayerReminderScheduler.cancelProgressUpdate(appContext, notificationId)
            }
            return
        }

        if (intent.action != ACTION_PRAYED_NOW) return

        val prayerDate = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY) ?: return
        val timezone = intent.getStringExtra(PrayerReminderScheduler.EXTRA_TIMEZONE) ?: "UTC"
        val resolvedNotificationId = if (notificationId > 0) notificationId else 1001

        // Stop any scheduled progress ticks immediately so they cannot overwrite logging state.
        PrayerReminderScheduler.cancelProgressUpdate(appContext, resolvedNotificationId)

        val store = SessionStore(appContext)
        if (store.isPureSpectator || store.authToken.isNullOrBlank()) {
            PrayerReminderNotifications.dismiss(appContext, resolvedNotificationId)
            return
        }

        val prayer = PrayerName.fromApi(prayerKey)
        NotificationPrayerLogWorker.enqueue(
            context = appContext,
            prayerDate = prayerDate,
            prayer = prayer,
            timezone = timezone,
            notificationId = resolvedNotificationId,
            tappedAtMillis = System.currentTimeMillis()
        )
    }

    companion object {
        const val ACTION_PRAYED_NOW = "com.salawat.app.notifications.ACTION_PRAYED_NOW"
        const val ACTION_DISMISS_REMINDER = "com.salawat.app.notifications.ACTION_DISMISS_REMINDER"
    }
}
