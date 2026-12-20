package com.salawat.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.ScoreStep
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.previewPoints
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsCard
import com.salawat.app.ui.components.AppUpdateSettingsCard
import com.salawat.app.ui.components.LocationEditorFields
import com.salawat.app.ui.components.ReminderSettingsCard
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.ui.components.WidgetSettingsCard
import com.salawat.app.util.buildLeaveGroupDialogCopy
import com.salawat.app.util.canKickMember

internal enum class SettingsTab(val label: String) {
    GROUP("Group"),
    ADMIN("Admin"),
    APP("App")
}

internal fun visibleSettingsTabs(isAdmin: Boolean): List<SettingsTab> =
    if (isAdmin) {
        listOf(SettingsTab.GROUP, SettingsTab.ADMIN, SettingsTab.APP)
    } else {
        listOf(SettingsTab.GROUP, SettingsTab.APP)
    }

private enum class CurveKind(val label: String) {
    LINEAR("Linear"),
    EARLY_DROP("Early Drop"),
    LATE_DROP("Late Drop"),
    CUSTOM_POWER("Custom Power"),
    STEPPED("Stepped Tiers"),
    FLAT("Flat")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GroupSettingsScreen(
    state: SalawatUiState,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onRemindersEnabledChanged: (Boolean) -> Unit,
    onReminderMinutesChanged: (Int) -> Unit,
    onSendTestReminder: () -> Unit,
    onGenerateInvite: () -> Unit,
    onSaveMyLocation: (
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit,
    onResetMyLocation: () -> Unit,
    onSaveScoring: (GroupScoringConfig) -> Unit,
    onSaveGroupDetails: (
        name: String,
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit,
    onCustomizeAvatar: () -> Unit,
    onSwitchGroup: () -> Unit,
    onLeaveGroup: () -> Unit,
    onKickMember: (userId: String, displayName: String) -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onSignOut: () -> Unit
) {
    val group = state.activeGroup ?: return
    val context = LocalContext.current

    var editableScoring by remember(group.id, group.scoringConfig) {
        mutableStateOf(group.scoringConfig)
    }
    var selectedPrayer by remember { mutableStateOf(PrayerName.FAJR) }

    // Participant's own prayer location & calculation settings
    var myLatText by remember(group.id, group.myLocation) {
        mutableStateOf(group.myLocation.latitude.toString())
    }
    var myLonText by remember(group.id, group.myLocation) {
        mutableStateOf(group.myLocation.longitude.toString())
    }
    var myTzText by remember(group.id, group.myLocation) {
        mutableStateOf(group.myLocation.timezone)
    }
    var myMethod by remember(group.id, group.myLocation) {
        mutableStateOf(group.myLocation.calculationMethod)
    }
    var myMadhab by remember(group.id, group.myLocation) {
        mutableStateOf(group.myLocation.madhab)
    }

    // Group default location & calculation settings (Admin)
    var groupName by remember(group.id, group.name) { mutableStateOf(group.name) }
    var latText by remember(group.id, group.latitude) { mutableStateOf(group.latitude.toString()) }
    var lonText by remember(group.id, group.longitude) { mutableStateOf(group.longitude.toString()) }
    var tzText by remember(group.id, group.timezone) { mutableStateOf(group.timezone) }
    var method by remember(group.id, group.calculationMethod) { mutableStateOf(group.calculationMethod) }
    var madhab by remember(group.id, group.madhab) { mutableStateOf(group.madhab) }

    val availableTabs = remember(group.isAdmin) { visibleSettingsTabs(group.isAdmin) }
    var selectedTab by remember(group.id, group.isAdmin) { mutableStateOf(SettingsTab.GROUP) }
    val activeTab = if (selectedTab in availableTabs) selectedTab else SettingsTab.GROUP
    val selectedTabIndex = availableTabs.indexOf(activeTab).coerceAtLeast(0)
    var showLeaveConfirmDialog by remember(group.id) { mutableStateOf(false) }
    var kickTarget by remember(group.id) { mutableStateOf<GroupMember?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = group.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        PrimaryTabRow(selectedTabIndex = selectedTabIndex) {
            availableTabs.forEach { tab ->
                Tab(
                    selected = tab == activeTab,
                    onClick = { selectedTab = tab },
                    text = { Text(tab.label) }
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (activeTab) {
                SettingsTab.GROUP -> {
                    // Members list
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Members (${group.members.size})",
                                style = MaterialTheme.typography.titleMedium
                            )
                            group.members.forEach { member ->
                                val isMe = member.userId == state.currentUser?.id
                                val kickable = canKickMember(group, state.currentUser?.id, member)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        UserAvatar(
                                            displayName = member.displayName,
                                            avatarUrl = member.avatarUrl,
                                            size = 40.dp
                                        )
                                        Column {
                                            Text(
                                                text = if (isMe) "${member.displayName} (You)" else member.displayName,
                                                fontWeight = FontWeight.Medium
                                            )
                                            val locLabel = if (member.hasCustomLocation) {
                                                "${member.timezone} (Custom)"
                                            } else {
                                                member.timezone
                                            }
                                            Text(
                                                text = listOfNotNull(member.email, locLabel).joinToString(" • "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (member.role == "admin") "Admin (Competing)" else "Member",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (kickable) {
                                            TextButton(
                                                onClick = { kickTarget = member },
                                                enabled = !state.isLoading,
                                                colors = ButtonDefaults.textButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.error
                                                )
                                            ) {
                                                Text("Kick")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Read-only scoring rules for non-admin members (admins configure them in the Admin tab)
                    if (!group.isAdmin) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text("Scoring Rules", style = MaterialTheme.typography.titleMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    PrayerName.entries.forEach { p ->
                                        FilterChip(
                                            selected = selectedPrayer == p,
                                            onClick = { selectedPrayer = p },
                                            label = { Text(p.label) }
                                        )
                                    }
                                }
                                PrayerScoringSummary(
                                    prayer = selectedPrayer,
                                    rule = editableScoring.ruleFor(selectedPrayer),
                                    latePoints = editableScoring.latePoints
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onSwitchGroup,
                            enabled = !state.isLoading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Switch Group")
                        }
                        OutlinedButton(
                            onClick = { showLeaveConfirmDialog = true },
                            enabled = !state.isLoading,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Leave Group")
                        }
                    }
                }

                SettingsTab.ADMIN -> {
                    // Invite card (Admin)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Invite Siblings", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Create an invite link to add other devices to \"${group.name}\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onGenerateInvite,
                                enabled = !state.isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Generate Invite Link")
                            }

                            state.latestInvite?.let { invite ->
                                HorizontalDivider()
                                Text(
                                    text = "Code: ${invite.code}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Web Link: ${invite.webLink}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "App Deep Link: ${invite.appLink}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            val shareText =
                                                "Join our Salawat group \"${group.name}\"!\n" +
                                                    "Open link: ${invite.webLink}\n" +
                                                    "Or app link: ${invite.appLink}\n" +
                                                    "Invite code: ${invite.code}"
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            }
                                            context.startActivity(Intent.createChooser(intent, "Share Salawat Invite"))
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Share Link")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cb.setPrimaryClip(ClipData.newPlainText("Salawat Invite", invite.appLink))
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Copy Link")
                                    }
                                }
                            }
                        }
                    }

                    // Scoring configuration (Admin)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Scoring Configuration", style = MaterialTheme.typography.titleMedium)

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PrayerName.entries.forEach { p ->
                                    FilterChip(
                                        selected = selectedPrayer == p,
                                        onClick = { selectedPrayer = p },
                                        label = { Text(p.label) }
                                    )
                                }
                            }

                            val currentRule = editableScoring.ruleFor(selectedPrayer)
                            PrayerScoringEditor(
                                prayer = selectedPrayer,
                                rule = currentRule,
                                latePoints = editableScoring.latePoints,
                                onRuleChange = { updatedRule ->
                                    editableScoring = editableScoring.withRule(selectedPrayer, updatedRule)
                                },
                                onLatePointsChange = { newLate ->
                                    editableScoring = editableScoring.copy(latePoints = newLate)
                                }
                            )
                            Button(
                                onClick = { onSaveScoring(editableScoring) },
                                enabled = !state.isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save Scoring Rules")
                            }
                        }
                    }

                    // Group default location & calculation settings (Admin)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Group Default Location & Method", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Used as the default for members who haven't set their own location.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = groupName,
                                onValueChange = { groupName = it },
                                label = { Text("Group Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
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
                            val lat = latText.trim().replace(',', '.').toDoubleOrNull()
                            val lon = lonText.trim().replace(',', '.').toDoubleOrNull()
                            OutlinedButton(
                                onClick = {
                                    if (groupName.isNotBlank() && lat != null && lon != null && tzText.isNotBlank()) {
                                        onSaveGroupDetails(groupName.trim(), lat, lon, tzText.trim(), method, madhab)
                                    }
                                },
                                enabled = !state.isLoading && groupName.isNotBlank() && lat != null && lon != null && tzText.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save Group Defaults")
                            }
                        }
                    }
                }

                SettingsTab.APP -> {
                    // Participant's own prayer location (editable by every member)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("My Prayer Location & Times", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (group.myLocation.usesGroupDefault) {
                                    "Currently using the group default (${group.myLocation.timezone}). Pick your own city if you live elsewhere."
                                } else {
                                    "Using your personal location (${group.myLocation.timezone})."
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (myLat != null && myLon != null && myTzText.isNotBlank()) {
                                            onSaveMyLocation(myLat, myLon, myTzText.trim(), myMethod, myMadhab)
                                        }
                                    },
                                    enabled = !state.isLoading && myLat != null && myLon != null && myTzText.isNotBlank(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Save My Location")
                                }
                                if (!group.myLocation.usesGroupDefault) {
                                    OutlinedButton(
                                        onClick = onResetMyLocation,
                                        enabled = !state.isLoading,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Use Default")
                                    }
                                }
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
                        onThemeModeChanged = onThemeModeChanged
                    )

                    WidgetSettingsCard()

                    AppUpdateSettingsCard(
                        updateState = state.updateState,
                        onCheckForUpdates = onCheckForUpdates,
                        onOpenUpdateDialog = onOpenUpdateDialog
                    )

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onSwitchGroup,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("All Groups")
                                }
                                OutlinedButton(
                                    onClick = onSignOut,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Sign Out")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showLeaveConfirmDialog) {
        val leaveCopy = buildLeaveGroupDialogCopy(group, state.currentUser?.id)
        AlertDialog(
            onDismissRequest = {
                if (!state.isLoading) showLeaveConfirmDialog = false
            },
            title = { Text(leaveCopy.title) },
            text = { Text(leaveCopy.body) },
            confirmButton = {
                Button(
                    onClick = {
                        showLeaveConfirmDialog = false
                        onLeaveGroup()
                    },
                    enabled = !state.isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(leaveCopy.confirmLabel)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showLeaveConfirmDialog = false },
                    enabled = !state.isLoading
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    kickTarget?.let { member ->
        AlertDialog(
            onDismissRequest = {
                if (!state.isLoading) kickTarget = null
            },
            title = { Text("Kick ${member.displayName}?") },
            text = {
                Text(
                    "${member.displayName} will be removed from \"${group.name}\" and its leaderboard. They will need a new invite link to rejoin."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        kickTarget = null
                        onKickMember(member.userId, member.displayName)
                    },
                    enabled = !state.isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Kick Member")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { kickTarget = null },
                    enabled = !state.isLoading
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrayerScoringEditor(
    prayer: PrayerName,
    rule: PrayerScoringRule,
    latePoints: Int,
    onRuleChange: (PrayerScoringRule) -> Unit,
    onLatePointsChange: (Int) -> Unit
) {
    val curveKind = when (val c = rule.curve) {
        is DecayCurve.Linear -> CurveKind.LINEAR
        is DecayCurve.Flat -> CurveKind.FLAT
        is DecayCurve.Stepped -> CurveKind.STEPPED
        is DecayCurve.Power -> when (c.exponent) {
            0.5 -> CurveKind.EARLY_DROP
            2.0 -> CurveKind.LATE_DROP
            else -> CurveKind.CUSTOM_POWER
        }
    }

    var exponentText by remember(prayer, rule.curve) {
        mutableStateOf((rule.curve as? DecayCurve.Power)?.exponent?.toString() ?: "1.5")
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = rule.maxPoints.toString(),
                onValueChange = { v ->
                    v.toIntOrNull()?.let { onRuleChange(rule.copy(maxPoints = it.coerceAtLeast(0))) }
                },
                label = { Text("Max Pts") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = rule.minPoints.toString(),
                onValueChange = { v ->
                    v.toIntOrNull()?.let { onRuleChange(rule.copy(minPoints = it.coerceAtLeast(0))) }
                },
                label = { Text("Min Pts") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = rule.graceMinutes.toString(),
                onValueChange = { v ->
                    v.toIntOrNull()?.let { onRuleChange(rule.copy(graceMinutes = it.coerceAtLeast(0))) }
                },
                label = { Text("Grace (m)") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = latePoints.toString(),
            onValueChange = { v ->
                v.toIntOrNull()?.let { onLatePointsChange(it.coerceAtLeast(0)) }
            },
            label = { Text("Late Points (after window ends, applies to all prayers)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text("Decay Curve for ${prayer.label}", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CurveKind.entries.forEach { kind ->
                FilterChip(
                    selected = curveKind == kind,
                    onClick = {
                        val nextCurve = when (kind) {
                            CurveKind.LINEAR -> DecayCurve.Linear
                            CurveKind.EARLY_DROP -> DecayCurve.Power(0.5)
                            CurveKind.LATE_DROP -> DecayCurve.Power(2.0)
                            CurveKind.CUSTOM_POWER -> DecayCurve.Power(exponentText.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 1.5)
                            CurveKind.STEPPED -> (rule.curve as? DecayCurve.Stepped) ?: DecayCurve.Stepped(
                                listOf(
                                    ScoreStep(15, rule.maxPoints),
                                    ScoreStep(45, (rule.maxPoints + rule.minPoints) / 2),
                                    ScoreStep(90, rule.minPoints)
                                )
                            )
                            CurveKind.FLAT -> DecayCurve.Flat
                        }
                        onRuleChange(rule.copy(curve = nextCurve))
                    },
                    label = { Text(kind.label) }
                )
            }
        }

        if (curveKind == CurveKind.CUSTOM_POWER) {
            OutlinedTextField(
                value = exponentText,
                onValueChange = { v ->
                    exponentText = v
                    v.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 20.0 }?.let { exp ->
                        onRuleChange(rule.copy(curve = DecayCurve.Power(exp)))
                    }
                },
                label = { Text("Power Exponent (<1 drops fast early, >1 stays high longer)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (rule.curve is DecayCurve.Stepped) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Stepped Tiers (within X minutes -> points)", style = MaterialTheme.typography.labelMedium)
                rule.curve.steps.forEachIndexed { idx, step ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = step.withinMinutes.toString(),
                            onValueChange = { v ->
                                v.toIntOrNull()?.let { mins ->
                                    val next = rule.curve.steps.toMutableList()
                                    next[idx] = step.copy(withinMinutes = mins.coerceAtLeast(0))
                                    onRuleChange(rule.copy(curve = DecayCurve.Stepped(next)))
                                }
                            },
                            label = { Text("Within (m)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = step.points.toString(),
                            onValueChange = { v ->
                                v.toIntOrNull()?.let { pts ->
                                    val next = rule.curve.steps.toMutableList()
                                    next[idx] = step.copy(points = pts.coerceAtLeast(0))
                                    onRuleChange(rule.copy(curve = DecayCurve.Stepped(next)))
                                }
                            },
                            label = { Text("Points") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        if (rule.curve.steps.size > 1) {
                            TextButton(onClick = {
                                val next = rule.curve.steps.toMutableList()
                                next.removeAt(idx)
                                onRuleChange(rule.copy(curve = DecayCurve.Stepped(next)))
                            }) {
                                Text("Remove")
                            }
                        }
                    }
                }
                TextButton(onClick = {
                    val lastMins = rule.curve.steps.maxOfOrNull { it.withinMinutes } ?: 0
                    val next = rule.curve.steps + ScoreStep(lastMins + 30, rule.minPoints)
                    onRuleChange(rule.copy(curve = DecayCurve.Stepped(next)))
                }) {
                    Text("+ Add Step")
                }
            }
        }

        // Live preview across a sample 90-minute window
        val sampleWindow = 90
        val checkpoints = listOf(0, rule.graceMinutes, 30, 60, sampleWindow).distinct().sorted()
        val preview = checkpoints.joinToString(" | ") { m ->
            val label = if (m == sampleWindow) "End" else "${m}m"
            "$label: ${previewPoints(rule, sampleWindow, m)}"
        }
        Text(
            text = "Preview (90m window): $preview",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun PrayerScoringSummary(
    prayer: PrayerName,
    rule: PrayerScoringRule,
    latePoints: Int
) {
    val sampleWindow = 90
    val checkpoints = listOf(0, rule.graceMinutes, 30, 60, sampleWindow).distinct().sorted()
    val preview = checkpoints.joinToString(" | ") { m ->
        val label = if (m == sampleWindow) "End" else "${m}m"
        "$label: ${previewPoints(rule, sampleWindow, m)}"
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "${prayer.label}: Max ${rule.maxPoints} pts, Min ${rule.minPoints} pts, Grace ${rule.graceMinutes}m, Late $latePoints pts",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "Preview (90m window): $preview",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
