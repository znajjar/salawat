package com.salawat.app.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.REMINDER_PRESET_MINUTES

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderSettingsCard(
    enabled: Boolean,
    minutesBeforeEnd: Int,
    isSaving: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onChangeMinutes: (Int) -> Unit,
    onSendTestNotification: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasNotificationPermission by remember {
        mutableStateOf(PrayerReminderNotifications.hasNotificationPermission(context))
    }
    var canScheduleExact by remember {
        mutableStateOf(PrayerReminderScheduler.canScheduleExactAlarms(context))
    }
    var canPostPromoted by remember {
        mutableStateOf(PrayerReminderNotifications.canPostPromotedNotifications(context))
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }

    var customText by remember(minutesBeforeEnd) { mutableStateOf(minutesBeforeEnd.toString()) }
    var inputError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(minutesBeforeEnd) {
        customText = minutesBeforeEnd.toString()
        inputError = null
    }

    // Re-check permissions whenever returning from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPermission = PrayerReminderNotifications.hasNotificationPermission(context)
                canScheduleExact = PrayerReminderScheduler.canScheduleExactAlarms(context)
                canPostPromoted = PrayerReminderNotifications.canPostPromotedNotifications(context)
                if (hasNotificationPermission) {
                    permissionDeniedOnce = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted && PrayerReminderNotifications.hasNotificationPermission(context)
        if (hasNotificationPermission) {
            permissionDeniedOnce = false
            onToggleEnabled(true)
        } else {
            permissionDeniedOnce = true
            onToggleEnabled(false)
        }
    }

    val parsedCustom = customText.trim().toIntOrNull()
    val customDirty = parsedCustom != null && parsedCustom != minutesBeforeEnd
    val minuteWord = if (minutesBeforeEnd == 1) "minute" else "minutes"

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Prayer Reminders",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Notify before an unlogged prayer time ends.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled && hasNotificationPermission,
                    enabled = !isSaving,
                    onCheckedChange = { wantEnable ->
                        if (!wantEnable) {
                            onToggleEnabled(false)
                            return@Switch
                        }
                        if (PrayerReminderNotifications.hasNotificationPermission(context)) {
                            hasNotificationPermission = true
                            permissionDeniedOnce = false
                            onToggleEnabled(true)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            permissionDeniedOnce = true
                        }
                    }
                )
            }

            if (permissionDeniedOnce || (enabled && !hasNotificationPermission)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Notification permission is turned off for Salawat. Enable notifications in Android Settings to receive prayer reminders.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Open Notification Settings")
                    }
                }
            }

            if (enabled && hasNotificationPermission && !canScheduleExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Reminders are active, but Android may delay alarms slightly to save battery unless exact alarms are allowed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Allow Exact Timing")
                    }
                }
            }

            if (enabled && hasNotificationPermission && !canPostPromoted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Allow Live Updates so active prayer countdowns can appear in the status bar and lock screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            val promoIntent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            try {
                                context.startActivity(promoIntent)
                            } catch (_: ActivityNotFoundException) {
                                val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                context.startActivity(fallback)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Allow Live Updates")
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "Remind me before prayer time ends",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                REMINDER_PRESET_MINUTES.forEach { preset ->
                    FilterChip(
                        selected = minutesBeforeEnd == preset,
                        enabled = !isSaving,
                        onClick = {
                            inputError = null
                            onChangeMinutes(preset)
                        },
                        label = { Text("${preset}m") },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        border = null
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { raw ->
                        customText = raw.filter { it.isDigit() }.take(3)
                        inputError = null
                    },
                    label = { Text("Minutes before end ($MIN_REMINDER_MINUTES–$MAX_REMINDER_MINUTES)") },
                    singleLine = true,
                    enabled = !isSaving,
                    isError = inputError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        val value = customText.trim().toIntOrNull()
                        if (value == null || value !in MIN_REMINDER_MINUTES..MAX_REMINDER_MINUTES) {
                            inputError = "Enter $MIN_REMINDER_MINUTES–$MAX_REMINDER_MINUTES minutes"
                        } else {
                            inputError = null
                            onChangeMinutes(value)
                        }
                    },
                    enabled = !isSaving && customDirty
                ) {
                    Text("Save")
                }
            }

            if (inputError != null) {
                Text(
                    text = inputError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                Text(
                    text = "Alerts fire $minutesBeforeEnd $minuteWord before each unlogged prayer window closes.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (enabled && hasNotificationPermission) {
                FilledTonalButton(
                    onClick = onSendTestNotification,
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Send Test Notification")
                }
            }
        }
    }
}
