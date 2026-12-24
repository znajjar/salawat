package com.salawat.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.PrayerReminderNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

class PrayerRowWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_REFRESH) {
            refreshAllWithNetworkFallback(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        refreshAllWithNetworkFallback(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        PrayerRowWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val configStore = WidgetConfigStore(context)
        for (id in appWidgetIds) {
            configStore.delete(id)
        }
        PrayerRowWidgetUpdater.rescheduleOrCancelAlarm(context)
    }

    override fun onDisabled(context: Context) {
        PrayerRowWidgetUpdater.cancelRefreshAlarm(context)
    }

    private fun refreshAllWithNetworkFallback(context: Context, specificIds: IntArray? = null) {
        val appContext = context.applicationContext
        val needsRefresh = if (specificIds != null) {
            val mgr = AppWidgetManager.getInstance(appContext)
            var stale = false
            for (id in specificIds) {
                if (PrayerRowWidgetUpdater.updateWidget(appContext, mgr, id)) {
                    stale = true
                }
            }
            stale
        } else {
            PrayerRowWidgetUpdater.updateAll(appContext)
        }

        if (!needsRefresh) return

        val store = SessionStore(appContext)
        val token = store.authToken
        if (store.isPureSpectator || token.isNullOrBlank()) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val upcoming = ApiClient(TokenManager.getInstance(appContext)).getUpcomingSchedule(
                    baseUrl = store.serverUrl,
                    token = token,
                    days = 7
                )
                store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
            } catch (_: Exception) {
                // Keep showing cached prayer times if offline
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.salawat.app.widget.ACTION_WIDGET_REFRESH"
    }
}

object PrayerRowWidgetUpdater {
    private const val WIDGET_REFRESH_ALARM_REQUEST_CODE = 991_101

    private val highlightViewIds = intArrayOf(
        R.id.prayer_highlight_0,
        R.id.prayer_highlight_1,
        R.id.prayer_highlight_2,
        R.id.prayer_highlight_3,
        R.id.prayer_highlight_4
    )

    private val nameViewIds = intArrayOf(
        R.id.prayer_name_0,
        R.id.prayer_name_1,
        R.id.prayer_name_2,
        R.id.prayer_name_3,
        R.id.prayer_name_4
    )

    private val timeViewIds = intArrayOf(
        R.id.prayer_time_0,
        R.id.prayer_time_1,
        R.id.prayer_time_2,
        R.id.prayer_time_3,
        R.id.prayer_time_4
    )

    fun activeWidgetIds(context: Context): IntArray {
        val manager = AppWidgetManager.getInstance(context)
        val component = ComponentName(context, PrayerRowWidgetProvider::class.java)
        return manager.getAppWidgetIds(component)
    }

    /**
     * Updates every placed Salawat prayer row widget. Returns true if any widget needs a network refresh.
     */
    fun updateAll(context: Context): Boolean {
        val appContext = context.applicationContext
        val ids = activeWidgetIds(appContext)
        if (ids.isEmpty()) {
            cancelRefreshAlarm(appContext)
            return false
        }
        val manager = AppWidgetManager.getInstance(appContext)
        var needsNetworkRefresh = false
        for (id in ids) {
            if (updateWidget(appContext, manager, id)) {
                needsNetworkRefresh = true
            }
        }
        return needsNetworkRefresh
    }

