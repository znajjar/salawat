package com.salawat.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.salawat.app.auth.isAuthCallbackUrl
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.SpectatorAlertNotifications
import com.salawat.app.ui.SalawatApp
import com.salawat.app.ui.SalawatViewModel
import com.salawat.app.ui.theme.SalawatTheme

class MainActivity : ComponentActivity() {
    private val viewModel: SalawatViewModel by viewModels()

    private val prayerLoggedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != PrayerReminderNotifications.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION) {
                return
            }
            val prayerDate = intent.getStringExtra(PrayerReminderNotifications.EXTRA_OPEN_PRAYER_DATE)
            viewModel.refreshScheduleIfDateMatches(prayerDate)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            val state by viewModel.uiState.collectAsState()
            val darkTheme = state.themeMode.isDark(isSystemInDarkTheme())

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        Color.TRANSPARENT,
                        Color.TRANSPARENT
                    ) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        LIGHT_SCRIM,
                        DARK_SCRIM
                    ) { darkTheme }
                )
                onDispose {}
            }

            SalawatTheme(darkTheme = darkTheme) {
                SalawatApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            prayerLoggedReceiver,
            IntentFilter(PrayerReminderNotifications.ACTION_PRAYER_LOGGED_FROM_NOTIFICATION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(prayerLoggedReceiver)
        } catch (_: IllegalArgumentException) {
            // Receiver was already unregistered
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val incomingUri = intent.data
        if (incomingUri != null && isAuthCallbackUrl(incomingUri.toString())) {
            // Route OAuth2/OIDC callback URIs before invite links and clear intent.data
            // so configuration changes / screen rotation never replay a consumed OAuth code.
            viewModel.handleAuthCallbackUri(incomingUri)
            intent.data = null
        } else if (incomingUri != null) {
            viewModel.handleInviteUri(incomingUri)
            intent.data = null
        }

        val dismissNotificationId = intent.getIntExtra(
            PrayerReminderNotifications.EXTRA_DISMISS_NOTIFICATION_ID,
            0
        )
        if (dismissNotificationId > 0) {
            PrayerReminderNotifications.dismiss(this, dismissNotificationId)
            intent.removeExtra(PrayerReminderNotifications.EXTRA_DISMISS_NOTIFICATION_ID)
        }

        val dismissSpectatorNotificationId = intent.getIntExtra(
            SpectatorAlertNotifications.EXTRA_DISMISS_SPECTATOR_NOTIFICATION_ID,
            0
        )
        if (dismissSpectatorNotificationId > 0) {
            SpectatorAlertNotifications.dismiss(this, dismissSpectatorNotificationId)
            intent.removeExtra(SpectatorAlertNotifications.EXTRA_DISMISS_SPECTATOR_NOTIFICATION_ID)
        }

        val openLeaderboardGroupId = intent.getStringExtra(
            SpectatorAlertNotifications.EXTRA_OPEN_LEADERBOARD_GROUP_ID
        )
        if (!openLeaderboardGroupId.isNullOrBlank()) {
            intent.removeExtra(SpectatorAlertNotifications.EXTRA_OPEN_LEADERBOARD_GROUP_ID)
            viewModel.handleSpectatorAlertIntent(openLeaderboardGroupId)
            return
        }

        val openToday = intent.getBooleanExtra(PrayerReminderNotifications.EXTRA_OPEN_TODAY, false)
        val prayerDate = intent.getStringExtra(PrayerReminderNotifications.EXTRA_OPEN_PRAYER_DATE)
        val pickTimePrayer = intent.getStringExtra(PrayerReminderNotifications.EXTRA_PICK_TIME_PRAYER)

        if (openToday || !pickTimePrayer.isNullOrBlank()) {
            viewModel.handleNotificationIntent(
                openToday = openToday,
                prayerDate = prayerDate,
                pickTimePrayerKey = pickTimePrayer
            )
        }
    }

    companion object {
        private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
