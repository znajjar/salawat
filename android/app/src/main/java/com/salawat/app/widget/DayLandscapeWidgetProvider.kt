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
import android.view.View
import android.widget.RemoteViews
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.data.ApiClient
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.PrayerReminderNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

class DayLandscapeWidgetProvider : AppWidgetProvider() {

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
        DayLandscapeWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        DayLandscapeWidgetUpdater.rescheduleOrCancelAlarm(context)
    }

    override fun onDisabled(context: Context) {
        DayLandscapeWidgetUpdater.cancelRefreshAlarm(context)
    }

    private fun refreshAllWithNetworkFallback(context: Context, specificIds: IntArray? = null) {
        val appContext = context.applicationContext
        val needsRefresh = if (specificIds != null) {
            val mgr = AppWidgetManager.getInstance(appContext)
            var stale = false
            for (id in specificIds) {
                if (DayLandscapeWidgetUpdater.updateWidget(appContext, mgr, id)) {
                    stale = true
                }
            }
            stale
        } else {
            DayLandscapeWidgetUpdater.updateAll(appContext)
        }

        if (!needsRefresh) return

        val store = SessionStore(appContext)
        val token = store.authToken
        val groupId = store.activeGroupId
        if (token.isNullOrBlank() || groupId.isNullOrBlank()) return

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
                DayLandscapeWidgetUpdater.updateAll(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
            } catch (_: Exception) {
                // Keep displaying cached data and live local sky when offline
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.salawat.app.widget.ACTION_LANDSCAPE_WIDGET_REFRESH"
    }
}

object DayLandscapeWidgetUpdater {
    private const val WIDGET_REFRESH_ALARM_REQUEST_CODE = 991_102
    private const val LAUNCH_PI_OFFSET = 500_000

    private val segmentViewIds = intArrayOf(
        R.id.landscape_seg_0,
        R.id.landscape_seg_1,
        R.id.landscape_seg_2,
        R.id.landscape_seg_3,
        R.id.landscape_seg_4
    )

    fun activeWidgetIds(context: Context): IntArray {
        val manager = AppWidgetManager.getInstance(context)
        val component = ComponentName(context, DayLandscapeWidgetProvider::class.java)
        return manager.getAppWidgetIds(component)
    }

    /**
     * Updates every placed Salawat Dynamic Horizon Banner widget.
     * Returns true if any widget needs a network sync for today's schedule.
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

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context),
        appWidgetId: Int
    ): Boolean {
        val appContext = context.applicationContext
        val store = SessionStore(appContext)

        val upcoming = store.cachedUpcomingScheduleJson?.let { raw ->
            try {
                UpcomingSchedule.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }

        val nowMillis = System.currentTimeMillis()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMillis,
            isSignedIn = !store.authToken.isNullOrBlank()
        )

        val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
        val isLandscape = appContext.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val widthDp = if (isLandscape) {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 340)
        } else {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
        }.takeIf { it > 0 } ?: 320

        val heightDp = if (isLandscape) {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 148)
        } else {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 168)
        }.takeIf { it > 0 } ?: 168

        val density = appContext.resources.displayMetrics.density.coerceAtLeast(1f)
        val (bmpW, bmpH) = DayLandscapeBitmapRenderer.computeBitmapDimensions(widthDp, heightDp, density)
        val scaleFactor = bmpW.toFloat() / (widthDp * density).coerceAtLeast(1f)
        val cornerRadiusPx = (22f * density * scaleFactor).coerceIn(18f, 44f)

        val views = RemoteViews(appContext.packageName, R.layout.widget_day_landscape)
        val bitmap = try {
            DayLandscapeBitmapRenderer.render(
                frame = model.frame,
                widthPx = bmpW,
                heightPx = bmpH,
                cornerRadiusPx = cornerRadiusPx,
                showScrim = true
            )
        } catch (_: Throwable) {
            null
        }
        if (bitmap != null) {
            views.setImageViewBitmap(R.id.landscape_bg_bitmap, bitmap)
        } else {
            views.setImageViewResource(R.id.landscape_bg_bitmap, R.drawable.widget_landscape_preview_bg)
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(PrayerReminderNotifications.EXTRA_OPEN_TODAY, true)
            val targetGroupId = model.groupId ?: store.activeGroupId
            if (!targetGroupId.isNullOrBlank()) {
                putExtra(PrayerReminderNotifications.EXTRA_OPEN_GROUP_ID, targetGroupId)
            }
        }
        val launchPi = PendingIntent.getActivity(
            appContext,
            LAUNCH_PI_OFFSET + appWidgetId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.landscape_widget_root, launchPi)

        if (model.emptyMessage != null) {
            views.setViewVisibility(R.id.landscape_content_container, View.GONE)
            views.setViewVisibility(R.id.landscape_empty_container, View.VISIBLE)
            views.setTextViewText(R.id.landscape_empty_title, model.frame.phaseLabel)
            views.setTextViewText(R.id.landscape_empty_message, model.emptyMessage)
        } else {
            views.setViewVisibility(R.id.landscape_content_container, View.VISIBLE)
            views.setViewVisibility(R.id.landscape_empty_container, View.GONE)

            val accentRgb = model.frame.palette.accentDot.toInt()
            views.setTextViewText(R.id.landscape_points_text, "${model.totalPointsToday} pts")
            views.setTextViewText(R.id.landscape_logged_text, "${model.completedCount} / 5 logged")
            views.setTextViewText(R.id.landscape_phase_text, model.frame.phaseLabel)
            views.setTextViewText(R.id.landscape_clock_text, model.localClock)
            views.setInt(R.id.landscape_phase_dot, "setColorFilter", accentRgb)

            if (!model.statusPillText.isNullOrBlank()) {
                views.setViewVisibility(R.id.landscape_status_pill, View.VISIBLE)
                views.setTextViewText(R.id.landscape_status_text, model.statusPillText)
                views.setInt(R.id.landscape_pill_dot, "setColorFilter", accentRgb)
            } else {
                views.setViewVisibility(R.id.landscape_status_pill, View.GONE)
            }

            segmentViewIds.forEachIndexed { idx, viewId ->
                views.setImageViewResource(
                    viewId,
                    if (idx < model.completedCount) {
                        R.drawable.widget_landscape_seg_filled
                    } else {
                        R.drawable.widget_landscape_seg_empty
                    }
                )
            }
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
        scheduleRefreshAlarm(appContext, model.nextRefreshAtMillis)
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
            Intent(context, DayLandscapeWidgetProvider::class.java).apply {
                action = DayLandscapeWidgetProvider.ACTION_WIDGET_REFRESH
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
            Intent(context, DayLandscapeWidgetProvider::class.java).apply {
                action = DayLandscapeWidgetProvider.ACTION_WIDGET_REFRESH
            },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }
}
