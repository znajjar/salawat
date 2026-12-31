package com.salawat.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.R
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupRole
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.ScoreStep
import com.salawat.app.data.applyMultiplierPoints
import com.salawat.app.data.formatMultiplierInput
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.data.formatZoneSummary
import com.salawat.app.data.parseMultiplierToPct
import com.salawat.app.data.previewPoints
import com.salawat.app.data.weeklyMultiplierSchedulePct
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.SpectatorAlertsCard
import com.salawat.app.ui.components.TimezonePickerSheet
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import com.salawat.app.util.buildLeaveGroupDialogCopy
import com.salawat.app.util.canChangeMemberRole
import com.salawat.app.util.canKickMember
import com.salawat.app.util.formatGroupRoleLabel
import com.salawat.app.util.nextToggleRole
import com.salawat.app.util.partitionGroupMembers
import com.salawat.app.util.resolveSpectatorAlertGroup

internal enum class GroupSettingsTab(val label: String) {
    GROUP("Group"),
    ADMIN("Admin")
}

internal fun visibleGroupSettingsTabs(isAdmin: Boolean): List<GroupSettingsTab> =
    if (isAdmin) {
        listOf(GroupSettingsTab.GROUP, GroupSettingsTab.ADMIN)
    } else {
        listOf(GroupSettingsTab.GROUP)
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
    use24Hour: Boolean = true,
    onClose: () -> Unit,
    onGenerateInvite: (role: String) -> Unit,
    onSaveScoring: (GroupScoringConfig) -> Unit,
    onSaveGroupDetails: (name: String, timezone: String) -> Unit,
    onLeaveGroup: () -> Unit,
    onKickMember: (userId: String, displayName: String) -> Unit,
    onUpdateMemberRole: (userId: String, role: String, displayName: String) -> Unit = { _, _, _ -> },
    onUpdateSpectatorGroupAlert: (
        groupId: String,
        enabled: Boolean?,
        minutesBeforeEnd: Int?,
        mutedParticipantIds: List<String>?,
        ishaBedtimeEnabled: Boolean?,
        ishaBedtime: String?
    ) -> Unit = { _, _, _, _, _, _ -> },
    onSendTestSpectatorAlert: (String?) -> Unit = {}
) {
    val group = state.activeGroup ?: return
    val context = LocalContext.current
    val extended = LocalSalawatExtendedColors.current

    BackHandler(onBack = onClose)

    var editableScoring by remember(group.id, group.scoringConfig) {
        mutableStateOf(group.scoringConfig)
    }
    var bonusText by remember(group.id, group.scoringConfig) {
        mutableStateOf(group.scoringConfig.dayCompletionBonus.toString())
    }
    var startMultText by remember(group.id, group.scoringConfig) {
        mutableStateOf(formatMultiplierInput(group.scoringConfig.streakMultiplierStartPct))
    }
    var stepMultText by remember(group.id, group.scoringConfig) {
        mutableStateOf(formatMultiplierInput(group.scoringConfig.streakMultiplierStepPct))
    }
    val parsedBonus = bonusText.trim().toIntOrNull()
        ?.takeIf { it in 0..GroupScoringConfig.MAX_DAY_COMPLETION_BONUS }
    val parsedStartPct = parseMultiplierToPct(startMultText)
        ?.takeIf {
            it in GroupScoringConfig.MIN_STREAK_MULTIPLIER_START_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_START_PCT
        }
    val parsedStepPct = parseMultiplierToPct(stepMultText)
        ?.takeIf {
            it in GroupScoringConfig.MIN_STREAK_MULTIPLIER_STEP_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_STEP_PCT
        }
    val streakInputsValid = parsedBonus != null && parsedStartPct != null && parsedStepPct != null
    var selectedPrayer by remember { mutableStateOf(PrayerName.FAJR) }

    // Group metadata (Admin)
    var groupName by remember(group.id, group.name) { mutableStateOf(group.name) }
    var tzText by remember(group.id, group.timezone) { mutableStateOf(group.timezone) }
    var showTimezoneSheet by remember { mutableStateOf(false) }

    val availableTabs = remember(group.isAdmin) { visibleGroupSettingsTabs(group.isAdmin) }
    var selectedTab by remember(group.id, group.isAdmin) { mutableStateOf(GroupSettingsTab.GROUP) }
    val activeTab = if (selectedTab in availableTabs) selectedTab else GroupSettingsTab.GROUP
    val selectedTabIndex = availableTabs.indexOf(activeTab).coerceAtLeast(0)
    var showLeaveConfirmDialog by remember(group.id) { mutableStateOf(false) }
    var kickTarget by remember(group.id) { mutableStateOf<GroupMember?>(null) }
    var roleChangeTarget by remember(group.id) { mutableStateOf<Pair<GroupMember, GroupRole>?>(null) }
    var inviteRole by remember(group.id) { mutableStateOf(GroupRole.MEMBER) }
    var scoringExpandedForSpectator by remember(group.id) { mutableStateOf(false) }
    val partitioned = remember(group.members) { partitionGroupMembers(group.members) }
    val spectatorAlertGroup = remember(group, state.spectatorAlertGroups, partitioned.competing) {
        resolveSpectatorAlertGroup(
            group = group,
            spectatorAlertGroups = state.spectatorAlertGroups,
            competingMembers = partitioned.competing
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0.dp),
            title = {
                Column {
                    Text(
                        text = "Group Settings",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Leaderboard"
                    )
                }
            }
        )

        if (availableTabs.size > 1) {
            PrimaryTabRow(selectedTabIndex = selectedTabIndex) {
                availableTabs.forEach { tab ->
                    Tab(
                        selected = tab == activeTab,
                        onClick = { selectedTab = tab },
                        text = { Text(tab.label) }
                    )
                }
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
                GroupSettingsTab.GROUP -> {
                    // 0. Participant Prayer Alerts (spectators only)
                    if (group.isSpectator && spectatorAlertGroup != null) {
                        SpectatorAlertsCard(
                            group = spectatorAlertGroup,
                            use24Hour = use24Hour,
                            isSaving = state.savingSpectatorAlerts,
                            onUpdateGroup = onUpdateSpectatorGroupAlert,
                            onSendTestAlert = onSendTestSpectatorAlert
                        )
                    }

                    // 1. Competing Members list
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Competing Members (${partitioned.competing.size})",
                                style = MaterialTheme.typography.titleMedium
                            )
                            if (partitioned.competing.isEmpty()) {
                                Text(
                                    text = "No competing members yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                partitioned.competing.forEach { member ->
                                    GroupMemberRosterRow(
                                        member = member,
                                        isMe = member.userId == state.currentUser?.id,
                                        isSpectatorRow = false,
                                        canChangeRole = canChangeMemberRole(group, state.currentUser?.id, member),
                                        canKick = canKickMember(group, state.currentUser?.id, member),
                                        isLoading = state.isLoading,
                                        onRequestRoleChange = { next -> roleChangeTarget = member to next },
                                        onRequestKick = { kickTarget = member }
                                    )
                                }
                            }
                        }
                    }

                    // 2. Spectators list (visible whenever spectators exist or viewer is admin)
                    if (partitioned.spectators.isNotEmpty() || group.isAdmin) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_spectator),
                                        contentDescription = null,
                                        tint = extended.spectatorFg,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Spectators (${partitioned.spectators.size})",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                if (partitioned.spectators.isEmpty()) {
                                    Text(
                                        text = "No spectators yet. Generate a Spectator invite in the Admin tab to let parents or family view prayer progress without competing.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    partitioned.spectators.forEach { member ->
                                        GroupMemberRosterRow(
                                            member = member,
                                            isMe = member.userId == state.currentUser?.id,
                                            isSpectatorRow = true,
                                            canChangeRole = canChangeMemberRole(group, state.currentUser?.id, member),
                                            canKick = canKickMember(group, state.currentUser?.id, member),
                                            isLoading = state.isLoading,
                                            onRequestRoleChange = { next -> roleChangeTarget = member to next },
                                            onRequestKick = { kickTarget = member }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Read-only scoring rules for non-admin members (collapsed behind expandable section for spectators)
                    if (!group.isAdmin) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (group.isSpectator) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { scoringExpandedForSpectator = !scoringExpandedForSpectator }
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "How Group Scoring Works",
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Text(
                                                text = "Tap to view point curves and streak bonuses",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            imageVector = if (scoringExpandedForSpectator) {
                                                Icons.Default.KeyboardArrowUp
                                            } else {
                                                Icons.Default.KeyboardArrowDown
                                            },
                                            contentDescription = if (scoringExpandedForSpectator) "Collapse scoring rules" else "Expand scoring rules",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    Text("Scoring Rules", style = MaterialTheme.typography.titleMedium)
                                }

                                if (!group.isSpectator || scoringExpandedForSpectator) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        PrayerName.entries.forEach { p ->
                                            FilterChip(
                                                selected = selectedPrayer == p,
                                                onClick = { selectedPrayer = p },
                                                label = { Text(p.label) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    containerColor = MaterialTheme.colorScheme.surface
                                                ),
                                                border = null
                                            )
                                        }
                                    }
                                    PrayerScoringSummary(
                                        prayer = selectedPrayer,
                                        rule = editableScoring.ruleFor(selectedPrayer),
                                        latePoints = editableScoring.latePoints
                                    )
                                    HorizontalDivider()
                                    StreakScoringSummary(
                                        dayCompletionBonus = editableScoring.dayCompletionBonus,
                                        startPct = editableScoring.streakMultiplierStartPct,
                                        stepPct = editableScoring.streakMultiplierStepPct
                                    )
                                }
                            }
                        }
                    }

                    FilledTonalButton(
                        onClick = { showLeaveConfirmDialog = true },
                        enabled = !state.isLoading,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (group.isSpectator) "Stop Watching Group" else "Leave Group")
                    }
                }

                GroupSettingsTab.ADMIN -> {
                    // Invite card (Admin)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Invite Family & Friends", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Choose whether the invite adds a competing member or a view-only spectator to \"${group.name}\".",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            val inviteOptions = remember {
                                listOf(
                                    GroupRole.MEMBER to "Competing Member",
                                    GroupRole.SPECTATOR to "Spectator (View-Only)"
                                )
                            }
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                inviteOptions.forEachIndexed { idx, (roleOption, label) ->
                                    SegmentedButton(
                                        selected = inviteRole == roleOption,
                                        onClick = { inviteRole = roleOption },
                                        shape = SegmentedButtonDefaults.itemShape(idx, inviteOptions.size),
                                        label = {
                                            Text(
                                                text = label,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    )
                                }
                            }

                            Text(
                                text = if (inviteRole == GroupRole.SPECTATOR) {
                                    "Spectators can view today's prayers, monthly leaderboard, and prayer log without competing or setting a prayer location."
                                } else {
                                    "Competing members appear on the monthly leaderboard and earn points from their daily prayer logs."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Button(
                                onClick = { onGenerateInvite(inviteRole.apiKey) },
                                enabled = !state.isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (inviteRole == GroupRole.SPECTATOR) {
                                        "Generate Spectator Invite"
                                    } else {
                                        "Generate Member Invite"
                                    }
                                )
                            }

                            state.latestInvite?.let { invite ->
                                HorizontalDivider()
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Code: ${invite.code}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Surface(
                                        color = if (invite.isSpectator) {
                                            extended.spectatorBg
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        },
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (invite.isSpectator) {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_spectator),
                                                    contentDescription = null,
                                                    tint = extended.spectatorFg,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                            Text(
                                                text = if (invite.isSpectator) "Spectator Invite" else "Member Invite",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (invite.isSpectator) {
                                                    extended.spectatorFg
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                }
                                            )
                                        }
                                    }
                                }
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
                                            val shareText = if (invite.isSpectator) {
                                                "Watch our Salawat group \"${group.name}\" as a spectator!\n" +
                                                    "Open link: ${invite.webLink}\n" +
                                                    "Or app link: ${invite.appLink}\n" +
                                                    "Invite code: ${invite.code}"
                                            } else {
                                                "Join our Salawat group \"${group.name}\"!\n" +
                                                    "Open link: ${invite.webLink}\n" +
                                                    "Or app link: ${invite.appLink}\n" +
                                                    "Invite code: ${invite.code}"
                                            }
                                            val chooserTitle = if (invite.isSpectator) {
                                                "Share Spectator Invite"
                                            } else {
                                                "Share Salawat Invite"
                                            }
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            }
                                            context.startActivity(Intent.createChooser(intent, chooserTitle))
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Share Link")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cb.setPrimaryClip(ClipData.newPlainText("Salawat Invite", invite.webLink))
                                            Toast.makeText(context, "Web link copied", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Copy Web Link")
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
                                        label = { Text(p.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = MaterialTheme.colorScheme.surface
                                        ),
                                        border = null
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

                            HorizontalDivider()

                            StreakScoringEditor(
                                bonusText = bonusText,
                                startMultText = startMultText,
                                stepMultText = stepMultText,
                                bonusInvalid = parsedBonus == null,
                                startInvalid = parsedStartPct == null,
                                stepInvalid = parsedStepPct == null,
                                previewBonus = parsedBonus ?: editableScoring.dayCompletionBonus,
                                previewStartPct = parsedStartPct ?: editableScoring.streakMultiplierStartPct,
                                previewStepPct = parsedStepPct ?: editableScoring.streakMultiplierStepPct,
                                onBonusTextChange = { raw ->
                                    bonusText = raw
                                    raw.trim().toIntOrNull()
                                        ?.takeIf { it in 0..GroupScoringConfig.MAX_DAY_COMPLETION_BONUS }
                                        ?.let { valid ->
                                            editableScoring = editableScoring.copy(dayCompletionBonus = valid)
                                        }
                                },
                                onStartMultTextChange = { raw ->
                                    startMultText = raw
                                    parseMultiplierToPct(raw)
                                        ?.takeIf {
                                            it in GroupScoringConfig.MIN_STREAK_MULTIPLIER_START_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_START_PCT
                                        }
                                        ?.let { valid ->
                                            editableScoring = editableScoring.copy(streakMultiplierStartPct = valid)
                                        }
                                },
                                onStepMultTextChange = { raw ->
                                    stepMultText = raw
                                    parseMultiplierToPct(raw)
                                        ?.takeIf {
                                            it in GroupScoringConfig.MIN_STREAK_MULTIPLIER_STEP_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_STEP_PCT
                                        }
                                        ?.let { valid ->
                                            editableScoring = editableScoring.copy(streakMultiplierStepPct = valid)
                                        }
                                }
                            )

                            Button(
                                onClick = {
                                    if (parsedBonus != null && parsedStartPct != null && parsedStepPct != null) {
                                        onSaveScoring(
                                            editableScoring.copy(
                                                dayCompletionBonus = parsedBonus,
                                                streakMultiplierStartPct = parsedStartPct,
                                                streakMultiplierStepPct = parsedStepPct
                                            )
                                        )
                                    }
                                },
                                enabled = !state.isLoading && streakInputsValid,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save Scoring Rules")
                            }
                        }
                    }

                    // Group Name & Leaderboard Timezone (Admin)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("Group Details", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "The group timezone determines monthly leaderboard boundaries. Each member sets their own prayer location in App Settings.",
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
                            Text(
                                text = "Group Timezone (IANA)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { showTimezoneSheet = true },
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatZoneSummary(tzText),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Choose timezone",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    if (groupName.isNotBlank() && tzText.isNotBlank()) {
                                        onSaveGroupDetails(groupName.trim(), tzText.trim())
                                    }
                                },
                                enabled = !state.isLoading && groupName.isNotBlank() && tzText.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save Group Settings")
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (showTimezoneSheet) {
        TimezonePickerSheet(
            currentZoneId = tzText,
            onDismiss = { showTimezoneSheet = false },
            onSelectZone = { picked ->
                tzText = picked
                showTimezoneSheet = false
            }
        )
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

    roleChangeTarget?.let { (member, nextRole) ->
        val toSpectator = nextRole == GroupRole.SPECTATOR
        AlertDialog(
            onDismissRequest = {
                if (!state.isLoading) roleChangeTarget = null
            },
            title = {
                Text(
                    if (toSpectator) {
                        "Move ${member.displayName} to Spectator?"
                    } else {
                        "Promote ${member.displayName} to Member?"
                    }
                )
            },
            text = {
                Text(
                    if (toSpectator) {
                        "${member.displayName} will be removed from the leaderboard and switched to view-only access in \"${group.name}\". Their personal prayer history will be kept intact."
                    } else {
                        "${member.displayName} will appear on the \"${group.name}\" leaderboard and their prayers will count toward monthly group scores."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        roleChangeTarget = null
                        onUpdateMemberRole(member.userId, nextRole.apiKey, member.displayName)
                    },
                    enabled = !state.isLoading
                ) {
                    Text(if (toSpectator) "Move to Spectator" else "Promote to Member")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { roleChangeTarget = null },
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
            title = { Text("Remove ${member.displayName}?") },
            text = {
                Text(
                    if (member.isSpectator) {
                        "${member.displayName} will no longer be able to view \"${group.name}\". They will need a new invite link to watch again."
                    } else {
                        "${member.displayName} will be removed from \"${group.name}\" and its leaderboard. They will need a new invite link to rejoin."
                    }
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
                    Text(if (member.isSpectator) "Remove Spectator" else "Remove Member")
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

@Composable
private fun GroupMemberRosterRow(
    member: GroupMember,
    isMe: Boolean,
    isSpectatorRow: Boolean,
    canChangeRole: Boolean,
    canKick: Boolean,
    isLoading: Boolean,
    onRequestRoleChange: (GroupRole) -> Unit,
    onRequestKick: () -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    var menuExpanded by remember(member.userId, member.role) { mutableStateOf(false) }
    val nextRole = remember(member) { nextToggleRole(member) }
    val showAdminMenu = (canChangeRole && nextRole != null) || canKick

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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isMe) "${member.displayName} (You)" else member.displayName,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = if (isSpectatorRow) {
                    listOfNotNull(
                        member.email?.takeIf { it.isNotBlank() },
                        "Viewing only"
                    )
                } else {
                    listOfNotNull(
                        member.email?.takeIf { it.isNotBlank() },
                        member.timezone?.takeIf { it.isNotBlank() } ?: "Location not set"
                    )
                }
                val subtitle = metaParts.joinToString(" \u2022 ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSpectatorRow) {
                Surface(
                    color = extended.spectatorBg,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "Spectator",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = extended.spectatorFg
                    )
                }
            } else {
                Text(
                    text = formatGroupRoleLabel(member.role, detailedAdmin = true),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (showAdminMenu) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        enabled = !isLoading
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Manage ${member.displayName}"
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (canChangeRole && nextRole != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (nextRole == GroupRole.SPECTATOR) {
                                            "Move to Spectator"
                                        } else {
                                            "Promote to Member"
                                        }
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRequestRoleChange(nextRole)
                                }
                            )
                        }
                        if (canKick) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (member.isSpectator) "Remove Spectator" else "Remove Member",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRequestKick()
                                }
                            )
                        }
                    }
                }
            }
        }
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
                    label = { Text(kind.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    border = null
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

private val STREAK_WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

@Composable
private fun StreakScoringEditor(
    bonusText: String,
    startMultText: String,
    stepMultText: String,
    bonusInvalid: Boolean,
    startInvalid: Boolean,
    stepInvalid: Boolean,
    previewBonus: Int,
    previewStartPct: Int,
    previewStepPct: Int,
    onBonusTextChange: (String) -> Unit,
    onStartMultTextChange: (String) -> Unit,
    onStepMultTextChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Streak & Full-Day Bonus",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Awards a bonus when all 5 prayers are completed on time, plus a daily multiplier that resets every Sunday.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        OutlinedTextField(
            value = bonusText,
            onValueChange = onBonusTextChange,
            label = { Text("Full-Day Bonus") },
            suffix = { Text("pts") },
            isError = bonusInvalid,
            supportingText = if (bonusInvalid) {
                { Text("0–100,000") }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = startMultText,
                onValueChange = onStartMultTextChange,
                label = { Text("Day 2 Mult.") },
                suffix = { Text("×") },
                isError = startInvalid,
                supportingText = if (startInvalid) {
                    { Text("1.0–10.0") }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = stepMultText,
                onValueChange = onStepMultTextChange,
                label = { Text("Daily Step") },
                prefix = { Text("+") },
                suffix = { Text("×") },
                isError = stepInvalid,
                supportingText = if (stepInvalid) {
                    { Text("0.0–5.0") }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }

        WeeklyMultiplierCurvePreview(
            startPct = previewStartPct,
            stepPct = previewStepPct,
            dayCompletionBonus = previewBonus
        )
    }
}

@Composable
private fun StreakScoringSummary(
    dayCompletionBonus: Int,
    startPct: Int,
    stepPct: Int
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Streak & Full-Day Bonus",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Full-Day Bonus: +$dayCompletionBonus pts • Day 2: ${formatMultiplierPct(startPct)} • Step: +${formatMultiplierPct(stepPct)}",
            style = MaterialTheme.typography.bodyMedium
        )
        WeeklyMultiplierCurvePreview(
            startPct = startPct,
            stepPct = stepPct,
            dayCompletionBonus = dayCompletionBonus
        )
    }
}

@Composable
private fun WeeklyMultiplierCurvePreview(
    startPct: Int,
    stepPct: Int,
    dayCompletionBonus: Int
) {
    val schedule = remember(startPct, stepPct) {
        weeklyMultiplierSchedulePct(startPct = startPct, stepPct = stepPct)
    }
    val lineColor = MaterialTheme.colorScheme.primary
    val fillTop = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val fillBottom = MaterialTheme.colorScheme.primary.copy(alpha = 0.02f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val dotHalo = MaterialTheme.colorScheme.surface

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Weekly Multiplier Curve (Sun–Sat)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${formatMultiplierPct(schedule.first())} → ${formatMultiplierPct(schedule.last())}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Compact curve chart
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                val minVal = 100f
                val maxVal = (schedule.maxOrNull() ?: 100).coerceAtLeast(150).toFloat()
                val range = (maxVal - minVal).coerceAtLeast(10f)
                val padX = 14.dp.toPx()
                val padTop = 8.dp.toPx()
                val padBottom = 6.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(1f)

                // Baseline
                drawLine(
                    color = gridColor,
                    start = Offset(padX, size.height - padBottom),
                    end = Offset(size.width - padX, size.height - padBottom),
                    strokeWidth = 1.dp.toPx()
                )

                val points = schedule.mapIndexed { idx, pct ->
                    val x = padX + (usableW * idx / (schedule.size - 1).coerceAtLeast(1))
                    val norm = ((pct - minVal) / range).coerceIn(0f, 1f)
                    val y = padTop + usableH * (1f - norm)
                    Offset(x, y)
                }

                if (points.size >= 2) {
                    val linePath = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (i in 1 until points.size) {
                            lineTo(points[i].x, points[i].y)
                        }
                    }
                    val fillPath = Path().apply {
                        moveTo(points.first().x, size.height - padBottom)
                        points.forEach { lineTo(it.x, it.y) }
                        lineTo(points.last().x, size.height - padBottom)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(fillTop, fillBottom),
                            startY = padTop,
                            endY = size.height - padBottom
                        )
                    )
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(
                            width = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }

                points.forEach { pt ->
                    drawCircle(color = dotHalo, radius = 4.5.dp.toPx(), center = pt)
                    drawCircle(color = lineColor, radius = 3.dp.toPx(), center = pt)
                }
            }

            // 7-day Sun..Sat tiles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                STREAK_WEEKDAYS.forEachIndexed { idx, label ->
                    val pct = schedule[idx]
                    val boosted = pct > 100
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (boosted) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            )
                            .padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = formatMultiplierPct(pct),
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (boosted) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            val sunPts = applyMultiplierPoints(100, schedule[0])
            val monPts = applyMultiplierPoints(100, schedule[1])
            val wedPts = applyMultiplierPoints(100, schedule[3])
            val satPts = applyMultiplierPoints(100, schedule[6])
            val bonusSuffix = if (dayCompletionBonus > 0) " (+$dayCompletionBonus full-day bonus)" else ""
            Text(
                text = "100-pt prayer: Sun $sunPts · Mon $monPts · Wed $wedPts · Sat $satPts pts$bonusSuffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
