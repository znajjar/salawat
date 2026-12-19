package com.salawat.app.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.salawat.app.data.WorldCities
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsDialog
import com.salawat.app.ui.components.LocationEditorFields
import com.salawat.app.ui.components.UserAvatar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupHubScreen(
    state: SalawatUiState,
    onOpenGroup: (String) -> Unit,
    onJoinInvite: (String) -> Unit,
    onCreateGroup: (
        name: String,
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit,
    onCustomizeAvatar: () -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onSignOut: () -> Unit
) {
    var inviteInput by remember(state.pendingInviteCode) {
        mutableStateOf(state.pendingInviteCode.orEmpty())
    }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UserAvatar(
                    displayName = state.currentUser?.displayName.orEmpty(),
                    avatarUrl = state.currentUser?.avatarUrl,
                    size = 52.dp,
                    showEditBadge = true,
                    borderColor = MaterialTheme.colorScheme.primary,
                    onClick = onCustomizeAvatar
                )
                Column {
                    Text(
                        text = "Salaam, ${state.currentUser?.displayName.orEmpty()}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    state.currentUser?.email?.let { email ->
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { showSettingsDialog = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "App settings")
                }
                TextButton(onClick = onSignOut) {
                    Text("Sign Out")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Join a Group", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = inviteInput,
                    onValueChange = { inviteInput = it },
                    label = { Text("Invite Link or Code") },
                    placeholder = { Text("Paste salawat://..., https://.../join/..., or CODE") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onJoinInvite(inviteInput) },
                    enabled = inviteInput.isNotBlank() && !state.isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Join Group")
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Your Groups", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { showCreateDialog = true }) {
                Text("New Group")
            }
        }

        if (state.groups.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "No groups yet",
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Start a new group to invite your siblings, or paste an invite link above.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            state.groups.forEach { group ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenGroup(group.id) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = group.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${group.memberCount} members • ${group.calculationMethod.label} • ${group.timezone}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = if (group.role == "admin") "Admin" else "Member",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateGroupDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, lat, lon, tz, method, madhab ->
                showCreateDialog = false
                onCreateGroup(name, lat, lon, tz, method, madhab)
            }
        )
    }

    if (showSettingsDialog) {
        AppSettingsDialog(
            themeMode = state.themeMode,
            onThemeModeChanged = onThemeModeChanged,
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onCreate: (String, Double, Double, String, CalculationMethodOption, MadhabOption) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var latText by remember { mutableStateOf(WorldCities.DEFAULT.latitude.toString()) }
    var lonText by remember { mutableStateOf(WorldCities.DEFAULT.longitude.toString()) }
    var tzText by remember { mutableStateOf(WorldCities.DEFAULT.timezone) }
    var method by remember { mutableStateOf(WorldCities.DEFAULT.suggestedMethod) }
    var madhab by remember { mutableStateOf(MadhabOption.SHAFI) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start New Group") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Group Name") },
                    placeholder = { Text("Family Salawat") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Default group location (each participant can set their own city later)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LocationEditorFields(
                    latText = latText,
                    lonText = lonText,
                    timezone = tzText,
                    method = method,
                    madhab = madhab,
                    onLatChange = { latText = it },
                    onLonChange = { lonText = it },
                    onTimezoneChange = { tzText = it },
                    onMethodChange = { method = it },
                    onMadhabChange = { madhab = it }
                )
            }
        },
        confirmButton = {
            val lat = latText.trim().replace(',', '.').toDoubleOrNull()
            val lon = lonText.trim().replace(',', '.').toDoubleOrNull()
            Button(
                onClick = {
                    if (name.isNotBlank() && lat != null && lon != null && tzText.isNotBlank()) {
                        onCreate(name.trim(), lat, lon, tzText.trim(), method, madhab)
                    }
                },
                enabled = name.isNotBlank() && lat != null && lon != null && tzText.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
