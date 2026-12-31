package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.SessionStore
import com.salawat.app.update.AppUpdater
import com.salawat.app.widget.BackgroundWorkCoordinator
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetUpdater
import com.salawat.app.widget.SpectatorAlertSyncWorker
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
            action != Intent.ACTION_LOCALE_CHANGED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val appContext = context.applicationContext
        if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            AppUpdater.cleanupCachedUpdates(appContext)
        }
        val store = SessionStore(appContext)
        val hasRowWidgets = PrayerRowWidgetUpdater.activeWidgetIds(appContext).isNotEmpty()
        val hasBannerWidgets = DayLandscapeWidgetUpdater.activeWidgetIds(appContext).isNotEmpty()
        val hasWidgets = hasRowWidgets || hasBannerWidgets
        if (hasRowWidgets) {
            PrayerRowWidgetUpdater.updateAll(appContext)
        }
        if (hasBannerWidgets) {
            DayLandscapeWidgetUpdater.updateAll(appContext)
        }

        val token = store.authToken
        val shouldSyncSpectatorAlerts = store.spectatorAlertsEnabledAny && !token.isNullOrBlank()
        if (shouldSyncSpectatorAlerts) {
            SpectatorAlertScheduler.rescheduleFromCache(appContext)
            SpectatorAlertSyncWorker.enqueue(appContext)
        }

        if (store.isPureSpectator) {
            PrayerReminderScheduler.cancelAll(appContext)
            BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
            return
        }

        val shouldSyncReminders = !store.isPureSpectator && store.remindersEnabled && !token.isNullOrBlank()
        if (!shouldSyncReminders && !hasWidgets) {
            return
        }

        // Immediately reschedule offline alarms from cached 7-day schedule
        if (shouldSyncReminders) {
            PrayerReminderScheduler.rescheduleFromCache(appContext)
        }

        val activeToken = token ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val upcoming = ApiClient(TokenManager.getInstance(appContext)).getUpcomingSchedule(
                    baseUrl = store.serverUrl,
                    token = activeToken,
                    days = 7
                )
                store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
                if (shouldSyncReminders) {
                    PrayerReminderScheduler.rescheduleFromCache(appContext)
                }
                if (hasRowWidgets) {
                    PrayerRowWidgetUpdater.updateAll(appContext)
                }
                if (hasBannerWidgets) {
                    DayLandscapeWidgetUpdater.updateAll(appContext)
                }
            } catch (_: Exception) {
                // Offline at boot; cached schedule alarms/widgets are already updated
            } finally {
                pendingResult.finish()
            }
        }
    }
}
