package com.salawat.app.widget

import android.app.NotificationChannel
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Network
import android.os.Build
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.salawat.app.R
import com.salawat.app.auth.TokenManager
import com.salawat.app.data.ApiClient
import com.salawat.app.data.ApiException
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.DEFAULT_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMAINING_MILLIS_TO_NOTIFY
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.SpectatorAlertNotifications
import com.salawat.app.notifications.SpectatorAlertScheduler
import com.salawat.app.notifications.computeNextProgressUpdateDelayMillis
import com.salawat.app.notifications.formatLoggedNotificationBody
import com.salawat.app.notifications.formatLoggedNotificationTitle
import com.salawat.app.notifications.stableReminderRequestCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

private const val BACKGROUND_SYNC_CHANNEL_ID = "salawat_background_sync"
private const val WIDGET_LOG_FG_NOTIFICATION_ID = 992_001
private const val NOTIF_LOG_FG_NOTIFICATION_ID = 992_002
private const val SCHEDULE_SYNC_FG_NOTIFICATION_ID = 992_003
private const val SPECTATOR_CHECK_FG_NOTIFICATION_ID = 992_004
private const val SPECTATOR_SYNC_FG_NOTIFICATION_ID = 992_005

private val DEFAULT_BACKGROUND_RETRY_DELAYS_MS = listOf(350L, 800L)
private val FADE_OUT_ALPHAS = intArrayOf(205, 150, 95, 45, 0)

/**
 * Coordinates cancellation of queued WorkManager jobs cleanly across personal tracking
 * and spectator participant prayer alerts.
 */
object BackgroundWorkCoordinator {
    const val PERSONAL_TRACKING_WORK_TAG = "salawat_personal_tracking_work"
    const val SPECTATOR_ALERT_WORK_TAG = "salawat_spectator_alert_work"

    fun cancelPersonalTrackingWork(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext)
                .cancelAllWorkByTag(PERSONAL_TRACKING_WORK_TAG)
        } catch (_: IllegalStateException) {
            // WorkManager may be uninitialized in isolated unit-test environments
        }
    }

    fun cancelSpectatorAlertWork(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext)
                .cancelAllWorkByTag(SPECTATOR_ALERT_WORK_TAG)
        } catch (_: IllegalStateException) {
            // WorkManager may be uninitialized in isolated unit-test environments
        }
    }
}

/**
 * Pure spectators and signed-out sessions must never execute background schedule fetches,
 * reminder-setting syncs, or quick-log mutations.
 */
internal fun shouldSkipBackgroundWork(
    isPureSpectator: Boolean,
    authToken: String?
): Boolean = isPureSpectator || authToken.isNullOrBlank()

/**
 * Defense-in-depth gate before rescheduling local prayer-end reminders from a background worker.
 */
internal fun shouldRescheduleRemindersAfterBackgroundWork(
    isPureSpectator: Boolean,
    remindersEnabled: Boolean
): Boolean = !isPureSpectator && remindersEnabled

/**
 * Returns true for transient background networking / DNS warm-up failures and gateway/refresh 5xx
 * responses where an immediate short retry is safe on idempotent requests. Never retries HTTP 4xx
 * business/auth errors (such as 400 validation or 401 session expired).
 */
internal fun isRetryableBackgroundFailure(error: Throwable): Boolean = when (error) {
    is CancellationException -> false
    is IOException -> true
    is ApiException -> error.statusCode in 502..504
    else -> false
}

/**
 * Retries transient background network/DNS warm-up failures inside a WorkManager job.
 * On Android 15+, a newly started background worker can occasionally encounter a brief DNS or
 * socket warm-up race before the assigned [Network] settles; short backoff retries recover cleanly.
 */
