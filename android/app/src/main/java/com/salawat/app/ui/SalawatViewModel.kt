package com.salawat.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import com.salawat.app.util.InviteLinkParser
import com.salawat.app.util.buildPrayedAtIso
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class MainTab(val label: String) {
    TODAY("Today"),
    LEADERBOARD("Leaderboard"),
    GROUP("Settings")
}

data class SalawatUiState(
    val serverUrl: String = "",
    val serverConfig: ServerConfig? = null,
    val checkingServer: Boolean = false,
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
    val activeTab: MainTab = MainTab.TODAY,
    val showAvatarCreator: Boolean = false,
    val savingAvatar: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

class SalawatViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SessionStore(application)
    private val api = ApiClient()

    private val _uiState = MutableStateFlow(
        SalawatUiState(
            serverUrl = store.serverUrl,
            pendingInviteCode = store.pendingInviteCode,
            themeMode = store.themeMode
        )
    )
    val uiState: StateFlow<SalawatUiState> = _uiState.asStateFlow()

    init {
        bootstrap()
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

    fun setServerUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        store.serverUrl = clean
        _uiState.update { it.copy(serverUrl = clean) }
    }

    fun checkServer(urlOverride: String? = null) {
        val target = (urlOverride ?: _uiState.value.serverUrl).trim().trimEnd('/')
        if (target.isEmpty()) return
        setServerUrl(target)
        viewModelScope.launch {
            _uiState.update { it.copy(checkingServer = true, errorMessage = null) }
            try {
                val cfg = api.getConfig(target)
                _uiState.update {
                    it.copy(
                        checkingServer = false,
                        serverConfig = cfg,
                        statusMessage = "Connected to server"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        checkingServer = false,
                        serverConfig = null,
                        errorMessage = "Could not reach server: ${e.message}"
                    )
                }
            }
        }
    }

    private fun bootstrap() {
        viewModelScope.launch {
            val baseUrl = store.serverUrl
            try {
                val cfg = api.getConfig(baseUrl)
                _uiState.update { it.copy(serverConfig = cfg) }
            } catch (_: Exception) {
                // Server may not be reachable on initial launch; user can adjust URL
            }

            val token = store.authToken ?: return@launch
            _uiState.update { it.copy(isLoading = true) }
            try {
                val user = api.getMe(baseUrl, token)
                val groups = api.listGroups(baseUrl, token)
                _uiState.update { it.copy(currentUser = user, groups = groups, isLoading = false) }

                val pending = store.pendingInviteCode
                if (!pending.isNullOrBlank()) {
                    joinInviteInput(pending)
                    return@launch
                }

                val savedGroupId = store.activeGroupId
                val targetGroupId = savedGroupId?.takeIf { id -> groups.any { it.id == id } }
                    ?: groups.firstOrNull()?.id
                if (targetGroupId != null) {
                    openGroup(targetGroupId)
                }
            } catch (e: ApiException) {
                if (e.statusCode == 401) {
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
        if (!parsed.serverUrl.isNullOrBlank()) {
            setServerUrl(parsed.serverUrl)
            checkServer(parsed.serverUrl)
        }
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
        store.clearAuth()
        _uiState.update {
            SalawatUiState(
                serverUrl = baseUrl,
                serverConfig = it.serverConfig,
                pendingInviteCode = it.pendingInviteCode,
                themeMode = it.themeMode
            )
        }
        if (token != null) {
            viewModelScope.launch { api.logout(baseUrl, token) }
        }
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
        if (!parsed.serverUrl.isNullOrBlank()) {
            setServerUrl(parsed.serverUrl)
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

    fun openGroup(groupId: String) {
        val token = store.authToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val group = api.getGroup(_uiState.value.serverUrl, token, groupId)
                store.activeGroupId = group.id
                val tz = safeZoneId(group.myLocation.timezone)
                val today = LocalDate.now(tz)
                val month = YearMonth.from(today)
                _uiState.update {
                    it.copy(
                        activeGroup = group,
                        selectedDate = today,
                        selectedMonth = month,
                        latestInvite = null,
                        isLoading = false
                    )
                }
                loadSchedule(group.id, today)
                loadLeaderboard(group.id, month)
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

    private fun safeZoneId(id: String): ZoneId =
        try {
            ZoneId.of(id)
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
}
