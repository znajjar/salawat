package com.salawat.app

import android.content.Intent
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
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.ui.SalawatApp
import com.salawat.app.ui.SalawatViewModel
import com.salawat.app.ui.theme.SalawatTheme

class MainActivity : ComponentActivity() {
    private val viewModel: SalawatViewModel by viewModels()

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        viewModel.handleInviteUri(intent.data)
        val openToday = intent.getBooleanExtra(PrayerReminderNotifications.EXTRA_OPEN_TODAY, false)
        val openGroupId = intent.getStringExtra(PrayerReminderNotifications.EXTRA_OPEN_GROUP_ID)
        if (openToday || !openGroupId.isNullOrBlank()) {
            viewModel.handleNotificationIntent(openGroupId, openToday)
        }
    }

    companion object {
        private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