internal suspend fun <T> executeWithBackgroundRetry(
    maxAttempts: Int = 3,
    delaysMs: List<Long> = DEFAULT_BACKGROUND_RETRY_DELAYS_MS,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    block: suspend () -> T
): T {
    val totalAttempts = maxAttempts.coerceAtLeast(1)
    var lastError: Throwable? = null
    for (attempt in 0 until totalAttempts) {
        try {
            return block()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            lastError = e
            if (attempt + 1 >= totalAttempts || !isRetryableBackgroundFailure(e)) {
                throw e
            }
            val waitMs = delaysMs.getOrElse(attempt) { delaysMs.lastOrNull() ?: 500L }
            if (waitMs > 0L) {
                delayFn(waitMs)
            }
        }
    }
    throw lastError ?: IllegalStateException("Background request failed without exception")
}

/**
 * Resolves `prayedAtIso` for a widget/notification quick-log tap:
 * - When executed promptly (within [immediateThresholdMillis] of the user's tap), returns `null`
 *   so the server records its authoritative `Utc::now()` (matching in-app `Prayed Now` and immune
 *   to minor device clock skew).
 * - When deferred while offline and executed later by WorkManager once connectivity returns,
 *   preserves the exact tap timestamp as an RFC 3339 instant.
 */
internal fun resolveBackgroundPrayedAtIso(
    tappedAtMillis: Long,
    nowMillis: Long,
    immediateThresholdMillis: Long = 15_000L
): String? {
    if (tappedAtMillis <= 0L) return null
    val elapsed = nowMillis - tappedAtMillis
    return if (elapsed > immediateThresholdMillis) {
        Instant.ofEpochMilli(tappedAtMillis).toString()
    } else {
        null
    }
}

/**
 * Formats a concise, user-friendly error message for widget/notification quick-log failures.
 */
internal fun formatWidgetLogErrorMessage(prayerLabel: String, error: Throwable): String = when (error) {
    is ApiException -> when (error.statusCode) {
        401 -> "Session expired. Open Salawat to sign in again."
        in 400..499 -> error.message?.takeIf { it.isNotBlank() }
            ?: "Couldn't log $prayerLabel."
        else -> "Couldn't connect to server. Please check your connection and try again."
    }
    is IOException -> "Couldn't connect to server. Please check your connection and try again."
    else -> error.message?.takeIf { it.isNotBlank() }
        ?: "Couldn't log $prayerLabel. Please try again."
}

private fun createBackgroundSyncForegroundInfo(
    context: Context,
    notificationId: Int,
    contentText: String
): ForegroundInfo {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    if (manager != null && manager.getNotificationChannel(BACKGROUND_SYNC_CHANNEL_ID) == null) {
        val channel = NotificationChannel(
            BACKGROUND_SYNC_CHANNEL_ID,
            "Widget & Background Sync",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Brief silent status while logging prayers or syncing widgets."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    val notification = NotificationCompat.Builder(context, BACKGROUND_SYNC_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification_salawat)
        .setContentTitle("Salawat")
        .setContentText(contentText)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setSilent(true)
        .setOngoing(true)
        .build()

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ForegroundInfo(
            notificationId,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        )
    } else {
        ForegroundInfo(notificationId, notification)
    }
}

private fun resolveWorkerNetwork(worker: CoroutineWorker): Network? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) worker.network else null

/**
 * Expedited WorkManager worker for the Home Screen Horizon Widget's quick-log ("Prayed Now")
 * check mark button.
 *
 * Delegating network execution from [DayLandscapeWidgetProvider] (`BroadcastReceiver`) to an
 * OS-managed WorkManager job with [NetworkType.CONNECTED] ensures Android 15+ background network
 * restrictions do not block sockets/DNS when Salawat has no active foreground Activity.
 */
class WidgetPrayerLogWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createBackgroundSyncForegroundInfo(
            context = applicationContext,
            notificationId = WIDGET_LOG_FG_NOTIFICATION_ID,
            contentText = "Logging prayer..."
        )

    override suspend fun doWork(): Result {
        val prayerKey = inputData.getString(KEY_PRAYER)?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val prayerDate = inputData.getString(KEY_PRAYER_DATE)?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val requestedWidgetId = inputData.getInt(KEY_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val tappedAtMillis = inputData.getLong(KEY_TAPPED_AT_MS, 0L)
        val prayer = PrayerName.fromApi(prayerKey)

        val appContext = applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = token)) {
            DayLandscapeWidgetUpdater.updateAll(appContext)
            if (store.isPureSpectator) {
                PrayerRowWidgetUpdater.updateAll(appContext)
                return Result.success()
            }
            return Result.failure()
        }
        val activeToken = token ?: return Result.failure()

        val manager = AppWidgetManager.getInstance(appContext)
        val activeIds = DayLandscapeWidgetUpdater.activeWidgetIds(appContext)
        val targetIds = when {
            activeIds.isNotEmpty() -> activeIds
            requestedWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID -> intArrayOf(requestedWidgetId)
            else -> intArrayOf()
        }

        return try {
            val workerHttpClient = ApiClient.clientForNetwork(resolveWorkerNetwork(this))
            val api = ApiClient(
                tokenManager = TokenManager.getInstance(appContext),
                httpClient = workerHttpClient
            )
            val prayedAtIso = resolveBackgroundPrayedAtIso(
                tappedAtMillis = tappedAtMillis,
                nowMillis = System.currentTimeMillis()
            )

            val logged = executeWithBackgroundRetry {
                api.logPrayer(
                    baseUrl = store.serverUrl,
                    token = activeToken,
                    date = prayerDate,
                    prayer = prayer,
                    prayedAtIso = prayedAtIso
                )
            }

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

            coroutineScope {
                // Refresh 7-day cache concurrently while the confirmation fade plays
                val syncJob = async {
                    try {
                        val freshUpcoming = executeWithBackgroundRetry(maxAttempts = 2) {
                            api.getUpcomingSchedule(store.serverUrl, activeToken, days = 7)
                        }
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

                // Brief glowing teal confirmation hold + RemoteViews-safe stepped fade-out (~485ms).
                // Keep countdown pill INVISIBLE (not GONE) during fade so the vertically centered
                // check button does not shift while fading out.
                if (targetIds.isNotEmpty()) {
                    val density = appContext.resources.displayMetrics.density.coerceAtLeast(1f)
                    val loggedViews = RemoteViews(appContext.packageName, R.layout.widget_day_landscape).apply {
                        updatedCompletedCount?.let { count ->
                            setTextViewText(R.id.landscape_progress_text, "$count / 5")
                        }
                        setViewVisibility(R.id.landscape_countdown_pill, View.INVISIBLE)
                        setViewVisibility(R.id.landscape_log_check_btn, View.VISIBLE)
                        DayLandscapeWidgetUpdater.applyQuickLogButtonImage(
                            views = this,
                            density = density,
                            confirmed = true
                        )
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
            }

            if (shouldRescheduleRemindersAfterBackgroundWork(store.isPureSpectator, store.remindersEnabled)) {
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            }

            // Final full widget refresh (sets check button & countdown GONE, keeps X / 5 fresh)
            DayLandscapeWidgetUpdater.updateAll(appContext)
            PrayerRowWidgetUpdater.updateAll(appContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DayLandscapeWidgetUpdater.updateAll(appContext)
            val msg = formatWidgetLogErrorMessage(prayer.label, e)
            withContext(Dispatchers.Main) {
                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
            }
            Result.failure()
        }
    }

    companion object {
        private const val KEY_PRAYER = "prayer"
        private const val KEY_PRAYER_DATE = "prayer_date"
        private const val KEY_WIDGET_ID = "widget_id"
        private const val KEY_TAPPED_AT_MS = "tapped_at_ms"

        fun enqueue(
            context: Context,
            prayerDate: String,
            prayer: PrayerName,
            widgetId: Int,
            tappedAtMillis: Long = System.currentTimeMillis()
        ) {
            val appContext = context.applicationContext
            val store = SessionStore(appContext)
            if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = store.authToken)) {
                return
            }

            val input = Data.Builder()
                .putString(KEY_PRAYER, prayer.apiKey)
                .putString(KEY_PRAYER_DATE, prayerDate)
                .putInt(KEY_WIDGET_ID, widgetId)
                .putLong(KEY_TAPPED_AT_MS, tappedAtMillis)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<WidgetPrayerLogWorker>()
                .setInputData(input)
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .addTag(BackgroundWorkCoordinator.PERSONAL_TRACKING_WORK_TAG)
                .build()

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "widget_log_${prayerDate}_${prayer.apiKey}",
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}

/**
 * Expedited WorkManager worker for the prayer reminder notification's "Prayed Now" action button.
 * Avoids Android 15+ background network blocks inside [com.salawat.app.notifications.PrayerReminderActionReceiver].
 */
class NotificationPrayerLogWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createBackgroundSyncForegroundInfo(
            context = applicationContext,
            notificationId = NOTIF_LOG_FG_NOTIFICATION_ID,
            contentText = "Logging prayer..."
        )

    override suspend fun doWork(): Result {
        val prayerDate = inputData.getString(KEY_PRAYER_DATE)?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val prayerKey = inputData.getString(KEY_PRAYER)?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val timezone = inputData.getString(KEY_TIMEZONE)?.takeIf { it.isNotBlank() } ?: "UTC"
        val notificationId = inputData.getInt(KEY_NOTIFICATION_ID, 1001)
        val tappedAtMillis = inputData.getLong(KEY_TAPPED_AT_MS, 0L)
        val prayer = PrayerName.fromApi(prayerKey)

        val appContext = applicationContext
        PrayerReminderScheduler.cancelProgressUpdate(appContext, notificationId)
        val store = SessionStore(appContext)
        val token = store.authToken
        if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = token)) {
            PrayerReminderNotifications.dismiss(appContext, notificationId)
            return if (store.isPureSpectator) Result.success() else Result.failure()
        }
        val activeToken = token ?: return Result.failure()

        return try {
            val workerHttpClient = ApiClient.clientForNetwork(resolveWorkerNetwork(this))
            val api = ApiClient(
                tokenManager = TokenManager.getInstance(appContext),
                httpClient = workerHttpClient
            )
            val prayedAtIso = resolveBackgroundPrayedAtIso(
                tappedAtMillis = tappedAtMillis,
                nowMillis = System.currentTimeMillis()
            )

            val logged = executeWithBackgroundRetry {
                api.logPrayer(
                    baseUrl = store.serverUrl,
                    token = activeToken,
                    date = prayerDate,
                    prayer = prayer,
                    prayedAtIso = prayedAtIso
                )
            }

            val title = formatLoggedNotificationTitle(prayer, logged.isLate)
            val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
            val body = formatLoggedNotificationBody(logged.prayedAt, timezone, use24Hour = use24Hour)
            PrayerReminderNotifications.showLoggedConfirmation(
                context = appContext,
                notificationId = notificationId,
                prayerDate = prayerDate,
                title = title,
                body = body
            )

            // Patch local cache immediately, then refresh full 7-day schedule
            store.cachedUpcomingScheduleJson?.let { raw ->
                try {
                    val currentUpcoming = UpcomingSchedule.fromJson(JSONObject(raw))
                    val patched = DayLandscapeWidgetStateResolver.applyLoggedPrayer(
                        upcoming = currentUpcoming,
                        prayerDate = prayerDate,
                        log = logged.log
                    )
                    store.cachedUpcomingScheduleJson = patched.toJson().toString()
                } catch (_: Exception) {
                    // Best-effort patch
                }
            }

            try {
                val upcoming = executeWithBackgroundRetry(maxAttempts = 2) {
                    api.getUpcomingSchedule(store.serverUrl, activeToken, days = 7)
                }
                store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
            } catch (_: Exception) {
                // Local patched cache already updated
            }

            if (shouldRescheduleRemindersAfterBackgroundWork(store.isPureSpectator, store.remindersEnabled)) {
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            }
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)

            val uiRefreshIntent = Intent(PrayerReminderNotifications.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION).apply {
                setPackage(appContext.packageName)
                putExtra(PrayerReminderNotifications.EXTRA_OPEN_PRAYER_DATE, prayerDate)
            }
            appContext.sendBroadcast(uiRefreshIntent)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorBody = formatWidgetLogErrorMessage(prayer.label, e)
            PrayerReminderNotifications.showPrayerReminder(
                context = appContext,
                notificationId = notificationId,
                prayerDate = prayerDate,
                prayer = prayer,
                timezone = timezone,
                title = "Couldn't log ${prayer.label}",
                body = errorBody,
                silent = true
            )
            Result.failure()
        }
    }

    companion object {
        private const val KEY_PRAYER_DATE = "prayer_date"
        private const val KEY_PRAYER = "prayer"
        private const val KEY_TIMEZONE = "timezone"
        private const val KEY_NOTIFICATION_ID = "notification_id"
        private const val KEY_TAPPED_AT_MS = "tapped_at_ms"

        fun enqueue(
            context: Context,
            prayerDate: String,
            prayer: PrayerName,
            timezone: String,
            notificationId: Int,
            tappedAtMillis: Long = System.currentTimeMillis()
        ) {
            val appContext = context.applicationContext
            val store = SessionStore(appContext)
            if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = store.authToken)) {
                PrayerReminderNotifications.dismiss(appContext, notificationId)
                return
            }

            val input = Data.Builder()
                .putString(KEY_PRAYER_DATE, prayerDate)
                .putString(KEY_PRAYER, prayer.apiKey)
                .putString(KEY_TIMEZONE, timezone)
                .putInt(KEY_NOTIFICATION_ID, notificationId)
                .putLong(KEY_TAPPED_AT_MS, tappedAtMillis)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<NotificationPrayerLogWorker>()
                .setInputData(input)
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .addTag(BackgroundWorkCoordinator.PERSONAL_TRACKING_WORK_TAG)
                .build()

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "notif_log_${prayerDate}_${prayer.apiKey}",
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}

