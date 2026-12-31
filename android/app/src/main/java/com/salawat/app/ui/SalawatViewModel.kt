package com.salawat.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.salawat.app.BuildConfig
import com.salawat.app.auth.AUTH_MODE_BUILTIN
import com.salawat.app.auth.AUTH_MODE_OIDC
import com.salawat.app.auth.AuthConfig
import com.salawat.app.auth.AuthProviderRegistry
import com.salawat.app.auth.AuthSignInResult
import com.salawat.app.auth.AuthTokens
import com.salawat.app.auth.CustomTabLauncher
import com.salawat.app.auth.DEFAULT_ANDROID_REDIRECT_URI
import com.salawat.app.auth.TokenManager
import com.salawat.app.auth.formatConfigLoadError
import com.salawat.app.auth.isJwtToken
import com.salawat.app.auth.parseAuthCallbackUrl
import com.salawat.app.data.ApiClient
import com.salawat.app.data.ApiException
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DailySchedule
import com.salawat.app.data.GoogleAuthHelper
import com.salawat.app.data.GoogleSignInResult
import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.GroupPrayerLogSort
import com.salawat.app.data.GroupPrayerLogsResponse
import com.salawat.app.data.GroupPrayerLogsSummary
import com.salawat.app.data.GroupRole
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.InvitePreview
import com.salawat.app.data.InviteResponse
import com.salawat.app.data.LeaderboardResponse
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerName
import com.salawat.app.data.ServerConfig
import com.salawat.app.data.SessionStore
import com.salawat.app.data.SpectatorAlertGroup
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.TimeFormatMode
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.User
import com.salawat.app.data.UserLocation
import com.salawat.app.data.UserStreakSummary
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.DEFAULT_REMINDER_MINUTES
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.SpectatorAlertNotifications
import com.salawat.app.notifications.SpectatorAlertScheduler
import com.salawat.app.notifications.clampReminderMinutes
import com.salawat.app.notifications.formatBedtimeHHMM
import com.salawat.app.notifications.formatBedtimeLabel
import com.salawat.app.notifications.normalizeBedtimeHHMM
import com.salawat.app.notifications.parseBedtimeHHMM
import com.salawat.app.ui.components.AppUpdateUiState
import com.salawat.app.update.AppUpdateLogic
import com.salawat.app.update.AppUpdater
import com.salawat.app.util.InviteLinkParser
import com.salawat.app.util.buildPrayedAtIso
import com.salawat.app.util.coerceActiveTab
import com.salawat.app.util.filterCompetingMembers
import com.salawat.app.util.isPureSpectator
import com.salawat.app.util.parseIsoLocalDateOrNull
import com.salawat.app.util.stepLeaderboardDay
import com.salawat.app.util.stepLeaderboardMonth
import com.salawat.app.util.syncGroupsWithDetail
import com.salawat.app.widget.BackgroundWorkCoordinator
import com.salawat.app.widget.DayLandscapeWidgetUpdater
import com.salawat.app.widget.PrayerRowWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MainTab(val label: String) {
    TODAY("Today"),
    LEADERBOARD("Leaderboard"),
    SETTINGS("Settings")
}

data class PendingTimePickerRequest(
    val prayerDate: String?,
    val prayer: PrayerName
)

data class GroupPrayerLogsFilter(
    val userId: String? = null,
    val prayer: PrayerName? = null,
    val status: TimingStatus? = null,
    val sort: GroupPrayerLogSort = GroupPrayerLogSort.RECENT
) {
    val hasActiveFilters: Boolean
        get() = userId != null || prayer != null || status != null
}

data class GroupPrayerLogsUiState(
    val groupId: String? = null,
    val month: String? = null,
    val filter: GroupPrayerLogsFilter = GroupPrayerLogsFilter(),
    val loadedFilter: GroupPrayerLogsFilter? = null,
    val response: GroupPrayerLogsResponse? = null,
    val items: List<GroupPrayerLogItem> = emptyList(),
    val summary: GroupPrayerLogsSummary = GroupPrayerLogsSummary(),
    val timezone: String? = null,
    val isMonthComplete: Boolean = false,
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreError: String? = null
) {
    /**
     * Transitions state when starting a prayer-log load:
     * - Pure same-query refresh (`reset = true` with matching group, month, and filter/sort): keeps
     *   visible items while refreshing.
     * - Any group/month/filter/sort change (`reset = true` with changed query): clears items,
     *   response, summary, cursor, hasMore, and isMonthComplete so stale data or stale cursors can
     *   never bleed across queries or survive a failed request.
     * - Pagination (`reset = false`): keeps items and flips [isLoadingMore].
     */
    fun beginLoad(
        targetGroupId: String,
        targetMonth: String,
        targetFilter: GroupPrayerLogsFilter,
        reset: Boolean
    ): GroupPrayerLogsUiState {
        if (!reset) {
            return copy(
                isLoading = false,
                isLoadingMore = true,
                loadMoreError = null
            )
        }
        val sameQuery = groupId == targetGroupId &&
            month == targetMonth &&
            loadedFilter == targetFilter
        return if (sameQuery) {
            copy(
                groupId = targetGroupId,
                month = targetMonth,
                filter = targetFilter,
                isLoading = true,
                isLoadingMore = false,
                errorMessage = null,
                loadMoreError = null
            )
        } else {
            copy(
                groupId = targetGroupId,
                month = targetMonth,
                filter = targetFilter,
                loadedFilter = null,
                response = null,
                items = emptyList(),
                summary = GroupPrayerLogsSummary(),
                isMonthComplete = false,
                nextCursor = null,
                hasMore = false,
                isLoading = true,
                isLoadingMore = false,
                errorMessage = null,
                loadMoreError = null
            )
        }
    }

    fun canLoadMoreFor(targetGroupId: String, targetMonth: String): Boolean =
        !isLoading &&
            !isLoadingMore &&
            hasMore &&
            !nextCursor.isNullOrBlank() &&
            groupId == targetGroupId &&
            month == targetMonth &&
            loadedFilter == filter
}

