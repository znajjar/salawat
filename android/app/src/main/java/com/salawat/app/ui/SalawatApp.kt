package com.salawat.app.ui

import androidx.activity.compose.BackHandler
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
import com.salawat.app.ui.components.rememberSystemIs24Hour
import com.salawat.app.ui.screens.AppSettingsScreen
import com.salawat.app.ui.screens.AvatarCreatorScreen
import com.salawat.app.ui.screens.GroupPrayerLogScreen
import com.salawat.app.ui.screens.GroupSettingsScreen
import com.salawat.app.ui.screens.LeaderboardScreen
import com.salawat.app.ui.screens.SignInScreen
import com.salawat.app.ui.screens.TodayPrayersScreen
import com.salawat.app.util.coerceActiveTab
import com.salawat.app.util.visibleMainTabs
import java.time.ZoneId

@Composable
fun SalawatApp(viewModel: SalawatViewModel) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val systemIs24Hour = rememberSystemIs24Hour()
    val use24Hour = state.timeFormatMode.is24Hour(systemIs24Hour)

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

    val showingGroupSettings = state.showGroupSettings && state.activeGroup != null
    val showingGroupPrayerLog = state.showGroupPrayerLog && state.activeGroup != null
    val navTabs = remember(state.isPureSpectator) { visibleMainTabs(state.isPureSpectator) }
    val effectiveTab = coerceActiveTab(state.activeTab, state.isPureSpectator)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (state.currentUser != null && !state.showAvatarCreator && !showingGroupSettings && !showingGroupPrayerLog) {
                NavigationBar {
                    navTabs.forEach { tab ->
                        val icon = when (tab) {
                            MainTab.TODAY -> Icons.Default.CheckCircle
                            MainTab.LEADERBOARD -> Icons.Default.DateRange
                            MainTab.SETTINGS -> Icons.Default.Settings
                        }
                        NavigationBarItem(
                            selected = effectiveTab == tab,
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
                            onPasswordSignIn = viewModel::signInWithPassword,
                            onPasswordRegister = viewModel::registerWithPassword,
                            onBrowserSignIn = { viewModel.signInWithBrowser(context) },
                            onDevSignIn = viewModel::signInDev,
                            onRetryConfig = viewModel::retryLoadConfig,
                            onDismissAuthError = viewModel::clearAuthError,
                            onThemeModeChanged = viewModel::setThemeMode,
                            onTimeFormatModeChanged = viewModel::setTimeFormatMode
                        )
                    }
                    state.showAvatarCreator -> {
                        BackHandler(onBack = viewModel::closeAvatarCreator)
                        AvatarCreatorScreen(
                            currentUser = state.currentUser!!,
                            isSaving = state.savingAvatar,
                            onClose = viewModel::closeAvatarCreator,
                            onSave = viewModel::saveAvatar
                        )
                    }
                    showingGroupSettings -> {
                        GroupSettingsScreen(
                            state = state,
                            use24Hour = use24Hour,
                            onClose = viewModel::closeGroupSettings,
                            onGenerateInvite = viewModel::generateInvite,
                            onSaveScoring = viewModel::saveScoringConfig,
                            onSaveGroupDetails = viewModel::saveGroupDetails,
                            onLeaveGroup = viewModel::leaveGroup,
                            onKickMember = viewModel::kickMember,
                            onUpdateMemberRole = { userId, role, displayName ->
                                state.activeGroup?.id?.let { groupId ->
                                    viewModel.updateMemberRole(groupId, userId, role, displayName)
                                }
                            },
                            onUpdateSpectatorGroupAlert = viewModel::updateSpectatorGroupAlert,
                            onSendTestSpectatorAlert = viewModel::sendTestSpectatorAlert
                        )
                    }
                    showingGroupPrayerLog -> {
                        GroupPrayerLogScreen(
                            state = state,
                            use24Hour = use24Hour,
                            onClose = viewModel::closeGroupPrayerLog,
                            onRefresh = viewModel::refreshGroupPrayerLogs,
                            onChangeMonth = viewModel::changeMonth,
                            onSelectMember = viewModel::setGroupPrayerLogMemberFilter,
                            onSelectPrayer = viewModel::setGroupPrayerLogPrayerFilter,
                            onSelectStatus = viewModel::setGroupPrayerLogStatusFilter,
                            onSelectSort = viewModel::setGroupPrayerLogSort,
                            onClearFilters = viewModel::clearGroupPrayerLogFilters,
                            onLoadMore = viewModel::loadMoreGroupPrayerLogs
                        )
                    }
                    else -> {
                        when (effectiveTab) {
                            MainTab.TODAY -> TodayPrayersScreen(
                                state = state,
                                use24Hour = use24Hour,
                                onChangeDate = viewModel::changeDate,
                                onSelectDate = viewModel::selectDate,
                                onRefresh = viewModel::refreshSchedule,
                                onPrayedNow = viewModel::logPrayerNow,
                                onLogAtTime = { prayer, prayedDate, hour, minute ->
                                    viewModel.logPrayerAtLocalTime(prayer, hour, minute, prayedDate)
                                },
                                onDeleteLog = viewModel::deletePrayerLog,
                                onSaveMyLocation = viewModel::saveMyLocation,
                                onOpenLocationSettings = { viewModel.selectTab(MainTab.SETTINGS) },
                                onCustomizeAvatar = viewModel::openAvatarCreator,
                                onConsumePendingTimePicker = viewModel::consumePendingTimePickerRequest
                            )
                            MainTab.LEADERBOARD -> LeaderboardScreen(
                                state = state,
                                use24Hour = use24Hour,
                                viewerTimezone = state.userLocation?.timezone ?: ZoneId.systemDefault().id,
                                onChangeDay = viewModel::changeLeaderboardDay,
                                onChangeMonth = viewModel::changeLeaderboardMonth,
                                onJumpToLatest = viewModel::jumpLeaderboardToLatest,
                                onRefresh = viewModel::refreshLeaderboard,
                                onOpenGroup = { groupId -> viewModel.openGroup(groupId, switchToLeaderboard = true) },
                                onCreateGroup = viewModel::createGroup,
                                onJoinInvite = viewModel::joinInviteInput,
                                onOpenPrayerLog = viewModel::openGroupPrayerLog,
                                onOpenGroupSettings = viewModel::openGroupSettings
                            )
                            MainTab.SETTINGS -> AppSettingsScreen(
                                state = state,
                                use24Hour = use24Hour,
                                onThemeModeChanged = viewModel::setThemeMode,
                                onTimeFormatModeChanged = viewModel::setTimeFormatMode,
                                onRemindersEnabledChanged = viewModel::setRemindersEnabled,
                                onReminderMinutesChanged = viewModel::setReminderMinutesBeforeEnd,
                                onIshaBedtimeChanged = viewModel::setIshaBedtime,
                                onSendTestReminder = viewModel::sendTestReminderNotification,
                                onSaveMyLocation = viewModel::saveMyLocation,
                                onCustomizeAvatar = viewModel::openAvatarCreator,
                                onEnablePersonalTracking = viewModel::enablePersonalTracking,
                                onCheckForUpdates = { viewModel.checkForAppUpdate(manual = true) },
                                onOpenUpdateDialog = viewModel::openUpdateDialog,
                                onOpenAccountManagement = { viewModel.openAccountManagement(context) },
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