/**
 * Background WorkManager worker for refreshing the 7-day cached prayer schedule (and optionally
 * reminder settings) from widget updates and daily refresh alarms safely under Android 15+
 * background network restrictions.
 */
class WidgetScheduleSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createBackgroundSyncForegroundInfo(
            context = applicationContext,
            notificationId = SCHEDULE_SYNC_FG_NOTIFICATION_ID,
            contentText = "Refreshing prayer schedule..."
        )

    override suspend fun doWork(): Result {
        val appContext = applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = token)) {
            if (store.isPureSpectator) {
                PrayerReminderScheduler.cancelAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
            }
            return Result.success()
        }
        val activeToken = token ?: return Result.success()

        val refreshReminders = inputData.getBoolean(KEY_REFRESH_REMINDERS, false)
        val workerHttpClient = ApiClient.clientForNetwork(resolveWorkerNetwork(this))
        val api = ApiClient(
            tokenManager = TokenManager.getInstance(appContext),
            httpClient = workerHttpClient
        )

        if (refreshReminders && shouldRescheduleRemindersAfterBackgroundWork(store.isPureSpectator, store.remindersEnabled)) {
            try {
                val settings = executeWithBackgroundRetry(maxAttempts = 2) {
                    api.getReminderSettings(store.serverUrl, activeToken)
                }
                store.reminderMinutesBeforeEnd = settings.minutesBeforeEnd
                store.ishaBedtimeEnabled = settings.ishaBedtimeEnabled
                store.ishaBedtime = settings.ishaBedtime
            } catch (_: Exception) {
                // Keep cached reminder settings if temporarily unavailable
            }
        }

        return try {
            val upcoming = executeWithBackgroundRetry {
                api.getUpcomingSchedule(
                    baseUrl = store.serverUrl,
                    token = activeToken,
                    days = 7
                )
            }
            store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
            if (shouldRescheduleRemindersAfterBackgroundWork(store.isPureSpectator, store.remindersEnabled)) {
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            }
            DayLandscapeWidgetUpdater.updateAll(appContext)
            PrayerRowWidgetUpdater.updateAll(appContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isRetryableBackgroundFailure(e) && runAttemptCount < 2) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        private const val KEY_REFRESH_REMINDERS = "refresh_reminders"
        private const val UNIQUE_WORK_NAME = "widget_schedule_sync"

        fun enqueue(
            context: Context,
            refreshReminders: Boolean = false
        ) {
            val appContext = context.applicationContext
            val store = SessionStore(appContext)
            if (shouldSkipBackgroundWork(isPureSpectator = store.isPureSpectator, authToken = store.authToken)) {
                return
            }

            val input = Data.Builder()
                .putBoolean(KEY_REFRESH_REMINDERS, refreshReminders)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<WidgetScheduleSyncWorker>()
                .setInputData(input)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .addTag(BackgroundWorkCoordinator.PERSONAL_TRACKING_WORK_TAG)
                .build()

            val policy = if (refreshReminders) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                policy,
                request
            )
        }
    }
}

