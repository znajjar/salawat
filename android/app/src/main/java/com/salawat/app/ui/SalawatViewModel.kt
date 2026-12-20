package com.salawat.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.salawat.app.BuildConfig
import com.salawat.app.data.ApiClient
import com.salawat.app.data.ApiException
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DailySchedule
import com.salawat.app.data.GoogleAuthHelper
import com.salawat.app.data.GoogleSignInResult
import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.InviteResponse
import com.salawat.app.data.LeaderboardResponse
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerName
import com.salawat.app.data.ServerConfig
import com.salawat.app.data.SessionStore
import com.salawat.app.data.ThemeMode
import com.salawat.app.data.User
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.PrayerReminderNotifications
import com.salawat.app.notifications.PrayerReminderScheduler
import com.salawat.app.notifications.clampReminderMinutes
import com.salawat.app.ui.components.AppUpdateUiState
import com.salawat.app.update.AppUpdateLogic
import com.salawat.app.update.AppUpdater
import com.salawat.app.util.InviteLinkParser
import com.salawat.app.util.buildPrayedAtIso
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MainTab(val label: String) {
    TODAY("Today"),
    LEADERBOARD("Leaderboard"),
    GROUP("Settings")
}

data class PendingTimePickerRequest(
    val groupId: String,
    val prayerDate: String?,
    val prayer: PrayerName
)

