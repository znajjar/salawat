package com.salawat.app.data

import android.net.Network
import com.salawat.app.auth.AuthRefreshResult
import com.salawat.app.auth.TokenManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class ApiException(val statusCode: Int, message: String) : Exception(message)

class ApiClient(
    private val tokenManager: TokenManager? = null,
    private val httpClient: OkHttpClient? = null
) {
    private val client: OkHttpClient = httpClient ?: defaultClient

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun getConfig(baseUrl: String): ServerConfig {
        val json = executeJson("GET", baseUrl, "/api/config", token = null, body = null)
        return ServerConfig.fromJson(json, fallbackBaseUrl = baseUrl)
    }

    suspend fun authGoogle(baseUrl: String, idToken: String): AuthResponse {
        val payload = JSONObject().put("id_token", idToken)
        val json = executeJson("POST", baseUrl, "/api/auth/google", token = null, body = payload)
        return parseAuthResponse(json)
    }

    suspend fun authDev(baseUrl: String, displayName: String, email: String?): AuthResponse {
        val payload = JSONObject().put("display_name", displayName)
        if (!email.isNullOrBlank()) {
            payload.put("email", email.trim())
        }
        val json = executeJson("POST", baseUrl, "/api/auth/dev", token = null, body = payload)
        return parseAuthResponse(json)
    }

    suspend fun getMe(baseUrl: String, token: String): User {
        val json = executeJson("GET", baseUrl, "/api/me", token = token, body = null)
        return parseUser(json)
    }

    suspend fun updateMe(
        baseUrl: String,
        token: String,
        displayName: String? = null,
        avatarUrl: String? = null
    ): User {
        val payload = JSONObject()
        if (displayName != null) {
            payload.put("display_name", displayName)
        }
        if (avatarUrl != null) {
            payload.put("avatar_url", avatarUrl)
        }
        val json = executeJson("PATCH", baseUrl, "/api/me", token = token, body = payload)
        return parseUser(json)
    }

    suspend fun getReminderSettings(baseUrl: String, token: String): ReminderSettings {
        val json = executeJson("GET", baseUrl, "/api/me/reminders", token = token, body = null)
        return ReminderSettings.fromJson(json)
    }

    suspend fun updateReminderSettings(
        baseUrl: String,
        token: String,
        enabled: Boolean? = null,
        minutesBeforeEnd: Int? = null,
        ishaBedtimeEnabled: Boolean? = null,
        ishaBedtime: String? = null
    ): ReminderSettings {
        val payload = JSONObject()
        if (enabled != null) {
            payload.put("enabled", enabled)
        }
        if (minutesBeforeEnd != null) {
            payload.put("minutes_before_end", minutesBeforeEnd.coerceIn(1, 120))
        }
        if (ishaBedtimeEnabled != null) {
            payload.put("isha_bedtime_enabled", ishaBedtimeEnabled)
        }
        if (ishaBedtime != null) {
            payload.put("isha_bedtime", ishaBedtime)
        }
        val json = executeJson("PATCH", baseUrl, "/api/me/reminders", token = token, body = payload)
        return ReminderSettings.fromJson(json)
    }

    suspend fun logout(baseUrl: String, token: String) {
        try {
            executeJson(
                method = "POST",
                baseUrl = baseUrl,
                path = "/api/auth/logout",
                token = token,
                body = JSONObject(),
                allowRefresh = false
            )
        } catch (_: Exception) {
            // Best-effort server logout
        }
    }

    suspend fun getMyLocation(baseUrl: String, token: String): UserLocationResponse {
        val json = executeJson("GET", baseUrl, "/api/me/location", token = token, body = null)
        return parseUserLocationResponse(json)
    }

    suspend fun updateMyLocation(
        baseUrl: String,
        token: String,
        location: UserLocation
    ): UserLocationResponse {
        val json = executeJson(
            "PATCH",
            baseUrl,
            "/api/me/location",
            token = token,
            body = location.toJson()
        )
        return parseUserLocationResponse(json)
    }

    suspend fun listGroups(baseUrl: String, token: String): List<GroupSummary> {
        val arr = executeJsonArray("GET", baseUrl, "/api/groups", token = token)
        return buildList {
            for (i in 0 until arr.length()) {
                add(GroupSummary.fromJson(arr.getJSONObject(i)))
            }
        }
    }

    suspend fun createGroup(
        baseUrl: String,
        token: String,
        name: String,
        timezone: String? = null
    ): GroupDetail {
        val payload = JSONObject().put("name", name)
        if (!timezone.isNullOrBlank()) {
            payload.put("timezone", timezone.trim())
        }
        val json = executeJson("POST", baseUrl, "/api/groups", token = token, body = payload)
        return parseGroupDetail(json)
    }

    suspend fun getGroup(baseUrl: String, token: String, groupId: String): GroupDetail {
        val json = executeJson("GET", baseUrl, "/api/groups/$groupId", token = token, body = null)
        return parseGroupDetail(json)
    }

    suspend fun updateGroup(
        baseUrl: String,
        token: String,
        groupId: String,
        name: String? = null,
        timezone: String? = null
    ): GroupDetail {
        val payload = JSONObject()
        if (!name.isNullOrBlank()) {
            payload.put("name", name.trim())
        }
        if (!timezone.isNullOrBlank()) {
            payload.put("timezone", timezone.trim())
        }
        val json = executeJson("PATCH", baseUrl, "/api/groups/$groupId", token = token, body = payload)
        return parseGroupDetail(json)
    }

    suspend fun leaveGroup(
        baseUrl: String,
        token: String,
        groupId: String
    ): LeaveGroupResponse {
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/groups/$groupId/leave",
            token = token,
            body = JSONObject()
        )
        return LeaveGroupResponse(
            ok = json.optBoolean("ok", true),
            groupDeleted = json.optBoolean("group_deleted", false),
            newAdminUserId = json.optString("new_admin_user_id")
                .takeIf { it.isNotEmpty() && it != "null" }
        )
    }

    suspend fun kickMember(
        baseUrl: String,
        token: String,
        groupId: String,
        userId: String
    ): GroupDetail {
        val encodedUserId = URLEncoder.encode(userId.trim(), StandardCharsets.UTF_8.name())
        val json = executeJson(
            "DELETE",
            baseUrl,
            "/api/groups/$groupId/members/$encodedUserId",
            token = token,
            body = null
        )
        return parseGroupDetail(json)
    }

    suspend fun updateMemberRole(
        baseUrl: String,
        token: String,
        groupId: String,
        userId: String,
        role: String
    ): GroupDetail {
        val encodedUserId = URLEncoder.encode(userId.trim(), StandardCharsets.UTF_8.name())
        val json = executeJson(
            "PATCH",
            baseUrl,
            "/api/groups/$groupId/members/$encodedUserId/role",
            token = token,
            body = JSONObject().put("role", role)
        )
        return parseGroupDetail(json)
    }

    suspend fun updateScoring(
        baseUrl: String,
        token: String,
        groupId: String,
        config: GroupScoringConfig
    ): GroupDetail {
        val json = executeJson(
            "PATCH",
            baseUrl,
            "/api/groups/$groupId/scoring",
            token = token,
            body = config.toJson()
        )
        return parseGroupDetail(json)
    }

    suspend fun createInvite(
        baseUrl: String,
        token: String,
        groupId: String,
        role: String = GroupRole.MEMBER.apiKey
    ): InviteResponse {
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/groups/$groupId/invites",
            token = token,
            body = JSONObject().put("role", role)
        )
        return InviteResponse.fromJson(json)
    }

    suspend fun previewInvite(baseUrl: String, code: String): InvitePreview {
        val encoded = URLEncoder.encode(code.trim(), StandardCharsets.UTF_8.name())
        val json = executeJson(
            method = "GET",
            baseUrl = baseUrl,
            path = "/api/invites/$encoded",
            token = null,
            body = null,
            allowRefresh = false
        )
        return InvitePreview.fromJson(json)
    }

    suspend fun joinInvite(baseUrl: String, token: String, code: String): GroupDetail {
        val encoded = URLEncoder.encode(code.trim(), StandardCharsets.UTF_8.name())
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/invites/$encoded/join",
            token = token,
            body = JSONObject()
        )
        return parseGroupDetail(json)
    }

    suspend fun getSchedule(
        baseUrl: String,
        token: String,
        date: String?
    ): DailySchedule {
        val query = if (!date.isNullOrBlank()) "?date=$date" else ""
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/schedule$query",
            token = token,
            body = null
        )
        return DailySchedule.fromJson(json)
    }

    suspend fun getMyStreak(
        baseUrl: String,
        token: String
    ): UserStreakResponse {
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/streak",
            token = token,
            body = null
        )
        return UserStreakResponse.fromJson(json)
    }

    suspend fun getUpcomingSchedule(
        baseUrl: String,
        token: String,
        days: Int = 7
    ): UpcomingSchedule {
        val clampedDays = days.coerceIn(1, 14)
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/schedule/upcoming?days=$clampedDays",
            token = token,
            body = null
        )
        return UpcomingSchedule.fromJson(json)
    }

    suspend fun getSpectatorAlertSettings(
        baseUrl: String,
        token: String
    ): SpectatorAlertSettings {
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/spectator-alerts",
            token = token,
            body = null
        )
        return SpectatorAlertSettings.fromJson(json)
    }

    suspend fun updateSpectatorGroupAlert(
        baseUrl: String,
        token: String,
        groupId: String,
        enabled: Boolean? = null,
        minutesBeforeEnd: Int? = null,
        mutedParticipantIds: List<String>? = null,
        ishaBedtimeEnabled: Boolean? = null,
        ishaBedtime: String? = null
    ): SpectatorAlertGroup {
        val encodedGroupId = URLEncoder.encode(groupId.trim(), StandardCharsets.UTF_8.name())
        val payload = JSONObject()
        if (enabled != null) {
            payload.put("enabled", enabled)
        }
        if (minutesBeforeEnd != null) {
            payload.put("minutes_before_end", minutesBeforeEnd)
        }
        if (mutedParticipantIds != null) {
            val arr = JSONArray()
            mutedParticipantIds.forEach { arr.put(it) }
            payload.put("muted_participant_ids", arr)
        }
        if (ishaBedtimeEnabled != null) {
            payload.put("isha_bedtime_enabled", ishaBedtimeEnabled)
        }
        if (ishaBedtime != null) {
            payload.put("isha_bedtime", ishaBedtime)
        }
        val json = executeJson(
            "PATCH",
            baseUrl,
            "/api/me/spectator-alerts/groups/$encodedGroupId",
            token = token,
            body = payload
        )
        return SpectatorAlertGroup.fromJson(json)
    }

    suspend fun getUpcomingSpectatorAlerts(
        baseUrl: String,
        token: String,
        days: Int = 7
    ): UpcomingSpectatorAlerts {
        val clampedDays = days.coerceIn(1, 14)
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/spectator-alerts/upcoming?days=$clampedDays",
            token = token,
            body = null
        )
        return UpcomingSpectatorAlerts.fromJson(json)
    }

    suspend fun checkSpectatorAlert(
        baseUrl: String,
        token: String,
        groupId: String,
        date: String,
        prayer: PrayerName,
        participantIds: List<String>
    ): SpectatorAlertCheckResult {
        val params = buildList {
            add("group_id=${URLEncoder.encode(groupId.trim(), StandardCharsets.UTF_8.name())}")
            add("date=${URLEncoder.encode(date.trim(), StandardCharsets.UTF_8.name())}")
            add("prayer=${prayer.apiKey}")
            val cleanedIds = participantIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (cleanedIds.isNotEmpty()) {
                add(
                    "participant_ids=${
                        URLEncoder.encode(cleanedIds.joinToString(","), StandardCharsets.UTF_8.name())
                    }"
                )
            }
        }
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/me/spectator-alerts/check?${params.joinToString("&")}",
            token = token,
            body = null
        )
        return SpectatorAlertCheckResult.fromJson(json)
    }

    /**
     * Quick background check used by PrayerReminderReceiver before firing a notification
     * so prayers logged on another device (e.g., iPad/Web) are silently skipped.
     * Returns null on network/server failure so offline reminders still fire safely.
     */
    suspend fun isPrayerLoggedQuick(
        baseUrl: String,
        token: String,
        date: String,
        prayer: PrayerName
    ): Boolean? = withContext(Dispatchers.IO) {
        try {
            val quickClient = client.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            val cleanBase = baseUrl.trim().trimEnd('/')
            val initialToken = tokenManager?.getValidAccessToken(
                baseUrl = cleanBase,
                fallbackToken = token,
                httpClient = httpClient
            ) ?: token

            fun buildQuickRequest(bearerToken: String): Request = Request.Builder()
                .url("$cleanBase/api/me/schedule?date=$date")
                .header("Authorization", "Bearer $bearerToken")
                .get()
                .build()

            fun parseQuickBody(raw: String): Boolean? {
                if (raw.isBlank()) return null
                val sched = DailySchedule.fromJson(JSONObject(raw))
                if (!sched.locationConfigured) return true
                return sched.prayers.firstOrNull { it.prayer == prayer }?.log != null
            }

            var statusCode: Int
            var responseBody: String
            quickClient.newCall(buildQuickRequest(initialToken)).execute().use { resp ->
                statusCode = resp.code
                responseBody = if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }

            if (statusCode in 200..299) {
                return@withContext parseQuickBody(responseBody)
            }

            if (statusCode == 401 && tokenManager != null) {
                val refreshResult = tokenManager.refreshOnUnauthorized(
                    baseUrl = cleanBase,
                    failedAccessToken = initialToken,
                    httpClient = httpClient
                )
                if (refreshResult is AuthRefreshResult.Refreshed) {
                    quickClient.newCall(buildQuickRequest(refreshResult.tokens.accessToken)).execute().use { retryResp ->
                        if (!retryResp.isSuccessful) return@withContext null
                        return@withContext parseQuickBody(retryResp.body?.string().orEmpty())
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun logPrayer(
        baseUrl: String,
        token: String,
        date: String,
        prayer: PrayerName,
        prayedAtIso: String?
    ): PrayerLogMutationResponse {
        val payload = JSONObject()
            .put("prayer_date", date)
            .put("prayer", prayer.apiKey)
        if (!prayedAtIso.isNullOrBlank()) {
            payload.put("prayed_at", prayedAtIso)
        }
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/me/logs",
            token = token,
            body = payload
        )
        return PrayerLogMutationResponse.fromJson(json)
    }

    suspend fun deleteLog(baseUrl: String, token: String, logId: String): DeleteLogResponse {
        val json = executeJson("DELETE", baseUrl, "/api/me/logs/$logId", token = token, body = null)
        return DeleteLogResponse.fromJson(json)
    }

    suspend fun getLeaderboard(
        baseUrl: String,
        token: String,
        groupId: String,
        month: String? = null,
        date: String? = null
    ): LeaderboardResponse {
        val path = buildLeaderboardPath(groupId = groupId, month = month, date = date)
        val json = executeJson(
            "GET",
            baseUrl,
            path,
            token = token,
            body = null
        )
        return LeaderboardResponse.fromJson(json)
    }

    suspend fun getGroupLeaderboardLogs(
        baseUrl: String,
        token: String,
        groupId: String,
        month: String? = null,
        userId: String? = null,
        prayer: PrayerName? = null,
        status: TimingStatus? = null,
        sort: GroupPrayerLogSort = GroupPrayerLogSort.RECENT,
        limit: Int = 50,
        cursor: String? = null
    ): GroupPrayerLogsResponse {
        val path = buildGroupLeaderboardLogsPath(
            groupId = groupId,
            month = month,
            userId = userId,
            prayer = prayer,
            status = status,
            sort = sort,
            limit = limit,
            cursor = cursor
        )
        val json = executeJson(
            method = "GET",
            baseUrl = baseUrl,
            path = path,
            token = token,
            body = null
        )
        return GroupPrayerLogsResponse.fromJson(json)
    }

    companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        /**
         * Returns an [OkHttpClient] bound to [network]'s [Network.getSocketFactory] and DNS
         * resolver (`network.getAllByName`) when running inside an OS-managed WorkManager job
         * on Android 15+, falling back cleanly to [defaultClient] when [network] is null.
         */
        fun clientForNetwork(network: Network?): OkHttpClient {
            if (network == null) return defaultClient
            return defaultClient.newBuilder()
                .socketFactory(network.socketFactory)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> = try {
                        val resolved = network.getAllByName(hostname).toList()
                        if (resolved.isNotEmpty()) resolved else Dns.SYSTEM.lookup(hostname)
                    } catch (e: UnknownHostException) {
                        throw e
                    } catch (e: Exception) {
                        throw UnknownHostException("Unable to resolve host \"$hostname\": ${e.message}").apply {
                            initCause(e)
                        }
                    }
                })
                .build()
        }

        internal fun buildLeaderboardPath(
            groupId: String,
            month: String? = null,
            date: String? = null
        ): String {
            val encodedGroupId = URLEncoder.encode(groupId.trim(), StandardCharsets.UTF_8.name())
            val cleanDate = date?.trim()?.takeIf { it.isNotEmpty() }
            val cleanMonth = month?.trim()?.takeIf { it.isNotEmpty() }
            val query = when {
                cleanDate != null -> "?date=${URLEncoder.encode(cleanDate, StandardCharsets.UTF_8.name())}"
                cleanMonth != null -> "?month=${URLEncoder.encode(cleanMonth, StandardCharsets.UTF_8.name())}"
                else -> ""
            }
            return "/api/groups/$encodedGroupId/leaderboard$query"
        }

        internal fun buildGroupLeaderboardLogsPath(
            groupId: String,
            month: String? = null,
            userId: String? = null,
            prayer: PrayerName? = null,
            status: TimingStatus? = null,
            sort: GroupPrayerLogSort = GroupPrayerLogSort.RECENT,
            limit: Int = 50,
            cursor: String? = null
        ): String {
            val encodedGroupId = URLEncoder.encode(groupId.trim(), StandardCharsets.UTF_8.name())
            val params = buildList {
                if (!month.isNullOrBlank()) {
                    add("month=${URLEncoder.encode(month.trim(), StandardCharsets.UTF_8.name())}")
                }
                if (!userId.isNullOrBlank()) {
                    add("user_id=${URLEncoder.encode(userId.trim(), StandardCharsets.UTF_8.name())}")
                }
                if (prayer != null) {
                    add("prayer=${prayer.apiKey}")
                }
                if (status != null) {
                    add("status=${status.apiKey}")
                }
                add("sort=${sort.apiKey}")
                add("limit=${limit.coerceIn(1, 200)}")
                if (!cursor.isNullOrBlank()) {
                    add("cursor=${URLEncoder.encode(cursor.trim(), StandardCharsets.UTF_8.name())}")
                }
            }
            return "/api/groups/$encodedGroupId/leaderboard/logs?${params.joinToString("&")}"
        }
    }

    private fun parseAuthResponse(json: JSONObject): AuthResponse = AuthResponse(
        token = json.getString("token"),
        user = parseUser(json.getJSONObject("user"))
    )

    private fun parseUser(json: JSONObject): User = User.fromJson(json)

    private fun parseUserLocationResponse(json: JSONObject): UserLocationResponse {
        val configured = json.optBoolean("configured", false)
        val locObj = if (json.has("location") && !json.isNull("location")) {
            json.optJSONObject("location")
        } else {
            null
        }
        return UserLocationResponse(
            configured = configured,
            location = locObj?.let { UserLocation.fromJson(it) }
        )
    }

    private fun parseGroupDetail(json: JSONObject): GroupDetail = GroupDetail.fromJson(json)

    private suspend fun executeJson(
        method: String,
        baseUrl: String,
        path: String,
        token: String?,
        body: JSONObject?,
        allowRefresh: Boolean = true
    ): JSONObject = JSONObject(executeRaw(method, baseUrl, path, token, body, allowRefresh))

    private suspend fun executeJsonArray(
        method: String,
        baseUrl: String,
        path: String,
        token: String?,
        allowRefresh: Boolean = true
    ): JSONArray = JSONArray(executeRaw(method, baseUrl, path, token, null, allowRefresh))

    private suspend fun executeRaw(
        method: String,
        baseUrl: String,
        path: String,
        token: String?,
        body: JSONObject?,
        allowRefresh: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val url = "$cleanBase$path"
        val serializedBody = body?.toString()

        val initialToken = if (!token.isNullOrBlank() && allowRefresh && tokenManager != null) {
            tokenManager.getValidAccessToken(
                baseUrl = cleanBase,
                fallbackToken = token,
                httpClient = httpClient
            ) ?: token
        } else {
            token
        }

        fun buildRequest(bearerToken: String?): Request {
            val reqBuilder = Request.Builder().url(url)
            if (!bearerToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $bearerToken")
            }
            val reqBody = serializedBody?.toRequestBody(jsonMedia)
            when (method) {
                "GET" -> reqBuilder.get()
                "POST" -> reqBuilder.post(reqBody ?: "".toRequestBody(jsonMedia))
                "PATCH" -> reqBuilder.patch(reqBody ?: "".toRequestBody(jsonMedia))
                "DELETE" -> reqBuilder.delete(reqBody)
                else -> reqBuilder.method(method, reqBody)
            }
            return reqBuilder.build()
        }

        fun parseErrorMessage(raw: String, code: Int): String = try {
            JSONObject(raw).optString("error").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } ?: "Server error ($code)"

        var statusCode: Int
        var rawResponse: String
        client.newCall(buildRequest(initialToken)).execute().use { resp ->
            statusCode = resp.code
            rawResponse = resp.body?.string().orEmpty()
        }

        if (statusCode in 200..299) {
            return@withContext rawResponse.ifBlank { "{}" }
        }

        if (statusCode == 401 && allowRefresh && !initialToken.isNullOrBlank() && tokenManager != null) {
            when (val refresh = tokenManager.refreshOnUnauthorized(cleanBase, initialToken, httpClient = httpClient)) {
                is AuthRefreshResult.Refreshed -> {
                    client.newCall(buildRequest(refresh.tokens.accessToken)).execute().use { retryResp ->
                        val retryRaw = retryResp.body?.string().orEmpty()
                        if (!retryResp.isSuccessful) {
                            throw ApiException(retryResp.code, parseErrorMessage(retryRaw, retryResp.code))
                        }
                        return@withContext retryRaw.ifBlank { "{}" }
                    }
                }
                is AuthRefreshResult.SessionExpired -> {
                    throw ApiException(401, refresh.message)
                }
                is AuthRefreshResult.TransientError -> {
                    // Preserve SessionStore on network/5xx refresh failures by NOT throwing 401.
                    val nonAuthCode = refresh.statusCode?.takeIf { it != 401 } ?: 503
                    throw ApiException(nonAuthCode, refresh.message)
                }
                is AuthRefreshResult.NotRefreshable -> {
                    throw ApiException(401, parseErrorMessage(rawResponse, 401))
                }
            }
        }

        throw ApiException(statusCode, parseErrorMessage(rawResponse, statusCode))
    }
}
