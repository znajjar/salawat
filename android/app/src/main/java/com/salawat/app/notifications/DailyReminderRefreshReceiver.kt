package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.BackgroundWorkCoordinator
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetUpdater
import com.salawat.app.widget.WidgetScheduleSyncWorker

class DailyReminderRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        if (store.isPureSpectator) {
            PrayerReminderScheduler.cancelAll(appContext)
            BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
            return
        }
        if (!store.remindersEnabled || store.authToken.isNullOrBlank()) {
            return
        }

        // Reschedule cached days & refresh widgets immediately so offline devices stay current,
        // then delegate remote schedule + reminder-setting sync to WorkManager.
        PrayerReminderScheduler.rescheduleFromCache(appContext)
        PrayerRowWidgetUpdater.updateAll(appContext)
        DayLandscapeWidgetUpdater.updateAll(appContext)
        WidgetScheduleSyncWorker.enqueue(appContext, refreshReminders = true)
    }
}
