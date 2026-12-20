package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.ApiClient
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DailyReminderRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        val groupId = store.activeGroupId
        if (!store.remindersEnabled || token.isNullOrBlank() || groupId.isNullOrBlank()) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = ApiClient()
                try {
                    val settings = api.getReminderSettings(store.serverUrl, token)
                    store.reminderMinutesBeforeEnd = settings.minutesBeforeEnd
                } catch (_: Exception) {
                    // Keep cached minutes if offline
                }

                try {
                    val upcoming = api.getUpcomingSchedule(store.serverUrl, token, groupId, days = 7)
                    store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
                } catch (_: Exception) {
                    // Reschedule remaining cached days even if offline
                }

                PrayerReminderScheduler.rescheduleFromCache(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
