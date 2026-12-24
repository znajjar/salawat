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
import android.widget.Toast
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.stableReminderRequestCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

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
                DayLandscapeWidgetUpdater.updateAll(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
            } catch (_: Exception) {
                // Keep displaying cached data and live local sky when offline
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleLogActivePrayer(context: Context, intent: Intent) {
        val prayerKey = intent.getStringExtra(EXTRA_PRAYER)?.takeIf { it.isNotBlank() } ?: return
        val prayerDate = intent.getStringExtra(EXTRA_PRAYER_DATE)?.takeIf { it.isNotBlank() } ?: return
        val prayer = PrayerName.fromApi(prayerKey)

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (store.isPureSpectator || token.isNullOrBlank()) {
            DayLandscapeWidgetUpdater.updateAll(appContext)
            return
        }

        val inFlightKey = "$prayerDate|${prayer.apiKey}"
        if (!inFlightLogs.add(inFlightKey)) return

        val requestedWidgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val manager = AppWidgetManager.getInstance(appContext)
                val activeIds = DayLandscapeWidgetUpdater.activeWidgetIds(appContext)
                val targetIds = when {
                    activeIds.isNotEmpty() -> activeIds
                    requestedWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID -> intArrayOf(requestedWidgetId)
                    else -> intArrayOf()
                }

                // 1. Immediate visual press feedback: emerald confirmed check circle
                if (targetIds.isNotEmpty()) {
                    val pressViews = RemoteViews(appContext.packageName, R.layout.widget_day_landscape).apply {
                        setViewVisibility(R.id.landscape_log_check_btn, View.VISIBLE)
                        setImageViewResource(
                            R.id.landscape_log_check_btn,
                            R.drawable.widget_landscape_check_btn_confirmed
                        )
                        setInt(R.id.landscape_log_check_btn, "setImageAlpha", 255)
                    }
                    manager.partiallyUpdateAppWidget(targetIds, pressViews)
                }

                // 2. Log prayer as prayed now via API
                val api = ApiClient(TokenManager.getInstance(appContext))
                val logged = api.logPrayer(
                    baseUrl = store.serverUrl,
                    token = token,
                    date = prayerDate,
                    prayer = prayer,
                    prayedAtIso = null
                )

                // Immediately patch local cache so widget state & count update without waiting
                var updatedCompletedCount: Int? = null
                store.cachedUpcomingScheduleJson?.let { raw ->
                    try {
                        val currentUpcoming = UpcomingSchedule.fromJson(JSONObject(raw))
                        val patched = DayLandscapeWidgetStateResolver.applyLoggedPrayer(
                            upcoming = currentUpcoming,
                            prayerDate = prayerDate,
                            log = logged.log
                        )
                        store.cachedUpcomingScheduleJson = patched.toJson().toString()
                        updatedCompletedCount = patched.days
                            .firstOrNull { it.date == prayerDate }
                            ?.prayers
                            ?.count { it.log != null }
                    } catch (_: Exception) {
                        // Best-effort local patch; network refresh below replaces it
                    }
                }

                // Refresh 7-day cache concurrently while the confirmation fade plays
                val syncJob = async {
                    try {
                        val freshUpcoming = api.getUpcomingSchedule(store.serverUrl, token, days = 7)
                        store.cachedUpcomingScheduleJson = freshUpcoming.toJson().toString()
                    } catch (_: Exception) {
                        // Local patched cache already reflects the logged prayer
                    }
                }

                // Dismiss any active reminder notification & notify in-app UI if running
                PrayerReminderNotifications.dismiss(
                    appContext,
                    stableReminderRequestCode(prayerDate, prayer)
                )
                val uiRefreshIntent = Intent(PrayerReminderNotifications.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION).apply {
                    setPackage(appContext.packageName)
                    putExtra(PrayerReminderNotifications.EXTRA_OPEN_PRAYER_DATE, prayerDate)
                }
                appContext.sendBroadcast(uiRefreshIntent)

                // 3. Brief emerald confirmation hold + RemoteViews-safe stepped fade-out (~485ms)
                if (targetIds.isNotEmpty()) {
                    val loggedViews = RemoteViews(appContext.packageName, R.layout.widget_day_landscape).apply {
                        updatedCompletedCount?.let { count ->
                            setTextViewText(R.id.landscape_progress_text, "$count / 5")
                        }
                        setViewVisibility(R.id.landscape_countdown_pill, View.GONE)
                        setViewVisibility(R.id.landscape_log_check_btn, View.VISIBLE)
                        setImageViewResource(
                            R.id.landscape_log_check_btn,
                            R.drawable.widget_landscape_check_btn_confirmed
                        )
                        setInt(R.id.landscape_log_check_btn, "setImageAlpha", 255)
                    }
                    manager.partiallyUpdateAppWidget(targetIds, loggedViews)
                    delay(160L)

                    for (alpha in FADE_OUT_ALPHAS) {
                        delay(65L)
                        val fadeViews = RemoteViews(appContext.packageName, R.layout.widget_day_landscape).apply {
                            setInt(R.id.landscape_log_check_btn, "setImageAlpha", alpha)
                        }
                        manager.partiallyUpdateAppWidget(targetIds, fadeViews)
                    }
                }

                syncJob.await()
                if (store.remindersEnabled) {
                    PrayerReminderScheduler.rescheduleFromCache(appContext)
                }

                // 4. Final full widget refresh (hides check button GONE, keeps countdown hidden & X / 5 fresh)
                DayLandscapeWidgetUpdater.updateAll(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
            } catch (e: Exception) {
                // Restore unlogged check button on failure and surface a short Toast
                DayLandscapeWidgetUpdater.updateAll(appContext)
                val msg = e.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn't log ${prayer.label}. Please check your connection."
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                }
            } finally {
                inFlightLogs.remove(inFlightKey)
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WIDGET_REFRESH = "com.salawat.app.widget.ACTION_LANDSCAPE_WIDGET_REFRESH"
        const val ACTION_LOG_ACTIVE_PRAYER = "com.salawat.app.widget.ACTION_LOG_ACTIVE_PRAYER"
        const val EXTRA_PRAYER = "extra_prayer"
        const val EXTRA_PRAYER_DATE = "extra_prayer_date"
        const val EXTRA_WIDGET_ID = "extra_widget_id"

        private val FADE_OUT_ALPHAS = intArrayOf(205, 150, 95, 45, 0)
        private val inFlightLogs: MutableSet<String> = ConcurrentHashMap.newKeySet()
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
                views.setImageViewResource(
                    R.id.landscape_log_check_btn,
                    R.drawable.widget_landscape_check_btn_idle
                )
                views.setInt(R.id.landscape_log_check_btn, "setImageAlpha", 255)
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
