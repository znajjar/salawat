package com.salawat.app.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.data.SpectatorAlertGroup
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.REMINDER_PRESET_MINUTES
import com.salawat.app.notifications.formatBedtimeLabel
import com.salawat.app.ui.theme.LocalSalawatExtendedColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpectatorAlertsCard(
    groups: List<SpectatorAlertGroup>,
    use24Hour: Boolean = true,
    isSaving: Boolean,
    onUpdateGroup: (
        groupId: String,
        enabled: Boolean?,
        minutesBeforeEnd: Int?,
        mutedParticipantIds: List<String>?,
        ishaBedtimeEnabled: Boolean?,
        ishaBedtime: String?
    ) -> Unit,
    onSendTestAlert: (groupId: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (groups.isEmpty()) return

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
    var pendingEnableGroupId by remember { mutableStateOf<String?>(null) }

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
        val pendingGroup = pendingEnableGroupId
        pendingEnableGroupId = null
        if (hasNotificationPermission) {
            permissionDeniedOnce = false
            if (pendingGroup != null) {
                onUpdateGroup(pendingGroup, true, null, null, null, null)
            }
        } else {
            permissionDeniedOnce = true
        }
    }

    val enabledGroups = remember(groups) { groups.filter { it.enabled } }
    val anyEnabled = enabledGroups.isNotEmpty()

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Participant Prayer Alerts",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Get notified when a watched participant hasn't logged a prayer before its window ends. Multiple participants sharing a prayer window are combined into one alert.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (permissionDeniedOnce || (anyEnabled && !hasNotificationPermission)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Notification permission is turned off for Salawat. Enable notifications in Android Settings to receive participant prayer alerts.",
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

            if (anyEnabled && hasNotificationPermission && !canScheduleExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Alerts are active, but Android may delay alarms slightly unless exact alarms are allowed.",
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

            if (anyEnabled && hasNotificationPermission && !canPostPromoted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Allow Live Updates so active countdown alerts appear in the status bar and lock screen.",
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

            groups.forEach { group ->
                SpectatorAlertGroupItem(
                    group = group,
                    use24Hour = use24Hour,
                    hasNotificationPermission = hasNotificationPermission,
                    isSaving = isSaving,
                    onToggleEnabled = { wantEnable ->
                        if (!wantEnable) {
                            onUpdateGroup(group.groupId, false, null, null, null, null)
                            return@SpectatorAlertGroupItem
                        }
                        if (PrayerReminderNotifications.hasNotificationPermission(context)) {
                            hasNotificationPermission = true
                            permissionDeniedOnce = false
                            onUpdateGroup(group.groupId, true, null, null, null, null)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            pendingEnableGroupId = group.groupId
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            permissionDeniedOnce = true
                        }
                    },
                    onChangeMinutes = { mins ->
                        onUpdateGroup(group.groupId, null, mins, null, null, null)
                    },
                    onUpdateMutedIds = { mutedIds ->
                        onUpdateGroup(group.groupId, null, null, mutedIds, null, null)
                    },
                    onIshaBedtimeChanged = { bedtimeEnabled, bedtime ->
                        onUpdateGroup(group.groupId, null, null, null, bedtimeEnabled, bedtime)
                    }
                )
            }

            if (anyEnabled && hasNotificationPermission) {
                FilledTonalButton(
                    onClick = { onSendTestAlert(enabledGroups.firstOrNull()?.groupId) },
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Send Test Alert")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpectatorAlertGroupItem(
    group: SpectatorAlertGroup,
    use24Hour: Boolean,
    hasNotificationPermission: Boolean,
    isSaving: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onChangeMinutes: (Int) -> Unit,
    onUpdateMutedIds: (List<String>) -> Unit,
    onIshaBedtimeChanged: (enabled: Boolean?, bedtime: String?) -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    var customText by remember(group.groupId, group.minutesBeforeEnd) {
        mutableStateOf(group.minutesBeforeEnd.toString())
    }
    var inputError by remember(group.groupId) { mutableStateOf<String?>(null) }

    LaunchedEffect(group.minutesBeforeEnd) {
        customText = group.minutesBeforeEnd.toString()
        inputError = null
    }

    val parsedCustom = customText.trim().toIntOrNull()
    val customDirty = parsedCustom != null && parsedCustom != group.minutesBeforeEnd

    val watchedCount = group.participants.count { it.watched }
    val totalCount = group.participants.size
    val participantSummary = when {
        totalCount == 0 -> "No competing participants yet"
        watchedCount == totalCount -> "Watching all $totalCount ${if (totalCount == 1) "participant" else "participants"}"
        watchedCount == 0 -> "All participants muted"
        else -> "Watching $watchedCount of $totalCount participants"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = group.groupName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val bedtimeTag = if (group.ishaBedtimeEnabled) {
                        " · Isha ${formatBedtimeLabel(group.ishaBedtime, use24Hour)}"
                    } else {
                        ""
                    }
                    Text(
                        text = if (group.enabled) {
                            "${group.minutesBeforeEnd} min before end$bedtimeTag · $participantSummary"
                        } else {
                            "Off · $totalCount ${if (totalCount == 1) "participant" else "participants"}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = group.enabled && hasNotificationPermission,
                    enabled = !isSaving,
                    onCheckedChange = onToggleEnabled
                )
            }

            if (group.enabled) {
                HorizontalDivider()

                Text(
                    text = "Alert before prayer window ends",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    REMINDER_PRESET_MINUTES.forEach { preset ->
                        FilterChip(
                            selected = group.minutesBeforeEnd == preset,
                            enabled = !isSaving,
                            onClick = {
                                inputError = null
                                onChangeMinutes(preset)
                            },
                            label = { Text("${preset}m") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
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
                        label = { Text("Minutes ($MIN_REMINDER_MINUTES–$MAX_REMINDER_MINUTES)") },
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
                }

                HorizontalDivider()

                IshaBedtimeSection(
                    bedtimeEnabled = group.ishaBedtimeEnabled,
                    bedtimeHHMM = group.ishaBedtime,
                    minutesBeforeEnd = group.minutesBeforeEnd,
                    use24Hour = use24Hour,
                    isSaving = isSaving,
                    chipContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    alertNoun = "Isha alerts",
                    onToggleEnabled = { nextEnabled -> onIshaBedtimeChanged(nextEnabled, null) },
                    onSelectBedtime = { nextTime -> onIshaBedtimeChanged(null, nextTime) }
                )

                HorizontalDivider()

                Text(
                    text = "Watched Participants",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (group.participants.isEmpty()) {
                    Text(
                        text = "No competing participants in this group yet. New members are watched automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.participants.forEach { participant ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    UserAvatar(
                                        displayName = participant.displayName,
                                        avatarUrl = participant.avatarUrl,
                                        size = 34.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = participant.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (participant.locationConfigured) {
                                                participant.timezone ?: group.groupTimezone
                                            } else {
                                                "Location not set yet"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (participant.locationConfigured) {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            } else {
                                                extended.lateOnContainer
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Switch(
                                    checked = participant.watched,
                                    enabled = !isSaving,
                                    onCheckedChange = { wantWatch ->
                                        val nextMutedIds = group.participants
                                            .filter { item ->
                                                if (item.userId == participant.userId) {
                                                    !wantWatch
                                                } else {
                                                    !item.watched
                                                }
                                            }
                                            .map { it.userId }
                                        onUpdateMutedIds(nextMutedIds)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