data class SalawatUiState(
    val serverUrl: String = "",
    val serverConfig: ServerConfig? = null,
    val isLoadingConfig: Boolean = false,
    val configLoadError: String? = null,
    val authError: String? = null,
    val isLoading: Boolean = false,
    val currentUser: User? = null,
    val userLocation: UserLocation? = null,
    val groups: List<GroupSummary> = emptyList(),
    val activeGroup: GroupDetail? = null,
    val selectedDate: LocalDate = LocalDate.now(),
    val schedule: DailySchedule? = null,
    val streak: UserStreakSummary? = null,
    val selectedLeaderboardDate: LocalDate = LocalDate.now(),
    val selectedMonth: YearMonth = YearMonth.now(),
    val leaderboard: LeaderboardResponse? = null,
    val groupPrayerLogs: GroupPrayerLogsUiState = GroupPrayerLogsUiState(),
    val latestInvite: InviteResponse? = null,
    val pendingInviteCode: String? = null,
    val pendingInviteRoleHint: GroupRole? = null,
    val pendingInvitePreview: InvitePreview? = null,
    val loadingInvitePreview: Boolean = false,
    val pendingTimePickerRequest: PendingTimePickerRequest? = null,
    val isPureSpectator: Boolean = false,
    val activeTab: MainTab = MainTab.TODAY,
    val showAvatarCreator: Boolean = false,
    val showGroupSettings: Boolean = false,
    val showGroupPrayerLog: Boolean = false,
    val savingAvatar: Boolean = false,
    val savingLocation: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val timeFormatMode: TimeFormatMode = TimeFormatMode.SYSTEM,
    val remindersEnabled: Boolean = false,
    val reminderMinutesBeforeEnd: Int = 15,
    val ishaBedtimeEnabled: Boolean = DEFAULT_ISHA_BEDTIME_ENABLED,
    val ishaBedtime: String = DEFAULT_ISHA_BEDTIME,
    val savingReminders: Boolean = false,
    val spectatorAlertGroups: List<SpectatorAlertGroup> = emptyList(),
    val savingSpectatorAlerts: Boolean = false,
    val updateState: AppUpdateUiState = AppUpdateUiState(),
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

class SalawatViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SessionStore(application)
    private val authRegistry = AuthProviderRegistry()
    private val tokenManager = TokenManager.getInstance(application)
    private val api = ApiClient(tokenManager = tokenManager)
    private var updateDownloadJob: Job? = null
    private var prayerLogsJob: Job? = null
    private var invitePreviewJob: Job? = null
    private var prayerLogsRequestSeq: Long = 0L
    private var leaderboardRequestSeq: Long = 0L
    private var pendingNotificationDate: LocalDate? = null
    private var pendingSpectatorAlertGroupId: String? = null
    private var liveConfigLoaded = false

    private val initialServerConfig: ServerConfig? = store.getCachedAuthConfig(store.serverUrl)?.let { cached ->
        ServerConfig(
            googleAuthEnabled = cached.features.builtinGoogle,
            devAuthEnabled = cached.features.devAuth,
            publicBaseUrl = store.serverUrl,
            googleClientId = cached.googleClientId,
            authBaseUrl = cached.issuer?.trimEnd('/'),
            authClientId = cached.clients.web,
            auth = cached
        )
    }

    private val _uiState = MutableStateFlow(
        SalawatUiState(
            serverUrl = store.serverUrl,
            serverConfig = initialServerConfig,
            isLoadingConfig = initialServerConfig == null,
            pendingInviteCode = store.pendingInviteCode,
            isPureSpectator = store.isPureSpectator,
            activeTab = coerceActiveTab(MainTab.TODAY, store.isPureSpectator),
            themeMode = store.themeMode,
            timeFormatMode = store.timeFormatMode,
            remindersEnabled = store.remindersEnabled,
            reminderMinutesBeforeEnd = store.reminderMinutesBeforeEnd,
            ishaBedtimeEnabled = store.ishaBedtimeEnabled,
            ishaBedtime = store.ishaBedtime
        )
    )
    val uiState: StateFlow<SalawatUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            tokenManager.sessionExpiredMessages.collect { message ->
                handleSessionExpired(message)
            }
        }
        bootstrap()
        maybeAutoCheckForUpdate()
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun clearAuthError() {
        _uiState.update { it.copy(authError = null) }
    }

    fun retryLoadConfig() {
        viewModelScope.launch {
            val baseUrl = store.serverUrl
            _uiState.update {
                it.copy(
                    isLoadingConfig = true,
                    configLoadError = null,
                    authError = null
                )
            }
            val loaded = fetchServerConfig(baseUrl)
            if (loaded && _uiState.value.currentUser == null && !store.authToken.isNullOrBlank()) {
                hydrateStoredSession(baseUrl)
            }
        }
    }

    fun openAvatarCreator() {
        if (_uiState.value.currentUser == null) return
        _uiState.update { it.copy(showAvatarCreator = true, errorMessage = null) }
    }

    fun closeAvatarCreator() {
        if (_uiState.value.savingAvatar) return
        _uiState.update { it.copy(showAvatarCreator = false) }
    }

    fun saveAvatar(avatarUrl: String) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(savingAvatar = true, errorMessage = null) }
            try {
                val updatedUser = api.updateMe(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    avatarUrl = avatarUrl
                )
                _uiState.update { state ->
                    val patchedGroup = state.activeGroup?.let { group ->
                        group.copy(
                            members = group.members.map { member ->
                                if (member.userId == updatedUser.id) {
                                    member.copy(avatarUrl = updatedUser.avatarUrl)
                                } else {
                                    member
                                }
                            }
                        )
                    }
                    val patchedLeaderboard = state.leaderboard?.let { lb ->
                        lb.copy(
                            entries = lb.entries.map { entry ->
                                if (entry.userId == updatedUser.id) {
                                    entry.copy(avatarUrl = updatedUser.avatarUrl)
                                } else {
                                    entry
                                }
                            }
                        )
                    }
                    val patchedPrayerLogs = state.groupPrayerLogs.copy(
                        items = state.groupPrayerLogs.items.map { item ->
                            if (item.userId == updatedUser.id) {
                                item.copy(avatarUrl = updatedUser.avatarUrl)
                            } else {
                                item
                            }
                        }
                    )
                    state.copy(
                        currentUser = updatedUser,
                        activeGroup = patchedGroup,
                        leaderboard = patchedLeaderboard,
                        groupPrayerLogs = patchedPrayerLogs,
                        savingAvatar = false,
                        showAvatarCreator = false,
                        statusMessage = "Avatar saved"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        savingAvatar = false,
                        errorMessage = e.message ?: "Failed to save avatar"
                    )
                }
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        store.themeMode = mode
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setTimeFormatMode(mode: TimeFormatMode) {
        store.timeFormatMode = mode
        _uiState.update { it.copy(timeFormatMode = mode) }
        val appContext = getApplication<Application>()
        PrayerRowWidgetUpdater.updateAll(appContext)
        DayLandscapeWidgetUpdater.updateAll(appContext)
    }

    fun setRemindersEnabled(enabled: Boolean) {
        val appContext = getApplication<Application>()
        store.remindersEnabled = enabled
        _uiState.update { it.copy(remindersEnabled = enabled, savingReminders = true, errorMessage = null) }

        viewModelScope.launch {
            try {
                if (!enabled) {
                    PrayerReminderScheduler.cancelAll(appContext)
                    _uiState.update {
                        it.copy(
                            remindersEnabled = false,
                            savingReminders = false,
                            statusMessage = "Prayer reminders turned off on this device"
                        )
                    }
                    return@launch
                }

                val token = store.authToken
                val minutes = store.reminderMinutesBeforeEnd
                if (!token.isNullOrBlank()) {
                    try {
                        val synced = api.updateReminderSettings(
                            baseUrl = _uiState.value.serverUrl,
                            token = token,
                            enabled = true,
                            minutesBeforeEnd = minutes,
                            ishaBedtimeEnabled = store.ishaBedtimeEnabled,
                            ishaBedtime = store.ishaBedtime
                        )
                        val syncedBedtime = normalizeBedtimeHHMM(synced.ishaBedtime)
                        store.reminderMinutesBeforeEnd = synced.minutesBeforeEnd
                        store.ishaBedtimeEnabled = synced.ishaBedtimeEnabled
                        store.ishaBedtime = syncedBedtime
                        _uiState.update {
                            it.copy(
                                reminderMinutesBeforeEnd = synced.minutesBeforeEnd,
                                ishaBedtimeEnabled = synced.ishaBedtimeEnabled,
                                ishaBedtime = syncedBedtime
                            )
                        }
                    } catch (_: Exception) {
                        // Offline fallback: keep local preference and schedule from cache
                    }
                }

                syncUpcomingRemindersNow()

                val activeMinutes = store.reminderMinutesBeforeEnd
                _uiState.update {
                    it.copy(
                        remindersEnabled = true,
                        savingReminders = false,
                        statusMessage = "Prayer reminders enabled ($activeMinutes min before end)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        savingReminders = false,
                        errorMessage = e.message ?: "Failed to update reminders"
                    )
                }
            }
        }
    }

    fun setReminderMinutesBeforeEnd(minutes: Int) {
        if (minutes !in MIN_REMINDER_MINUTES..MAX_REMINDER_MINUTES) {
            _uiState.update {
                it.copy(
                    errorMessage = "Enter a value between $MIN_REMINDER_MINUTES and $MAX_REMINDER_MINUTES minutes"
                )
            }
            return
        }
        val clamped = clampReminderMinutes(minutes)
        val appContext = getApplication<Application>()
        store.reminderMinutesBeforeEnd = clamped
        _uiState.update { it.copy(reminderMinutesBeforeEnd = clamped, savingReminders = true, errorMessage = null) }

        if (store.remindersEnabled) {
            PrayerReminderScheduler.rescheduleFromCache(appContext)
        }

        viewModelScope.launch {
            val token = store.authToken
            if (!token.isNullOrBlank()) {
                try {
                    val synced = api.updateReminderSettings(
                        baseUrl = _uiState.value.serverUrl,
                        token = token,
                        minutesBeforeEnd = clamped
                    )
                    val syncedBedtime = normalizeBedtimeHHMM(synced.ishaBedtime)
                    store.reminderMinutesBeforeEnd = synced.minutesBeforeEnd
                    store.ishaBedtimeEnabled = synced.ishaBedtimeEnabled
                    store.ishaBedtime = syncedBedtime
                    _uiState.update {
                        it.copy(
                            reminderMinutesBeforeEnd = synced.minutesBeforeEnd,
                            ishaBedtimeEnabled = synced.ishaBedtimeEnabled,
                            ishaBedtime = syncedBedtime
                        )
                    }
                    if (store.remindersEnabled) {
                        PrayerReminderScheduler.rescheduleFromCache(appContext)
                    }
                } catch (_: Exception) {
                    // Local alarm schedule is already updated even if offline
                }
            }
            _uiState.update {
                it.copy(
                    savingReminders = false,
                    statusMessage = "Reminder timing set to $clamped min before prayer ends"
                )
            }
        }
    }

    fun setIshaBedtime(
        enabled: Boolean? = null,
        bedtime: String? = null
    ) {
        val normalizedBedtime = if (bedtime != null) {
            val parsed = parseBedtimeHHMM(bedtime)
            if (parsed == null) {
                _uiState.update {
                    it.copy(errorMessage = "Please choose a valid bedtime (HH:MM)")
                }
                return
            }
            formatBedtimeHHMM(parsed.first, parsed.second)
        } else {
            null
        }
        if (enabled == null && normalizedBedtime == null) return

        val appContext = getApplication<Application>()
        val nextEnabled = enabled ?: store.ishaBedtimeEnabled
        val nextBedtime = normalizedBedtime ?: store.ishaBedtime

        store.ishaBedtimeEnabled = nextEnabled
        store.ishaBedtime = nextBedtime
        _uiState.update {
            it.copy(
                ishaBedtimeEnabled = nextEnabled,
                ishaBedtime = nextBedtime,
                savingReminders = true,
                errorMessage = null
            )
        }

        if (store.remindersEnabled) {
            PrayerReminderScheduler.rescheduleFromCache(appContext)
        }

        viewModelScope.launch {
            val token = store.authToken
            if (!token.isNullOrBlank()) {
                try {
                    val synced = api.updateReminderSettings(
                        baseUrl = _uiState.value.serverUrl,
                        token = token,
                        ishaBedtimeEnabled = enabled,
                        ishaBedtime = normalizedBedtime
                    )
                    val syncedBedtime = normalizeBedtimeHHMM(synced.ishaBedtime)
                    store.reminderMinutesBeforeEnd = synced.minutesBeforeEnd
                    store.ishaBedtimeEnabled = synced.ishaBedtimeEnabled
                    store.ishaBedtime = syncedBedtime
                    _uiState.update {
                        it.copy(
                            reminderMinutesBeforeEnd = synced.minutesBeforeEnd,
                            ishaBedtimeEnabled = synced.ishaBedtimeEnabled,
                            ishaBedtime = syncedBedtime
                        )
                    }
                    if (store.remindersEnabled) {
                        PrayerReminderScheduler.rescheduleFromCache(appContext)
                    }
                } catch (_: Exception) {
                    // Local alarm schedule is already updated even if offline
                }
            }

            val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
            val finalLabel = formatBedtimeLabel(store.ishaBedtime, use24Hour)
            val leadMins = store.reminderMinutesBeforeEnd
            val statusMsg = when {
                enabled == false -> "Isha bedtime disabled (reminding $leadMins min before Fajr)"
                enabled == true && normalizedBedtime == null -> "Isha bedtime enabled ($finalLabel)"
                normalizedBedtime != null -> "Isha bedtime set to $finalLabel"
                else -> "Isha bedtime updated"
            }
            _uiState.update {
                it.copy(
                    savingReminders = false,
                    statusMessage = statusMsg
                )
            }
        }
    }

    fun sendTestReminderNotification() {
        val appContext = getApplication<Application>()
        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
        val timezone = _uiState.value.schedule?.timezone
            ?: _uiState.value.userLocation?.timezone
            ?: ZoneId.systemDefault().id
        val shown = PrayerReminderNotifications.showTestNotification(
            context = appContext,
            minutesBeforeEnd = store.reminderMinutesBeforeEnd,
            use24Hour = use24Hour,
            timezone = timezone
        )
        _uiState.update {
            if (shown) {
                it.copy(statusMessage = "Test reminder notification sent")
            } else {
                it.copy(errorMessage = "Enable notification permission first to test alerts")
            }
        }
    }

    fun updateSpectatorGroupAlert(
        groupId: String,
        enabled: Boolean? = null,
        minutesBeforeEnd: Int? = null,
        mutedParticipantIds: List<String>? = null,
        ishaBedtimeEnabled: Boolean? = null,
        ishaBedtime: String? = null
    ) {
        if (minutesBeforeEnd != null && minutesBeforeEnd !in MIN_REMINDER_MINUTES..MAX_REMINDER_MINUTES) {
            _uiState.update {
                it.copy(
                    errorMessage = "Enter a value between $MIN_REMINDER_MINUTES and $MAX_REMINDER_MINUTES minutes"
                )
            }
            return
        }
        val normalizedBedtime = if (ishaBedtime != null) {
            val parsed = parseBedtimeHHMM(ishaBedtime)
            if (parsed == null) {
                _uiState.update {
                    it.copy(errorMessage = "Please choose a valid bedtime (HH:MM)")
                }
                return
            }
            formatBedtimeHHMM(parsed.first, parsed.second)
        } else {
            null
        }
        val token = store.authToken ?: return
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update { it.copy(savingSpectatorAlerts = true, errorMessage = null) }
            try {
                val updated = api.updateSpectatorGroupAlert(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    groupId = groupId,
                    enabled = enabled,
                    minutesBeforeEnd = minutesBeforeEnd,
                    mutedParticipantIds = mutedParticipantIds,
                    ishaBedtimeEnabled = ishaBedtimeEnabled,
                    ishaBedtime = normalizedBedtime
                )
                val updatedGroups = _uiState.value.spectatorAlertGroups.let { current ->
                    if (current.any { it.groupId == updated.groupId }) {
                        current.map { if (it.groupId == updated.groupId) updated else it }
                    } else {
                        current + updated
                    }
                }
                val anyEnabled = updatedGroups.any { it.enabled }
                store.spectatorAlertsEnabledAny = anyEnabled

                if (anyEnabled) {
                    syncUpcomingSpectatorAlertsNow()
                } else {
                    store.cachedUpcomingSpectatorAlertsJson = null
                    SpectatorAlertScheduler.cancelAll(appContext)
                    BackgroundWorkCoordinator.cancelSpectatorAlertWork(appContext)
                }

                val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))
                val bedtimeLabel = formatBedtimeLabel(updated.ishaBedtime, use24Hour)
                val statusMsg = when {
                    enabled == true ->
                        "Participant alerts enabled for ${updated.groupName} (${updated.minutesBeforeEnd} min before end)"
                    enabled == false ->
                        "Participant alerts turned off for ${updated.groupName}"
                    minutesBeforeEnd != null ->
                        "${updated.groupName} alerts set to ${updated.minutesBeforeEnd} min before prayer ends"
                    ishaBedtimeEnabled == false ->
                        "Isha bedtime disabled for ${updated.groupName} (alerting before Fajr)"
                    ishaBedtimeEnabled == true && normalizedBedtime == null ->
                        "Isha bedtime enabled for ${updated.groupName} ($bedtimeLabel)"
                    normalizedBedtime != null ->
                        "${updated.groupName} Isha bedtime set to $bedtimeLabel"
                    mutedParticipantIds != null -> {
                        val watchedCount = updated.participants.count { it.watched }
                        if (watchedCount == updated.participants.size) {
                            "Watching all participants in ${updated.groupName}"
                        } else {
                            "Watching $watchedCount of ${updated.participants.size} in ${updated.groupName}"
                        }
                    }
                    else -> "Participant alert settings saved"
                }

                _uiState.update {
                    it.copy(
                        spectatorAlertGroups = updatedGroups,
                        savingSpectatorAlerts = false,
                        statusMessage = statusMsg
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        savingSpectatorAlerts = false,
                        errorMessage = e.message ?: "Failed to update participant prayer alerts"
                    )
                }
            }
        }
    }

    fun sendTestSpectatorAlert(groupId: String? = null) {
        val appContext = getApplication<Application>()
        val state = _uiState.value
        val targetGroup = if (!groupId.isNullOrBlank()) {
            state.spectatorAlertGroups.firstOrNull { it.groupId == groupId }
        } else {
            state.spectatorAlertGroups.firstOrNull { it.enabled }
                ?: state.spectatorAlertGroups.firstOrNull()
        }
        val fallbackActiveGroup = state.activeGroup?.takeIf {
            groupId.isNullOrBlank() || it.id == groupId
        }
        val resolvedGroupId = targetGroup?.groupId
            ?: groupId?.takeIf { it.isNotBlank() }
            ?: fallbackActiveGroup?.id.orEmpty()
        val resolvedGroupName = targetGroup?.groupName ?: fallbackActiveGroup?.name ?: "Group"
        val sampleNames = targetGroup?.participants
            ?.filter { it.watched }
            ?.map { it.displayName }
            ?.take(3)
            ?: fallbackActiveGroup?.members
                ?.filter { it.isParticipant }
                ?.map { it.displayName }
                ?.take(3)
                .orEmpty()
        val leadMinutes = targetGroup?.minutesBeforeEnd ?: DEFAULT_REMINDER_MINUTES
        val use24Hour = store.timeFormatMode.is24Hour(DateFormat.is24HourFormat(appContext))

        val shown = SpectatorAlertNotifications.showTestSpectatorAlert(
            context = appContext,
            groupId = resolvedGroupId,
            groupName = resolvedGroupName,
            sampleParticipantNames = sampleNames,
            minutesBeforeEnd = leadMinutes,
            use24Hour = use24Hour,
            viewerTimezone = ZoneId.systemDefault().id
        )
        _uiState.update {
            if (shown) {
                it.copy(statusMessage = "Test participant alert sent")
            } else {
                it.copy(errorMessage = "Enable notification permission first to test alerts")
            }
        }
    }

    fun handleSpectatorAlertIntent(groupId: String) {
        val cleanGroupId = groupId.trim()
        _uiState.update {
            it.copy(
                activeTab = MainTab.LEADERBOARD,
                showAvatarCreator = false,
                showGroupSettings = false,
                showGroupPrayerLog = false
            )
        }
        if (_uiState.value.currentUser == null) {
            if (cleanGroupId.isNotEmpty()) {
                pendingSpectatorAlertGroupId = cleanGroupId
            }
            return
        }
        if (cleanGroupId.isNotEmpty()) {
            openGroup(cleanGroupId, switchToLeaderboard = true)
        } else {
            val activeId = _uiState.value.activeGroup?.id
            if (activeId != null) {
                loadLeaderboard(activeId, clampedSelectedLeaderboardDate())
            }
        }
    }

    fun consumePendingTimePickerRequest() {
        _uiState.update { it.copy(pendingTimePickerRequest = null) }
    }

    fun openGroupSettings() {
        val group = _uiState.value.activeGroup ?: return
        _uiState.update { it.copy(showGroupSettings = true, showGroupPrayerLog = false, errorMessage = null) }
        refreshActiveGroup()
        if (group.isSpectator || store.spectatorAlertsEnabledAny) {
            refreshSpectatorAlertsFromServer()
        }
    }

    fun closeGroupSettings() {
        _uiState.update { it.copy(showGroupSettings = false) }
    }

    fun openGroupPrayerLog() {
        val group = _uiState.value.activeGroup ?: return
        _uiState.update { state ->
            val baseLogs = if (state.groupPrayerLogs.groupId == group.id) {
                state.groupPrayerLogs
            } else {
                GroupPrayerLogsUiState(groupId = group.id)
            }
            val competingMembers = filterCompetingMembers(group.members)
            val memberFilterStillValid = baseLogs.filter.userId == null ||
                competingMembers.any { it.userId == baseLogs.filter.userId }
            val currentLogs = if (memberFilterStillValid) {
                baseLogs
            } else {
                baseLogs.copy(
                    filter = baseLogs.filter.copy(userId = null),
                    loadedFilter = null,
                    response = null,
                    items = emptyList(),
                    summary = GroupPrayerLogsSummary(),
                    isMonthComplete = false,
                    nextCursor = null,
                    hasMore = false
                )
            }
            state.copy(
                showGroupPrayerLog = true,
                showGroupSettings = false,
                groupPrayerLogs = currentLogs,
                errorMessage = null
            )
        }
        refreshActiveGroup()
        loadGroupPrayerLogs(reset = true)
    }

    fun closeGroupPrayerLog() {
        _uiState.update { it.copy(showGroupPrayerLog = false) }
    }

    fun refreshGroupPrayerLogs() {
        if (_uiState.value.activeGroup == null) return
        refreshActiveGroup()
        loadGroupPrayerLogs(reset = true)
    }

    fun setGroupPrayerLogMemberFilter(userId: String?) {
        updateGroupPrayerLogsFilter { it.copy(userId = userId) }
    }

    fun setGroupPrayerLogPrayerFilter(prayer: PrayerName?) {
        updateGroupPrayerLogsFilter { it.copy(prayer = prayer) }
    }

    fun setGroupPrayerLogStatusFilter(status: TimingStatus?) {
        updateGroupPrayerLogsFilter { it.copy(status = status) }
    }

    fun setGroupPrayerLogSort(sort: GroupPrayerLogSort) {
        updateGroupPrayerLogsFilter { it.copy(sort = sort) }
    }

    fun clearGroupPrayerLogFilters() {
        updateGroupPrayerLogsFilter {
            it.copy(userId = null, prayer = null, status = null)
        }
    }

    private fun updateGroupPrayerLogsFilter(
        transform: (GroupPrayerLogsFilter) -> GroupPrayerLogsFilter
    ) {
        val current = _uiState.value.groupPrayerLogs.filter
        val next = transform(current)
        if (next == current) return
        _uiState.update { state ->
            state.copy(
                groupPrayerLogs = state.groupPrayerLogs.copy(
                    filter = next,
                    loadedFilter = null,
                    response = null,
                    items = emptyList(),
                    summary = GroupPrayerLogsSummary(),
                    isMonthComplete = false,
                    nextCursor = null,
                    hasMore = false,
                    errorMessage = null,
                    loadMoreError = null
                )
            )
        }
        loadGroupPrayerLogs(reset = true)
    }

    fun loadMoreGroupPrayerLogs() {
        val stateSnapshot = _uiState.value
        val groupId = stateSnapshot.activeGroup?.id ?: return
        val monthStr = stateSnapshot.selectedMonth.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        if (!stateSnapshot.groupPrayerLogs.canLoadMoreFor(groupId, monthStr)) {
            return
        }
        loadGroupPrayerLogs(reset = false)
    }

    private fun loadGroupPrayerLogs(reset: Boolean) {
        val token = store.authToken ?: return
        val stateSnapshot = _uiState.value
        val groupId = stateSnapshot.activeGroup?.id ?: return
        val monthStr = stateSnapshot.selectedMonth.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        val filter = stateSnapshot.groupPrayerLogs.filter
        val cursor = if (reset) null else stateSnapshot.groupPrayerLogs.nextCursor

        prayerLogsJob?.cancel()
        val requestSeq = ++prayerLogsRequestSeq
        prayerLogsJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    groupPrayerLogs = state.groupPrayerLogs.beginLoad(
                        targetGroupId = groupId,
                        targetMonth = monthStr,
                        targetFilter = filter,
                        reset = reset
                    )
                )
            }
            try {
                val res = api.getGroupLeaderboardLogs(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    groupId = groupId,
                    month = monthStr,
                    userId = filter.userId,
                    prayer = filter.prayer,
                    status = filter.status,
                    sort = filter.sort,
                    limit = 50,
                    cursor = cursor
                )
                if (requestSeq != prayerLogsRequestSeq || _uiState.value.activeGroup?.id != groupId) {
                    return@launch
                }
                _uiState.update { state ->
                    val mergedItems = if (reset) {
                        res.items
                    } else {
                        val existingIds = state.groupPrayerLogs.items.asSequence().map { it.id }.toHashSet()
                        state.groupPrayerLogs.items + res.items.filterNot { it.id in existingIds }
                    }
                    state.copy(
                        groupPrayerLogs = state.groupPrayerLogs.copy(
                            groupId = res.groupId,
                            month = res.month,
                            loadedFilter = filter,
                            response = res,
                            items = mergedItems,
                            summary = res.summary,
                            timezone = res.timezone,
                            isMonthComplete = res.isMonthComplete,
                            nextCursor = res.nextCursor,
                            hasMore = res.hasMore && !res.nextCursor.isNullOrBlank(),
                            isLoading = false,
                            isLoadingMore = false,
                            errorMessage = null,
                            loadMoreError = null
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (requestSeq != prayerLogsRequestSeq) return@launch
                if (e.statusCode == 403 || e.statusCode == 404) {
                    handleRemovedFromGroup(token, groupId, e.message, requireActiveMatch = true)
                } else {
                    val msg = e.message ?: "Failed to load prayer log"
                    _uiState.update { state ->
                        state.copy(
                            groupPrayerLogs = state.groupPrayerLogs.copy(
                                isLoading = false,
                                isLoadingMore = false,
                                errorMessage = if (reset) msg else state.groupPrayerLogs.errorMessage,
                                loadMoreError = if (!reset) msg else null
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                if (requestSeq != prayerLogsRequestSeq) return@launch
                val msg = e.message ?: "Failed to load prayer log"
                _uiState.update { state ->
                    state.copy(
                        groupPrayerLogs = state.groupPrayerLogs.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            errorMessage = if (reset) msg else state.groupPrayerLogs.errorMessage,
                            loadMoreError = if (!reset) msg else null
                        )
                    )
                }
            }
        }
    }

    fun handleNotificationIntent(
        openToday: Boolean,
        prayerDate: String? = null,
        pickTimePrayerKey: String? = null
    ) {
        if (_uiState.value.isPureSpectator || store.isPureSpectator) {
            _uiState.update {
                it.copy(
                    activeTab = MainTab.LEADERBOARD,
                    pendingTimePickerRequest = null,
                    showAvatarCreator = false,
                    showGroupSettings = false,
                    showGroupPrayerLog = false
                )
            }
            return
        }

        val parsedDate = prayerDate?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            try {
                LocalDate.parse(raw)
            } catch (_: Exception) {
                null
            }
        }
        val targetPrayer = pickTimePrayerKey?.trim()?.takeIf { it.isNotEmpty() }?.let {
            PrayerName.fromApi(it)
        }

        if (openToday || targetPrayer != null) {
            _uiState.update {
                it.copy(
                    activeTab = MainTab.TODAY,
                    showAvatarCreator = false,
                    showGroupSettings = false,
                    showGroupPrayerLog = false
                )
            }
        }

        if (targetPrayer != null) {
            _uiState.update {
                it.copy(
                    pendingTimePickerRequest = PendingTimePickerRequest(
                        prayerDate = parsedDate?.format(DateTimeFormatter.ISO_LOCAL_DATE),
                        prayer = targetPrayer
                    )
                )
            }
        }

        val currentUser = _uiState.value.currentUser
        if (currentUser == null) {
            // Cold start before bootstrap completes: remember destination for bootstrap()
            if (parsedDate != null) pendingNotificationDate = parsedDate
            return
        }

        val tz = safeZoneId(_uiState.value.schedule?.timezone ?: _uiState.value.userLocation?.timezone)
        val targetDate = parsedDate ?: LocalDate.now(tz)
        _uiState.update { it.copy(selectedDate = targetDate) }
        loadSchedule(targetDate)
    }

    fun refreshScheduleIfDateMatches(prayerDate: String?) {
        if (_uiState.value.currentUser == null || _uiState.value.isPureSpectator) return
        val selectedDateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        if (prayerDate.isNullOrBlank() || prayerDate == selectedDateStr) {
            loadSchedule(_uiState.value.selectedDate)
        }
    }

    private fun refreshReminderSettingsFromServer() {
        val token = store.authToken ?: return
        viewModelScope.launch {
            try {
                val remote = api.getReminderSettings(_uiState.value.serverUrl, token)
                val clamped = clampReminderMinutes(remote.minutesBeforeEnd)
                val normalizedBedtime = normalizeBedtimeHHMM(remote.ishaBedtime)
                store.reminderMinutesBeforeEnd = clamped
                store.ishaBedtimeEnabled = remote.ishaBedtimeEnabled
                store.ishaBedtime = normalizedBedtime
                _uiState.update {
                    it.copy(
                        reminderMinutesBeforeEnd = clamped,
                        ishaBedtimeEnabled = remote.ishaBedtimeEnabled,
                        ishaBedtime = normalizedBedtime
                    )
                }
                if (store.remindersEnabled) {
                    PrayerReminderScheduler.rescheduleFromCache(getApplication())
                }
            } catch (_: Exception) {
                // Keep locally cached preference if offline
            }
        }
    }

    private fun refreshUpcomingReminders() {
        viewModelScope.launch {
            syncUpcomingRemindersNow()
        }
    }

    private suspend fun syncUpcomingRemindersNow() {
        val token = store.authToken ?: return
        val appContext = getApplication<Application>()
        try {
            val upcoming = api.getUpcomingSchedule(_uiState.value.serverUrl, token, days = 7)
            store.cachedUpcomingScheduleJson = upcoming.toJson().toString()
            if (store.remindersEnabled) {
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            }
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)
        } catch (_: Exception) {
            if (store.remindersEnabled) {
                PrayerReminderScheduler.rescheduleFromCache(appContext)
            }
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)
        }
    }

    private fun refreshSpectatorAlertsFromServer() {
        val token = store.authToken ?: return
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            try {
                val res = api.getSpectatorAlertSettings(_uiState.value.serverUrl, token)
                val anyEnabled = res.groups.any { it.enabled }
                store.spectatorAlertsEnabledAny = anyEnabled
                _uiState.update { it.copy(spectatorAlertGroups = res.groups) }
                if (anyEnabled) {
                    syncUpcomingSpectatorAlertsNow()
                } else {
                    store.cachedUpcomingSpectatorAlertsJson = null
                    SpectatorAlertScheduler.cancelAll(appContext)
                    BackgroundWorkCoordinator.cancelSpectatorAlertWork(appContext)
                }
            } catch (_: Exception) {
                if (store.spectatorAlertsEnabledAny) {
                    SpectatorAlertScheduler.rescheduleFromCache(appContext)
                }
            }
        }
    }

    private suspend fun syncUpcomingSpectatorAlertsNow() {
        val token = store.authToken ?: return
        val appContext = getApplication<Application>()
        if (!store.spectatorAlertsEnabledAny) {
            store.cachedUpcomingSpectatorAlertsJson = null
            SpectatorAlertScheduler.cancelAll(appContext)
            return
        }
        try {
            val upcoming = api.getUpcomingSpectatorAlerts(_uiState.value.serverUrl, token, days = 7)
            store.cachedUpcomingSpectatorAlertsJson = upcoming.toJson().toString()
            SpectatorAlertScheduler.rescheduleFromCache(appContext)
        } catch (_: Exception) {
            SpectatorAlertScheduler.rescheduleFromCache(appContext)
        }
    }

    private fun computePureSpectator(
        groups: List<GroupSummary>,
        userLocation: UserLocation?
    ): Boolean = isPureSpectator(
        groups = groups,
        userLocation = userLocation,
        hasOptedIntoTracking = store.hasOptedIntoTracking
    )

    private fun applySpectatorTransitionSideEffects(
        wasPure: Boolean,
        nowPure: Boolean,
        triggerParticipantSync: Boolean = true
    ) {
        store.isPureSpectator = nowPure
        val appContext = getApplication<Application>()
        if (nowPure && !wasPure) {
            PrayerReminderScheduler.cancelAll(appContext)
            BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)
        } else if (!nowPure && wasPure) {
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)
            if (triggerParticipantSync && _uiState.value.currentUser != null) {
                refreshReminderSettingsFromServer()
                loadSchedule(_uiState.value.selectedDate)
                refreshUpcomingReminders()
            }
        }
    }

    private fun sanitizeLogsForGroup(
        logsState: GroupPrayerLogsUiState,
        group: GroupDetail
    ): Pair<GroupPrayerLogsUiState, Boolean> {
        val currentFilterUid = logsState.filter.userId ?: return logsState to false
        val stillCompeting = filterCompetingMembers(group.members).any { it.userId == currentFilterUid }
        if (stillCompeting) return logsState to false
        return logsState.copy(
            filter = logsState.filter.copy(userId = null),
            loadedFilter = null,
            response = null,
            items = emptyList(),
            summary = GroupPrayerLogsSummary(),
            isMonthComplete = false,
            nextCursor = null,
            hasMore = false
        ) to true
    }

    private fun fetchInvitePreview(code: String) {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty() || _uiState.value.currentUser != null) return
        invitePreviewJob?.cancel()
        invitePreviewJob = viewModelScope.launch {
            _uiState.update { it.copy(loadingInvitePreview = true) }
            try {
                val preview = api.previewInvite(_uiState.value.serverUrl, cleanCode)
                if (_uiState.value.pendingInviteCode.equals(cleanCode, ignoreCase = true) &&
                    _uiState.value.currentUser == null
                ) {
                    _uiState.update {
                        it.copy(
                            pendingInvitePreview = preview,
                            loadingInvitePreview = false
                        )
                    }
                } else {
                    _uiState.update { it.copy(loadingInvitePreview = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        pendingInvitePreview = null,
                        loadingInvitePreview = false
                    )
                }
            }
        }
    }

    fun enablePersonalTracking() {
        val wasPure = _uiState.value.isPureSpectator
        store.hasOptedIntoTracking = true
        store.isPureSpectator = false
        val tz = safeZoneId(_uiState.value.userLocation?.timezone)
        val today = LocalDate.now(tz)
        _uiState.update {
            it.copy(
                isPureSpectator = false,
                activeTab = MainTab.TODAY,
                selectedDate = today,
                showGroupSettings = false,
                showGroupPrayerLog = false,
                statusMessage = "Prayer tracking enabled"
            )
        }
        val appContext = getApplication<Application>()
        PrayerRowWidgetUpdater.updateAll(appContext)
        DayLandscapeWidgetUpdater.updateAll(appContext)
        if (_uiState.value.currentUser != null) {
            refreshReminderSettingsFromServer()
            loadSchedule(today)
            refreshUpcomingReminders()
        } else if (wasPure) {
            store.isPureSpectator = false
        }
    }

    private fun bootstrap() {
        viewModelScope.launch {
            val baseUrl = store.serverUrl
            fetchServerConfig(baseUrl)
            if (!store.authToken.isNullOrBlank()) {
                hydrateStoredSession(baseUrl)
            } else {
                store.pendingInviteCode?.takeIf { it.isNotBlank() }?.let { pending ->
                    fetchInvitePreview(pending)
                }
            }
        }
    }

    private suspend fun fetchServerConfig(baseUrl: String): Boolean {
        return try {
            val cfg = api.getConfig(baseUrl)
            liveConfigLoaded = true
            store.setCachedAuthConfig(baseUrl, cfg.auth)
            _uiState.update {
                it.copy(
                    serverConfig = cfg,
                    isLoadingConfig = false,
                    configLoadError = null
                )
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isLoadingConfig = false,
                    configLoadError = formatConfigLoadError(baseUrl, e)
                )
            }
            false
        }
    }

    private suspend fun hydrateStoredSession(baseUrl: String) {
        val token = store.authToken ?: return
        _uiState.update { it.copy(isLoading = true, authError = null) }
        try {
            val user = api.getMe(baseUrl, token)
            val activeToken = store.authToken ?: token
            val pending = store.pendingInviteCode?.trim()?.takeIf { it.isNotEmpty() }
            var joinedGroup: GroupDetail? = null
            var joinError: String? = null
            if (pending != null) {
                store.pendingInviteCode = null
                try {
                    joinedGroup = api.joinInvite(baseUrl, activeToken, pending)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    joinError = e.message ?: "Failed to join group"
                }
            }

            var groups = api.listGroups(baseUrl, activeToken)
            if (joinedGroup != null) {
                groups = syncGroupsWithDetail(groups, joinedGroup)
            }

            val pureSpectator = computePureSpectator(groups, user.location)
            store.isPureSpectator = pureSpectator

            val notifDate = pendingNotificationDate
            pendingNotificationDate = null
            val alertGroupId = pendingSpectatorAlertGroupId
            pendingSpectatorAlertGroupId = null
            val tz = safeZoneId(user.location?.timezone)
            val initialDate = notifDate ?: LocalDate.now(tz)
            val joinedDate = joinedGroup?.let { LocalDate.now(safeZoneId(it.timezone)) }
            val joinedMonth = joinedDate?.let { YearMonth.from(it) }
            if (joinedGroup != null) {
                store.activeGroupId = joinedGroup.id
            }

            val resolvedTab = when {
                joinedGroup != null -> MainTab.LEADERBOARD
                alertGroupId != null -> MainTab.LEADERBOARD
                pureSpectator -> MainTab.LEADERBOARD
                else -> coerceActiveTab(_uiState.value.activeTab, pureSpectator)
            }
            val joinStatusMsg = joinedGroup?.let { g ->
                if (g.isSpectator) "Joined \"${g.name}\" as Spectator" else "Joined \"${g.name}\""
            }

            invitePreviewJob?.cancel()
            _uiState.update { state ->
                state.copy(
                    currentUser = user,
                    userLocation = user.location,
                    groups = groups,
                    activeGroup = joinedGroup ?: state.activeGroup,
                    selectedLeaderboardDate = joinedDate ?: state.selectedLeaderboardDate,
                    selectedMonth = joinedMonth ?: state.selectedMonth,
                    leaderboard = if (joinedGroup != null) null else state.leaderboard,
                    groupPrayerLogs = if (joinedGroup != null) GroupPrayerLogsUiState() else state.groupPrayerLogs,
                    latestInvite = if (joinedGroup != null) null else state.latestInvite,
                    selectedDate = initialDate,
                    isPureSpectator = pureSpectator,
                    activeTab = resolvedTab,
                    pendingInviteCode = null,
                    pendingInviteRoleHint = null,
                    pendingInvitePreview = null,
                    loadingInvitePreview = false,
                    pendingTimePickerRequest = if (pureSpectator) null else state.pendingTimePickerRequest,
                    isLoading = false,
                    authError = null,
                    errorMessage = joinError ?: state.errorMessage,
                    statusMessage = joinStatusMsg ?: state.statusMessage
                )
            }

            val appContext = getApplication<Application>()
            if (pureSpectator) {
                PrayerReminderScheduler.cancelAll(appContext)
                BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
            } else {
                refreshReminderSettingsFromServer()
                loadSchedule(initialDate)
                refreshUpcomingReminders()
            }
            if (groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                refreshSpectatorAlertsFromServer()
            }

            if (joinedGroup != null && joinedDate != null) {
                loadLeaderboard(joinedGroup.id, joinedDate)
            } else {
                val savedGroupId = store.activeGroupId
                val targetGroupId = alertGroupId?.takeIf { id -> groups.any { it.id == id } }
                    ?: savedGroupId?.takeIf { id -> groups.any { it.id == id } }
                    ?: groups.firstOrNull()?.id
                if (targetGroupId != null) {
                    openGroup(
                        targetGroupId,
                        switchToLeaderboard = pureSpectator || alertGroupId != null
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.statusCode == 401) {
                val appContext = getApplication<Application>()
                PrayerReminderScheduler.cancelAll(appContext)
                SpectatorAlertScheduler.cancelAll(appContext)
                BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
                BackgroundWorkCoordinator.cancelSpectatorAlertWork(appContext)
                store.clearAuth()
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
                val pendingCode = store.pendingInviteCode?.takeIf { it.isNotBlank() }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        currentUser = null,
                        isPureSpectator = false,
                        activeTab = MainTab.TODAY,
                        pendingInviteCode = pendingCode
                    )
                }
                if (pendingCode != null) {
                    fetchInvitePreview(pendingCode)
                }
            } else {
                // Transient server/refresh outage: never clear stored credentials.
                val msg = e.message ?: "Failed to load session"
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = msg,
                        errorMessage = if (it.currentUser != null) msg else null
                    )
                }
            }
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to load session"
            _uiState.update {
                it.copy(
                    isLoading = false,
                    authError = msg,
                    errorMessage = if (it.currentUser != null) msg else null
                )
            }
        }
    }

    private fun handleSessionExpired(message: String) {
        prayerLogsJob?.cancel()
        val appContext = getApplication<Application>()
        PrayerReminderScheduler.cancelAll(appContext)
        SpectatorAlertScheduler.cancelAll(appContext)
        BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
        BackgroundWorkCoordinator.cancelSpectatorAlertWork(appContext)
        _uiState.update { state ->
            SalawatUiState(
                serverUrl = state.serverUrl,
                serverConfig = state.serverConfig,
                isLoadingConfig = state.isLoadingConfig,
                configLoadError = state.configLoadError,
                authError = message,
                pendingInviteCode = state.pendingInviteCode,
                themeMode = state.themeMode,
                timeFormatMode = state.timeFormatMode,
                remindersEnabled = state.remindersEnabled,
                reminderMinutesBeforeEnd = state.reminderMinutesBeforeEnd,
                ishaBedtimeEnabled = state.ishaBedtimeEnabled,
                ishaBedtime = state.ishaBedtime
            )
        }
        PrayerRowWidgetUpdater.updateAll(appContext)
        DayLandscapeWidgetUpdater.updateAll(appContext)
    }

    private suspend fun resolveAuthConfig(): Pair<ServerConfig?, AuthConfig> {
        val baseUrl = _uiState.value.serverUrl
        val current = _uiState.value.serverConfig
        if (current != null && liveConfigLoaded) {
            return current to current.auth
        }
        return try {
            val fetched = api.getConfig(baseUrl)
            liveConfigLoaded = true
            store.setCachedAuthConfig(baseUrl, fetched.auth)
            _uiState.update {
                it.copy(
                    serverConfig = fetched,
                    isLoadingConfig = false,
                    configLoadError = null
                )
            }
            fetched to fetched.auth
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val loadError = formatConfigLoadError(baseUrl, e)
            _uiState.update {
                it.copy(
                    isLoadingConfig = false,
                    configLoadError = loadError
                )
            }
            val scopedCachedAuth = current?.auth ?: store.getCachedAuthConfig(baseUrl)
            if (scopedCachedAuth != null) {
                current to scopedCachedAuth
            } else {
                throw IllegalStateException(loadError, e)
            }
        }
    }

    fun handleInviteUri(uri: Uri?) {
        if (uri == null) return
        val parsed = InviteLinkParser.parse(uri.toString()) ?: return
        store.pendingInviteCode = parsed.code
        _uiState.update {
            it.copy(
                pendingInviteCode = parsed.code,
                pendingInviteRoleHint = parsed.roleHint,
                pendingInvitePreview = null,
                statusMessage = if (it.currentUser == null) "Invite code ${parsed.code} ready" else it.statusMessage
            )
        }
        if (_uiState.value.currentUser != null) {
            joinInviteInput(parsed.code)
        } else {
            fetchInvitePreview(parsed.code)
        }
    }

    fun handleAuthCallbackUri(uri: Uri?) {
        val callback = parseAuthCallbackUrl(uri?.toString()) ?: return
        val pending = store.pendingPkceAuth
        // Always consume pending PKCE state immediately so codes can never be replayed.
        store.pendingPkceAuth = null

        if (!callback.error.isNullOrBlank()) {
            val desc = callback.errorDescription ?: "Sign-in cancelled or failed (${callback.error})"
            _uiState.update { it.copy(isLoading = false, authError = desc, errorMessage = null) }
            return
        }

        if (
            pending == null ||
            pending.isExpired() ||
            callback.state != pending.state ||
            callback.code.isNullOrBlank()
        ) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    authError = "Sign-in session expired or did not match. Please try again.",
                    errorMessage = null
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val (_, authConfig) = resolveAuthConfig()
                val provider = authRegistry.resolve(authConfig)
                val result = provider.exchangeAuthorizationCode(
                    config = authConfig,
                    code = callback.code,
                    pendingPkce = pending
                )
                completeAuthSignIn(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Browser sign-in failed",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val (serverCfg, authCfg) = resolveAuthConfig()
                val googleClientId = authCfg.googleClientId
                    ?: serverCfg?.googleClientId
                    ?: BuildConfig.GOOGLE_WEB_CLIENT_ID.takeIf { it.isNotBlank() }

                when (val res = GoogleAuthHelper.signIn(activityContext, webClientIdOverride = googleClientId)) {
                    is GoogleSignInResult.Error -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                authError = res.message,
                                errorMessage = null
                            )
                        }
                    }
                    is GoogleSignInResult.Success -> {
                        val provider = authRegistry.resolve(authCfg)
                        val result = provider.signInWithGoogleIdToken(
                            serverUrl = _uiState.value.serverUrl,
                            config = authCfg,
                            idToken = res.idToken
                        )
                        completeAuthSignIn(result)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Google login failed",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun signInWithPassword(email: String, password: String) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.isEmpty()) {
            _uiState.update {
                it.copy(
                    authError = "Please enter your email and password",
                    errorMessage = null
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val (_, authCfg) = resolveAuthConfig()
                val provider = authRegistry.resolve(authCfg)
                val result = provider.signInWithPassword(
                    serverUrl = _uiState.value.serverUrl,
                    config = authCfg,
                    email = cleanEmail,
                    password = password
                )
                completeAuthSignIn(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Sign-in failed",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun registerWithPassword(email: String, password: String, displayName: String) {
        val cleanName = displayName.trim()
        val cleanEmail = email.trim()
        if (cleanName.isEmpty() || cleanEmail.isEmpty() || password.isEmpty()) {
            _uiState.update {
                it.copy(
                    authError = "Please fill in your name, email, and password",
                    errorMessage = null
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val (_, authCfg) = resolveAuthConfig()
                val provider = authRegistry.resolve(authCfg)
                val result = provider.registerWithPassword(
                    serverUrl = _uiState.value.serverUrl,
                    config = authCfg,
                    email = cleanEmail,
                    password = password,
                    displayName = cleanName
                )
                completeAuthSignIn(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Account creation failed",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun signInWithBrowser(activityContext: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val (_, authCfg) = resolveAuthConfig()
                val provider = authRegistry.resolve(authCfg)
                val request = provider.buildBrowserAuthIntent(
                    config = authCfg,
                    redirectUri = DEFAULT_ANDROID_REDIRECT_URI
                )
                store.pendingPkceAuth = request.pendingPkce
                val launched = CustomTabLauncher.launch(activityContext, request.authorizeUrl)
                if (!launched) {
                    store.pendingPkceAuth = null
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            authError = "No browser app found to open sign-in.",
                            errorMessage = null
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoading = false) }
                }
            } catch (e: CancellationException) {
                store.pendingPkceAuth = null
                throw e
            } catch (e: Exception) {
                store.pendingPkceAuth = null
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Unable to launch sign-in",
                        errorMessage = null
                    )
                }
            }
        }
    }

    fun openAccountManagement(activityContext: Context) {
        val accountUrl = _uiState.value.serverConfig?.auth?.endpoints?.accountUrl ?: return
        val launched = CustomTabLauncher.launch(activityContext, accountUrl)
        if (!launched) {
            _uiState.update { it.copy(errorMessage = "No browser app found to open account settings.") }
        }
    }

    fun signInDev(displayName: String, email: String?) {
        if (displayName.isBlank()) {
            _uiState.update { it.copy(authError = "Please enter your name", errorMessage = null) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, authError = null, errorMessage = null) }
            try {
                val auth = api.authDev(_uiState.value.serverUrl, displayName.trim(), email?.trim())
                completeAuthSignIn(
                    AuthSignInResult(
                        tokens = AuthTokens(
                            accessToken = auth.token,
                            refreshToken = null,
                            expiresAtMillis = null,
                            providerMode = AUTH_MODE_BUILTIN
                        ),
                        user = auth.user
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authError = e.message ?: "Dev sign-in failed",
                        errorMessage = null
                    )
                }
            }
        }
    }

    private suspend fun completeAuthSignIn(result: AuthSignInResult) {
        store.saveTokens(result.tokens)
        try {
            // Canonical User Fetch Rule: external auth flows return user = null,
            // so Salawat GET /api/me always resolves the canonical user profile & location.
            val user = result.user ?: api.getMe(_uiState.value.serverUrl, result.tokens.accessToken)
            val activeToken = store.authToken ?: result.tokens.accessToken
            completeLogin(activeToken, user)
        } catch (e: Exception) {
            store.clearAuth()
            throw e
        }
    }

    private suspend fun completeLogin(token: String, user: User) {
        val baseUrl = _uiState.value.serverUrl
        val pending = store.pendingInviteCode?.trim()?.takeIf { it.isNotEmpty() }
        var joinedGroup: GroupDetail? = null
        var joinError: String? = null
        if (pending != null) {
            store.pendingInviteCode = null
            try {
                joinedGroup = api.joinInvite(baseUrl, token, pending)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                joinError = e.message ?: "Failed to join group"
            }
        }

        var groups = api.listGroups(baseUrl, token)
        if (joinedGroup != null) {
            groups = syncGroupsWithDetail(groups, joinedGroup)
        }

        val pureSpectator = computePureSpectator(groups, user.location)
        store.isPureSpectator = pureSpectator

        val tz = safeZoneId(user.location?.timezone)
        val today = LocalDate.now(tz)
        val joinedDate = joinedGroup?.let { LocalDate.now(safeZoneId(it.timezone)) }
        val joinedMonth = joinedDate?.let { YearMonth.from(it) }
        if (joinedGroup != null) {
            store.activeGroupId = joinedGroup.id
        }

        val resolvedTab = if (joinedGroup != null || pureSpectator) {
            MainTab.LEADERBOARD
        } else {
            MainTab.TODAY
        }
        val statusMsg = when {
            joinedGroup != null && joinedGroup.isSpectator -> "Joined \"${joinedGroup.name}\" as Spectator"
            joinedGroup != null -> "Joined \"${joinedGroup.name}\""
            else -> "Welcome, ${user.displayName}"
        }

        invitePreviewJob?.cancel()
        _uiState.update {
            it.copy(
                currentUser = user,
                userLocation = user.location,
                groups = groups,
                activeGroup = joinedGroup,
                selectedLeaderboardDate = joinedDate ?: it.selectedLeaderboardDate,
                selectedMonth = joinedMonth ?: it.selectedMonth,
                leaderboard = null,
                selectedDate = today,
                isPureSpectator = pureSpectator,
                activeTab = resolvedTab,
                pendingInviteCode = null,
                pendingInviteRoleHint = null,
                pendingInvitePreview = null,
                loadingInvitePreview = false,
                pendingTimePickerRequest = if (pureSpectator) null else it.pendingTimePickerRequest,
                showGroupSettings = false,
                showGroupPrayerLog = false,
                groupPrayerLogs = GroupPrayerLogsUiState(),
                latestInvite = null,
                isLoading = false,
                authError = null,
                configLoadError = null,
                errorMessage = joinError,
                statusMessage = statusMsg
            )
        }

        val appContext = getApplication<Application>()
        if (pureSpectator) {
            PrayerReminderScheduler.cancelAll(appContext)
            BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
            PrayerRowWidgetUpdater.updateAll(appContext)
            DayLandscapeWidgetUpdater.updateAll(appContext)
        } else {
            refreshReminderSettingsFromServer()
            loadSchedule(today)
            refreshUpcomingReminders()
        }
        if (groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
            refreshSpectatorAlertsFromServer()
        }

        if (joinedGroup != null && joinedDate != null) {
            loadLeaderboard(joinedGroup.id, joinedDate)
        } else if (groups.isNotEmpty()) {
            val savedGroupId = store.activeGroupId
            val targetGroupId = savedGroupId?.takeIf { id -> groups.any { it.id == id } }
                ?: groups.first().id
            openGroup(targetGroupId, switchToLeaderboard = pureSpectator)
        }
    }

    fun signOut() {
        prayerLogsJob?.cancel()
        val token = store.authToken
        val refreshToken = store.refreshToken
        val providerMode = store.authProviderMode
        val baseUrl = _uiState.value.serverUrl
        val authConfig = _uiState.value.serverConfig?.auth ?: store.getCachedAuthConfig(baseUrl)
        val appContext = getApplication<Application>()
        PrayerReminderScheduler.cancelAll(appContext)
        SpectatorAlertScheduler.cancelAll(appContext)
        BackgroundWorkCoordinator.cancelPersonalTrackingWork(appContext)
        BackgroundWorkCoordinator.cancelSpectatorAlertWork(appContext)
        store.clearAuth()
        _uiState.update {
            SalawatUiState(
                serverUrl = baseUrl,
                serverConfig = it.serverConfig,
                isLoadingConfig = it.serverConfig == null,
                pendingInviteCode = it.pendingInviteCode,
                themeMode = it.themeMode,
                timeFormatMode = it.timeFormatMode,
                remindersEnabled = it.remindersEnabled,
                reminderMinutesBeforeEnd = it.reminderMinutesBeforeEnd,
                ishaBedtimeEnabled = it.ishaBedtimeEnabled,
                ishaBedtime = it.ishaBedtime
            )
        }
        viewModelScope.launch {
            if (authConfig != null && authConfig.isOidc && (providerMode == AUTH_MODE_OIDC || isJwtToken(token))) {
                authRegistry.resolve(authConfig).logout(
                    serverUrl = baseUrl,
                    config = authConfig,
                    accessToken = token,
                    refreshToken = refreshToken
                )
            }
            if (!token.isNullOrBlank() && !isJwtToken(token)) {
                api.logout(baseUrl, token)
            }
            if (!liveConfigLoaded) {
                fetchServerConfig(baseUrl)
            }
        }
        PrayerRowWidgetUpdater.updateAll(getApplication())
        DayLandscapeWidgetUpdater.updateAll(getApplication())
    }

    fun selectTab(tab: MainTab) {
        val isPure = _uiState.value.isPureSpectator
        val effectiveTab = coerceActiveTab(tab, isPure)
        _uiState.update { it.copy(activeTab = effectiveTab, showGroupSettings = false, showGroupPrayerLog = false) }
        when (effectiveTab) {
            MainTab.TODAY -> {
                if (!isPure) {
                    loadSchedule(_uiState.value.selectedDate)
                }
            }
            MainTab.LEADERBOARD -> {
                val activeId = _uiState.value.activeGroup?.id
                if (activeId != null) {
                    refreshActiveGroup()
                    loadLeaderboard(activeId, clampedSelectedLeaderboardDate())
                    refreshGroups()
                } else {
                    val fallbackId = store.activeGroupId?.takeIf { id ->
                        _uiState.value.groups.any { it.id == id }
                    } ?: _uiState.value.groups.firstOrNull()?.id
                    if (fallbackId != null) {
                        openGroup(fallbackId, switchToLeaderboard = false)
                    } else {
                        refreshGroups()
                    }
                }
            }
            MainTab.SETTINGS -> {
                refreshMyLocation()
                if (!isPure) {
                    refreshReminderSettingsFromServer()
                }
                if (_uiState.value.groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                }
            }
        }
    }

    private fun refreshMyLocation() {
        val token = store.authToken ?: return
        viewModelScope.launch {
            try {
                val res = api.getMyLocation(_uiState.value.serverUrl, token)
                val wasPure = _uiState.value.isPureSpectator
                var nowPure = wasPure
                _uiState.update { state ->
                    nowPure = computePureSpectator(state.groups, res.location)
                    state.copy(
                        userLocation = res.location,
                        currentUser = state.currentUser?.copy(location = res.location),
                        isPureSpectator = nowPure,
                        activeTab = coerceActiveTab(state.activeTab, nowPure)
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
            } catch (_: Exception) {
                // Keep cached location when offline
            }
        }
    }

    fun leaveGroup() {
        val token = store.authToken ?: return
        val group = _uiState.value.activeGroup ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val res = api.leaveGroup(_uiState.value.serverUrl, token, group.id)
                val remainingGroups = try {
                    api.listGroups(_uiState.value.serverUrl, token)
                } catch (_: Exception) {
                    _uiState.value.groups.filterNot { it.id == group.id }
                }
                val nextGroupId = remainingGroups.firstOrNull()?.id
                store.activeGroupId = nextGroupId
                val msg = when {
                    group.isSpectator -> "Stopped watching \"${group.name}\""
                    res.groupDeleted -> "Left and deleted \"${group.name}\""
                    else -> "You left \"${group.name}\""
                }
                prayerLogsJob?.cancel()
                val wasPure = _uiState.value.isPureSpectator
                val nowPure = computePureSpectator(remainingGroups, _uiState.value.userLocation)
                _uiState.update { state ->
                    val nextTab = if (remainingGroups.isEmpty() && wasPure) {
                        MainTab.LEADERBOARD
                    } else {
                        coerceActiveTab(state.activeTab, nowPure)
                    }
                    state.copy(
                        groups = remainingGroups,
                        activeGroup = null,
                        leaderboard = null,
                        groupPrayerLogs = GroupPrayerLogsUiState(),
                        latestInvite = null,
                        isPureSpectator = nowPure,
                        activeTab = nextTab,
                        showGroupSettings = false,
                        showGroupPrayerLog = false,
                        isLoading = false,
                        statusMessage = msg
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                if (remainingGroups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                } else {
                    _uiState.update { it.copy(spectatorAlertGroups = emptyList()) }
                }
                if (nextGroupId != null) {
                    openGroup(nextGroupId, switchToLeaderboard = false)
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to leave group"
                    )
                }
            }
        }
    }

    fun kickMember(userId: String, displayName: String? = null) {
        val token = store.authToken ?: return
        val group = _uiState.value.activeGroup ?: return
        val targetName = displayName
            ?: group.members.firstOrNull { it.userId == userId }?.displayName
            ?: "Member"
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.kickMember(_uiState.value.serverUrl, token, group.id, userId)
                val wasPure = _uiState.value.isPureSpectator
                var nowPure = wasPure
                _uiState.update { state ->
                    val syncedGroups = syncGroupsWithDetail(state.groups, updated)
                    nowPure = computePureSpectator(syncedGroups, state.userLocation)
                    val (updatedLogs, _) = sanitizeLogsForGroup(state.groupPrayerLogs, updated)
                    state.copy(
                        groups = syncedGroups,
                        activeGroup = updated,
                        groupPrayerLogs = updatedLogs,
                        isPureSpectator = nowPure,
                        activeTab = coerceActiveTab(state.activeTab, nowPure),
                        isLoading = false,
                        statusMessage = "Removed $targetName from \"${updated.name}\""
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                refreshGroups()
                loadLeaderboard(updated.id, clampedSelectedLeaderboardDate(updated.timezone))
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to remove member"
                    )
                }
            }
        }
    }

    fun updateMemberRole(
        groupId: String,
        userId: String,
        role: String,
        displayName: String? = null
    ) {
        val token = store.authToken ?: return
        val currentGroup = _uiState.value.activeGroup
        val targetName = displayName
            ?: currentGroup?.members?.firstOrNull { it.userId == userId }?.displayName
            ?: "Member"
        val targetRole = GroupRole.fromApi(role)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.updateMemberRole(_uiState.value.serverUrl, token, groupId, userId, role)
                val wasPure = _uiState.value.isPureSpectator
                var nowPure = wasPure
                var filterCleared = false
                _uiState.update { state ->
                    val syncedGroups = syncGroupsWithDetail(state.groups, updated)
                    nowPure = computePureSpectator(syncedGroups, state.userLocation)
                    val (updatedLogs, cleared) = sanitizeLogsForGroup(state.groupPrayerLogs, updated)
                    filterCleared = cleared
                    state.copy(
                        groups = syncedGroups,
                        activeGroup = if (state.activeGroup?.id == updated.id) updated else state.activeGroup,
                        groupPrayerLogs = updatedLogs,
                        isPureSpectator = nowPure,
                        activeTab = coerceActiveTab(state.activeTab, nowPure),
                        isLoading = false,
                        statusMessage = if (targetRole.isSpectator) {
                            "$targetName is now a Spectator"
                        } else {
                            "$targetName is now a Competing Member"
                        }
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                refreshGroups()
                if (_uiState.value.groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                } else {
                    _uiState.update { it.copy(spectatorAlertGroups = emptyList()) }
                }
                if (_uiState.value.activeGroup?.id == updated.id) {
                    loadLeaderboard(updated.id, clampedSelectedLeaderboardDate(updated.timezone))
                    if (filterCleared && _uiState.value.showGroupPrayerLog) {
                        loadGroupPrayerLogs(reset = true)
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to update role"
                    )
                }
            }
        }
    }

    fun refreshGroups() {
        val token = store.authToken ?: return
        viewModelScope.launch {
            try {
                val groups = api.listGroups(_uiState.value.serverUrl, token)
                val wasPure = _uiState.value.isPureSpectator
                val nowPure = computePureSpectator(groups, _uiState.value.userLocation)
                _uiState.update {
                    it.copy(
                        groups = groups,
                        isPureSpectator = nowPure,
                        activeTab = coerceActiveTab(it.activeTab, nowPure)
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                if (groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                } else {
                    _uiState.update { it.copy(spectatorAlertGroups = emptyList()) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to load groups") }
            }
        }
    }

    fun createGroup(
        name: String,
        timezone: String? = null
    ) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.createGroup(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    name = name,
                    timezone = timezone
                )
                val groups = syncGroupsWithDetail(api.listGroups(_uiState.value.serverUrl, token), group)
                store.activeGroupId = group.id
                val tz = safeZoneId(group.timezone)
                val todayInGroup = LocalDate.now(tz)
                val month = YearMonth.from(todayInGroup)
                prayerLogsJob?.cancel()
                val wasPure = _uiState.value.isPureSpectator
                val nowPure = computePureSpectator(groups, _uiState.value.userLocation)
                _uiState.update {
                    it.copy(
                        groups = groups,
                        activeGroup = group,
                        selectedLeaderboardDate = todayInGroup,
                        selectedMonth = month,
                        leaderboard = null,
                        groupPrayerLogs = GroupPrayerLogsUiState(),
                        latestInvite = null,
                        isPureSpectator = nowPure,
                        activeTab = MainTab.LEADERBOARD,
                        showGroupSettings = false,
                        showGroupPrayerLog = false,
                        isLoading = false,
                        statusMessage = "Group \"${group.name}\" created"
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                if (groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                }
                loadLeaderboard(group.id, todayInGroup)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to create group")
                }
            }
        }
    }

    fun joinInviteInput(rawInput: String) {
        val parsed = InviteLinkParser.parse(rawInput)
        if (parsed == null) {
            _uiState.update { it.copy(errorMessage = "Invalid invite link or code") }
            return
        }
        val token = store.authToken ?: run {
            store.pendingInviteCode = parsed.code
            _uiState.update {
                it.copy(
                    pendingInviteCode = parsed.code,
                    pendingInviteRoleHint = parsed.roleHint,
                    pendingInvitePreview = null
                )
            }
            fetchInvitePreview(parsed.code)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.joinInvite(_uiState.value.serverUrl, token, parsed.code)
                val groups = syncGroupsWithDetail(api.listGroups(_uiState.value.serverUrl, token), group)
                store.pendingInviteCode = null
                store.activeGroupId = group.id
                val tz = safeZoneId(group.timezone)
                val todayInGroup = LocalDate.now(tz)
                val month = YearMonth.from(todayInGroup)
                prayerLogsJob?.cancel()
                invitePreviewJob?.cancel()
                val wasPure = _uiState.value.isPureSpectator
                val nowPure = computePureSpectator(groups, _uiState.value.userLocation)
                _uiState.update {
                    it.copy(
                        pendingInviteCode = null,
                        pendingInviteRoleHint = null,
                        pendingInvitePreview = null,
                        loadingInvitePreview = false,
                        groups = groups,
                        activeGroup = group,
                        selectedLeaderboardDate = todayInGroup,
                        selectedMonth = month,
                        leaderboard = null,
                        groupPrayerLogs = GroupPrayerLogsUiState(),
                        latestInvite = null,
                        isPureSpectator = nowPure,
                        activeTab = MainTab.LEADERBOARD,
                        showGroupSettings = false,
                        showGroupPrayerLog = false,
                        isLoading = false,
                        statusMessage = if (group.isSpectator) {
                            "Joined \"${group.name}\" as Spectator"
                        } else {
                            "Joined \"${group.name}\""
                        }
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                if (groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                }
                loadLeaderboard(group.id, todayInGroup)
            } catch (e: Exception) {
                store.pendingInviteCode = null
                _uiState.update {
                    it.copy(
                        pendingInviteCode = null,
                        pendingInviteRoleHint = null,
                        pendingInvitePreview = null,
                        loadingInvitePreview = false,
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to join group"
                    )
                }
            }
        }
    }

    fun openGroup(groupId: String, switchToLeaderboard: Boolean = true) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.getGroup(_uiState.value.serverUrl, token, groupId)
                store.activeGroupId = group.id
                val tz = safeZoneId(group.timezone)
                val todayInGroup = LocalDate.now(tz)
                val month = YearMonth.from(todayInGroup)
                prayerLogsJob?.cancel()
                val wasPure = _uiState.value.isPureSpectator
                var nowPure = wasPure
                _uiState.update { state ->
                    val syncedGroups = syncGroupsWithDetail(state.groups, group)
                    nowPure = computePureSpectator(syncedGroups, state.userLocation)
                    val baseLogs = if (state.groupPrayerLogs.groupId == group.id) {
                        sanitizeLogsForGroup(state.groupPrayerLogs, group).first
                    } else {
                        GroupPrayerLogsUiState()
                    }
                    val targetTab = if (switchToLeaderboard) {
                        MainTab.LEADERBOARD
                    } else {
                        coerceActiveTab(state.activeTab, nowPure)
                    }
                    state.copy(
                        groups = syncedGroups,
                        activeGroup = group,
                        selectedLeaderboardDate = todayInGroup,
                        selectedMonth = month,
                        leaderboard = state.leaderboard?.takeIf { lb -> lb.groupId == group.id },
                        groupPrayerLogs = baseLogs,
                        latestInvite = null,
                        isPureSpectator = nowPure,
                        showGroupSettings = false,
                        showGroupPrayerLog = false,
                        activeTab = targetTab,
                        isLoading = false
                    )
                }
                applySpectatorTransitionSideEffects(wasPure, nowPure)
                if (group.isSpectator || _uiState.value.groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                    refreshSpectatorAlertsFromServer()
                }
                loadLeaderboard(group.id, todayInGroup)
            } catch (e: ApiException) {
                if (e.statusCode == 403 || e.statusCode == 404) {
                    handleRemovedFromGroup(token, groupId, e.message, requireActiveMatch = false)
                } else {
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = e.message ?: "Failed to open group")
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to open group")
                }
            }
        }
    }

    fun refreshActiveGroup() {
        val token = store.authToken ?: return
        val previousGroup = _uiState.value.activeGroup ?: return
        val groupId = previousGroup.id
        val wasSpectator = previousGroup.isSpectator
        viewModelScope.launch {
            try {
                val group = api.getGroup(_uiState.value.serverUrl, token, groupId)
                if (_uiState.value.activeGroup?.id == groupId) {
                    val wasPure = _uiState.value.isPureSpectator
                    var nowPure = wasPure
                    var filterCleared = false
                    _uiState.update { state ->
                        val syncedGroups = syncGroupsWithDetail(state.groups, group)
                        nowPure = computePureSpectator(syncedGroups, state.userLocation)
                        val (sanitizedLogs, cleared) = sanitizeLogsForGroup(state.groupPrayerLogs, group)
                        filterCleared = cleared
                        state.copy(
                            groups = syncedGroups,
                            activeGroup = group,
                            groupPrayerLogs = sanitizedLogs,
                            isPureSpectator = nowPure,
                            activeTab = coerceActiveTab(state.activeTab, nowPure)
                        )
                    }
                    applySpectatorTransitionSideEffects(wasPure, nowPure)
                    if (wasSpectator != group.isSpectator) {
                        if (group.isSpectator || _uiState.value.groups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
                            refreshSpectatorAlertsFromServer()
                        } else {
                            _uiState.update { it.copy(spectatorAlertGroups = emptyList()) }
                        }
                    }
                    if (filterCleared && _uiState.value.showGroupPrayerLog) {
                        loadGroupPrayerLogs(reset = true)
                    }
                }
            } catch (e: ApiException) {
                if (e.statusCode == 403 || e.statusCode == 404) {
                    handleRemovedFromGroup(token, groupId, e.message, requireActiveMatch = true)
                } else {
                    _uiState.update { it.copy(errorMessage = e.message ?: "Failed to refresh group") }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to refresh group") }
            }
        }
    }

    private suspend fun handleRemovedFromGroup(
        token: String,
        groupId: String,
        message: String?,
        requireActiveMatch: Boolean
    ) {
        if (requireActiveMatch && _uiState.value.activeGroup?.id != groupId) {
            _uiState.update { it.copy(isLoading = false) }
            return
        }
        // Detach immediately so concurrent 403/404s from refreshActiveGroup + loadLeaderboard
        // only execute recovery once.
        prayerLogsJob?.cancel()
        val wasPure = _uiState.value.isPureSpectator
        _uiState.update {
            it.copy(
                activeGroup = null,
                leaderboard = null,
                groupPrayerLogs = GroupPrayerLogsUiState(),
                latestInvite = null,
                showGroupSettings = false,
                showGroupPrayerLog = false
            )
        }
        val remainingGroups = try {
            api.listGroups(_uiState.value.serverUrl, token)
        } catch (_: Exception) {
            _uiState.value.groups.filterNot { it.id == groupId }
        }.filterNot { it.id == groupId }

        val nextGroupId = remainingGroups.firstOrNull()?.id
        store.activeGroupId = nextGroupId
        val nowPure = computePureSpectator(remainingGroups, _uiState.value.userLocation)
        _uiState.update { state ->
            val nextTab = if (remainingGroups.isEmpty() && wasPure) {
                MainTab.LEADERBOARD
            } else {
                coerceActiveTab(state.activeTab, nowPure)
            }
            state.copy(
                groups = remainingGroups,
                activeGroup = null,
                leaderboard = null,
                groupPrayerLogs = GroupPrayerLogsUiState(),
                latestInvite = null,
                isPureSpectator = nowPure,
                activeTab = nextTab,
                showGroupSettings = false,
                showGroupPrayerLog = false,
                isLoading = false,
                errorMessage = message ?: "You are no longer a member of this group"
            )
        }
        applySpectatorTransitionSideEffects(wasPure, nowPure)
        if (remainingGroups.any { it.isSpectator } || store.spectatorAlertsEnabledAny) {
            refreshSpectatorAlertsFromServer()
        } else {
            _uiState.update { it.copy(spectatorAlertGroups = emptyList()) }
        }
        if (nextGroupId != null) {
            openGroup(nextGroupId, switchToLeaderboard = false)
        }
    }

    fun changeDate(deltaDays: Long) {
        if (_uiState.value.currentUser == null) return
        val next = _uiState.value.selectedDate.plusDays(deltaDays)
        _uiState.update { it.copy(selectedDate = next) }
        loadSchedule(next)
    }

    fun selectDate(date: LocalDate) {
        if (_uiState.value.currentUser == null) return
        if (_uiState.value.selectedDate == date && _uiState.value.schedule?.date == date.format(DateTimeFormatter.ISO_LOCAL_DATE)) {
            return
        }
        _uiState.update { it.copy(selectedDate = date) }
        loadSchedule(date)
    }

    fun refreshSchedule() {
        if (_uiState.value.currentUser == null) return
        loadSchedule(_uiState.value.selectedDate)
    }

    private fun loadSchedule(date: LocalDate) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val sched = api.getSchedule(
                    _uiState.value.serverUrl,
                    token,
                    date.format(DateTimeFormatter.ISO_LOCAL_DATE)
                )
                val loggedPrayers = sched.prayers.filter { it.log != null }.map { it.prayer }
                if (loggedPrayers.isNotEmpty()) {
                    PrayerReminderNotifications.dismissLoggedPrayers(
                        getApplication(),
                        sched.date,
                        loggedPrayers
                    )
                }
                _uiState.update { state ->
                    val nextLocation = if (sched.locationConfigured) {
                        sched.location ?: state.userLocation
                    } else {
                        null
                    }
                    state.copy(
                        schedule = sched,
                        streak = if (sched.locationConfigured) (sched.streak ?: state.streak) else null,
                        userLocation = nextLocation,
                        currentUser = state.currentUser?.copy(location = nextLocation),
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load schedule")
                }
            }
        }
    }

    fun logPrayerNow(prayer: PrayerName) {
        if (_uiState.value.currentUser == null) return
        val dateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        submitLog(dateStr, prayer, null)
    }

    fun logPrayerAtLocalTime(
        prayer: PrayerName,
        hour: Int,
        minute: Int,
        prayedDate: LocalDate = _uiState.value.selectedDate
    ) {
        if (_uiState.value.currentUser == null) return
        val schedule = _uiState.value.schedule
        val zone = safeZoneId(schedule?.timezone ?: _uiState.value.userLocation?.timezone)
        val date = _uiState.value.selectedDate
        val scheduleItem = schedule?.prayers?.firstOrNull { it.prayer == prayer }
        val dayEndIso = schedule?.prayers?.firstOrNull { it.prayer == PrayerName.ISHA }?.windowEnd
        val iso = buildPrayedAtIso(
            prayerDate = date,
            hour = hour,
            minute = minute,
            zone = zone,
            windowStartIso = scheduleItem?.windowStart,
            windowEndIso = scheduleItem?.windowEnd,
            dayEndIso = dayEndIso,
            now = Instant.now(),
            prayedDate = prayedDate
        )
        submitLog(date.format(DateTimeFormatter.ISO_LOCAL_DATE), prayer, iso)
    }

    private fun submitLog(dateStr: String, prayer: PrayerName, prayedAtIso: String?) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val res = api.logPrayer(
                    _uiState.value.serverUrl,
                    token,
                    dateStr,
                    prayer,
                    prayedAtIso
                )
                PrayerReminderNotifications.dismissForPrayer(getApplication(), dateStr, prayer)
                if (res.streak != null) {
                    _uiState.update { it.copy(streak = res.streak) }
                }
                val sched = api.getSchedule(_uiState.value.serverUrl, token, dateStr)
                val msg = when {
                    res.dayJustCompleted -> "All 5 prayers on time! Day completed."
                    res.dayJustPreserved && (res.streak?.activeStreak ?: 0) > 0 ->
                        "All 5 prayers logged — streak held for today."
                    res.dayJustPreserved -> "All 5 prayers logged (with late prayer)"
                    res.log.isLate -> "${prayer.label} logged (late)"
                    else -> "${prayer.label} logged"
                }
                _uiState.update {
                    it.copy(
                        schedule = sched,
                        streak = sched.streak ?: res.streak ?: it.streak,
                        isLoading = false,
                        statusMessage = msg
                    )
                }
                refreshUpcomingReminders()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to log prayer")
                }
            }
        }
    }

    fun deletePrayerLog(logId: String) {
        val token = store.authToken ?: return
        val dateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val res = api.deleteLog(_uiState.value.serverUrl, token, logId)
                if (res.streak != null) {
                    _uiState.update { it.copy(streak = res.streak) }
                }
                val sched = api.getSchedule(_uiState.value.serverUrl, token, dateStr)
                _uiState.update {
                    it.copy(
                        schedule = sched,
                        streak = sched.streak ?: res.streak ?: it.streak,
                        isLoading = false,
                        statusMessage = "Log removed"
                    )
                }
                refreshUpcomingReminders()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to remove log")
                }
            }
        }
    }

    private fun groupTodayDate(
        timezone: String? = _uiState.value.leaderboard?.timezone ?: _uiState.value.activeGroup?.timezone
    ): LocalDate = LocalDate.now(safeZoneId(timezone))

    private fun clampedSelectedLeaderboardDate(
        timezone: String? = _uiState.value.leaderboard?.timezone ?: _uiState.value.activeGroup?.timezone
    ): LocalDate {
        val today = groupTodayDate(timezone)
        val current = _uiState.value.selectedLeaderboardDate
        return if (current.isAfter(today)) today else current
    }

    fun changeLeaderboardDay(deltaDays: Long) {
        val groupId = _uiState.value.activeGroup?.id ?: return
        val today = groupTodayDate()
        val current = clampedSelectedLeaderboardDate()
        val next = stepLeaderboardDay(current, deltaDays, today)
        if (next == _uiState.value.selectedLeaderboardDate) return
        val nextMonth = YearMonth.from(next)
        val monthChanged = nextMonth != _uiState.value.selectedMonth
        _uiState.update { it.copy(selectedLeaderboardDate = next, selectedMonth = nextMonth) }
        loadLeaderboard(groupId, next)
        if (monthChanged && _uiState.value.showGroupPrayerLog) {
            loadGroupPrayerLogs(reset = true)
        }
    }

    fun changeLeaderboardMonth(deltaMonths: Long) {
        val groupId = _uiState.value.activeGroup?.id ?: return
        val today = groupTodayDate()
        val current = clampedSelectedLeaderboardDate()
        val next = stepLeaderboardMonth(current, deltaMonths, today)
        if (next == _uiState.value.selectedLeaderboardDate) return
        val nextMonth = YearMonth.from(next)
        _uiState.update { it.copy(selectedLeaderboardDate = next, selectedMonth = nextMonth) }
        loadLeaderboard(groupId, next)
        if (_uiState.value.showGroupPrayerLog) {
            loadGroupPrayerLogs(reset = true)
        }
    }

    fun jumpLeaderboardToLatest() {
        val groupId = _uiState.value.activeGroup?.id ?: return
        val today = groupTodayDate()
        val nextMonth = YearMonth.from(today)
        _uiState.update { it.copy(selectedLeaderboardDate = today, selectedMonth = nextMonth) }
        loadLeaderboard(groupId, today)
        if (_uiState.value.showGroupPrayerLog) {
            loadGroupPrayerLogs(reset = true)
        }
    }

    fun changeMonth(deltaMonths: Long) {
        changeLeaderboardMonth(deltaMonths)
    }

    fun refreshLeaderboard() {
        val groupId = _uiState.value.activeGroup?.id
        if (groupId != null) {
            val targetDate = clampedSelectedLeaderboardDate()
            val targetMonth = YearMonth.from(targetDate)
            if (targetDate != _uiState.value.selectedLeaderboardDate || targetMonth != _uiState.value.selectedMonth) {
                _uiState.update { it.copy(selectedLeaderboardDate = targetDate, selectedMonth = targetMonth) }
            }
            refreshActiveGroup()
            loadLeaderboard(groupId, targetDate)
            refreshGroups()
        } else {
            val token = store.authToken ?: return
            viewModelScope.launch {
                try {
                    val groups = api.listGroups(_uiState.value.serverUrl, token)
                    val wasPure = _uiState.value.isPureSpectator
                    val nowPure = computePureSpectator(groups, _uiState.value.userLocation)
                    _uiState.update {
                        it.copy(
                            groups = groups,
                            isPureSpectator = nowPure,
                            activeTab = coerceActiveTab(it.activeTab, nowPure)
                        )
                    }
                    applySpectatorTransitionSideEffects(wasPure, nowPure)
                    val nextId = store.activeGroupId?.takeIf { id -> groups.any { it.id == id } }
                        ?: groups.firstOrNull()?.id
                    if (nextId != null) {
                        openGroup(nextId, switchToLeaderboard = false)
                    }
                } catch (e: Exception) {
                    _uiState.update { it.copy(errorMessage = e.message ?: "Failed to load groups") }
                }
            }
        }
    }

    private fun loadLeaderboard(groupId: String, date: LocalDate) {
        val token = store.authToken ?: return
        val requestSeq = ++leaderboardRequestSeq
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val lb = api.getLeaderboard(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    groupId = groupId,
                    date = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
                )
                if (requestSeq != leaderboardRequestSeq) return@launch
                if (_uiState.value.activeGroup?.id == groupId) {
                    val resolvedDate = parseIsoLocalDateOrNull(lb.asOfDate) ?: date
                    _uiState.update {
                        it.copy(
                            leaderboard = lb,
                            selectedLeaderboardDate = resolvedDate,
                            selectedMonth = YearMonth.from(resolvedDate),
                            isLoading = false
                        )
                    }
                } else {
                    _uiState.update { it.copy(isLoading = false) }
                }
            } catch (e: ApiException) {
                if (requestSeq != leaderboardRequestSeq) return@launch
                if (e.statusCode == 403 || e.statusCode == 404) {
                    handleRemovedFromGroup(token, groupId, e.message, requireActiveMatch = true)
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = e.message ?: "Failed to load leaderboard"
                        )
                    }
                }
            } catch (e: Exception) {
                if (requestSeq != leaderboardRequestSeq) return@launch
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to load leaderboard"
                    )
                }
            }
        }
    }

    fun generateInvite(role: String = GroupRole.MEMBER.apiKey) {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val invite = api.createInvite(_uiState.value.serverUrl, token, groupId, role = role)
                _uiState.update {
                    it.copy(
                        latestInvite = invite,
                        isLoading = false,
                        statusMessage = if (invite.isSpectator) {
                            "Spectator invite created: ${invite.code}"
                        } else {
                            "Invite created: ${invite.code}"
                        }
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to create invite")
                }
            }
        }
    }

    fun saveScoringConfig(config: GroupScoringConfig) {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        if (config.dayCompletionBonus !in 0..GroupScoringConfig.MAX_DAY_COMPLETION_BONUS) {
            _uiState.update {
                it.copy(errorMessage = "Full-day bonus must be between 0 and ${GroupScoringConfig.MAX_DAY_COMPLETION_BONUS}")
            }
            return
        }
        if (config.streakMultiplierStartPct !in GroupScoringConfig.MIN_STREAK_MULTIPLIER_START_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_START_PCT) {
            _uiState.update {
                it.copy(errorMessage = "Day 2 multiplier must be between 1.0× and 10.0×")
            }
            return
        }
        if (config.streakMultiplierStepPct !in GroupScoringConfig.MIN_STREAK_MULTIPLIER_STEP_PCT..GroupScoringConfig.MAX_STREAK_MULTIPLIER_STEP_PCT) {
            _uiState.update {
                it.copy(errorMessage = "Daily step must be between 0.0× and 5.0×")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.updateScoring(_uiState.value.serverUrl, token, groupId, config)
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        isLoading = false,
                        statusMessage = "Scoring rules updated"
                    )
                }
                loadLeaderboard(groupId, clampedSelectedLeaderboardDate())
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to save scoring")
                }
            }
        }
    }

    fun saveMyLocation(
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(savingLocation = true, errorMessage = null) }
            try {
                val loc = UserLocation(
                    latitude = latitude,
                    longitude = longitude,
                    timezone = timezone,
                    calculationMethod = method,
                    madhab = madhab
                )
                val res = api.updateMyLocation(_uiState.value.serverUrl, token, loc)
                val savedLoc = res.location ?: loc
                val tz = safeZoneId(savedLoc.timezone)
                val today = LocalDate.now(tz)
                val wasPure = _uiState.value.isPureSpectator
                store.isPureSpectator = false
                _uiState.update { state ->
                    state.copy(
                        userLocation = savedLoc,
                        currentUser = state.currentUser?.copy(location = savedLoc),
                        schedule = state.schedule?.takeIf { it.locationConfigured },
                        selectedDate = today,
                        isPureSpectator = false,
                        savingLocation = false,
                        statusMessage = "Prayer location saved (${savedLoc.timezone})"
                    )
                }
                if (wasPure) {
                    val appContext = getApplication<Application>()
                    PrayerRowWidgetUpdater.updateAll(appContext)
                    DayLandscapeWidgetUpdater.updateAll(appContext)
                }
                loadSchedule(today)
                refreshUpcomingReminders()
                if (_uiState.value.activeGroup != null) {
                    refreshActiveGroup()
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        savingLocation = false,
                        errorMessage = e.message ?: "Failed to save your location"
                    )
                }
            }
        }
    }

    fun saveGroupDetails(
        name: String,
        timezone: String
    ) {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.updateGroup(
                    baseUrl = _uiState.value.serverUrl,
                    token = token,
                    groupId = groupId,
                    name = name,
                    timezone = timezone
                )
                val clampedDate = clampedSelectedLeaderboardDate(updated.timezone)
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        selectedLeaderboardDate = clampedDate,
                        selectedMonth = YearMonth.from(clampedDate),
                        isLoading = false,
                        statusMessage = "Group settings saved"
                    )
                }
                refreshGroups()
                loadLeaderboard(groupId, clampedDate)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to save group settings"
                    )
                }
            }
        }
    }

    private fun maybeAutoCheckForUpdate() {
        val now = System.currentTimeMillis()
        if (!AppUpdateLogic.shouldAutoCheck(store.lastUpdateCheckAtMillis, now)) {
            return
        }
        checkForAppUpdate(manual = false)
    }

    fun checkForAppUpdate(manual: Boolean) {
        if (_uiState.value.updateState.isChecking) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isChecking = true,
                        errorMessage = null,
                        checkedUpToDate = false
                    )
                )
            }
            try {
                val release = AppUpdater.fetchLatestRelease()
                store.lastUpdateCheckAtMillis = System.currentTimeMillis()
                val currentVersion = BuildConfig.VERSION_NAME

                if (release != null && AppUpdateLogic.isNewerVersion(currentVersion, release.versionName)) {
                    val skipped = AppUpdateLogic.isVersionSkipped(store.skippedUpdateVersion, release.versionName)
                    if (!manual && skipped) {
                        _uiState.update {
                            it.copy(
                                updateState = it.updateState.copy(
                                    isChecking = false,
                                    availableRelease = release,
                                    bannerDismissed = true,
                                    showUpdateDialog = false
                                )
                            )
                        }
                    } else {
                        if (manual && skipped) {
                            store.skippedUpdateVersion = null
                        }
                        _uiState.update {
                            it.copy(
                                updateState = it.updateState.copy(
                                    isChecking = false,
                                    availableRelease = release,
                                    bannerDismissed = false,
                                    showUpdateDialog = manual,
                                    checkedUpToDate = false,
                                    errorMessage = null
                                )
                            )
                        }
                    }
                } else {
                    AppUpdater.cleanupCachedUpdates(getApplication())
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                isChecking = false,
                                availableRelease = null,
                                showUpdateDialog = false,
                                downloadedApkPath = null,
                                needsInstallPermission = false,
                                checkedUpToDate = true,
                                errorMessage = null
                            ),
                            statusMessage = if (manual) "Salawat v$currentVersion is up to date" else it.statusMessage
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            errorMessage = if (manual) (e.message ?: "Failed to check for updates") else null
                        )
                    )
                }
            }
        }
    }

    fun openUpdateDialog() {
        if (_uiState.value.updateState.availableRelease == null) return
        _uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    showUpdateDialog = true,
                    errorMessage = null
                )
            )
        }
    }

    fun dismissUpdateDialog() {
        if (_uiState.value.updateState.isDownloading) return
        _uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    showUpdateDialog = false,
                    errorMessage = null
                )
            )
        }
    }

    fun dismissUpdateBanner() {
        _uiState.update {
            it.copy(updateState = it.updateState.copy(bannerDismissed = true))
        }
    }

    fun skipAvailableUpdate() {
        val release = _uiState.value.updateState.availableRelease ?: return
        store.skippedUpdateVersion = release.versionName
        _uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    showUpdateDialog = false,
                    bannerDismissed = true
                ),
                statusMessage = "Skipped v${release.versionName}"
            )
        }
    }

    fun downloadAndInstallUpdate(context: Context) {
        val state = _uiState.value.updateState
        val release = state.availableRelease ?: return
        if (state.isDownloading) return

        val existingPath = state.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val existingFile = File(existingPath)
            if (existingFile.isFile && existingFile.length() > 0L) {
                triggerInstallOrPermission(context, existingFile)
                return
            }
        }

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isDownloading = true,
                        downloadedBytes = 0L,
                        totalBytes = release.apkSizeBytes,
                        errorMessage = null,
                        needsInstallPermission = false
                    )
                )
            }
            try {
                val apkFile = AppUpdater.downloadApk(
                    context = getApplication(),
                    release = release,
                    onProgress = { downloaded, total ->
                        _uiState.update { cur ->
                            cur.copy(
                                updateState = cur.updateState.copy(
                                    downloadedBytes = downloaded,
                                    totalBytes = total
                                )
                            )
                        }
                    }
                )
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadedApkPath = apkFile.absolutePath,
                            errorMessage = null
                        )
                    )
                }
                triggerInstallOrPermission(context, apkFile)
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadedBytes = 0L,
                            errorMessage = null
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            errorMessage = e.message ?: "Failed to download update"
                        )
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
    }

    fun openInstallPermissionSettings(context: Context) {
        try {
            context.startActivity(AppUpdater.createInstallPermissionIntent(context))
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        errorMessage = e.message ?: "Unable to open install permission settings"
                    )
                )
            }
        }
    }

    fun onResumeAfterInstallPermission(context: Context) {
        val update = _uiState.value.updateState
        if (!update.needsInstallPermission) return
        val path = update.downloadedApkPath ?: return
        if (!AppUpdater.canRequestPackageInstalls(context)) return
        val file = File(path)
        if (!file.isFile) return
        triggerInstallOrPermission(context, file)
    }

    private fun triggerInstallOrPermission(context: Context, apkFile: File) {
        if (!AppUpdater.canRequestPackageInstalls(context)) {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        needsInstallPermission = true,
                        errorMessage = null
                    )
                )
            }
            return
        }
        try {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        needsInstallPermission = false,
                        errorMessage = null
                    )
                )
            }
            AppUpdater.launchApkInstaller(context, apkFile)
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        errorMessage = e.message ?: "Unable to open Android package installer"
                    )
                )
            }
        }
    }

    private fun safeZoneId(id: String?): ZoneId =
        try {
            if (!id.isNullOrBlank()) ZoneId.of(id) else ZoneId.systemDefault()
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
}
