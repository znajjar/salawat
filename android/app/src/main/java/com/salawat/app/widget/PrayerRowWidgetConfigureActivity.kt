package com.salawat.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.R
import com.salawat.app.data.SessionStore
import com.salawat.app.data.TimeFormatMode
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.ui.components.rememberSystemIs24Hour
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import com.salawat.app.ui.theme.SalawatTheme
import org.json.JSONObject
import kotlin.math.roundToInt

class PrayerRowWidgetConfigureActivity : ComponentActivity() {
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setResult(Activity.RESULT_CANCELED)
        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val sessionStore = SessionStore(this)
        val configStore = WidgetConfigStore(this)
        val initialConfig = configStore.load(appWidgetId)
        val cachedUpcoming = sessionStore.cachedUpcomingScheduleJson?.let { raw ->
            try {
                UpcomingSchedule.fromJson(JSONObject(raw))
            } catch (_: Exception) {
                null
            }
        }

        setContent {
            val darkTheme = sessionStore.themeMode.isDark(isSystemInDarkTheme())
            SalawatTheme(darkTheme = darkTheme) {
                PrayerRowWidgetConfigureScreen(
                    initialConfig = initialConfig,
                    appTimeFormatMode = sessionStore.timeFormatMode,
                    upcoming = cachedUpcoming,
                    isSignedIn = !sessionStore.authToken.isNullOrBlank(),
                    isPureSpectator = sessionStore.isPureSpectator,
                    onCancel = { finish() },
                    onSave = { updated ->
                        configStore.save(appWidgetId, updated)
                        PrayerRowWidgetUpdater.updateWidget(
                            context = this,
                            appWidgetId = appWidgetId
                        )
                        val resultIntent = Intent().putExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID,
                            appWidgetId
                        )
                        setResult(Activity.RESULT_OK, resultIntent)
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PrayerRowWidgetConfigureScreen(
    initialConfig: PrayerWidgetConfig,
    appTimeFormatMode: TimeFormatMode,
    upcoming: UpcomingSchedule?,
    isSignedIn: Boolean,
    isPureSpectator: Boolean,
    onCancel: () -> Unit,
    onSave: (PrayerWidgetConfig) -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    var config by remember { mutableStateOf(initialConfig) }
    var darkWallpaperPreview by remember { mutableStateOf(true) }
    val systemDark = isSystemInDarkTheme()
    val systemIs24Hour = rememberSystemIs24Hour()
    val appDefaultIs24Hour = appTimeFormatMode.is24Hour(systemIs24Hour)

    val previewSlots = remember(upcoming, config, isSignedIn, isPureSpectator, appDefaultIs24Hour) {
        val resolved = PrayerWidgetStateResolver.resolve(
            upcoming = upcoming,
            config = config,
            nowMillis = System.currentTimeMillis(),
            isSignedIn = isSignedIn,
            defaultIs24Hour = appDefaultIs24Hour,
            isPureSpectator = isPureSpectator
        )
        if (resolved.slots.size == 5) {
            resolved.slots
        } else {
            PrayerWidgetStateResolver.sampleSlots(config, defaultIs24Hour = appDefaultIs24Hour)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Customize Prayer Widget") },
                actions = {
                    TextButton(onClick = { onSave(config) }) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isPureSpectator) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = extended.spectatorBg),
                    border = BorderStroke(1.dp, extended.spectatorBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_spectator),
                                contentDescription = null,
                                tint = extended.spectatorFg,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Spectator Mode Active",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = extended.spectatorFg
                            )
                        }
                        Text(
                            text = "Prayer time widgets display personal prayer schedules for participating members. In Spectator Mode, tapping this widget opens your group's leaderboard. You can enable personal prayer tracking anytime in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.spectatorFg.copy(alpha = 0.9f)
                        )
                    }
                }
            }

