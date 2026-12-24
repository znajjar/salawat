package com.salawat.app.ui.components

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.data.SessionStore
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.widget.DayLandscapeWidgetProvider
import com.salawat.app.widget.DayLandscapeWidgetStateResolver
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetConfigureActivity
import com.salawat.app.widget.PrayerRowWidgetPreview
import com.salawat.app.widget.PrayerRowWidgetProvider
import com.salawat.app.widget.PrayerRowWidgetUpdater
import com.salawat.app.widget.PrayerWidgetStateResolver
import com.salawat.app.widget.WidgetConfigStore
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun WidgetSettingsCard(
    use24Hour: Boolean = true,
    modifier: Modifier = Modifier
) {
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

    val rowWidgetIds = remember(refreshTick) { PrayerRowWidgetUpdater.activeWidgetIds(context) }
    val bannerWidgetIds = remember(refreshTick) { DayLandscapeWidgetUpdater.activeWidgetIds(context) }

    val cachedUpcoming = remember(refreshTick) {
        val sessionStore = SessionStore(context)
        sessionStore.cachedUpcomingScheduleJson?.let { raw ->
            try {
                UpcomingSchedule.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }
    }
    val isSignedIn = remember(refreshTick) { !SessionStore(context).authToken.isNullOrBlank() }

    val previewConfig = remember(refreshTick, rowWidgetIds.contentHashCode()) {
        val store = WidgetConfigStore(context)
        if (rowWidgetIds.isNotEmpty()) store.load(rowWidgetIds.first()) else store.loadDefault()
    }
    val previewSlots = remember(refreshTick, previewConfig, cachedUpcoming, isSignedIn, use24Hour) {
        val resolved = PrayerWidgetStateResolver.resolve(
            upcoming = cachedUpcoming,
            config = previewConfig,
            nowMillis = System.currentTimeMillis(),
            isSignedIn = isSignedIn,
            defaultIs24Hour = use24Hour
        )
        if (resolved.slots.size == 5) {
            resolved.slots
        } else {
            PrayerWidgetStateResolver.sampleSlots(previewConfig, defaultIs24Hour = use24Hour)
        }
    }

    val bannerPreview = remember(refreshTick, cachedUpcoming, isSignedIn, use24Hour) {
        val nowMs = System.currentTimeMillis()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = cachedUpcoming,
            nowMillis = nowMs,
            isSignedIn = isSignedIn,
            use24Hour = use24Hour
        )
        val zone = cachedUpcoming?.timezone?.let { tz ->
            try {
                ZoneId.of(tz)
            } catch (_: Exception) {
                ZoneId.systemDefault()
            }
        } ?: ZoneId.systemDefault()
        Triple(Instant.ofEpochMilli(nowMs), zone, model)
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Home Screen Widgets",
                style = MaterialTheme.typography.titleMedium
            )

            // 1. Dynamic Horizon Banner Widget (4x2)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Dynamic Horizon Banner (4×2)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Live time-of-day landscape anchored to your prayer times, with 5-prayer live progress, active countdown, and one-tap prayer logging.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val (nowInstant, previewZone, bannerModel) = bannerPreview
                val todayLocal = LocalDate.now(previewZone)
                val todayIso = todayLocal.format(DateTimeFormatter.ISO_LOCAL_DATE)
                val todayPrayers = cachedUpcoming?.days?.firstOrNull { it.date == todayIso }?.prayers
                    ?: cachedUpcoming?.days?.firstOrNull()?.prayers
                val showPreviewCheck = bannerModel.emptyMessage != null || bannerModel.loggableActivePrayer != null
                DayLandscapeBanner(
                    now = nowInstant,
                    zoneId = previewZone,
                    prayers = todayPrayers,
                    completedCount = if (bannerModel.emptyMessage == null) bannerModel.completedCount else 3,
                    use24Hour = use24Hour,
                    isToday = true,
                    selectedDate = todayLocal,
                    topRightContent = if (showPreviewCheck) {
                        {
                            val squircleShape = RoundedCornerShape(18.dp)
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(54.dp)
                                    .shadow(
                                        elevation = 6.dp,
                                        shape = squircleShape,
                                        ambientColor = Color(0xFF001C16),
                                        spotColor = Color(0xFF001C16)
                                    )
                                    .clip(squircleShape)
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                Color(0xFFB3F6E2),
                                                Color(0xFF96EBD2)
                                            )
                                        )
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.verticalGradient(
                                            0.0f to Color.White.copy(alpha = 0.55f),
                                            0.55f to Color.White.copy(alpha = 0.06f),
                                            1.0f to Color(0xFF00382D).copy(alpha = 0.10f)
                                        ),
                                        shape = squircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Mark current prayer as prayed now",
                                    tint = Color(0xFF00382D),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    } else {
                        null
                    }
                )

                Button(
                    onClick = {
                        val mgr = AppWidgetManager.getInstance(context)
                        val provider = ComponentName(context, DayLandscapeWidgetProvider::class.java)
                        if (mgr.isRequestPinAppWidgetSupported) {
                            mgr.requestPinAppWidget(provider, null, null)
                        } else {
                            Toast.makeText(
                                context,
                                "Long-press your home screen → Widgets → Salawat → Dynamic Horizon Banner",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (bannerWidgetIds.isNotEmpty()) {
                            "Add Another Horizon Widget (${bannerWidgetIds.size} placed)"
                        } else {
                            "Add Horizon Banner Widget"
                        }
                    )
                }
            }

            HorizontalDivider()

            // 2. Single-Row Prayer Times Widget (4x1)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Prayer Times Row (4×1)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Compact single-row prayer times with customizable style, opacity, accent color, and time format. Long-press a placed widget to re-customize anytime.",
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
                        Text("Add Row Widget")
                    }

                    if (rowWidgetIds.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(context, PrayerRowWidgetConfigureActivity::class.java).apply {
                                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, rowWidgetIds.first())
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
}