/**
 * Expedited WorkManager worker that verifies live with the server which watched participants
 * still haven't logged a prayer before firing a combined spectator alert notification.
 *
 * Delegating network execution from [com.salawat.app.notifications.SpectatorAlertReceiver] to
 * WorkManager with [NetworkType.CONNECTED] ensures Android 15+ background network restrictions
 * do not block sockets/DNS when Salawat has no foreground Activity, and automatically skips
 * stale alerts if the device was offline until the prayer window already ended.
 */
class SpectatorAlertCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createBackgroundSyncForegroundInfo(
            context = applicationContext,
            notificationId = SPECTATOR_CHECK_FG_NOTIFICATION_ID,
            contentText = "Checking participant prayer status..."
        )

    override suspend fun doWork(): Result {
        val groupId = inputData.getString(KEY_GROUP_ID)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val fallbackGroupName = inputData.getString(KEY_GROUP_NAME)?.takeIf { it.isNotBlank() } ?: "Group"
        val prayerDate = inputData.getString(KEY_PRAYER_DATE)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val prayerKey = inputData.getString(KEY_PRAYER)?.takeIf { it.isNotBlank() } ?: return Result.success()
        val participantIds = inputData.getNullableStringArray(KEY_PARTICIPANT_IDS)
            ?.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?: emptyList()
        if (participantIds.isEmpty()) return Result.success()

        val notificationId = inputData.getInt(KEY_NOTIFICATION_ID, 5_010_000)
        val windowStartMillis = inputData.getLong(KEY_WINDOW_START_MILLIS, 0L)
        val windowEndMillis = inputData.getLong(KEY_WINDOW_END_MILLIS, 0L)
        val minutesBeforeEnd = inputData.getInt(KEY_MINUTES_BEFORE_END, DEFAULT_REMINDER_MINUTES)
        val ishaBedtime = inputData.getString(KEY_ISHA_BEDTIME)?.takeIf { it.isNotBlank() }
        val customTriggerMillis = inputData.getLong(KEY_TRIGGER_AT_MILLIS, 0L).takeIf { it > 0L }
        val prayer = PrayerName.fromApi(prayerKey)

        val appContext = applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (!store.spectatorAlertsEnabledAny || token.isNullOrBlank()) {
            return Result.success()
        }

        val nowBeforeCheck = System.currentTimeMillis()
        if (windowEndMillis <= 0L || windowEndMillis - nowBeforeCheck < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            return Result.success()
        }

        return try {
            val workerHttpClient = ApiClient.clientForNetwork(resolveWorkerNetwork(this))
            val api = ApiClient(
                tokenManager = TokenManager.getInstance(appContext),
                httpClient = workerHttpClient
            )
            val check = executeWithBackgroundRetry {
                api.checkSpectatorAlert(
                    baseUrl = store.serverUrl,
                    token = token,
                    groupId = groupId,
                    date = prayerDate,
                    prayer = prayer,
                    participantIds = participantIds
                )
            }

            if (!check.active) {
                SpectatorAlertSyncWorker.enqueue(appContext)
                return Result.success()
            }

            val unloggedNames = check.unloggedParticipants.map { it.displayName }
            if (unloggedNames.isEmpty()) {
                return Result.success()
            }

            val currentNow = System.currentTimeMillis()
            if (windowEndMillis - currentNow < MIN_REMAINING_MILLIS_TO_NOTIFY) {
                return Result.success()
            }

            val groupName = check.groupName?.takeIf { it.isNotBlank() } ?: fallbackGroupName
            val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
            val viewerTz = ZoneId.systemDefault().id

            val shown = SpectatorAlertNotifications.showSpectatorAlert(
                context = appContext,
                notificationId = notificationId,
                groupId = groupId,
                groupName = groupName,
                prayer = prayer,
                participantNames = unloggedNames,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                minutesBeforeEnd = minutesBeforeEnd,
                viewerTimezone = viewerTz,
                nowMillis = currentNow,
                use24Hour = use24Hour,
                isProgressUpdate = false,
                ishaBedtime = ishaBedtime,
                customTriggerMillis = customTriggerMillis
            )

            if (shown && windowStartMillis > 0L && windowEndMillis > windowStartMillis) {
                val nextDelay = computeNextProgressUpdateDelayMillis(
                    windowStartMillis = windowStartMillis,
                    windowEndMillis = windowEndMillis,
                    nowMillis = currentNow
                )
                if (nextDelay != null) {
                    SpectatorAlertScheduler.scheduleProgressUpdate(
                        context = appContext,
                        notificationId = notificationId,
                        groupId = groupId,
                        groupName = groupName,
                        prayerDate = prayerDate,
                        prayer = prayer,
                        participantNames = unloggedNames,
                        windowStartMillis = windowStartMillis,
                        windowEndMillis = windowEndMillis,
                        minutesBeforeEnd = minutesBeforeEnd,
                        triggerAtMillis = currentNow + nextDelay,
                        ishaBedtime = ishaBedtime,
                        initialTriggerAtMillis = customTriggerMillis ?: 0L
                    )
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val remainingAfterErr = windowEndMillis - System.currentTimeMillis()
            if (isRetryableBackgroundFailure(e) && runAttemptCount < 2 && remainingAfterErr > 30_000L) {
                Result.retry()
            } else {
                // Never false-alert a parent if we cannot verify live whether the participant prayed.
                Result.success()
            }
        }
    }

    companion object {
        private const val KEY_NOTIFICATION_ID = "notification_id"
        private const val KEY_GROUP_ID = "group_id"
        private const val KEY_GROUP_NAME = "group_name"
        private const val KEY_PRAYER_DATE = "prayer_date"
        private const val KEY_PRAYER = "prayer"
        private const val KEY_PARTICIPANT_IDS = "participant_ids"
        private const val KEY_WINDOW_START_MILLIS = "window_start_millis"
        private const val KEY_WINDOW_END_MILLIS = "window_end_millis"
        private const val KEY_MINUTES_BEFORE_END = "minutes_before_end"
        private const val KEY_ISHA_BEDTIME = "isha_bedtime"
        private const val KEY_TRIGGER_AT_MILLIS = "trigger_at_millis"

        fun enqueue(
            context: Context,
            notificationId: Int,
            groupId: String,
            groupName: String,
            prayerDate: String,
            prayer: PrayerName,
            participantIds: List<String>,
            windowStartMillis: Long,
            windowEndMillis: Long,
            minutesBeforeEnd: Int,
            ishaBedtime: String? = null,
            triggerAtMillis: Long = 0L
        ) {
            val appContext = context.applicationContext
            val store = SessionStore(appContext)
            if (!store.spectatorAlertsEnabledAny || store.authToken.isNullOrBlank()) {
                return
            }

            val input = Data.Builder()
                .putInt(KEY_NOTIFICATION_ID, notificationId)
                .putString(KEY_GROUP_ID, groupId)
                .putString(KEY_GROUP_NAME, groupName)
                .putString(KEY_PRAYER_DATE, prayerDate)
                .putString(KEY_PRAYER, prayer.apiKey)
                .putStringArray(KEY_PARTICIPANT_IDS, participantIds.toTypedArray())
                .putLong(KEY_WINDOW_START_MILLIS, windowStartMillis)
                .putLong(KEY_WINDOW_END_MILLIS, windowEndMillis)
                .putInt(KEY_MINUTES_BEFORE_END, minutesBeforeEnd)
                .apply {
                    if (!ishaBedtime.isNullOrBlank()) {
                        putString(KEY_ISHA_BEDTIME, ishaBedtime)
                    }
                    if (triggerAtMillis > 0L) {
                        putLong(KEY_TRIGGER_AT_MILLIS, triggerAtMillis)
                    }
                }
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<SpectatorAlertCheckWorker>()
                .setInputData(input)
                .setConstraints(constraints)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .addTag(BackgroundWorkCoordinator.SPECTATOR_ALERT_WORK_TAG)
                .build()

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                "spectator_check_$notificationId",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}

/**
 * Background WorkManager worker that refreshes the 7-day rolling spectator alert schedule
 * (runs on daily midnight refresh and boot for both pure spectators and mixed-role users).
 */
class SpectatorAlertSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createBackgroundSyncForegroundInfo(
            context = applicationContext,
            notificationId = SPECTATOR_SYNC_FG_NOTIFICATION_ID,
            contentText = "Refreshing participant prayer alerts..."
        )

    override suspend fun doWork(): Result {
        val appContext = applicationContext
        val store = SessionStore(appContext)
        val token = store.authToken
        if (token.isNullOrBlank()) {
            SpectatorAlertScheduler.cancelAll(appContext)
            return Result.success()
        }

        val workerHttpClient = ApiClient.clientForNetwork(resolveWorkerNetwork(this))
        val api = ApiClient(
            tokenManager = TokenManager.getInstance(appContext),
            httpClient = workerHttpClient
        )

        return try {
            val settings = executeWithBackgroundRetry(maxAttempts = 2) {
                api.getSpectatorAlertSettings(store.serverUrl, token)
            }
            val anyEnabled = settings.groups.any { it.enabled }
            store.spectatorAlertsEnabledAny = anyEnabled
            if (!anyEnabled) {
                store.cachedUpcomingSpectatorAlertsJson = null
                SpectatorAlertScheduler.cancelAll(appContext)
                return Result.success()
            }

            val upcoming = executeWithBackgroundRetry {
                api.getUpcomingSpectatorAlerts(store.serverUrl, token, days = 7)
            }
            store.cachedUpcomingSpectatorAlertsJson = upcoming.toJson().toString()
            SpectatorAlertScheduler.rescheduleFromCache(appContext)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isRetryableBackgroundFailure(e) && runAttemptCount < 2) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "spectator_alerts_sync"

        fun enqueue(context: Context) {
            val appContext = context.applicationContext
            val store = SessionStore(appContext)
            if (store.authToken.isNullOrBlank()) {
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<SpectatorAlertSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .addTag(BackgroundWorkCoordinator.SPECTATOR_ALERT_WORK_TAG)
                .build()

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
