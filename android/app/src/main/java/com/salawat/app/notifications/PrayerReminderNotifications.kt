package com.salawat.app.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.data.PrayerName
import com.salawat.app.util.formatEpochMillisTime
import java.time.ZoneId

object PrayerReminderNotifications {
    const val CHANNEL_ID = "salawat_prayer_reminders"
    const val EXTRA_OPEN_TODAY = "extra_open_today"
    const val EXTRA_OPEN_PRAYER_DATE = "extra_open_prayer_date"
    const val EXTRA_PICK_TIME_PRAYER = "extra_pick_time_prayer"
    const val EXTRA_DISMISS_NOTIFICATION_ID = "extra_dismiss_notification_id"
    const val ACTION_PRAYER_LOGGED_FROM_NOTIFICATION = "com.salawat.app.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION"
    internal const val TEST_NOTIFICATION_ID = 990_099
    private const val LOGGED_CONFIRMATION_TIMEOUT_MS = 8_000L

    // Brand colors matching Theme.kt LightColors (used for notification accent & ProgressStyle segments)
    private const val SALAWAT_TEAL_COLOR = 0xFF0F6B56.toInt()
    private const val SALAWAT_GOLD_COLOR = 0xFFC5932C.toInt()

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Prayer Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Reminds you before an unlogged prayer time window closes."
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return false
        return try {
            NotificationManagerCompat.from(context).canPostPromotedNotifications()
        } catch (_: Exception) {
            false
        }
    }

    fun isNotificationActive(context: Context, notificationId: Int): Boolean {
        if (notificationId <= 0) return false
        return try {
            NotificationManagerCompat.from(context).activeNotifications.any { it.id == notificationId }
        } catch (_: Exception) {
            false
        }
    }

    fun dismiss(context: Context, notificationId: Int) {
        if (notificationId > 0) {
            PrayerReminderScheduler.cancelProgressUpdate(context, notificationId)
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }

    fun dismissForPrayer(context: Context, prayerDate: String, prayer: PrayerName) {
        dismiss(context, stableReminderRequestCode(prayerDate, prayer))
    }

    fun dismissLoggedPrayers(context: Context, prayerDate: String, loggedPrayers: Collection<PrayerName>) {
        if (loggedPrayers.isEmpty()) return
        for (prayer in loggedPrayers) {
            val id = stableReminderRequestCode(prayerDate, prayer)
            PrayerReminderScheduler.cancelProgressUpdate(context, id)
            NotificationManagerCompat.from(context).cancel(id)
        }
    }

    @SuppressLint("MissingPermission")
    fun showPrayerReminder(
        context: Context,
        notificationId: Int,
        prayerDate: String,
        prayer: PrayerName,
        timezone: String,
        title: String,
        body: String,
        silent: Boolean = false,
        windowStartMillis: Long = 0L,
        windowEndMillis: Long = 0L,
        minutesBeforeEnd: Int = DEFAULT_REMINDER_MINUTES,
        nowMillis: Long = System.currentTimeMillis(),
        use24Hour: Boolean = true,
        isProgressUpdate: Boolean = false,
        customTriggerMillis: Long? = null
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val contentIntent = buildOpenTodayPendingIntent(
            context = context,
            requestCode = notificationId,
            prayerDate = prayerDate,
            pickTimePrayer = null,
            dismissNotificationId = notificationId
        )

        val prayedNowIntent = Intent(context, PrayerReminderActionReceiver::class.java).apply {
            action = PrayerReminderActionReceiver.ACTION_PRAYED_NOW
            putExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE, prayerDate)
            putExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY, prayer.apiKey)
            putExtra(PrayerReminderScheduler.EXTRA_TIMEZONE, timezone)
            putExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
            if (windowStartMillis > 0L) {
                putExtra(PrayerReminderScheduler.EXTRA_WINDOW_START_MILLIS, windowStartMillis)
            }
            if (windowEndMillis > 0L) {
                putExtra(PrayerReminderScheduler.EXTRA_WINDOW_END_MILLIS, windowEndMillis)
            }
            putExtra(PrayerReminderScheduler.EXTRA_REMINDER_MINUTES, minutesBeforeEnd)
        }
        val prayedNowPendingIntent = PendingIntent.getBroadcast(
            context,
            prayedNowActionRequestCode(notificationId),
            prayedNowIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val earlierTimePendingIntent = buildOpenTodayPendingIntent(
            context = context,
            requestCode = earlierTimeActionRequestCode(notificationId),
            prayerDate = prayerDate,
            pickTimePrayer = prayer,
            dismissNotificationId = notificationId
        )

        val deletePendingIntent = buildDismissPendingIntent(context, notificationId)

        val progress = computePrayerWindowProgress(
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            nowMillis = nowMillis,
            minutesBeforeEnd = minutesBeforeEnd,
            customTriggerMillis = customTriggerMillis
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
            .setColor(SALAWAT_TEAL_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .setDeleteIntent(deletePendingIntent)
            .addAction(0, "Prayed Now", prayedNowPendingIntent)
            .addAction(0, "Earlier Time", earlierTimePendingIntent)

        if (progress != null && progress.remainingMillis > 0L) {
            applyLiveCountdownAndProgress(
                context = context,
                builder = builder,
                progress = progress,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                timezone = timezone,
                use24Hour = use24Hour
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        if (silent || isProgressUpdate) {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        return true
    }

    @SuppressLint("MissingPermission")
    fun showLoggedConfirmation(
        context: Context,
        notificationId: Int,
        prayerDate: String,
        title: String,
        body: String
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)
        PrayerReminderScheduler.cancelProgressUpdate(context, notificationId)

        val contentIntent = buildOpenTodayPendingIntent(
            context = context,
            requestCode = notificationId,
            prayerDate = prayerDate,
            pickTimePrayer = null,
            dismissNotificationId = notificationId
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
            .setColor(SALAWAT_TEAL_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(LOGGED_CONFIRMATION_TIMEOUT_MS)
            .setContentIntent(contentIntent)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
        return true
    }

    @SuppressLint("MissingPermission")
    fun showTestNotification(
        context: Context,
        minutesBeforeEnd: Int,
        use24Hour: Boolean = true,
        timezone: String = ZoneId.systemDefault().id,
        nowMillis: Long = System.currentTimeMillis(),
        windowStartMillis: Long = 0L,
        windowEndMillis: Long = 0L,
        isProgressUpdate: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val clamped = clampReminderMinutes(minutesBeforeEnd)
        val (resolvedStart, resolvedEnd) = if (windowStartMillis > 0L && windowEndMillis > windowStartMillis) {
            windowStartMillis to windowEndMillis
        } else {
            computeTestReminderWindow(nowMillis = nowMillis, minutesBeforeEnd = clamped)
        }

        val progress = computePrayerWindowProgress(
            windowStartMillis = resolvedStart,
            windowEndMillis = resolvedEnd,
            nowMillis = nowMillis,
            minutesBeforeEnd = clamped
        )
        if (progress == null || progress.remainingMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            dismiss(context, TEST_NOTIFICATION_ID)
            return false
        }

        val zone = try {
            ZoneId.of(timezone)
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
        val endFormatted = formatEpochMillisTime(resolvedEnd, zone, use24Hour)
        val minuteWord = if (clamped == 1) "minute" else "minutes"
        val range = formatPrayerWindowRange(resolvedStart, resolvedEnd, timezone, use24Hour)
        val body = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            "Reminders fire $clamped $minuteWord before each unlogged prayer ends."
        } else {
            "$range · Reminders fire $clamped $minuteWord before each prayer ends."
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TODAY, true)
            putExtra(EXTRA_DISMISS_NOTIFICATION_ID, TEST_NOTIFICATION_ID)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            TEST_NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
            .setColor(SALAWAT_TEAL_COLOR)
            .setContentTitle("Test Reminder · ends at $endFormatted")
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent)
            .setDeleteIntent(buildDismissPendingIntent(context, TEST_NOTIFICATION_ID))

        applyLiveCountdownAndProgress(
            context = context,
            builder = builder,
            progress = progress,
            windowStartMillis = resolvedStart,
            windowEndMillis = resolvedEnd,
            timezone = timezone,
            use24Hour = use24Hour
        )

        if (isProgressUpdate) {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, builder.build())

        val nextDelay = computeNextProgressUpdateDelayMillis(resolvedStart, resolvedEnd, nowMillis)
        if (nextDelay != null) {
            PrayerReminderScheduler.scheduleTestProgressUpdate(
                context = context,
                windowStartMillis = resolvedStart,
                windowEndMillis = resolvedEnd,
                timezone = timezone,
                minutesBeforeEnd = clamped,
                triggerAtMillis = nowMillis + nextDelay
            )
        } else {
            PrayerReminderScheduler.cancelProgressUpdate(context, TEST_NOTIFICATION_ID)
        }
        return true
    }

    internal fun applyLiveCountdownAndProgress(
        context: Context,
        builder: NotificationCompat.Builder,
        progress: PrayerWindowProgress,
        windowStartMillis: Long,
        windowEndMillis: Long,
        timezone: String,
        use24Hour: Boolean
    ) {
        // Native OS countdown chronometer (ticks every second in SystemUI with zero wakeups)
        // + auto-expiration at exact windowEndMillis so expired countdowns never linger.
        builder
            .setWhen(windowEndMillis)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(progress.remainingMillis)

        // AndroidX ProgressStyle renders Notification.ProgressStyle on Android 16+ (API 36+)
        // and automatically falls back to Notification.Builder.setProgress(max, elapsed, false)
        // on Android 8–15 (API 26–35).
        val segments = buildProgressSegments(progress)
        val progressStyle = NotificationCompat.ProgressStyle()
            .setProgressSegments(segments)
            .setProgress(progress.elapsed)
            .setStyledByProgress(true)
        builder.setStyle(progressStyle)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.setSubText(
                formatPrayerWindowRange(windowStartMillis, windowEndMillis, timezone, use24Hour)
            )
            if (canPostPromotedNotifications(context)) {
                builder
                    .setOngoing(true)
                    .setRequestPromotedOngoing(true)
            }
        }
    }

    internal fun buildProgressSegments(
        progress: PrayerWindowProgress
    ): List<NotificationCompat.ProgressStyle.Segment> {
        val zoneStart = progress.reminderZoneStart
        return if (zoneStart in 1 until progress.max) {
            listOf(
                NotificationCompat.ProgressStyle.Segment(zoneStart)
                    .setColor(SALAWAT_TEAL_COLOR),
                NotificationCompat.ProgressStyle.Segment(progress.max - zoneStart)
                    .setColor(SALAWAT_GOLD_COLOR)
            )
        } else {
            listOf(
                NotificationCompat.ProgressStyle.Segment(progress.max)
                    .setColor(SALAWAT_GOLD_COLOR)
            )
        }
    }

    private fun buildDismissPendingIntent(
        context: Context,
        notificationId: Int
    ): PendingIntent {
        val dismissIntent = Intent(context, PrayerReminderActionReceiver::class.java).apply {
            action = PrayerReminderActionReceiver.ACTION_DISMISS_REMINDER
            putExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
        }
        return PendingIntent.getBroadcast(
            context,
            dismissActionRequestCode(notificationId),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildOpenTodayPendingIntent(
        context: Context,
        requestCode: Int,
        prayerDate: String,
        pickTimePrayer: PrayerName?,
        dismissNotificationId: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TODAY, true)
            putExtra(EXTRA_OPEN_PRAYER_DATE, prayerDate)
            putExtra(EXTRA_DISMISS_NOTIFICATION_ID, dismissNotificationId)
            if (pickTimePrayer != null) {
                putExtra(EXTRA_PICK_TIME_PRAYER, pickTimePrayer.apiKey)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
