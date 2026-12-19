package com.salawat.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DEFAULT_CITY_PRESETS
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.ScoreStep
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.previewPoints
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.AppSettingsCard
import com.salawat.app.ui.components.UserAvatar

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
    var myMethodExpanded by remember { mutableStateOf(false) }

    // Group default location & calculation settings (Admin)
    var groupName by remember(group.id, group.name) { mutableStateOf(group.name) }
    var latText by remember(group.id, group.latitude) { mutableStateOf(group.latitude.toString()) }
    var lonText by remember(group.id, group.longitude) { mutableStateOf(group.longitude.toString()) }
    var tzText by remember(group.id, group.timezone) { mutableStateOf(group.timezone) }
    var method by remember(group.id, group.calculationMethod) { mutableStateOf(group.calculationMethod) }
    var madhab by remember(group.id, group.madhab) { mutableStateOf(group.madhab) }
    var methodExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Group & Settings",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        // My Profile & DiceBear Avatar card
        state.currentUser?.let { user ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    UserAvatar(
                        displayName = user.displayName,
                        avatarUrl = user.avatarUrl,
                        size = 60.dp,
                        showEditBadge = true,
                        borderColor = MaterialTheme.colorScheme.primary,
                        onClick = onCustomizeAvatar
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = user.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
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
        }

        AppSettingsCard(
            themeMode = state.themeMode,
            onThemeModeChanged = onThemeModeChanged
        )

        // Participant's own prayer location (editable by every member)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("My Prayer Location & Times", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (group.myLocation.usesGroupDefault) {
                        "Currently using the group default (${group.myLocation.timezone}). Set your own city if you live elsewhere."
                    } else {
                        "Using your personal location (${group.myLocation.timezone})."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DEFAULT_CITY_PRESETS.filter { it.name != "Custom" }.forEach { preset ->
                        FilterChip(
                            selected = myTzText == preset.timezone &&
                                myLatText.toDoubleOrNull() == preset.latitude &&
                                myLonText.toDoubleOrNull() == preset.longitude,
                            onClick = {
                                myLatText = preset.latitude.toString()
                                myLonText = preset.longitude.toString()
                                myTzText = preset.timezone
                                myMethod = preset.method
                            },
                            label = { Text(preset.name) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = myLatText,
                        onValueChange = { myLatText = it },
                        label = { Text("Latitude") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = myLonText,
                        onValueChange = { myLonText = it },
                        label = { Text("Longitude") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = myTzText,
                    onValueChange = { myTzText = it },
                    label = { Text("Timezone (IANA)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                ExposedDropdownMenuBox(
                    expanded = myMethodExpanded,
                    onExpandedChange = { myMethodExpanded = !myMethodExpanded }
                ) {
                    OutlinedTextField(
                        value = myMethod.label,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Calculation Method") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = myMethodExpanded) },
                        modifier = Modifier
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = myMethodExpanded,
                        onDismissRequest = { myMethodExpanded = false }
                    ) {
                        CalculationMethodOption.entries.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(opt.label) },
                                onClick = {
                                    myMethod = opt
                                    myMethodExpanded = false
                                }
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MadhabOption.entries.forEach { m ->
                        FilterChip(
                            selected = myMadhab == m,
                            onClick = { myMadhab = m },
                            label = { Text(m.label) }
                        )
                    }
                }

                val myLat = myLatText.toDoubleOrNull()
                val myLon = myLonText.toDoubleOrNull()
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

        // Invite card (Admin)
        if (group.isAdmin) {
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
        }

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
                                Text(member.displayName, fontWeight = FontWeight.Medium)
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
                        Text(
                            text = if (member.role == "admin") "Admin (Competing)" else "Member",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // Scoring editor (Admin editable, Member read-only)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (group.isAdmin) "Scoring Configuration (Admin)" else "Scoring Rules",
                    style = MaterialTheme.typography.titleMedium
                )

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
                if (group.isAdmin) {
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
                } else {
                    PrayerScoringSummary(
                        prayer = selectedPrayer,
                        rule = currentRule,
                        latePoints = editableScoring.latePoints
                    )
                }
            }
        }

        // Location & calculation settings (Admin)
        if (group.isAdmin) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Group Default Location & Method (Admin)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Used as the default for members who haven't set their own location.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DEFAULT_CITY_PRESETS.filter { it.name != "Custom" }.forEach { preset ->
                            FilterChip(
                                selected = tzText == preset.timezone &&
                                    latText.toDoubleOrNull() == preset.latitude &&
                                    lonText.toDoubleOrNull() == preset.longitude,
                                onClick = {
                                    latText = preset.latitude.toString()
                                    lonText = preset.longitude.toString()
                                    tzText = preset.timezone
                                    method = preset.method
                                },
                                label = { Text(preset.name) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = groupName,
                        onValueChange = { groupName = it },
                        label = { Text("Group Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = latText,
                            onValueChange = { latText = it },
                            label = { Text("Latitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = lonText,
                            onValueChange = { lonText = it },
                            label = { Text("Longitude") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = tzText,
                        onValueChange = { tzText = it },
                        label = { Text("Timezone (IANA)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ExposedDropdownMenuBox(
                        expanded = methodExpanded,
                        onExpandedChange = { methodExpanded = !methodExpanded }
                    ) {
                        OutlinedTextField(
                            value = method.label,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Calculation Method") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = methodExpanded) },
                            modifier = Modifier
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(
                            expanded = methodExpanded,
                            onDismissRequest = { methodExpanded = false }
                        ) {
                            CalculationMethodOption.entries.forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text(opt.label) },
                                    onClick = {
                                        method = opt
                                        methodExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MadhabOption.entries.forEach { m ->
                            FilterChip(
                                selected = madhab == m,
                                onClick = { madhab = m },
                                label = { Text(m.label) }
                            )
                        }
                    }
                    val lat = latText.toDoubleOrNull()
                    val lon = lonText.toDoubleOrNull()
                    OutlinedButton(
                        onClick = {
                            if (groupName.isNotBlank() && lat != null && lon != null && tzText.isNotBlank()) {
                                onSaveGroupDetails(groupName.trim(), lat, lon, tzText.trim(), method, madhab)
                            }
                        },
                        enabled = !state.isLoading && groupName.isNotBlank() && lat != null && lon != null && tzText.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Save Location & Method")
                    }
                }
            }
        }

        // Account footer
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

        Spacer(modifier = Modifier.height(12.dp))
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
