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

object PrayerReminderNotifications {
    const val CHANNEL_ID = "salawat_prayer_reminders"
    const val EXTRA_OPEN_GROUP_ID = "extra_open_group_id"
    const val EXTRA_OPEN_TODAY = "extra_open_today"
    const val EXTRA_OPEN_PRAYER_DATE = "extra_open_prayer_date"
    const val EXTRA_PICK_TIME_PRAYER = "extra_pick_time_prayer"
    const val EXTRA_DISMISS_NOTIFICATION_ID = "extra_dismiss_notification_id"
    const val ACTION_PRAYER_LOGGED_FROM_NOTIFICATION = "com.salawat.app.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION"
    private const val TEST_NOTIFICATION_ID = 990_099
    private const val LOGGED_CONFIRMATION_TIMEOUT_MS = 8_000L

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

    fun dismiss(context: Context, notificationId: Int) {
        if (notificationId > 0) {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }

    @SuppressLint("MissingPermission")
    fun showPrayerReminder(
        context: Context,
        notificationId: Int,
        groupId: String,
        prayerDate: String,
        prayer: PrayerName,
        timezone: String,
        title: String,
        body: String,
        silent: Boolean = false
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val contentIntent = buildOpenTodayPendingIntent(
            context = context,
            requestCode = notificationId,
            groupId = groupId,
            prayerDate = prayerDate,
            pickTimePrayer = null,
            dismissNotificationId = notificationId
        )

        val prayedNowIntent = Intent(context, PrayerReminderActionReceiver::class.java).apply {
            action = PrayerReminderActionReceiver.ACTION_PRAYED_NOW
            putExtra(PrayerReminderScheduler.EXTRA_GROUP_ID, groupId)
            putExtra(PrayerReminderScheduler.EXTRA_PRAYER_DATE, prayerDate)
            putExtra(PrayerReminderScheduler.EXTRA_PRAYER_API_KEY, prayer.apiKey)
            putExtra(PrayerReminderScheduler.EXTRA_TIMEZONE, timezone)
            putExtra(PrayerReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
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
            groupId = groupId,
            prayerDate = prayerDate,
            pickTimePrayer = prayer,
            dismissNotificationId = notificationId
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .addAction(0, "Prayed Now", prayedNowPendingIntent)
            .addAction(0, "Earlier Time", earlierTimePendingIntent)

        if (silent) {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        return true
    }

    @SuppressLint("MissingPermission")
    fun showLoggedConfirmation(
        context: Context,
        notificationId: Int,
        groupId: String,
        prayerDate: String,
        title: String,
        body: String
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val contentIntent = buildOpenTodayPendingIntent(
            context = context,
            requestCode = notificationId,
            groupId = groupId,
            prayerDate = prayerDate,
            pickTimePrayer = null,
            dismissNotificationId = notificationId
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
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
    fun showTestNotification(context: Context, minutesBeforeEnd: Int): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureChannel(context)

        val clamped = clampReminderMinutes(minutesBeforeEnd)
        val minuteWord = if (clamped == 1) "minute" else "minutes"
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TODAY, true)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            TEST_NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = "You'll be reminded $clamped $minuteWord before each unlogged prayer ends."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_salawat)
            .setContentTitle("Salawat Reminders Active")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, notification)
        return true
    }

    private fun buildOpenTodayPendingIntent(
        context: Context,
        requestCode: Int,
        groupId: String,
        prayerDate: String,
        pickTimePrayer: PrayerName?,
        dismissNotificationId: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_GROUP_ID, groupId)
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
