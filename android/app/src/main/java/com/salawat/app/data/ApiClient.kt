package com.salawat.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

class ApiException(val statusCode: Int, message: String) : Exception(message)

class ApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun getConfig(baseUrl: String): ServerConfig {
        val json = executeJson("GET", baseUrl, "/api/config", token = null, body = null)
        return ServerConfig(
            googleAuthEnabled = json.optBoolean("google_auth_enabled", false),
            devAuthEnabled = json.optBoolean("dev_auth_enabled", false),
            publicBaseUrl = json.optString("public_base_url", baseUrl)
        )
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
        return ReminderSettings(
            enabled = json.optBoolean("enabled", false),
            minutesBeforeEnd = json.optInt("minutes_before_end", 15).coerceIn(1, 120)
        )
    }

    suspend fun updateReminderSettings(
        baseUrl: String,
        token: String,
        enabled: Boolean? = null,
        minutesBeforeEnd: Int? = null
    ): ReminderSettings {
        val payload = JSONObject()
        if (enabled != null) {
            payload.put("enabled", enabled)
        }
        if (minutesBeforeEnd != null) {
            payload.put("minutes_before_end", minutesBeforeEnd.coerceIn(1, 120))
        }
        val json = executeJson("PATCH", baseUrl, "/api/me/reminders", token = token, body = payload)
        return ReminderSettings(
            enabled = json.optBoolean("enabled", false),
            minutesBeforeEnd = json.optInt("minutes_before_end", 15).coerceIn(1, 120)
        )
    }

    suspend fun logout(baseUrl: String, token: String) {
        try {
            executeJson("POST", baseUrl, "/api/auth/logout", token = token, body = JSONObject())
        } catch (_: Exception) {
            // Best-effort server logout
        }
    }

    suspend fun listGroups(baseUrl: String, token: String): List<GroupSummary> {
        val arr = executeJsonArray("GET", baseUrl, "/api/groups", token = token)
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    GroupSummary(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        role = obj.getString("role"),
                        memberCount = obj.getInt("member_count"),
                        timezone = obj.getString("timezone"),
                        calculationMethod = CalculationMethodOption.fromApi(obj.getString("calculation_method")),
                        madhab = MadhabOption.fromApi(obj.getString("madhab"))
                    )
                )
            }
        }
    }

    suspend fun createGroup(
        baseUrl: String,
        token: String,
        name: String,
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ): GroupDetail {
        val payload = JSONObject()
            .put("name", name)
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("timezone", timezone)
            .put("calculation_method", method.apiKey)
            .put("madhab", madhab.apiKey)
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
        name: String,
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ): GroupDetail {
        val payload = JSONObject()
            .put("name", name)
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("timezone", timezone)
            .put("calculation_method", method.apiKey)
            .put("madhab", madhab.apiKey)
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

    suspend fun updateMyLocation(
        baseUrl: String,
        token: String,
        groupId: String,
        latitude: Double,
        longitude: Double,
        timezone: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ): GroupDetail {
        val payload = JSONObject()
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("timezone", timezone)
            .put("calculation_method", method.apiKey)
            .put("madhab", madhab.apiKey)
        val json = executeJson(
            "PATCH",
            baseUrl,
            "/api/groups/$groupId/my-location",
            token = token,
            body = payload
        )
        return parseGroupDetail(json)
    }

    suspend fun resetMyLocation(
        baseUrl: String,
        token: String,
        groupId: String
    ): GroupDetail {
        val json = executeJson(
            "DELETE",
            baseUrl,
            "/api/groups/$groupId/my-location",
            token = token,
            body = null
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

    suspend fun createInvite(baseUrl: String, token: String, groupId: String): InviteResponse {
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/groups/$groupId/invites",
            token = token,
            body = JSONObject()
        )
        return InviteResponse(
            code = json.getString("code"),
            webLink = json.getString("web_link"),
            appLink = json.getString("app_link"),
            expiresAt = json.optString("expires_at").takeIf { it.isNotEmpty() && it != "null" },
            maxUses = if (json.has("max_uses") && !json.isNull("max_uses")) json.getInt("max_uses") else null
        )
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
        groupId: String,
        date: String?
    ): DailySchedule {
        val query = if (!date.isNullOrBlank()) "?date=$date" else ""
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/groups/$groupId/schedule$query",
            token = token,
            body = null
        )
        return DailySchedule.fromJson(json)
    }

    suspend fun getUpcomingSchedule(
        baseUrl: String,
        token: String,
        groupId: String,
        days: Int = 7
    ): UpcomingSchedule {
        val clampedDays = days.coerceIn(1, 14)
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/groups/$groupId/schedule/upcoming?days=$clampedDays",
            token = token,
            body = null
        )
        return UpcomingSchedule.fromJson(json)
    }

    /**
     * Quick background check used by PrayerReminderReceiver before firing a notification
     * so prayers logged on another device (e.g., iPad/Web) are silently skipped.
     * Returns null on network/server failure so offline reminders still fire safely.
     */
    suspend fun isPrayerLoggedQuick(
        baseUrl: String,
        token: String,
        groupId: String,
        date: String,
        prayer: PrayerName
    ): Boolean? = withContext(Dispatchers.IO) {
        try {
            val quickClient = client.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .build()
            val cleanBase = baseUrl.trim().trimEnd('/')
            val req = Request.Builder()
                .url("$cleanBase/api/groups/$groupId/schedule?date=$date")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            quickClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) return@withContext null
                val sched = DailySchedule.fromJson(JSONObject(raw))
                sched.prayers.firstOrNull { it.prayer == prayer }?.log != null
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun logPrayer(
        baseUrl: String,
        token: String,
        groupId: String,
        date: String,
        prayer: PrayerName,
        prayedAtIso: String?
    ): PrayerLog {
        val payload = JSONObject()
            .put("prayer_date", date)
            .put("prayer", prayer.apiKey)
        if (!prayedAtIso.isNullOrBlank()) {
            payload.put("prayed_at", prayedAtIso)
        }
        val json = executeJson(
            "POST",
            baseUrl,
            "/api/groups/$groupId/logs",
            token = token,
            body = payload
        )
        return parsePrayerLog(json)
    }

    suspend fun deleteLog(baseUrl: String, token: String, groupId: String, logId: String) {
        executeJson("DELETE", baseUrl, "/api/groups/$groupId/logs/$logId", token = token, body = null)
    }

    suspend fun getLeaderboard(
        baseUrl: String,
        token: String,
        groupId: String,
        month: String?
    ): LeaderboardResponse {
        val query = if (!month.isNullOrBlank()) "?month=$month" else ""
        val json = executeJson(
            "GET",
            baseUrl,
            "/api/groups/$groupId/leaderboard$query",
            token = token,
            body = null
        )
        val arr = json.getJSONArray("entries")
        val entries = buildList {
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val perPrayerJson = e.getJSONObject("per_prayer_points")
                val perPrayer = PrayerName.entries.associateWith { p ->
                    perPrayerJson.optInt(p.apiKey, 0)
                }
                add(
                    LeaderboardEntry(
                        rank = e.getInt("rank"),
                        userId = e.getString("user_id"),
                        displayName = e.getString("display_name"),
                        avatarUrl = e.optString("avatar_url").takeIf { it.isNotEmpty() && it != "null" },
                        role = e.getString("role"),
                        totalPoints = e.getInt("total_points"),
                        prayersLogged = e.getInt("prayers_logged"),
                        onTimeCount = e.getInt("on_time_count"),
                        lateCount = e.getInt("late_count"),
                        perPrayerPoints = perPrayer
                    )
                )
            }
        }
        return LeaderboardResponse(
            groupId = json.getString("group_id"),
            month = json.getString("month"),
            timezone = json.getString("timezone"),
            isMonthComplete = json.getBoolean("is_month_complete"),
            winnerUserId = json.optString("winner_user_id").takeIf { it.isNotEmpty() && it != "null" },
            entries = entries
        )
    }

    private fun parseAuthResponse(json: JSONObject): AuthResponse = AuthResponse(
        token = json.getString("token"),
        user = parseUser(json.getJSONObject("user"))
    )

    private fun parseUser(json: JSONObject): User = User(
        id = json.getString("id"),
        email = json.optString("email").takeIf { it.isNotEmpty() && it != "null" },
        displayName = json.getString("display_name"),
        avatarUrl = json.optString("avatar_url").takeIf { it.isNotEmpty() && it != "null" }
    )

    private fun parseGroupDetail(json: JSONObject): GroupDetail {
        val groupLat = json.getDouble("latitude")
        val groupLon = json.getDouble("longitude")
        val groupTz = json.getString("timezone")
        val groupMethod = CalculationMethodOption.fromApi(json.getString("calculation_method"))
        val groupMadhab = MadhabOption.fromApi(json.getString("madhab"))

        val myLocJson = json.optJSONObject("my_location")
        val myLocation = if (myLocJson != null) {
            MemberLocation(
                usesGroupDefault = myLocJson.optBoolean("uses_group_default", true),
                latitude = myLocJson.optDouble("latitude", groupLat),
                longitude = myLocJson.optDouble("longitude", groupLon),
                timezone = myLocJson.optString("timezone", groupTz),
                calculationMethod = CalculationMethodOption.fromApi(
                    myLocJson.optString("calculation_method", groupMethod.apiKey)
                ),
                madhab = MadhabOption.fromApi(myLocJson.optString("madhab", groupMadhab.apiKey))
            )
        } else {
            MemberLocation(
                usesGroupDefault = true,
                latitude = groupLat,
                longitude = groupLon,
                timezone = groupTz,
                calculationMethod = groupMethod,
                madhab = groupMadhab
            )
        }

        val membersArr = json.getJSONArray("members")
        val members = buildList {
            for (i in 0 until membersArr.length()) {
                val m = membersArr.getJSONObject(i)
                add(
                    GroupMember(
                        userId = m.getString("user_id"),
                        displayName = m.getString("display_name"),
                        email = m.optString("email").takeIf { it.isNotEmpty() && it != "null" },
                        avatarUrl = m.optString("avatar_url").takeIf { it.isNotEmpty() && it != "null" },
                        role = m.getString("role"),
                        joinedAt = m.getString("joined_at"),
                        timezone = m.optString("timezone", groupTz),
                        hasCustomLocation = m.optBoolean("has_custom_location", false)
                    )
                )
            }
        }
        return GroupDetail(
            id = json.getString("id"),
            name = json.getString("name"),
            latitude = groupLat,
            longitude = groupLon,
            timezone = groupTz,
            calculationMethod = groupMethod,
            madhab = groupMadhab,
            scoringConfig = GroupScoringConfig.fromJson(json.getJSONObject("scoring_config")),
            myRole = json.getString("my_role"),
            myLocation = myLocation,
            members = members
        )
    }

    private fun parsePrayerLog(json: JSONObject): PrayerLog = PrayerLog(
        id = json.getString("id"),
        groupId = json.getString("group_id"),
        userId = json.getString("user_id"),
        prayerDate = json.getString("prayer_date"),
        prayer = PrayerName.fromApi(json.getString("prayer")),
        prayedAt = json.getString("prayed_at"),
        loggedAt = json.getString("logged_at"),
        windowStart = json.getString("window_start"),
        windowEnd = json.getString("window_end"),
        points = json.getInt("points"),
        isLate = json.getBoolean("is_late")
    )

    private suspend fun executeJson(
        method: String,
        baseUrl: String,
        path: String,
        token: String?,
        body: JSONObject?
    ): JSONObject = JSONObject(executeRaw(method, baseUrl, path, token, body))

    private suspend fun executeJsonArray(
        method: String,
        baseUrl: String,
        path: String,
        token: String?
    ): JSONArray = JSONArray(executeRaw(method, baseUrl, path, token, null))

    private suspend fun executeRaw(
        method: String,
        baseUrl: String,
        path: String,
        token: String?,
        body: JSONObject?
    ): String = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val url = "$cleanBase$path"
        val reqBuilder = Request.Builder().url(url)
        if (!token.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        val reqBody = body?.toString()?.toRequestBody(jsonMedia)
        when (method) {
            "GET" -> reqBuilder.get()
            "POST" -> reqBuilder.post(reqBody ?: "".toRequestBody(jsonMedia))
            "PATCH" -> reqBuilder.patch(reqBody ?: "".toRequestBody(jsonMedia))
            "DELETE" -> reqBuilder.delete(reqBody)
            else -> reqBuilder.method(method, reqBody)
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = try {
                    JSONObject(raw).optString("error").takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                } ?: "Server error (${resp.code})"
                throw ApiException(resp.code, errMsg)
            }
            raw.ifBlank { "{}" }
        }
    }
}
