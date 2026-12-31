package com.salawat.app.notifications

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.salawat.app.MainActivity
import com.salawat.app.R
import com.salawat.app.data.PrayerName
import java.time.ZoneId

object SpectatorAlertNotifications {
    const val CHANNEL_ID = "salawat_spectator_alerts"
    const val EXTRA_OPEN_LEADERBOARD_GROUP_ID = "extra_open_leaderboard_group_id"
    const val EXTRA_DISMISS_SPECTATOR_NOTIFICATION_ID = "extra_dismiss_spectator_notification_id"

    private const val SALAWAT_TEAL_COLOR = 0xFF0F6B56.toInt()

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Participant Prayer Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts you when a watched group participant is about to miss a prayer."
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun dismiss(context: Context, notificationId: Int) {
        if (notificationId > 0) {
            SpectatorAlertScheduler.cancelProgressUpdate(context, notificationId)
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }

    @SuppressLint("MissingPermission")
    fun showSpectatorAlert(
        context: Context,
        notificationId: Int,
        groupId: String,
        groupName: String,
        prayer: PrayerName,
        participantNames: List<String>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        minutesBeforeEnd: Int,
        viewerTimezone: String = ZoneId.systemDefault().id,
        nowMillis: Long = System.currentTimeMillis(),
        use24Hour: Boolean = true,
        isProgressUpdate: Boolean = false,
        ishaBedtime: String? = null,
        customTriggerMillis: Long? = null
    ): Boolean {
        if (!PrayerReminderNotifications.hasNotificationPermission(context)) return false
        ensureChannel(context)

        val progress = computePrayerWindowProgress(
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            nowMillis = nowMillis,
            minutesBeforeEnd = minutesBeforeEnd,
            customTriggerMillis = customTriggerMillis
        )
        if (progress != null && progress.remainingMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            dismiss(context, notificationId)
            return false
        }

        val activeIshaBedtime = if (prayer == PrayerName.ISHA) {
            ishaBedtime?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val title = formatSpectatorAlertTitle(participantNames, prayer)
        val body = formatSpectatorAlertBody(
            groupName = groupName,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            viewerTimezone = viewerTimezone,
            use24Hour = use24Hour,
            includeWindowRange = Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA,
            ishaBedtime = activeIshaBedtime
        )

        val contentIntent = buildOpenLeaderboardPendingIntent(
            context = context,
            requestCode = notificationId,
            groupId = groupId,
            dismissNotificationId = notificationId
        )
        val deletePendingIntent = buildDismissPendingIntent(context, notificationId)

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

        if (progress != null && progress.remainingMillis > 0L) {
            PrayerReminderNotifications.applyLiveCountdownAndProgress(
                context = context,
                builder = builder,
                progress = progress,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                timezone = viewerTimezone,
                use24Hour = use24Hour
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }

        if (isProgressUpdate) {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        return true
    }

    @SuppressLint("MissingPermission")
    fun showTestSpectatorAlert(
        context: Context,
        groupId: String,
        groupName: String,
        sampleParticipantNames: List<String>,
        minutesBeforeEnd: Int,
        use24Hour: Boolean = true,
        viewerTimezone: String = ZoneId.systemDefault().id,
        nowMillis: Long = System.currentTimeMillis(),
        windowStartMillis: Long = 0L,
        windowEndMillis: Long = 0L,
        isProgressUpdate: Boolean = false
    ): Boolean {
        if (!PrayerReminderNotifications.hasNotificationPermission(context)) return false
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
            dismiss(context, SPECTATOR_TEST_NOTIFICATION_ID)
            return false
        }

        val names = sampleParticipantNames.map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf("Ahmad") }
        val title = "Test: ${formatSpectatorAlertTitle(names, PrayerName.ASR)}"
        val minuteWord = if (clamped == 1) "minute" else "minutes"
        val range = formatPrayerWindowRange(resolvedStart, resolvedEnd, viewerTimezone, use24Hour)
        val body = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            "$groupName · Alerts fire $clamped $minuteWord before unlogged prayers end."
        } else {
            "$groupName · $range · Alerts fire $clamped $minuteWord before end."
        }

        val contentIntent = buildOpenLeaderboardPendingIntent(
            context = context,
            requestCode = SPECTATOR_TEST_NOTIFICATION_ID,
            groupId = groupId,
            dismissNotificationId = SPECTATOR_TEST_NOTIFICATION_ID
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
            .setDeleteIntent(buildDismissPendingIntent(context, SPECTATOR_TEST_NOTIFICATION_ID))

        PrayerReminderNotifications.applyLiveCountdownAndProgress(
            context = context,
            builder = builder,
            progress = progress,
            windowStartMillis = resolvedStart,
            windowEndMillis = resolvedEnd,
            timezone = viewerTimezone,
            use24Hour = use24Hour
        )

        if (isProgressUpdate) {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(SPECTATOR_TEST_NOTIFICATION_ID, builder.build())

        val nextDelay = computeNextProgressUpdateDelayMillis(resolvedStart, resolvedEnd, nowMillis)
        if (nextDelay != null) {
            SpectatorAlertScheduler.scheduleTestProgressUpdate(
                context = context,
                groupId = groupId,
                groupName = groupName,
                participantNames = names,
                windowStartMillis = resolvedStart,
                windowEndMillis = resolvedEnd,
                minutesBeforeEnd = clamped,
                triggerAtMillis = nowMillis + nextDelay
            )
        } else {
            SpectatorAlertScheduler.cancelProgressUpdate(context, SPECTATOR_TEST_NOTIFICATION_ID)
        }
        return true
    }

    private fun buildDismissPendingIntent(
        context: Context,
        notificationId: Int
    ): PendingIntent {
        val dismissIntent = Intent(context, SpectatorAlertReceiver::class.java).apply {
            action = SpectatorAlertReceiver.ACTION_DISMISS_SPECTATOR_ALERT
            putExtra(SpectatorAlertScheduler.EXTRA_NOTIFICATION_ID, notificationId)
        }
        return PendingIntent.getBroadcast(
            context,
            spectatorDismissActionRequestCode(notificationId),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildOpenLeaderboardPendingIntent(
        context: Context,
        requestCode: Int,
        groupId: String,
        dismissNotificationId: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_LEADERBOARD_GROUP_ID, groupId)
            putExtra(EXTRA_DISMISS_SPECTATOR_NOTIFICATION_ID, dismissNotificationId)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
