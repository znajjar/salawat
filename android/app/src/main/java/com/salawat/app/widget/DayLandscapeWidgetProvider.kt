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
import android.view.View
import android.widget.RemoteViews
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.PrayerReminderNotifications
import org.json.JSONObject

class DayLandscapeWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_WIDGET_REFRESH -> refreshAllWithNetworkFallback(context)
            ACTION_LOG_ACTIVE_PRAYER -> handleLogActivePrayer(context, intent)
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
        if (store.isPureSpectator || store.authToken.isNullOrBlank()) return

        // Delegate background schedule sync to WorkManager so Android 15+ background network
        // restrictions never block network calls initiated from a BroadcastReceiver.
        WidgetScheduleSyncWorker.enqueue(appContext, refreshReminders = false)
    }

    private fun handleLogActivePrayer(context: Context, intent: Intent) {
        val prayerKey = intent.getStringExtra(EXTRA_PRAYER)?.takeIf { it.isNotBlank() } ?: return
        val prayerDate = intent.getStringExtra(EXTRA_PRAYER_DATE)?.takeIf { it.isNotBlank() } ?: return
        val prayer = PrayerName.fromApi(prayerKey)

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        if (store.isPureSpectator || store.authToken.isNullOrBlank()) {
            DayLandscapeWidgetUpdater.updateAll(appContext)
            return
        }

        val requestedWidgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

        // 1. Immediate visual press feedback: glowing teal confirmed check circle
        val manager = AppWidgetManager.getInstance(appContext)
        val activeIds = DayLandscapeWidgetUpdater.activeWidgetIds(appContext)
        val targetIds = when {
            activeIds.isNotEmpty() -> activeIds
            requestedWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID -> intArrayOf(requestedWidgetId)
            else -> intArrayOf()
        }
        if (targetIds.isNotEmpty()) {
            val density = appContext.resources.displayMetrics.density.coerceAtLeast(1f)
            val pressViews = RemoteViews(appContext.packageName, R.layout.widget_day_landscape).apply {
                setViewVisibility(R.id.landscape_log_check_btn, View.VISIBLE)
                DayLandscapeWidgetUpdater.applyQuickLogButtonImage(
                    views = this,
                    density = density,
                    confirmed = true
                )
            }
            manager.partiallyUpdateAppWidget(targetIds, pressViews)
        }

        // 2. Delegate network logging + fade-out to an expedited WorkManager job with
        // NetworkType.CONNECTED so Android 15+ grants background network access.
        WidgetPrayerLogWorker.enqueue(
            context = appContext,
            prayerDate = prayerDate,
            prayer = prayer,
            widgetId = requestedWidgetId,
            tappedAtMillis = System.currentTimeMillis()
        )
    }

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.salawat.app.widget.ACTION_LANDSCAPE_WIDGET_REFRESH"
        const val ACTION_LOG_ACTIVE_PRAYER = "com.salawat.app.widget.ACTION_LOG_ACTIVE_PRAYER"
        const val EXTRA_PRAYER = "extra_prayer"
        const val EXTRA_PRAYER_DATE = "extra_prayer_date"
        const val EXTRA_WIDGET_ID = "extra_widget_id"
    }
}