    /**
     * Updates a single widget instance and refreshes its next transition alarm.
     * Returns true when cached schedule is missing today's data and a network sync is recommended.
     */
    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context),
        appWidgetId: Int
    ): Boolean {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val config = WidgetConfigStore(appContext).load(appWidgetId)

        val upcoming = store.cachedUpcomingScheduleJson?.let { raw ->
            try {
                UpcomingSchedule.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }

        val nowMillis = System.currentTimeMillis()
        val defaultIs24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        val isPureSpectator = store.isPureSpectator
        val model = PrayerWidgetStateResolver.resolve(
            upcoming = upcoming,
            config = config,
            nowMillis = nowMillis,
            isSignedIn = !store.authToken.isNullOrBlank(),
            defaultIs24Hour = defaultIs24Hour,
            isPureSpectator = isPureSpectator
        )

        val isSystemDark = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val palette = resolveWidgetPalette(config, isSystemDark)

        val views = RemoteViews(appContext.packageName, R.layout.widget_prayer_row)

        val bgDrawable = when (config.cornerStyle) {
            WidgetCornerStyle.COMPACT -> R.drawable.widget_bg_compact
            WidgetCornerStyle.ROUNDED -> R.drawable.widget_bg_rounded
            WidgetCornerStyle.PILL -> R.drawable.widget_bg_pill
        }
        if (palette.backgroundAlpha == 0) {
            views.setViewVisibility(R.id.widget_bg_image, View.INVISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_bg_image, View.VISIBLE)
            views.setImageViewResource(R.id.widget_bg_image, bgDrawable)
            views.setInt(R.id.widget_bg_image, "setColorFilter", palette.backgroundRgb)
            views.setInt(R.id.widget_bg_image, "setImageAlpha", palette.backgroundAlpha)
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!isPureSpectator) {
                putExtra(PrayerReminderNotifications.EXTRA_OPEN_TODAY, true)
            }
        }
        val launchPi = PendingIntent.getActivity(
            appContext,
            appWidgetId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_root, launchPi)

        if (model.emptyMessage != null || model.slots.size < 5) {
            views.setViewVisibility(R.id.widget_row_container, View.GONE)
            views.setViewVisibility(R.id.widget_empty_message, View.VISIBLE)
            views.setTextViewText(R.id.widget_empty_message, model.emptyMessage ?: "Tap to open Salawat")
            views.setTextColor(R.id.widget_empty_message, palette.secondaryTextColor)
        } else {
            views.setViewVisibility(R.id.widget_row_container, View.VISIBLE)
            views.setViewVisibility(R.id.widget_empty_message, View.GONE)

            model.slots.take(5).forEachIndexed { idx, slot ->
                views.setTextViewText(nameViewIds[idx], slot.label)
                views.setTextViewText(timeViewIds[idx], slot.formattedTime)
                views.setTextViewTextSize(nameViewIds[idx], TypedValue.COMPLEX_UNIT_SP, config.textSize.labelSp)
                views.setTextViewTextSize(timeViewIds[idx], TypedValue.COMPLEX_UNIT_SP, config.textSize.timeSp)

                if (slot.isHighlighted) {
                    views.setViewVisibility(highlightViewIds[idx], View.VISIBLE)
                    views.setInt(highlightViewIds[idx], "setColorFilter", palette.highlightBgRgb)
                    views.setInt(highlightViewIds[idx], "setImageAlpha", palette.highlightBgAlpha)
                    views.setTextColor(nameViewIds[idx], palette.highlightLabelColor)
                    views.setTextColor(timeViewIds[idx], palette.highlightTimeColor)
                } else {
                    views.setViewVisibility(highlightViewIds[idx], View.GONE)
                    val labelColor = if (slot.isLogged && config.showLoggedStatus) {
                        palette.loggedLabelColor
                    } else {
                        palette.secondaryTextColor
                    }
                    views.setTextColor(nameViewIds[idx], labelColor)
                    views.setTextColor(timeViewIds[idx], palette.primaryTextColor)
                }
            }
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)

        val nextAt = model.nextRefreshAtMillis
        if (nextAt != null) {
            scheduleRefreshAlarm(appContext, nextAt)
        } else {
            cancelRefreshAlarm(appContext)
        }
        return model.needsNetworkRefresh
    }

    fun rescheduleOrCancelAlarm(context: Context) {
        val ids = activeWidgetIds(context)
        if (ids.isEmpty()) {
            cancelRefreshAlarm(context)
        } else {
            updateAll(context)
        }
    }

    fun scheduleRefreshAlarm(context: Context, triggerAtMillis: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            WIDGET_REFRESH_ALARM_REQUEST_CODE,
            Intent(context, PrayerRowWidgetProvider::class.java).apply {
                action = PrayerRowWidgetProvider.ACTION_WIDGET_REFRESH
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC, triggerAtMillis, pi)
    }

    fun cancelRefreshAlarm(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            WIDGET_REFRESH_ALARM_REQUEST_CODE,
            Intent(context, PrayerRowWidgetProvider::class.java).apply {
                action = PrayerRowWidgetProvider.ACTION_WIDGET_REFRESH
            },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }
}
