package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.data.ApiClient
import com.salawat.app.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        if (!store.remindersEnabled || store.authToken.isNullOrBlank()) {
            return
        }

        // Immediately reschedule offline alarms from cached 7-day schedule
        PrayerReminderScheduler.rescheduleFromCache(appContext)

        val token = store.authToken ?: return
        val groupId = store.activeGroupId ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val upcoming = ApiClient().getUpcomingSchedule(
                    baseUrl = store.serverUrl,
                    token = token,
                    groupId = groupId,
                    days = 7
                )
                store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            } catch (_: Exception) {
                // Offline at boot; cached schedule alarms are already scheduled
            } finally {
                pendingResult.finish()
            }
        }
    }
}
