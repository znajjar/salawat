package com.salawat.app.ui.components

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.widget.PrayerRowWidgetConfigureActivity
import com.salawat.app.widget.PrayerRowWidgetPreview
import com.salawat.app.widget.PrayerRowWidgetProvider
import com.salawat.app.widget.PrayerRowWidgetUpdater
import com.salawat.app.widget.PrayerWidgetStateResolver
import com.salawat.app.widget.WidgetConfigStore
import org.json.JSONObject

@Composable
fun WidgetSettingsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemDark = isSystemInDarkTheme()
    var refreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val widgetIds = remember(refreshTick) { PrayerRowWidgetUpdater.activeWidgetIds(context) }
    val previewConfig = remember(refreshTick, widgetIds.contentHashCode()) {
        val store = WidgetConfigStore(context)
        if (widgetIds.isNotEmpty()) store.load(widgetIds.first()) else store.loadDefault()
    }
    val previewSlots = remember(refreshTick, previewConfig) {
        val sessionStore = SessionStore(context)
        val cachedUpcoming = sessionStore.cachedUpcomingScheduleJson?.let { raw ->
            try {
                UpcomingSchedule.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }
        val resolved = PrayerWidgetStateResolver.resolve(
            upcoming = cachedUpcoming,
            config = previewConfig,
            nowMillis = System.currentTimeMillis(),
            isSignedIn = !sessionStore.authToken.isNullOrBlank()
        )
        if (resolved.slots.size == 5) {
            resolved.slots
        } else {
            PrayerWidgetStateResolver.sampleSlots(previewConfig)
        }
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Home Screen Widget",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Single-row prayer times widget with customizable style, opacity, accent color, and time format. Long-press a placed widget to re-customize anytime.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            colors = if (systemDark) {
                                listOf(Color(0xFF0E1B2A), Color(0xFF1E3A34))
                            } else {
                                listOf(Color(0xFFDDEEE8), Color(0xFFF3E9D2))
                            }
                        )
                    )
                    .padding(10.dp)
            ) {
                PrayerRowWidgetPreview(
                    config = previewConfig,
                    slots = previewSlots,
                    isSystemDark = systemDark
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        val mgr = AppWidgetManager.getInstance(context)
                        val provider = ComponentName(context, PrayerRowWidgetProvider::class.java)
                        if (mgr.isRequestPinAppWidgetSupported) {
                            mgr.requestPinAppWidget(provider, null, null)
                        } else {
                            Toast.makeText(
                                context,
                                "Long-press your home screen → Widgets → Salawat to add it",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Add Widget")
                }

                if (widgetIds.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(context, PrayerRowWidgetConfigureActivity::class.java).apply {
                                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetIds.first())
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Customize")
                    }
                }
            }
        }
    }
}