            // Live Widget Preview on simulated wallpaper
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Live Preview", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { darkWallpaperPreview = !darkWallpaperPreview }) {
                            Text(if (darkWallpaperPreview) "Light Wallpaper" else "Dark Wallpaper")
                        }
                    }

                    val wallpaperBrush = if (darkWallpaperPreview) {
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF0E1B2A), Color(0xFF1E3A34), Color(0xFF2B2440))
                        )
                    } else {
                        Brush.linearGradient(
                            colors = listOf(Color(0xFFDDEEE8), Color(0xFFF3E9D2), Color(0xFFD6E4F0))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(wallpaperBrush)
                            .padding(horizontal = 14.dp, vertical = 22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        PrayerRowWidgetPreview(
                            config = config,
                            slots = previewSlots,
                            isSystemDark = systemDark
                        )
                    }
                }
            }

            // Style / Theme & Opacity
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Style & Background", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WidgetTheme.entries.forEach { theme ->
                            FilterChip(
                                selected = config.theme == theme,
                                onClick = {
                                    config = config.copy(
                                        theme = theme,
                                        backgroundOpacityPercent = theme.defaultOpacityPercent
                                    )
                                },
                                label = { Text(theme.label) }
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Background Opacity", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = "${config.clampedOpacityPercent}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = config.clampedOpacityPercent.toFloat(),
                            onValueChange = { v ->
                                config = config.copy(backgroundOpacityPercent = v.roundToInt().coerceIn(0, 100))
                            },
                            valueRange = 0f..100f
                        )
                    }

                    Text("Accent Color", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WidgetAccent.entries.forEach { accent ->
                            FilterChip(
                                selected = config.accent == accent,
                                onClick = { config = config.copy(accent = accent) },
                                label = { Text(accent.label) }
                            )
                        }
                    }

                    Text("Corner Style", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        WidgetCornerStyle.entries.forEachIndexed { idx, style ->
                            SegmentedButton(
                                selected = config.cornerStyle == style,
                                onClick = { config = config.copy(cornerStyle = style) },
                                shape = SegmentedButtonDefaults.itemShape(idx, WidgetCornerStyle.entries.size),
                                label = { Text(style.label) }
                            )
                        }
                    }
                }
            }

            // Typography & Format
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Display & Format", style = MaterialTheme.typography.titleMedium)

                    Text("Time Format", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        WidgetTimeFormat.entries.forEachIndexed { idx, fmt ->
                            SegmentedButton(
                                selected = config.timeFormat == fmt,
                                onClick = { config = config.copy(timeFormat = fmt) },
                                shape = SegmentedButtonDefaults.itemShape(idx, WidgetTimeFormat.entries.size),
                                label = {
                                    Text(
                                        text = fmt.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                    val timeFormatHelper = when (config.timeFormat) {
                        WidgetTimeFormat.SYSTEM -> {
                            val currentLabel = if (appDefaultIs24Hour) "24-hour" else "12-hour"
                            if (appTimeFormatMode == TimeFormatMode.SYSTEM) {
                                "Matches your device setting (currently $currentLabel)."
                            } else {
                                "Matches your Salawat app setting (currently $currentLabel)."
                            }
                        }
                        WidgetTimeFormat.H12 -> "Always use 12-hour time (e.g. 5:14a, 3:24p)"
                        WidgetTimeFormat.H24 -> "Always use 24-hour time (e.g. 05:14, 15:24)"
                    }
                    Text(
                        text = timeFormatHelper,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text("Text Size", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        WidgetTextSize.entries.forEachIndexed { idx, size ->
                            SegmentedButton(
                                selected = config.textSize == size,
                                onClick = { config = config.copy(textSize = size) },
                                shape = SegmentedButtonDefaults.itemShape(idx, WidgetTextSize.entries.size),
                                label = { Text(size.label) }
                            )
                        }
                    }

                    ToggleRow(
                        title = "Highlight current / next prayer",
                        subtitle = "Accent pill around the active or upcoming prayer",
                        checked = config.highlightActivePrayer,
                        onCheckedChange = { config = config.copy(highlightActivePrayer = it) }
                    )
                    ToggleRow(
                        title = "Show logged checkmarks (✓)",
                        subtitle = "Mark prayers you have already logged today",
                        checked = config.showLoggedStatus,
                        onCheckedChange = { config = config.copy(showLoggedStatus = it) }
                    )
                    ToggleRow(
                        title = "Compact prayer names",
                        subtitle = "Shorten Dhuhr → Dhr and Maghrib → Mgh for narrow widths",
                        checked = config.compactLabels,
                        onCheckedChange = { config = config.copy(compactLabels = it) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = { onSave(config) },
                    modifier = Modifier.weight(1.4f)
                ) {
                    Text("Save Widget")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun PrayerRowWidgetPreview(
    config: PrayerWidgetConfig,
    slots: List<WidgetPrayerSlot>,
    isSystemDark: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = resolveWidgetPalette(config, isSystemDark)
    val bgColor = Color(palette.backgroundRgb).copy(alpha = palette.backgroundAlpha / 255f)
    val highlightColor = Color(palette.highlightBgRgb).copy(alpha = palette.highlightBgAlpha / 255f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(config.cornerStyle.radiusDp.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        slots.take(5).forEach { slot ->
            val labelColor = when {
                slot.isHighlighted -> Color(palette.highlightLabelColor)
                slot.isLogged && config.showLoggedStatus -> Color(palette.loggedLabelColor)
                else -> Color(palette.secondaryTextColor)
            }
            val timeColor = if (slot.isHighlighted) {
                Color(palette.highlightTimeColor)
            } else {
                Color(palette.primaryTextColor)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (slot.isHighlighted) highlightColor else Color.Transparent)
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = slot.label,
                    color = labelColor,
                    fontSize = config.textSize.labelSp.sp,
                    fontWeight = if (slot.isHighlighted) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = slot.formattedTime,
                    color = timeColor,
                    fontSize = config.textSize.timeSp.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}
