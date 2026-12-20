package com.salawat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.TimeFormatMode
import com.salawat.app.data.WorldCities
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsCard
import com.salawat.app.ui.components.AppUpdateSettingsCard
import com.salawat.app.ui.components.LocationEditorFields
import com.salawat.app.ui.components.ReminderSettingsCard
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.ui.components.WidgetSettingsCard
import java.time.ZoneId

@Composable
fun AppSettingsScreen(
    state: SalawatUiState,
    use24Hour: Boolean = true,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onTimeFormatModeChanged: (TimeFormatMode) -> Unit = {},
    onRemindersEnabledChanged: (Boolean) -> Unit,
    onReminderMinutesChanged: (Int) -> Unit,
    onSendTestReminder: () -> Unit,
    onSaveMyLocation: (
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit,
    onCustomizeAvatar: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onOpenAccountManagement: () -> Unit = {},
    onSignOut: () -> Unit
) {
    val userLocation = state.userLocation
    val suggested = remember { WorldCities.suggestForTimezone(ZoneId.systemDefault().id) }

    var myLatText by remember(userLocation) {
        mutableStateOf((userLocation?.latitude ?: suggested.latitude).toString())
    }
    var myLonText by remember(userLocation) {
        mutableStateOf((userLocation?.longitude ?: suggested.longitude).toString())
    }
    var myTzText by remember(userLocation) {
        mutableStateOf(userLocation?.timezone ?: suggested.timezone)
    }
    var myMethod by remember(userLocation) {
        mutableStateOf(userLocation?.calculationMethod ?: suggested.suggestedMethod)
    }
    var myMadhab by remember(userLocation) {
        mutableStateOf(userLocation?.madhab ?: MadhabOption.SHAFI)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        // Personal Prayer Location & Calculation Method
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("My Prayer Location & Times", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (userLocation != null) {
                        "Used for your daily prayer times, reminders, and home screen widgets (${userLocation.timezone})."
                    } else {
                        "Choose your city to calculate accurate daily prayer times and reminders."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LocationEditorFields(
                    latText = myLatText,
                    lonText = myLonText,
                    timezone = myTzText,
                    method = myMethod,
                    madhab = myMadhab,
                    onLatChange = { myLatText = it },
                    onLonChange = { myLonText = it },
                    onTimezoneChange = { myTzText = it },
                    onMethodChange = { myMethod = it },
                    onMadhabChange = { myMadhab = it }
                )

                val myLat = myLatText.trim().replace(',', '.').toDoubleOrNull()
                val myLon = myLonText.trim().replace(',', '.').toDoubleOrNull()
                Button(
                    onClick = {
                        if (myLat != null && myLon != null && myTzText.isNotBlank()) {
                            onSaveMyLocation(myLat, myLon, myTzText.trim(), myMethod, myMadhab)
                        }
                    },
                    enabled = !state.savingLocation && !state.isLoading &&
                        myLat != null && myLon != null && myTzText.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (state.savingLocation) "Saving..." else "Save My Location")
                }
            }
        }

        ReminderSettingsCard(
            enabled = state.remindersEnabled,
            minutesBeforeEnd = state.reminderMinutesBeforeEnd,
            isSaving = state.savingReminders,
            onToggleEnabled = onRemindersEnabledChanged,
            onChangeMinutes = onReminderMinutesChanged,
            onSendTestNotification = onSendTestReminder
        )

        AppSettingsCard(
            themeMode = state.themeMode,
            onThemeModeChanged = onThemeModeChanged,
            timeFormatMode = state.timeFormatMode,
            onTimeFormatModeChanged = onTimeFormatModeChanged
        )

        WidgetSettingsCard(use24Hour = use24Hour)

        AppUpdateSettingsCard(
            updateState = state.updateState,
            onCheckForUpdates = onCheckForUpdates,
            onOpenUpdateDialog = onOpenUpdateDialog
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                state.currentUser?.let { user ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UserAvatar(
                            displayName = user.displayName,
                            avatarUrl = user.avatarUrl,
                            size = 56.dp,
                            showEditBadge = true,
                            borderColor = MaterialTheme.colorScheme.primary,
                            onClick = onCustomizeAvatar
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(user.displayName, fontWeight = FontWeight.Medium)
                            user.email?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        FilledTonalButton(onClick = onCustomizeAvatar) {
                            Text("Edit Avatar")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                val accountUrl = state.serverConfig?.auth?.endpoints?.accountUrl
                if (!accountUrl.isNullOrBlank()) {
                    FilledTonalButton(
                        onClick = onOpenAccountManagement,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Manage ${state.serverConfig.auth.providerName}")
                    }
                }
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Sign Out")
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}
