package com.salawat.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.salawat.app.ui.components.AppUpdateBanner
import com.salawat.app.ui.components.AppUpdateDialog
import com.salawat.app.ui.screens.AvatarCreatorScreen
import com.salawat.app.ui.screens.GroupHubScreen
import com.salawat.app.ui.screens.GroupSettingsScreen
import com.salawat.app.ui.screens.LeaderboardScreen
import com.salawat.app.ui.screens.SignInScreen
import com.salawat.app.ui.screens.TodayPrayersScreen

@Composable
fun SalawatApp(viewModel: SalawatViewModel) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResumeAfterInstallPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(state.errorMessage, state.statusMessage) {
        val msg = state.errorMessage ?: state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessages()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (state.currentUser != null && state.activeGroup != null && !state.showAvatarCreator) {
                NavigationBar {
                    MainTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            MainTab.TODAY -> Icons.Default.CheckCircle
                            MainTab.LEADERBOARD -> Icons.Default.DateRange
                            MainTab.GROUP -> Icons.Default.Settings
                        }
                        NavigationBarItem(
                            selected = state.activeTab == tab,
                            onClick = { viewModel.selectTab(tab) },
                            icon = { Icon(icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val availableRelease = state.updateState.availableRelease
            if (availableRelease != null && !state.updateState.bannerDismissed) {
                AppUpdateBanner(
                    release = availableRelease,
                    onOpenDialog = viewModel::openUpdateDialog,
                    onDismiss = viewModel::dismissUpdateBanner
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                state.currentUser == null -> {
                    SignInScreen(
                        state = state,
                        onGoogleSignIn = { viewModel.signInWithGoogle(context) },
                        onDevSignIn = viewModel::signInDev,
                        onThemeModeChanged = viewModel::setThemeMode
                    )
                }
                state.showAvatarCreator -> {
                    AvatarCreatorScreen(
                        currentUser = state.currentUser!!,
                        isSaving = state.savingAvatar,
                        onClose = viewModel::closeAvatarCreator,
                        onSave = viewModel::saveAvatar
                    )
                }
                state.activeGroup == null -> {
                    GroupHubScreen(
                        state = state,
                        onOpenGroup = viewModel::openGroup,
                        onJoinInvite = viewModel::joinInviteInput,
                        onCreateGroup = viewModel::createGroup,
                        onCustomizeAvatar = viewModel::openAvatarCreator,
                        onThemeModeChanged = viewModel::setThemeMode,
                        onSignOut = viewModel::signOut
                    )
                }
                else -> {
                    when (state.activeTab) {
                        MainTab.TODAY -> TodayPrayersScreen(
                            state = state,
                            onChangeDate = viewModel::changeDate,
                            onRefresh = viewModel::refreshSchedule,
                            onPrayedNow = viewModel::logPrayerNow,
                            onLogAtTime = viewModel::logPrayerAtLocalTime,
                            onDeleteLog = viewModel::deletePrayerLog,
                            onSwitchGroup = viewModel::leaveActiveGroupView,
                            onCustomizeAvatar = viewModel::openAvatarCreator,
                            onConsumePendingTimePicker = viewModel::consumePendingTimePickerRequest
                        )
                        MainTab.LEADERBOARD -> LeaderboardScreen(
                            state = state,
                            onChangeMonth = viewModel::changeMonth,
                            onRefresh = viewModel::refreshLeaderboard
                        )
                        MainTab.GROUP -> GroupSettingsScreen(
                            state = state,
                            onThemeModeChanged = viewModel::setThemeMode,
                            onRemindersEnabledChanged = viewModel::setRemindersEnabled,
                            onReminderMinutesChanged = viewModel::setReminderMinutesBeforeEnd,
                            onSendTestReminder = viewModel::sendTestReminderNotification,
                            onGenerateInvite = viewModel::generateInvite,
                            onSaveMyLocation = viewModel::saveMyLocation,
                            onResetMyLocation = viewModel::resetMyLocation,
                            onSaveScoring = viewModel::saveScoringConfig,
                            onSaveGroupDetails = viewModel::saveGroupDetails,
                            onCustomizeAvatar = viewModel::openAvatarCreator,
                            onSwitchGroup = viewModel::leaveActiveGroupView,
                            onLeaveGroup = viewModel::leaveGroup,
                            onKickMember = viewModel::kickMember,
                            onCheckForUpdates = { viewModel.checkForAppUpdate(manual = true) },
                            onOpenUpdateDialog = viewModel::openUpdateDialog,
                            onSignOut = viewModel::signOut
                        )
                    }
                }
            }
            }
        }
    }

    if (state.updateState.showUpdateDialog && state.updateState.availableRelease != null) {
        AppUpdateDialog(
            updateState = state.updateState,
            onDismiss = viewModel::dismissUpdateDialog,
            onSkipVersion = viewModel::skipAvailableUpdate,
            onDownloadAndInstall = { viewModel.downloadAndInstallUpdate(context) },
            onCancelDownload = viewModel::cancelUpdateDownload,
            onOpenInstallPermissionSettings = { viewModel.openInstallPermissionSettings(context) }
        )
    }
}