data class SalawatUiState(
    val serverUrl: String = "",
    val serverConfig: ServerConfig? = null,
    val isLoading: Boolean = false,
    val currentUser: User? = null,
    val groups: List<GroupSummary> = emptyList(),
    val activeGroup: GroupDetail? = null,
    val selectedDate: LocalDate = LocalDate.now(),
    val schedule: DailySchedule? = null,
    val selectedMonth: YearMonth = YearMonth.now(),
    val leaderboard: LeaderboardResponse? = null,
    val latestInvite: InviteResponse? = null,
    val pendingInviteCode: String? = null,
    val pendingTimePickerRequest: PendingTimePickerRequest? = null,
    val activeTab: MainTab = MainTab.TODAY,
    val showAvatarCreator: Boolean = false,
    val savingAvatar: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val remindersEnabled: Boolean = false,
    val reminderMinutesBeforeEnd: Int = 15,
    val savingReminders: Boolean = false,
    val updateState: AppUpdateUiState = AppUpdateUiState(),
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

class SalawatViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SessionStore(application)
    private val api = ApiClient()
    private var updateDownloadJob: Job? = null
    private var pendingNotificationGroupId: String? = null
    private var pendingNotificationDate: LocalDate? = null

    private val _uiState = MutableStateFlow(
        SalawatUiState(
            serverUrl = store.serverUrl,
            pendingInviteCode = store.pendingInviteCode,
            themeMode = store.themeMode,
            remindersEnabled = store.remindersEnabled,
            reminderMinutesBeforeEnd = store.reminderMinutesBeforeEnd
        )
    )
    val uiState: StateFlow<SalawatUiState> = _uiState.asStateFlow()

    init {
        bootstrap()
        maybeAutoCheckForUpdate()
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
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
                    state.copy(
                        currentUser = updatedUser,
                        activeGroup = patchedGroup,
                        leaderboard = patchedLeaderboard,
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
                            minutesBeforeEnd = minutes
                        )
                        store.reminderMinutesBeforeEnd = synced.minutesBeforeEnd
                        _uiState.update { it.copy(reminderMinutesBeforeEnd = synced.minutesBeforeEnd) }
                    } catch (_: Exception) {
                        // Offline fallback: keep local preference and schedule from cache
                    }
                }

                val groupId = _uiState.value.activeGroup?.id ?: store.activeGroupId
                if (!groupId.isNullOrBlank()) {
                    syncUpcomingRemindersNow(groupId)
                } else {
                    PrayerReminderScheduler.rescheduleFromCache(appContext)
                }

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
                    store.reminderMinutesBeforeEnd = synced.minutesBeforeEnd
                    _uiState.update { it.copy(reminderMinutesBeforeEnd = synced.minutesBeforeEnd) }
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

    fun sendTestReminderNotification() {
        val appContext = getApplication<Application>()
        val shown = PrayerReminderNotifications.showTestNotification(
            context = appContext,
            minutesBeforeEnd = store.reminderMinutesBeforeEnd
        )
        _uiState.update {
            if (shown) {
                it.copy(statusMessage = "Test reminder notification sent")
            } else {
                it.copy(errorMessage = "Enable notification permission first to test alerts")
            }
        }
    }

    fun consumePendingTimePickerRequest() {
        _uiState.update { it.copy(pendingTimePickerRequest = null) }
    }

    fun handleNotificationIntent(
        groupId: String?,
        openToday: Boolean,
        prayerDate: String? = null,
        pickTimePrayerKey: String? = null
    ) {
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
        val targetGroupId = groupId?.trim()?.takeIf { it.isNotEmpty() }

        if (openToday || targetPrayer != null) {
            _uiState.update { it.copy(activeTab = MainTab.TODAY, showAvatarCreator = false) }
        }

        if (targetPrayer != null && targetGroupId != null) {
            _uiState.update {
                it.copy(
                    pendingTimePickerRequest = PendingTimePickerRequest(
                        groupId = targetGroupId,
                        prayerDate = parsedDate?.format(DateTimeFormatter.ISO_LOCAL_DATE),
                        prayer = targetPrayer
                    )
                )
            }
        }

        val currentUser = _uiState.value.currentUser
        if (currentUser == null) {
            // Cold start before bootstrap completes: remember destination for bootstrap()
            if (targetGroupId != null) pendingNotificationGroupId = targetGroupId
            if (parsedDate != null) pendingNotificationDate = parsedDate
            return
        }

        if (targetGroupId != null) {
            val active = _uiState.value.activeGroup
            if (active?.id != targetGroupId) {
                openGroupInternal(targetGroupId, parsedDate)
            } else {
                val tz = safeZoneId(active.myLocation.timezone)
                val targetDate = parsedDate ?: LocalDate.now(tz)
                _uiState.update { it.copy(selectedDate = targetDate) }
                loadSchedule(targetGroupId, targetDate)
            }
        }
    }

    fun refreshScheduleIfGroupMatches(groupId: String?, prayerDate: String?) {
        val active = _uiState.value.activeGroup ?: return
        if (!groupId.isNullOrBlank() && active.id != groupId) return
        val selectedDateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        if (prayerDate.isNullOrBlank() || prayerDate == selectedDateStr) {
            loadSchedule(active.id, _uiState.value.selectedDate)
        }
    }

    private fun refreshReminderSettingsFromServer() {
        val token = store.authToken ?: return
        viewModelScope.launch {
            try {
                val remote = api.getReminderSettings(_uiState.value.serverUrl, token)
                val clamped = clampReminderMinutes(remote.minutesBeforeEnd)
                store.reminderMinutesBeforeEnd = clamped
                _uiState.update { it.copy(reminderMinutesBeforeEnd = clamped) }
                if (store.remindersEnabled) {
                    PrayerReminderScheduler.rescheduleFromCache(getApplication())
                }
            } catch (_: Exception) {
                // Keep locally cached preference if offline
            }
        }
    }

    private fun refreshUpcomingReminders(groupId: String) {
        viewModelScope.launch {
            syncUpcomingRemindersNow(groupId)
        }
    }

    private suspend fun syncUpcomingRemindersNow(groupId: String) {
        val token = store.authToken ?: return
        val appContext = getApplication<Application>()
        try {
            val upcoming = api.getUpcomingSchedule(_uiState.value.serverUrl, token, groupId, days = 7)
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

    private fun bootstrap() {
        viewModelScope.launch {
            val baseUrl = store.serverUrl
            try {
                val cfg = api.getConfig(baseUrl)
                _uiState.update { it.copy(serverConfig = cfg) }
            } catch (_: Exception) {
                // Backend may be temporarily unreachable; subsequent actions will surface errors
            }

            val token = store.authToken ?: return@launch
            _uiState.update { it.copy(isLoading = true) }
            try {
                val user = api.getMe(baseUrl, token)
                val groups = api.listGroups(baseUrl, token)
                _uiState.update { it.copy(currentUser = user, groups = groups, isLoading = false) }
                refreshReminderSettingsFromServer()

                val pending = store.pendingInviteCode
                if (!pending.isNullOrBlank()) {
                    joinInviteInput(pending)
                    return@launch
                }

                val notifGroupId = pendingNotificationGroupId
                val notifDate = pendingNotificationDate
                pendingNotificationGroupId = null
                pendingNotificationDate = null

                val savedGroupId = store.activeGroupId
                val targetGroupId = notifGroupId?.takeIf { id -> groups.any { it.id == id } }
                    ?: savedGroupId?.takeIf { id -> groups.any { it.id == id } }
                    ?: groups.firstOrNull()?.id
                if (targetGroupId != null) {
                    val dateOverride = if (targetGroupId == notifGroupId) notifDate else null
                    openGroupInternal(targetGroupId, dateOverride)
                }
            } catch (e: ApiException) {
                if (e.statusCode == 401) {
                    PrayerReminderScheduler.cancelAll(getApplication())
                    store.clearAuth()
                }
                _uiState.update { it.copy(isLoading = false, currentUser = null) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load session")
                }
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
                statusMessage = "Invite code ${parsed.code} ready"
            )
        }
        if (_uiState.value.currentUser != null) {
            joinInviteInput(parsed.code)
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            when (val res = GoogleAuthHelper.signIn(activityContext)) {
                is GoogleSignInResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                }
                is GoogleSignInResult.Success -> {
                    try {
                        val auth = api.authGoogle(_uiState.value.serverUrl, res.idToken)
                        completeLogin(auth.token, auth.user)
                    } catch (e: Exception) {
                        _uiState.update {
                            it.copy(isLoading = false, errorMessage = e.message ?: "Google login failed")
                        }
                    }
                }
            }
        }
    }

    fun signInDev(displayName: String, email: String?) {
        if (displayName.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Please enter your name") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val auth = api.authDev(_uiState.value.serverUrl, displayName.trim(), email?.trim())
                completeLogin(auth.token, auth.user)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Dev sign-in failed")
                }
            }
        }
    }

    private suspend fun completeLogin(token: String, user: User) {
        store.authToken = token
        val groups = api.listGroups(_uiState.value.serverUrl, token)
        _uiState.update {
            it.copy(
                currentUser = user,
                groups = groups,
                isLoading = false,
                statusMessage = "Welcome, ${user.displayName}"
            )
        }
        refreshReminderSettingsFromServer()
        val pending = store.pendingInviteCode
        if (!pending.isNullOrBlank()) {
            joinInviteInput(pending)
        } else if (groups.size == 1) {
            openGroup(groups.first().id)
        }
    }

    fun signOut() {
        val token = store.authToken
        val baseUrl = _uiState.value.serverUrl
        PrayerReminderScheduler.cancelAll(getApplication())
        store.clearAuth()
        _uiState.update {
            SalawatUiState(
                serverUrl = baseUrl,
                serverConfig = it.serverConfig,
                pendingInviteCode = it.pendingInviteCode,
                themeMode = it.themeMode,
                remindersEnabled = it.remindersEnabled,
                reminderMinutesBeforeEnd = it.reminderMinutesBeforeEnd
            )
        }
        if (token != null) {
            viewModelScope.launch { api.logout(baseUrl, token) }
        }
        PrayerRowWidgetUpdater.updateAll(getApplication())
        DayLandscapeWidgetUpdater.updateAll(getApplication())
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(activeTab = tab) }
        val groupId = _uiState.value.activeGroup?.id ?: return
        when (tab) {
            MainTab.TODAY -> loadSchedule(groupId, _uiState.value.selectedDate)
            MainTab.LEADERBOARD -> loadLeaderboard(groupId, _uiState.value.selectedMonth)
            MainTab.GROUP -> refreshActiveGroup()
        }
    }

    fun leaveActiveGroupView() {
        store.activeGroupId = null
        _uiState.update {
            it.copy(
                activeGroup = null,
                schedule = null,
                leaderboard = null,
                latestInvite = null
            )
        }
        refreshGroups()
    }

    fun leaveGroup() {
        val token = store.authToken ?: return
        val group = _uiState.value.activeGroup ?: return
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val res = api.leaveGroup(_uiState.value.serverUrl, token, group.id)
                PrayerReminderScheduler.cancelAll(appContext)
                store.cachedUpcomingScheduleJson = null
                store.activeGroupId = null
                PrayerRowWidgetUpdater.updateAll(appContext)
                DayLandscapeWidgetUpdater.updateAll(appContext)
                val remainingGroups = try {
                    api.listGroups(_uiState.value.serverUrl, token)
                } catch (_: Exception) {
                    _uiState.value.groups.filterNot { it.id == group.id }
                }
                val msg = if (res.groupDeleted) {
                    "Left and deleted \"${group.name}\""
                } else {
                    "You left \"${group.name}\""
                }
                _uiState.update {
                    it.copy(
                        groups = remainingGroups,
                        activeGroup = null,
                        schedule = null,
                        leaderboard = null,
                        latestInvite = null,
                        isLoading = false,
                        statusMessage = msg
                    )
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
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        isLoading = false,
                        statusMessage = "Removed $targetName from \"${updated.name}\""
                    )
                }
                refreshGroups()
                loadLeaderboard(updated.id, _uiState.value.selectedMonth)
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

    fun refreshGroups() {
        val token = store.authToken ?: return
        viewModelScope.launch {
            try {
                val groups = api.listGroups(_uiState.value.serverUrl, token)
                _uiState.update { it.copy(groups = groups) }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to load groups") }
            }
        }
    }

    fun createGroup(
        name: String,
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.createGroup(
                    _uiState.value.serverUrl,
                    token,
                    name,
                    latitude,
                    longitude,
                    timezone,
                    method,
                    madhab
                )
                val groups = api.listGroups(_uiState.value.serverUrl, token)
                store.activeGroupId = group.id
                val tz = safeZoneId(group.myLocation.timezone)
                val today = LocalDate.now(tz)
                val month = YearMonth.from(today)
                _uiState.update {
                    it.copy(
                        groups = groups,
                        activeGroup = group,
                        selectedDate = today,
                        selectedMonth = month,
                        activeTab = MainTab.TODAY,
                        isLoading = false,
                        statusMessage = "Group \"${group.name}\" created"
                    )
                }
                loadSchedule(group.id, today)
                refreshUpcomingReminders(group.id)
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
            _uiState.update { it.copy(pendingInviteCode = parsed.code) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.joinInvite(_uiState.value.serverUrl, token, parsed.code)
                val groups = api.listGroups(_uiState.value.serverUrl, token)
                store.pendingInviteCode = null
                store.activeGroupId = group.id
                val tz = safeZoneId(group.myLocation.timezone)
                val today = LocalDate.now(tz)
                val month = YearMonth.from(today)
                _uiState.update {
                    it.copy(
                        pendingInviteCode = null,
                        groups = groups,
                        activeGroup = group,
                        selectedDate = today,
                        selectedMonth = month,
                        activeTab = MainTab.TODAY,
                        isLoading = false,
                        statusMessage = "Joined \"${group.name}\""
                    )
                }
                loadSchedule(group.id, today)
                refreshUpcomingReminders(group.id)
            } catch (e: Exception) {
                store.pendingInviteCode = null
                _uiState.update {
                    it.copy(
                        pendingInviteCode = null,
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to join group"
                    )
                }
            }
        }
    }

    fun openGroup(groupId: String) = openGroupInternal(groupId, null)

    private fun openGroupInternal(groupId: String, initialDateOverride: LocalDate?) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.getGroup(_uiState.value.serverUrl, token, groupId)
                store.activeGroupId = group.id
                val tz = safeZoneId(group.myLocation.timezone)
                val today = LocalDate.now(tz)
                val targetDate = initialDateOverride ?: today
                val month = YearMonth.from(today)
                _uiState.update {
                    it.copy(
                        activeGroup = group,
                        selectedDate = targetDate,
                        selectedMonth = month,
                        latestInvite = null,
                        isLoading = false
                    )
                }
                loadSchedule(group.id, targetDate)
                loadLeaderboard(group.id, month)
                refreshUpcomingReminders(group.id)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to open group")
                }
            }
        }
    }

    fun refreshActiveGroup() {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            try {
                val group = api.getGroup(_uiState.value.serverUrl, token, groupId)
                _uiState.update { it.copy(activeGroup = group) }
            } catch (e: ApiException) {
                if (e.statusCode == 403 || e.statusCode == 404) {
                    PrayerReminderScheduler.cancelAll(getApplication())
                    store.cachedUpcomingScheduleJson = null
                    store.activeGroupId = null
                    PrayerRowWidgetUpdater.updateAll(getApplication())
                    DayLandscapeWidgetUpdater.updateAll(getApplication())
                    _uiState.update {
                        it.copy(
                            activeGroup = null,
                            schedule = null,
                            leaderboard = null,
                            latestInvite = null,
                            errorMessage = e.message ?: "You are no longer a member of this group"
                        )
                    }
                    refreshGroups()
                } else {
                    _uiState.update { it.copy(errorMessage = e.message ?: "Failed to refresh group") }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = e.message ?: "Failed to refresh group") }
            }
        }
    }

    fun changeDate(deltaDays: Long) {
        val groupId = _uiState.value.activeGroup?.id ?: return
        val next = _uiState.value.selectedDate.plusDays(deltaDays)
        _uiState.update { it.copy(selectedDate = next) }
        loadSchedule(groupId, next)
    }

    fun refreshSchedule() {
        val groupId = _uiState.value.activeGroup?.id ?: return
        loadSchedule(groupId, _uiState.value.selectedDate)
    }

    private fun loadSchedule(groupId: String, date: LocalDate) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val sched = api.getSchedule(
                    _uiState.value.serverUrl,
                    token,
                    groupId,
                    date.format(DateTimeFormatter.ISO_LOCAL_DATE)
                )
                _uiState.update { it.copy(schedule = sched, isLoading = false) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to load schedule")
                }
            }
        }
    }

    fun logPrayerNow(prayer: PrayerName) {
        val group = _uiState.value.activeGroup ?: return
        val dateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        submitLog(group.id, dateStr, prayer, null)
    }

    fun logPrayerAtLocalTime(prayer: PrayerName, hour: Int, minute: Int) {
        val group = _uiState.value.activeGroup ?: return
        val zone = safeZoneId(_uiState.value.schedule?.timezone ?: group.myLocation.timezone)
        val date = _uiState.value.selectedDate
        val scheduleItem = _uiState.value.schedule?.prayers?.firstOrNull { it.prayer == prayer }
        val iso = buildPrayedAtIso(
            prayerDate = date,
            hour = hour,
            minute = minute,
            zone = zone,
            windowStartIso = scheduleItem?.windowStart,
            windowEndIso = scheduleItem?.windowEnd
        )
        submitLog(group.id, date.format(DateTimeFormatter.ISO_LOCAL_DATE), prayer, iso)
    }

    private fun submitLog(groupId: String, dateStr: String, prayer: PrayerName, prayedAtIso: String?) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val log = api.logPrayer(
                    _uiState.value.serverUrl,
                    token,
                    groupId,
                    dateStr,
                    prayer,
                    prayedAtIso
                )
                val sched = api.getSchedule(_uiState.value.serverUrl, token, groupId, dateStr)
                val msg = if (log.isLate) {
                    "${prayer.label} logged (late): +${log.points} pts"
                } else {
                    "${prayer.label} logged: +${log.points} pts"
                }
                _uiState.update {
                    it.copy(
                        schedule = sched,
                        isLoading = false,
                        statusMessage = msg
                    )
                }
                refreshUpcomingReminders(groupId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to log prayer")
                }
            }
        }
    }

    fun deletePrayerLog(logId: String) {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        val dateStr = _uiState.value.selectedDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                api.deleteLog(_uiState.value.serverUrl, token, groupId, logId)
                val sched = api.getSchedule(_uiState.value.serverUrl, token, groupId, dateStr)
                _uiState.update {
                    it.copy(schedule = sched, isLoading = false, statusMessage = "Log removed")
                }
                refreshUpcomingReminders(groupId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "Failed to remove log")
                }
            }
        }
    }

    fun changeMonth(deltaMonths: Long) {
        val groupId = _uiState.value.activeGroup?.id ?: return
        val next = _uiState.value.selectedMonth.plusMonths(deltaMonths)
        _uiState.update { it.copy(selectedMonth = next) }
        loadLeaderboard(groupId, next)
    }

    fun refreshLeaderboard() {
        val groupId = _uiState.value.activeGroup?.id ?: return
        loadLeaderboard(groupId, _uiState.value.selectedMonth)
    }

    private fun loadLeaderboard(groupId: String, month: YearMonth) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val lb = api.getLeaderboard(
                    _uiState.value.serverUrl,
                    token,
                    groupId,
                    month.format(DateTimeFormatter.ofPattern("yyyy-MM"))
                )
                _uiState.update { it.copy(leaderboard = lb, isLoading = false) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to load leaderboard"
                    )
                }
            }
        }
    }

    fun generateInvite() {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val invite = api.createInvite(_uiState.value.serverUrl, token, groupId)
                _uiState.update {
                    it.copy(
                        latestInvite = invite,
                        isLoading = false,
                        statusMessage = "Invite created: ${invite.code}"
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
                loadSchedule(groupId, _uiState.value.selectedDate)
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
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.updateMyLocation(
                    _uiState.value.serverUrl,
                    token,
                    groupId,
                    latitude,
                    longitude,
                    timezone,
                    method,
                    madhab
                )
                val tz = safeZoneId(updated.myLocation.timezone)
                val today = LocalDate.now(tz)
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        selectedDate = today,
                        isLoading = false,
                        statusMessage = "Your prayer location updated (${updated.myLocation.timezone})"
                    )
                }
                loadSchedule(groupId, today)
                refreshUpcomingReminders(groupId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to save your location"
                    )
                }
            }
        }
    }

    fun resetMyLocation() {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.resetMyLocation(_uiState.value.serverUrl, token, groupId)
                val tz = safeZoneId(updated.myLocation.timezone)
                val today = LocalDate.now(tz)
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        selectedDate = today,
                        isLoading = false,
                        statusMessage = "Reset to group default (${updated.myLocation.timezone})"
                    )
                }
                loadSchedule(groupId, today)
                refreshUpcomingReminders(groupId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to reset location"
                    )
                }
            }
        }
    }

    fun saveGroupDetails(
        name: String,
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) {
        val token = store.authToken ?: return
        val groupId = _uiState.value.activeGroup?.id ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val updated = api.updateGroup(
                    _uiState.value.serverUrl,
                    token,
                    groupId,
                    name,
                    latitude,
                    longitude,
                    timezone,
                    method,
                    madhab
                )
                _uiState.update {
                    it.copy(
                        activeGroup = updated,
                        isLoading = false,
                        statusMessage = "Group settings saved"
                    )
                }
                loadSchedule(groupId, _uiState.value.selectedDate)
                refreshUpcomingReminders(groupId)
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

    private fun safeZoneId(id: String): ZoneId =
        try {
            ZoneId.of(id)
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
}
