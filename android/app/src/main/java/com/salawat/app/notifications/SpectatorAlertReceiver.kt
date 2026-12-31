package com.salawat.app.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import com.salawat.app.data.PrayerName
import com.salawat.app.data.SessionStore
import com.salawat.app.widget.SpectatorAlertCheckWorker
import java.time.ZoneId

class SpectatorAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val notificationId = intent.getIntExtra(
            SpectatorAlertScheduler.EXTRA_NOTIFICATION_ID,
            0
        )

        if (intent.action == ACTION_DISMISS_SPECTATOR_ALERT) {
            if (notificationId > 0) {
                SpectatorAlertScheduler.cancelProgressUpdate(appContext, notificationId)
            }
            return
        }

        val store = SessionStore(appContext)
        val isProgressUpdate = intent.getBooleanExtra(
            SpectatorAlertScheduler.EXTRA_IS_PROGRESS_UPDATE,
            false
        )
        val isTestPreview = intent.getBooleanExtra(
            SpectatorAlertScheduler.EXTRA_IS_TEST_PREVIEW,
            false
        )
        val groupId = intent.getStringExtra(SpectatorAlertScheduler.EXTRA_GROUP_ID) ?: ""
        val groupName = intent.getStringExtra(SpectatorAlertScheduler.EXTRA_GROUP_NAME) ?: "Group"
        val windowStartMillis = intent.getLongExtra(
            SpectatorAlertScheduler.EXTRA_WINDOW_START_MILLIS,
            0L
        )
        val windowEndMillis = intent.getLongExtra(
            SpectatorAlertScheduler.EXTRA_WINDOW_END_MILLIS,
            0L
        )
        val minutesBeforeEnd = intent.getIntExtra(
            SpectatorAlertScheduler.EXTRA_MINUTES_BEFORE_END,
            DEFAULT_REMINDER_MINUTES
        )
        val ishaBedtime = intent.getStringExtra(SpectatorAlertScheduler.EXTRA_ISHA_BEDTIME)
            ?.takeIf { it.isNotBlank() }
        val customTriggerMillis = intent.getLongExtra(
            SpectatorAlertScheduler.EXTRA_TRIGGER_AT_MILLIS,
            0L
        ).takeIf { it > 0L }
        val participantNames = intent.getStringArrayListExtra(
            SpectatorAlertScheduler.EXTRA_PARTICIPANT_NAMES
        )?.toList() ?: emptyList()

        if (isTestPreview) {
            handleTestPreviewUpdate(
                appContext = appContext,
                store = store,
                groupId = groupId,
                groupName = groupName,
                participantNames = participantNames,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                minutesBeforeEnd = minutesBeforeEnd
            )
            return
        }

        val prayerDate = intent.getStringExtra(SpectatorAlertScheduler.EXTRA_PRAYER_DATE) ?: return
        val prayerKey = intent.getStringExtra(SpectatorAlertScheduler.EXTRA_PRAYER_API_KEY) ?: return
        if (groupId.isBlank() || windowEndMillis <= 0L) return

        val token = store.authToken
        if (!store.spectatorAlertsEnabledAny || token.isNullOrBlank()) {
            if (isProgressUpdate && notificationId > 0) {
                SpectatorAlertNotifications.dismiss(appContext, notificationId)
            }
            return
        }

        val prayer = PrayerName.fromApi(prayerKey)
        val nowMillis = System.currentTimeMillis()
        if (windowEndMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            if (isProgressUpdate && notificationId > 0) {
                SpectatorAlertNotifications.dismiss(appContext, notificationId)
            }
            return
        }

        if (isProgressUpdate) {
            handleSilentProgressUpdate(
                appContext = appContext,
                store = store,
                notificationId = notificationId,
                groupId = groupId,
                groupName = groupName,
                prayerDate = prayerDate,
                prayer = prayer,
                participantNames = participantNames,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                minutesBeforeEnd = minutesBeforeEnd,
                ishaBedtime = ishaBedtime,
                customTriggerMillis = customTriggerMillis,
                nowMillis = nowMillis
            )
            return
        }

        val participantIds = intent.getStringArrayListExtra(
            SpectatorAlertScheduler.EXTRA_PARTICIPANT_IDS
        )?.toList() ?: emptyList()
        if (participantIds.isEmpty()) return

        // Delegate the live server verification to an expedited WorkManager job with
        // NetworkType.CONNECTED so Android 15+ background network restrictions never block sockets.
        SpectatorAlertCheckWorker.enqueue(
            context = appContext,
            notificationId = notificationId,
            groupId = groupId,
            groupName = groupName,
            prayerDate = prayerDate,
            prayer = prayer,
            participantIds = participantIds,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            minutesBeforeEnd = minutesBeforeEnd,
            ishaBedtime = ishaBedtime,
            triggerAtMillis = customTriggerMillis ?: 0L
        )
    }

    private fun handleSilentProgressUpdate(
        appContext: Context,
        store: SessionStore,
        notificationId: Int,
        groupId: String,
        groupName: String,
        prayerDate: String,
        prayer: PrayerName,
        participantNames: List<String>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        minutesBeforeEnd: Int,
        ishaBedtime: String?,
        customTriggerMillis: Long?,
        nowMillis: Long
    ) {
        if (!PrayerReminderNotifications.isNotificationActive(appContext, notificationId)) {
            SpectatorAlertScheduler.cancelProgressUpdate(appContext, notificationId)
            return
        }

        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        val shown = SpectatorAlertNotifications.showSpectatorAlert(
            context = appContext,
            notificationId = notificationId,
            groupId = groupId,
            groupName = groupName,
            prayer = prayer,
            participantNames = participantNames,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            minutesBeforeEnd = minutesBeforeEnd,
            viewerTimezone = ZoneId.systemDefault().id,
            nowMillis = nowMillis,
            use24Hour = use24Hour,
            isProgressUpdate = true,
            ishaBedtime = ishaBedtime,
            customTriggerMillis = customTriggerMillis
        )

        val nextDelay = if (shown) {
            computeNextProgressUpdateDelayMillis(windowStartMillis, windowEndMillis, nowMillis)
        } else {
            null
        }
        if (nextDelay != null) {
            SpectatorAlertScheduler.scheduleProgressUpdate(
                context = appContext,
                notificationId = notificationId,
                groupId = groupId,
                groupName = groupName,
                prayerDate = prayerDate,
                prayer = prayer,
                participantNames = participantNames,
                windowStartMillis = windowStartMillis,
                windowEndMillis = windowEndMillis,
                minutesBeforeEnd = minutesBeforeEnd,
                triggerAtMillis = nowMillis + nextDelay,
                ishaBedtime = ishaBedtime,
                initialTriggerAtMillis = customTriggerMillis ?: 0L
            )
        } else {
            SpectatorAlertScheduler.cancelProgressUpdate(appContext, notificationId)
        }
    }

    private fun handleTestPreviewUpdate(
        appContext: Context,
        store: SessionStore,
        groupId: String,
        groupName: String,
        participantNames: List<String>,
        windowStartMillis: Long,
        windowEndMillis: Long,
        minutesBeforeEnd: Int
    ) {
        if (!PrayerReminderNotifications.isNotificationActive(appContext, SPECTATOR_TEST_NOTIFICATION_ID)) {
            SpectatorAlertScheduler.cancelProgressUpdate(appContext, SPECTATOR_TEST_NOTIFICATION_ID)
            return
        }
        val nowMillis = System.currentTimeMillis()
        if (windowStartMillis <= 0L || windowEndMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
            SpectatorAlertNotifications.dismiss(appContext, SPECTATOR_TEST_NOTIFICATION_ID)
            return
        }
        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        SpectatorAlertNotifications.showTestSpectatorAlert(
            context = appContext,
            groupId = groupId,
            groupName = groupName,
            sampleParticipantNames = participantNames,
            minutesBeforeEnd = minutesBeforeEnd,
            use24Hour = use24Hour,
            viewerTimezone = ZoneId.systemDefault().id,
            nowMillis = nowMillis,
            windowStartMillis = windowStartMillis,
            windowEndMillis = windowEndMillis,
            isProgressUpdate = true
        )
    }

    companion object {
        const val ACTION_DISMISS_SPECTATOR_ALERT = "com.salawat.app.ACTION_DISMISS_SPECTATOR_ALERT"
    }
}