object DayLandscapeWidgetUpdater {
    private const val WIDGET_REFRESH_ALARM_REQUEST_CODE = 991_102
    private const val LAUNCH_PI_OFFSET = 500_000
    private const val LOG_PI_OFFSET = 600_000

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
        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        val isPureSpectator = store.isPureSpectator
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMillis,
            isSignedIn = !store.authToken.isNullOrBlank(),
            use24Hour = use24Hour,
            isPureSpectator = isPureSpectator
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
            if (!isPureSpectator) {
                putExtra(PrayerReminderNotifications.EXTRA_OPEN_TODAY, true)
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
            views.setTextViewText(R.id.landscape_empty_title, "Salawat")
            views.setTextViewText(R.id.landscape_empty_message, model.emptyMessage)
        } else {
            views.setViewVisibility(R.id.landscape_content_container, View.VISIBLE)
            views.setViewVisibility(R.id.landscape_empty_container, View.GONE)

            val accentRgb = model.frame.palette.accentDot.toInt()
            val bannerInfo = model.bannerInfo
            views.setTextViewText(R.id.landscape_progress_text, "${model.completedCount} / 5")
            views.setTextViewText(R.id.landscape_prayer_title, bannerInfo.title)
            views.setInt(R.id.landscape_prayer_dot, "setColorFilter", accentRgb)

            // Top-right: either stale sync pill OR quick-log check mark button (never "x on time")
            val prayerToLog = model.loggableActivePrayer
            if (!model.staleMessage.isNullOrBlank()) {
                views.setViewVisibility(R.id.landscape_stale_pill, View.VISIBLE)
                views.setTextViewText(R.id.landscape_stale_text, model.staleMessage)
                views.setInt(R.id.landscape_stale_dot, "setColorFilter", accentRgb)
                views.setViewVisibility(R.id.landscape_log_check_btn, View.GONE)
            } else if (prayerToLog != null && !model.scheduleDate.isNullOrBlank()) {
                views.setViewVisibility(R.id.landscape_stale_pill, View.GONE)
                views.setViewVisibility(R.id.landscape_log_check_btn, View.VISIBLE)
                applyQuickLogButtonImage(
                    views = views,
                    density = density,
                    confirmed = false
                )
                views.setContentDescription(
                    R.id.landscape_log_check_btn,
                    "Mark ${prayerToLog.label} as prayed now"
                )
                val logIntent = Intent(appContext, DayLandscapeWidgetProvider::class.java).apply {
                    action = DayLandscapeWidgetProvider.ACTION_LOG_ACTIVE_PRAYER
                    putExtra(DayLandscapeWidgetProvider.EXTRA_PRAYER, prayerToLog.apiKey)
                    putExtra(DayLandscapeWidgetProvider.EXTRA_PRAYER_DATE, model.scheduleDate)
                    putExtra(DayLandscapeWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
                }
                val logPi = PendingIntent.getBroadcast(
                    appContext,
                    LOG_PI_OFFSET + appWidgetId,
                    logIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.landscape_log_check_btn, logPi)
            } else {
                views.setViewVisibility(R.id.landscape_stale_pill, View.GONE)
                views.setViewVisibility(R.id.landscape_log_check_btn, View.GONE)
            }

            // Bottom-right: prayer-name-free countdown pill stacked above start–end time range
            if (!bannerInfo.countdownText.isNullOrBlank()) {
                views.setViewVisibility(R.id.landscape_countdown_pill, View.VISIBLE)
                views.setTextViewText(R.id.landscape_countdown_text, bannerInfo.countdownText)
                views.setInt(R.id.landscape_countdown_dot, "setColorFilter", accentRgb)
            } else {
                views.setViewVisibility(R.id.landscape_countdown_pill, View.GONE)
            }

            if (!bannerInfo.periodText.isNullOrBlank()) {
                views.setViewVisibility(R.id.landscape_period_text, View.VISIBLE)
                views.setTextViewText(R.id.landscape_period_text, bannerInfo.periodText)
            } else {
                views.setViewVisibility(R.id.landscape_period_text, View.GONE)
            }

            // Bottom 5-section live progress bar bitmap
            val segDims = DayLandscapeBitmapRenderer.computeSegmentBarDimensions(
                widthDp = widthDp,
                density = density
            )
            val segBitmap = try {
                DayLandscapeBitmapRenderer.renderSegmentProgressBar(
                    segmentProgresses = bannerInfo.segmentProgresses,
                    activeSegmentIndex = bannerInfo.activeSegmentIndex,
                    accentColor = model.frame.palette.accentDot,
                    dims = segDims
                )
            } catch (_: Throwable) {
                null
            }
            if (segBitmap != null) {
                views.setImageViewBitmap(R.id.landscape_segments_bitmap, segBitmap)
            } else {
                views.setImageViewResource(
                    R.id.landscape_segments_bitmap,
                    R.drawable.widget_landscape_preview_segments
                )
            }
        }

        appWidgetManager.updateAppWidget(appWidgetId, views)
        scheduleRefreshAlarm(appContext, model.nextRefreshAtMillis)
        return model.needsNetworkRefresh
    }

    internal fun applyQuickLogButtonImage(
        views: RemoteViews,
        density: Float,
        confirmed: Boolean
    ) {
        val bitmap = try {
            DayLandscapeBitmapRenderer.renderQuickLogSquircleButton(
                density = density,
                confirmed = confirmed
            )
        } catch (_: Throwable) {
            null
        }
        if (bitmap != null) {
            views.setImageViewBitmap(R.id.landscape_log_check_btn, bitmap)
        } else {
            views.setImageViewResource(
                R.id.landscape_log_check_btn,
                if (confirmed) {
                    R.drawable.widget_landscape_check_btn_confirmed
                } else {
                    R.drawable.widget_landscape_check_btn_idle
                }
            )
        }
        views.setInt(R.id.landscape_log_check_btn, "setImageAlpha", 255)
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
