package com.salawat.app.data

import com.salawat.app.auth.AuthConfig
import com.salawat.app.auth.optNullableString
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.normalizeBedtimeHHMM
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.roundToInt

enum class PrayerName(val apiKey: String, val label: String) {
    FAJR("fajr", "Fajr"),
    DHUHR("dhuhr", "Dhuhr"),
    ASR("asr", "Asr"),
    MAGHRIB("maghrib", "Maghrib"),
    ISHA("isha", "Isha");

    companion object {
        fun fromApi(value: String): PrayerName =
            entries.firstOrNull { it.apiKey.equals(value, ignoreCase = true) } ?: FAJR
    }
}

enum class CalculationMethodOption(
    val apiKey: String,
    val label: String,
    val summary: String = ""
) {
    JORDAN_AWQAF(
        "jordan_awqaf",
        "Jordan Ministry of Awqaf",
        "Fajr 18° · Maghrib 2.12° · Isha 18°"
    ),
    MUSLIM_WORLD_LEAGUE(
        "muslim_world_league",
        "Muslim World League (MWL)",
        "Fajr 18° · Isha 17°"
    ),
    UMM_AL_QURA("umm_al_qura", "Umm al-Qura (Makkah)", "Fajr 18.5° · Isha 90m"),
    NORTH_AMERICA("north_america", "ISNA (North America)", "Fajr 15° · Isha 15°"),
    EGYPTIAN("egyptian", "Egyptian General Authority", "Fajr 19.5° · Isha 17.5°"),
    KARACHI("karachi", "Univ. of Islamic Sciences, Karachi", "Fajr 18° · Isha 18°"),
    DUBAI("dubai", "Dubai", "Fajr 18.2° · Isha 18.2°"),
    MOONSIGHTING_COMMITTEE("moonsighting_committee", "Moonsighting Committee", "Fajr 18° · Isha 18°"),
    KUWAIT("kuwait", "Kuwait", "Fajr 18° · Isha 17.5°"),
    QATAR("qatar", "Qatar", "Fajr 18° · Isha 90m"),
    SINGAPORE("singapore", "Singapore", "Fajr 20° · Isha 18°"),
    TEHRAN("tehran", "Tehran", "Fajr 17.7° · Isha 14°"),
    TURKEY("turkey", "Turkey (Diyanet)", "Fajr 18° · Isha 17°");

    companion object {
        fun fromApi(value: String): CalculationMethodOption =
            entries.firstOrNull { it.apiKey.equals(value, ignoreCase = true) } ?: MUSLIM_WORLD_LEAGUE
    }
}

enum class MadhabOption(val apiKey: String, val label: String) {
    SHAFI("shafi", "Shafi / Standard"),
    HANAFI("hanafi", "Hanafi");

    companion object {
        fun fromApi(value: String): MadhabOption =
            entries.firstOrNull { it.apiKey.equals(value, ignoreCase = true) } ?: SHAFI
    }
}

// City presets are now provided by WorldCities (ported from Falak).

data class ServerConfig(
    val googleAuthEnabled: Boolean,
    val devAuthEnabled: Boolean,
    val publicBaseUrl: String,
    val googleClientId: String? = null,
    val authBaseUrl: String? = null,
    val authClientId: String? = null,
    val auth: AuthConfig = AuthConfig.builtinFallback(
        googleAuthEnabled = googleAuthEnabled,
        googleClientId = googleClientId,
        devAuthEnabled = devAuthEnabled
    )
) {
    companion object {
        fun fromJson(json: JSONObject, fallbackBaseUrl: String = ""): ServerConfig {
            val googleAuthEnabled = json.optBoolean("google_auth_enabled", false)
            val devAuthEnabled = json.optBoolean("dev_auth_enabled", false)
            val publicBaseUrl = json.optString("public_base_url", fallbackBaseUrl).ifBlank { fallbackBaseUrl }
            val googleClientId = json.optNullableString("google_client_id")
            val authBaseUrl = json.optNullableString("auth_base_url")
            val authClientId = json.optNullableString("auth_client_id")
            val authObj = if (json.has("auth") && !json.isNull("auth")) json.optJSONObject("auth") else null
            val auth = if (authObj != null) {
                AuthConfig.fromJson(
                    obj = authObj,
                    fallbackGoogleAuthEnabled = googleAuthEnabled,
                    fallbackGoogleClientId = googleClientId,
                    fallbackDevAuthEnabled = devAuthEnabled
                )
            } else {
                AuthConfig.builtinFallback(
                    googleAuthEnabled = googleAuthEnabled,
                    googleClientId = googleClientId,
                    devAuthEnabled = devAuthEnabled
                )
            }
            return ServerConfig(
                googleAuthEnabled = googleAuthEnabled,
                devAuthEnabled = devAuthEnabled,
                publicBaseUrl = publicBaseUrl,
                googleClientId = googleClientId,
                authBaseUrl = authBaseUrl,
                authClientId = authClientId,
                auth = auth
            )
        }
    }
}

data class UserLocation(
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val calculationMethod: CalculationMethodOption,
    val madhab: MadhabOption
) {
    fun toJson(): JSONObject = JSONObject()
        .put("latitude", latitude)
        .put("longitude", longitude)
        .put("timezone", timezone)
        .put("calculation_method", calculationMethod.apiKey)
        .put("madhab", madhab.apiKey)

    companion object {
        fun fromJson(obj: JSONObject): UserLocation = UserLocation(
            latitude = obj.getDouble("latitude"),
            longitude = obj.getDouble("longitude"),
            timezone = obj.getString("timezone"),
            calculationMethod = CalculationMethodOption.fromApi(obj.getString("calculation_method")),
            madhab = MadhabOption.fromApi(obj.getString("madhab"))
        )
    }
}

data class UserLocationResponse(
    val configured: Boolean,
    val location: UserLocation?
)

data class User(
    val id: String,
    val email: String?,
    val displayName: String,
    val avatarUrl: String?,
    val location: UserLocation? = null,
    val role: String? = null,
    val isOwner: Boolean? = null
) {
    companion object {
        fun fromJson(json: JSONObject): User {
            val locObj = if (json.has("location") && !json.isNull("location")) {
                json.optJSONObject("location")
            } else {
                null
            }
            val isOwner = if (json.has("is_owner") && !json.isNull("is_owner")) {
                json.optBoolean("is_owner")
            } else {
                null
            }
            return User(
                id = json.getString("id"),
                email = json.optNullableString("email"),
                displayName = json.getString("display_name"),
                avatarUrl = json.optNullableString("avatar_url"),
                location = locObj?.let { UserLocation.fromJson(it) },
                role = json.optNullableString("role"),
                isOwner = isOwner
            )
        }
    }
}

data class AuthResponse(
    val token: String,
    val user: User
)

enum class GroupRole(val apiKey: String, val label: String) {
    ADMIN("admin", "Admin"),
    MEMBER("member", "Member"),
    SPECTATOR("spectator", "Spectator");

    val isAdmin: Boolean get() = this == ADMIN
    val isSpectator: Boolean get() = this == SPECTATOR
    val isParticipant: Boolean get() = this == ADMIN || this == MEMBER

    companion object {
        fun fromApi(value: String?): GroupRole =
            parseOrNull(value) ?: MEMBER

        fun parseOrNull(value: String?): GroupRole? {
            val cleaned = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.apiKey.equals(cleaned, ignoreCase = true) }
        }
    }
}

data class GroupSummary(
    val id: String,
    val name: String,
    val role: String,
    val memberCount: Int,
    val timezone: String,
    val spectatorCount: Int = 0
) {
    val groupRole: GroupRole get() = GroupRole.fromApi(role)
    val isAdmin: Boolean get() = groupRole.isAdmin
    val isSpectator: Boolean get() = groupRole.isSpectator
    val isParticipant: Boolean get() = groupRole.isParticipant

    companion object {
        fun fromJson(obj: JSONObject): GroupSummary = GroupSummary(
            id = obj.getString("id"),
            name = obj.getString("name"),
            role = obj.getString("role"),
            memberCount = obj.getInt("member_count"),
            timezone = obj.getString("timezone"),
            spectatorCount = obj.optInt("spectator_count", 0).coerceAtLeast(0)
        )
    }
}

data class GroupMember(
    val userId: String,
    val displayName: String,
    val email: String?,
    val avatarUrl: String?,
    val role: String,
    val joinedAt: String,
    val timezone: String?
) {
    val groupRole: GroupRole get() = GroupRole.fromApi(role)
    val isAdmin: Boolean get() = groupRole.isAdmin
    val isSpectator: Boolean get() = groupRole.isSpectator
    val isParticipant: Boolean get() = groupRole.isParticipant

    companion object {
        fun fromJson(m: JSONObject): GroupMember = GroupMember(
            userId = m.getString("user_id"),
            displayName = m.getString("display_name"),
            email = optJsonString(m, "email"),
            avatarUrl = optJsonString(m, "avatar_url"),
            role = m.getString("role"),
            joinedAt = m.getString("joined_at"),
            timezone = optJsonString(m, "timezone")
        )
    }
}

data class ScoreStep(
    val withinMinutes: Int,
    val points: Int
)

sealed class DecayCurve {
    data object Linear : DecayCurve()
    data class Power(val exponent: Double) : DecayCurve()
    data class Stepped(val steps: List<ScoreStep>) : DecayCurve()
    data object Flat : DecayCurve()

    fun toJson(): JSONObject = when (this) {
        is Linear -> JSONObject().put("type", "linear")
        is Flat -> JSONObject().put("type", "flat")
        is Power -> JSONObject().put("type", "power").put("exponent", exponent)
        is Stepped -> JSONObject().put("type", "stepped").put(
            "steps",
            JSONArray().apply {
                steps.forEach { step ->
                    put(
                        JSONObject()
                            .put("within_minutes", step.withinMinutes)
                            .put("points", step.points)
                    )
                }
            }
        )
    }

    companion object {
        fun fromJson(obj: JSONObject): DecayCurve {
            return when (obj.optString("type", "linear")) {
                "flat" -> Flat
                "power" -> Power(obj.optDouble("exponent", 1.0))
                "stepped" -> {
                    val arr = obj.optJSONArray("steps") ?: JSONArray()
                    val steps = buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.getJSONObject(i)
                            add(
                                ScoreStep(
                                    withinMinutes = item.optInt("within_minutes", 15),
                                    points = item.optInt("points", 50)
                                )
                            )
                        }
                    }
                    Stepped(steps)
                }
                else -> Linear
            }
        }
    }
}

data class PrayerScoringRule(
    val maxPoints: Int,
    val minPoints: Int,
    val graceMinutes: Int,
    val curve: DecayCurve
) {
    fun toJson(): JSONObject = JSONObject()
        .put("max_points", maxPoints)
        .put("min_points", minPoints)
        .put("grace_minutes", graceMinutes)
        .put("curve", curve.toJson())

    companion object {
        fun fromJson(obj: JSONObject): PrayerScoringRule = PrayerScoringRule(
            maxPoints = obj.optInt("max_points", 100),
            minPoints = obj.optInt("min_points", 20),
            graceMinutes = obj.optInt("grace_minutes", 15),
            curve = DecayCurve.fromJson(obj.optJSONObject("curve") ?: JSONObject())
        )
    }
}

data class GroupScoringConfig(
    val fajr: PrayerScoringRule,
    val dhuhr: PrayerScoringRule,
    val asr: PrayerScoringRule,
    val maghrib: PrayerScoringRule,
    val isha: PrayerScoringRule,
    val latePoints: Int,
    val dayCompletionBonus: Int = DEFAULT_DAY_COMPLETION_BONUS,
    val streakMultiplierStartPct: Int = DEFAULT_STREAK_MULTIPLIER_START_PCT,
    val streakMultiplierStepPct: Int = DEFAULT_STREAK_MULTIPLIER_STEP_PCT
) {
    fun ruleFor(prayer: PrayerName): PrayerScoringRule = when (prayer) {
        PrayerName.FAJR -> fajr
        PrayerName.DHUHR -> dhuhr
        PrayerName.ASR -> asr
        PrayerName.MAGHRIB -> maghrib
        PrayerName.ISHA -> isha
    }

    fun withRule(prayer: PrayerName, rule: PrayerScoringRule): GroupScoringConfig = when (prayer) {
        PrayerName.FAJR -> copy(fajr = rule)
        PrayerName.DHUHR -> copy(dhuhr = rule)
        PrayerName.ASR -> copy(asr = rule)
        PrayerName.MAGHRIB -> copy(maghrib = rule)
        PrayerName.ISHA -> copy(isha = rule)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("fajr", fajr.toJson())
        .put("dhuhr", dhuhr.toJson())
        .put("asr", asr.toJson())
        .put("maghrib", maghrib.toJson())
        .put("isha", isha.toJson())
        .put("late_points", latePoints)
        .put("day_completion_bonus", dayCompletionBonus)
        .put("streak_multiplier_start_pct", streakMultiplierStartPct)
        .put("streak_multiplier_step_pct", streakMultiplierStepPct)

    companion object {
        const val DEFAULT_DAY_COMPLETION_BONUS = 50
        const val MAX_DAY_COMPLETION_BONUS = 100_000
        const val DEFAULT_STREAK_MULTIPLIER_START_PCT = 150
        const val MIN_STREAK_MULTIPLIER_START_PCT = 100
        const val MAX_STREAK_MULTIPLIER_START_PCT = 1000
        const val DEFAULT_STREAK_MULTIPLIER_STEP_PCT = 10
        const val MIN_STREAK_MULTIPLIER_STEP_PCT = 0
        const val MAX_STREAK_MULTIPLIER_STEP_PCT = 500

        fun fromJson(obj: JSONObject): GroupScoringConfig = GroupScoringConfig(
            fajr = PrayerScoringRule.fromJson(obj.getJSONObject("fajr")),
            dhuhr = PrayerScoringRule.fromJson(obj.getJSONObject("dhuhr")),
            asr = PrayerScoringRule.fromJson(obj.getJSONObject("asr")),
            maghrib = PrayerScoringRule.fromJson(obj.getJSONObject("maghrib")),
            isha = PrayerScoringRule.fromJson(obj.getJSONObject("isha")),
            latePoints = obj.optInt("late_points", 0),
            dayCompletionBonus = obj.optInt("day_completion_bonus", DEFAULT_DAY_COMPLETION_BONUS),
            streakMultiplierStartPct = obj.optInt(
                "streak_multiplier_start_pct",
                DEFAULT_STREAK_MULTIPLIER_START_PCT
            ),
            streakMultiplierStepPct = obj.optInt(
                "streak_multiplier_step_pct",
                DEFAULT_STREAK_MULTIPLIER_STEP_PCT
            )
        )
    }
}

data class GroupDetail(
    val id: String,
    val name: String,
    val timezone: String,
    val scoringConfig: GroupScoringConfig,
    val myRole: String,
    val members: List<GroupMember>
) {
    val groupRole: GroupRole get() = GroupRole.fromApi(myRole)
    val isAdmin: Boolean get() = groupRole.isAdmin
    val isSpectator: Boolean get() = groupRole.isSpectator
    val isParticipant: Boolean get() = groupRole.isParticipant

    companion object {
        fun fromJson(json: JSONObject): GroupDetail {
            val membersArr = json.getJSONArray("members")
            val members = buildList {
                for (i in 0 until membersArr.length()) {
                    add(GroupMember.fromJson(membersArr.getJSONObject(i)))
                }
            }
            return GroupDetail(
                id = json.getString("id"),
                name = json.getString("name"),
                timezone = json.getString("timezone"),
                scoringConfig = GroupScoringConfig.fromJson(json.getJSONObject("scoring_config")),
                myRole = json.getString("my_role"),
                members = members
            )
        }
    }
}

data class LeaveGroupResponse(
    val ok: Boolean,
    val groupDeleted: Boolean,
    val newAdminUserId: String?
)

data class InviteResponse(
    val code: String,
    val webLink: String,
    val appLink: String,
    val expiresAt: String?,
    val maxUses: Int?,
    val role: String = GroupRole.MEMBER.apiKey
) {
    val groupRole: GroupRole get() = GroupRole.fromApi(role)
    val isSpectator: Boolean get() = groupRole.isSpectator

    companion object {
        fun fromJson(json: JSONObject): InviteResponse = InviteResponse(
            code = json.getString("code"),
            webLink = json.getString("web_link"),
            appLink = json.getString("app_link"),
            expiresAt = optJsonString(json, "expires_at"),
            maxUses = if (json.has("max_uses") && !json.isNull("max_uses")) json.getInt("max_uses") else null,
            role = optJsonString(json, "role") ?: GroupRole.MEMBER.apiKey
        )
    }
}

data class InvitePreview(
    val code: String,
    val groupName: String,
    val role: String = GroupRole.MEMBER.apiKey,
    val valid: Boolean,
    val reason: String? = null
) {
    val groupRole: GroupRole get() = GroupRole.fromApi(role)
    val isSpectator: Boolean get() = groupRole.isSpectator

    companion object {
        fun fromJson(json: JSONObject): InvitePreview = InvitePreview(
            code = json.getString("code"),
            groupName = json.getString("group_name"),
            role = optJsonString(json, "role") ?: GroupRole.MEMBER.apiKey,
            valid = json.optBoolean("valid", false),
            reason = optJsonString(json, "reason")
        )
    }
}

data class PrayerLog(
    val id: String,
    val userId: String,
    val prayerDate: String,
    val prayer: PrayerName,
    val prayedAt: String,
    val loggedAt: String,
    val windowStart: String,
    val windowEnd: String,
    val isLate: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("user_id", userId)
        .put("prayer_date", prayerDate)
        .put("prayer", prayer.apiKey)
        .put("prayed_at", prayedAt)
        .put("logged_at", loggedAt)
        .put("window_start", windowStart)
        .put("window_end", windowEnd)
        .put("is_late", isLate)

    companion object {
        fun fromJson(obj: JSONObject): PrayerLog = PrayerLog(
            id = obj.getString("id"),
            userId = obj.getString("user_id"),
            prayerDate = obj.getString("prayer_date"),
            prayer = PrayerName.fromApi(obj.getString("prayer")),
            prayedAt = obj.getString("prayed_at"),
            loggedAt = obj.getString("logged_at"),
            windowStart = obj.getString("window_start"),
            windowEnd = obj.getString("window_end"),
            isLate = obj.getBoolean("is_late")
        )
    }
}

data class PrayerScheduleItem(
    val prayer: PrayerName,
    val windowStart: String,
    val windowEnd: String,
    val log: PrayerLog?
)

enum class WeekDayStatus(val apiKey: String) {
    COMPLETED("completed"),
    PRESERVED("preserved"),
    IN_PROGRESS("in_progress"),
    AT_RISK("at_risk"),
    MISSED("missed"),
    UPCOMING("upcoming"),
    BEFORE_SIGNUP("before_signup");

    companion object {
        fun fromApi(raw: String): WeekDayStatus =
            entries.firstOrNull { it.apiKey == raw } ?: UPCOMING
    }
}

enum class StreakStatus(val apiKey: String) {
    ACTIVE("active"),
    AT_RISK("at_risk"),
    INACTIVE("inactive");

    companion object {
        fun fromApi(raw: String): StreakStatus =
            entries.firstOrNull { it.apiKey == raw } ?: INACTIVE
    }
}

data class StreakWeekDay(
    val date: String,
    val weekday: String,
    val status: WeekDayStatus,
    val loggedCount: Int = 0,
    val onTimeCount: Int = 0,
    val lateCount: Int = 0,
    val sameDayCount: Int = 0,
    val ishaLogged: Boolean = false,
    val isActivePrayerDay: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("date", date)
        .put("weekday", weekday)
        .put("status", status.apiKey)
        .put("logged_count", loggedCount)
        .put("on_time_count", onTimeCount)
        .put("late_count", lateCount)
        .put("same_day_count", sameDayCount)
        .put("isha_logged", ishaLogged)
        .put("is_active_prayer_day", isActivePrayerDay)

    companion object {
        fun fromJson(obj: JSONObject): StreakWeekDay = StreakWeekDay(
            date = obj.getString("date"),
            weekday = obj.optString("weekday", ""),
            status = WeekDayStatus.fromApi(obj.optString("status", WeekDayStatus.UPCOMING.apiKey)),
            loggedCount = obj.optInt("logged_count", 0),
            onTimeCount = obj.optInt("on_time_count", 0),
            lateCount = obj.optInt("late_count", 0),
            sameDayCount = obj.optInt("same_day_count", 0),
            ishaLogged = obj.optBoolean("isha_logged", false),
            isActivePrayerDay = obj.optBoolean("is_active_prayer_day", false)
        )
    }
}

data class UserStreakSummary(
    val activeStreak: Int = 0,
    val streakStatus: StreakStatus = StreakStatus.INACTIVE,
    val streakAtRisk: Boolean = false,
    val activePrayerDate: String = "",
    val activeDayCompleted: Boolean = false,
    val activeDayPreserved: Boolean = false,
    val activeDayIshaLogged: Boolean = false,
    val activeDayIshaStart: String? = null,
    val activeDayIshaEnd: String? = null,
    val atRiskWindowMinutes: Int = 60,
    val weekStart: String = "",
    val weekEnd: String = "",
    val weekCompletedDays: Int = 0,
    val weekPreservedDays: Int = 0,
    val weekStreakDays: Int = 0,
    val weekDays: List<StreakWeekDay> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("active_streak", activeStreak)
        .put("streak_status", streakStatus.apiKey)
        .put("streak_at_risk", streakAtRisk)
        .put("active_prayer_date", activePrayerDate)
        .put("active_day_completed", activeDayCompleted)
        .put("active_day_preserved", activeDayPreserved)
        .put("active_day_isha_logged", activeDayIshaLogged)
        .put("active_day_isha_start", activeDayIshaStart ?: JSONObject.NULL)
        .put("active_day_isha_end", activeDayIshaEnd ?: JSONObject.NULL)
        .put("at_risk_window_minutes", atRiskWindowMinutes)
        .put("week_start", weekStart)
        .put("week_end", weekEnd)
        .put("week_completed_days", weekCompletedDays)
        .put("week_preserved_days", weekPreservedDays)
        .put("week_streak_days", weekStreakDays)
        .put(
            "week_days",
            JSONArray().apply {
                weekDays.forEach { put(it.toJson()) }
            }
        )

    companion object {
        fun fromJson(obj: JSONObject): UserStreakSummary {
            val daysArr = obj.optJSONArray("week_days") ?: JSONArray()
            val weekDays = buildList {
                for (i in 0 until daysArr.length()) {
                    add(StreakWeekDay.fromJson(daysArr.getJSONObject(i)))
                }
            }
            return UserStreakSummary(
                activeStreak = obj.optInt("active_streak", 0),
                streakStatus = StreakStatus.fromApi(
                    obj.optString("streak_status", StreakStatus.INACTIVE.apiKey)
                ),
                streakAtRisk = obj.optBoolean("streak_at_risk", false),
                activePrayerDate = obj.optString("active_prayer_date", ""),
                activeDayCompleted = obj.optBoolean("active_day_completed", false),
                activeDayPreserved = obj.optBoolean("active_day_preserved", false),
                activeDayIshaLogged = obj.optBoolean("active_day_isha_logged", false),
                activeDayIshaStart = optJsonString(obj, "active_day_isha_start"),
                activeDayIshaEnd = optJsonString(obj, "active_day_isha_end"),
                atRiskWindowMinutes = obj.optInt("at_risk_window_minutes", 60),
                weekStart = obj.optString("week_start", ""),
                weekEnd = obj.optString("week_end", ""),
                weekCompletedDays = obj.optInt("week_completed_days", 0),
                weekPreservedDays = obj.optInt("week_preserved_days", 0),
                weekStreakDays = obj.optInt("week_streak_days", 0),
                weekDays = weekDays
            )
        }
    }
}

data class UserStreakResponse(
    val locationConfigured: Boolean,
    val streak: UserStreakSummary?
) {
    companion object {
        fun fromJson(obj: JSONObject): UserStreakResponse {
            val streakObj = if (obj.has("streak") && !obj.isNull("streak")) {
                obj.optJSONObject("streak")
            } else {
                null
            }
            return UserStreakResponse(
                locationConfigured = obj.optBoolean("location_configured", false),
                streak = streakObj?.let { UserStreakSummary.fromJson(it) }
            )
        }
    }
}

data class PrayerLogMutationResponse(
    val log: PrayerLog,
    val dayCompleted: Boolean = false,
    val dayPreserved: Boolean = false,
    val dayJustCompleted: Boolean = false,
    val dayJustPreserved: Boolean = false,
    val streak: UserStreakSummary? = null
) {
    val isLate: Boolean get() = log.isLate
    val prayedAt: String get() = log.prayedAt

    companion object {
        fun fromJson(obj: JSONObject): PrayerLogMutationResponse {
            val streakObj = if (obj.has("streak") && !obj.isNull("streak")) {
                obj.optJSONObject("streak")
            } else {
                null
            }
            return PrayerLogMutationResponse(
                log = PrayerLog.fromJson(obj),
                dayCompleted = obj.optBoolean("day_completed", false),
                dayPreserved = obj.optBoolean("day_preserved", false),
                dayJustCompleted = obj.optBoolean("day_just_completed", false),
                dayJustPreserved = obj.optBoolean("day_just_preserved", false),
                streak = streakObj?.let { UserStreakSummary.fromJson(it) }
            )
        }
    }
}

data class DeleteLogResponse(
    val ok: Boolean = true,
    val dayCompleted: Boolean = false,
    val dayPreserved: Boolean = false,
    val streak: UserStreakSummary? = null
) {
    companion object {
        fun fromJson(obj: JSONObject): DeleteLogResponse {
            val streakObj = if (obj.has("streak") && !obj.isNull("streak")) {
                obj.optJSONObject("streak")
            } else {
                null
            }
            return DeleteLogResponse(
                ok = obj.optBoolean("ok", true),
                dayCompleted = obj.optBoolean("day_completed", false),
                dayPreserved = obj.optBoolean("day_preserved", false),
                streak = streakObj?.let { UserStreakSummary.fromJson(it) }
            )
        }
    }
}

data class DailySchedule(
    val locationConfigured: Boolean,
    val date: String,
    val timezone: String?,
    val location: UserLocation?,
    val prayers: List<PrayerScheduleItem>,
    val dayCompleted: Boolean = false,
    val dayPreserved: Boolean = false,
    val streak: UserStreakSummary? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("location_configured", locationConfigured)
        .put("date", date)
        .put("timezone", timezone ?: JSONObject.NULL)
        .put("location", location?.toJson() ?: JSONObject.NULL)
        .put("day_completed", dayCompleted)
        .put("day_preserved", dayPreserved)
        .put("streak", streak?.toJson() ?: JSONObject.NULL)
        .put(
            "prayers",
            JSONArray().apply {
                prayers.forEach { item ->
                    val itemObj = JSONObject()
                        .put("prayer", item.prayer.apiKey)
                        .put("window_start", item.windowStart)
                        .put("window_end", item.windowEnd)
                        .put("log", item.log?.toJson() ?: JSONObject.NULL)
                    put(itemObj)
                }
            }
        )

    companion object {
        fun fromJson(json: JSONObject): DailySchedule {
            val arr = json.optJSONArray("prayers") ?: JSONArray()
            val prayers = buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    val logObj = if (!p.isNull("log")) p.optJSONObject("log") else null
                    add(
                        PrayerScheduleItem(
                            prayer = PrayerName.fromApi(p.getString("prayer")),
                            windowStart = p.getString("window_start"),
                            windowEnd = p.getString("window_end"),
                            log = logObj?.let { PrayerLog.fromJson(it) }
                        )
                    )
                }
            }
            val locationConfigured = if (json.has("location_configured")) {
                json.optBoolean("location_configured", false)
            } else {
                // Tolerate legacy v1 cached DailySchedule JSON on upgrade
                prayers.isNotEmpty()
            }
            val timezone = if (!json.has("timezone") || json.isNull("timezone")) {
                null
            } else {
                json.optString("timezone").takeIf { it.isNotBlank() }
            }
            val location = if (!json.has("location") || json.isNull("location")) {
                null
            } else {
                json.optJSONObject("location")?.let { UserLocation.fromJson(it) }
            }
            val streak = if (!json.has("streak") || json.isNull("streak")) {
                null
            } else {
                json.optJSONObject("streak")?.let { UserStreakSummary.fromJson(it) }
            }
            return DailySchedule(
                locationConfigured = locationConfigured,
                date = json.getString("date"),
                timezone = timezone,
                location = location,
                prayers = prayers,
                dayCompleted = json.optBoolean("day_completed", false),
                dayPreserved = json.optBoolean("day_preserved", false),
                streak = streak
            )
        }
    }
}

data class UpcomingSchedule(
    val locationConfigured: Boolean,
    val timezone: String?,
    val days: List<DailySchedule>
) {
    fun toJson(): JSONObject = JSONObject()
        .put("location_configured", locationConfigured)
        .put("timezone", timezone ?: JSONObject.NULL)
        .put(
            "days",
            JSONArray().apply {
                days.forEach { put(it.toJson()) }
            }
        )

    companion object {
        fun fromJson(json: JSONObject): UpcomingSchedule {
            val arr = json.optJSONArray("days") ?: JSONArray()
            val days = buildList {
                for (i in 0 until arr.length()) {
                    add(DailySchedule.fromJson(arr.getJSONObject(i)))
                }
            }
            val locationConfigured = if (json.has("location_configured")) {
                json.optBoolean("location_configured", false)
            } else {
                // Tolerate legacy v1 cached UpcomingSchedule JSON on upgrade
                days.isNotEmpty()
            }
            val timezone = if (!json.has("timezone") || json.isNull("timezone")) {
                null
            } else {
                json.optString("timezone").takeIf { it.isNotBlank() }
            }
            return UpcomingSchedule(
                locationConfigured = locationConfigured,
                timezone = timezone,
                days = days
            )
        }
    }
}

data class ReminderSettings(
    val enabled: Boolean,
    val minutesBeforeEnd: Int,
    val ishaBedtimeEnabled: Boolean = DEFAULT_ISHA_BEDTIME_ENABLED,
    val ishaBedtime: String = DEFAULT_ISHA_BEDTIME
) {
    companion object {
        fun fromJson(obj: JSONObject): ReminderSettings = ReminderSettings(
            enabled = obj.optBoolean("enabled", false),
            minutesBeforeEnd = obj.optInt("minutes_before_end", 15).coerceIn(1, 120),
            ishaBedtimeEnabled = obj.optBoolean("isha_bedtime_enabled", DEFAULT_ISHA_BEDTIME_ENABLED),
            ishaBedtime = normalizeBedtimeHHMM(optJsonString(obj, "isha_bedtime"))
        )
    }
}

data class SpectatorAlertParticipant(
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val timezone: String? = null,
    val locationConfigured: Boolean = false,
    val watched: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject()
        .put("user_id", userId)
        .put("display_name", displayName)
        .put("avatar_url", avatarUrl ?: JSONObject.NULL)
        .put("timezone", timezone ?: JSONObject.NULL)
        .put("location_configured", locationConfigured)
        .put("watched", watched)

    companion object {
        fun fromJson(obj: JSONObject): SpectatorAlertParticipant = SpectatorAlertParticipant(
            userId = obj.getString("user_id"),
            displayName = obj.getString("display_name"),
            avatarUrl = optJsonString(obj, "avatar_url"),
            timezone = optJsonString(obj, "timezone"),
            locationConfigured = obj.optBoolean("location_configured", false),
            watched = obj.optBoolean("watched", true)
        )
    }
}

data class SpectatorAlertGroup(
    val groupId: String,
    val groupName: String,
    val groupTimezone: String,
    val enabled: Boolean,
    val minutesBeforeEnd: Int,
    val participants: List<SpectatorAlertParticipant>,
    val ishaBedtimeEnabled: Boolean = DEFAULT_ISHA_BEDTIME_ENABLED,
    val ishaBedtime: String = DEFAULT_ISHA_BEDTIME
) {
    fun toJson(): JSONObject = JSONObject()
        .put("group_id", groupId)
        .put("group_name", groupName)
        .put("group_timezone", groupTimezone)
        .put("enabled", enabled)
        .put("minutes_before_end", minutesBeforeEnd)
        .put("isha_bedtime_enabled", ishaBedtimeEnabled)
        .put("isha_bedtime", ishaBedtime)
        .put(
            "participants",
            JSONArray().apply {
                participants.forEach { put(it.toJson()) }
            }
        )

    companion object {
        fun fromJson(obj: JSONObject): SpectatorAlertGroup {
            val arr = obj.optJSONArray("participants") ?: JSONArray()
            val participants = buildList {
                for (i in 0 until arr.length()) {
                    add(SpectatorAlertParticipant.fromJson(arr.getJSONObject(i)))
                }
            }
            return SpectatorAlertGroup(
                groupId = obj.getString("group_id"),
                groupName = obj.getString("group_name"),
                groupTimezone = obj.optString("group_timezone", "UTC"),
                enabled = obj.optBoolean("enabled", false),
                minutesBeforeEnd = obj.optInt("minutes_before_end", 15).coerceIn(1, 120),
                participants = participants,
                ishaBedtimeEnabled = obj.optBoolean("isha_bedtime_enabled", DEFAULT_ISHA_BEDTIME_ENABLED),
                ishaBedtime = normalizeBedtimeHHMM(optJsonString(obj, "isha_bedtime"))
            )
        }
    }
}

data class SpectatorAlertSettings(
    val groups: List<SpectatorAlertGroup>
) {
    companion object {
        fun fromJson(obj: JSONObject): SpectatorAlertSettings {
            val arr = obj.optJSONArray("groups") ?: JSONArray()
            val groups = buildList {
                for (i in 0 until arr.length()) {
                    add(SpectatorAlertGroup.fromJson(arr.getJSONObject(i)))
                }
            }
            return SpectatorAlertSettings(groups = groups)
        }
    }
}

data class SpectatorAlertTarget(
    val userId: String,
    val displayName: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("user_id", userId)
        .put("display_name", displayName)

    companion object {
        fun fromJson(obj: JSONObject): SpectatorAlertTarget = SpectatorAlertTarget(
            userId = obj.getString("user_id"),
            displayName = obj.getString("display_name")
        )
    }
}

data class UpcomingSpectatorAlertWindow(
    val groupId: String,
    val groupName: String,
    val prayerDate: String,
    val prayer: PrayerName,
    val windowStart: String,
    val windowEnd: String,
    val minutesBeforeEnd: Int,
    val timezone: String,
    val participants: List<SpectatorAlertTarget>,
    val ishaBedtimeEnabled: Boolean = DEFAULT_ISHA_BEDTIME_ENABLED,
    val ishaBedtime: String = DEFAULT_ISHA_BEDTIME
) {
    fun toJson(): JSONObject = JSONObject()
        .put("group_id", groupId)
        .put("group_name", groupName)
        .put("prayer_date", prayerDate)
        .put("prayer", prayer.apiKey)
        .put("window_start", windowStart)
        .put("window_end", windowEnd)
        .put("minutes_before_end", minutesBeforeEnd)
        .put("isha_bedtime_enabled", ishaBedtimeEnabled)
        .put("isha_bedtime", ishaBedtime)
        .put("timezone", timezone)
        .put(
            "participants",
            JSONArray().apply {
                participants.forEach { put(it.toJson()) }
            }
        )

    companion object {
        fun fromJson(obj: JSONObject): UpcomingSpectatorAlertWindow {
            val arr = obj.optJSONArray("participants") ?: JSONArray()
            val participants = buildList {
                for (i in 0 until arr.length()) {
                    add(SpectatorAlertTarget.fromJson(arr.getJSONObject(i)))
                }
            }
            return UpcomingSpectatorAlertWindow(
                groupId = obj.getString("group_id"),
                groupName = obj.getString("group_name"),
                prayerDate = obj.getString("prayer_date"),
                prayer = PrayerName.fromApi(obj.getString("prayer")),
                windowStart = obj.getString("window_start"),
                windowEnd = obj.getString("window_end"),
                minutesBeforeEnd = obj.optInt("minutes_before_end", 15).coerceIn(1, 120),
                timezone = obj.optString("timezone", "UTC"),
                participants = participants,
                ishaBedtimeEnabled = obj.optBoolean("isha_bedtime_enabled", DEFAULT_ISHA_BEDTIME_ENABLED),
                ishaBedtime = normalizeBedtimeHHMM(optJsonString(obj, "isha_bedtime"))
            )
        }
    }
}

data class UpcomingSpectatorAlerts(
    val alerts: List<UpcomingSpectatorAlertWindow>
) {
    fun toJson(): JSONObject = JSONObject().put(
        "alerts",
        JSONArray().apply {
            alerts.forEach { put(it.toJson()) }
        }
    )

    companion object {
        fun fromJson(obj: JSONObject): UpcomingSpectatorAlerts {
            val arr = obj.optJSONArray("alerts") ?: JSONArray()
            val alerts = buildList {
                for (i in 0 until arr.length()) {
                    add(UpcomingSpectatorAlertWindow.fromJson(arr.getJSONObject(i)))
                }
            }
            return UpcomingSpectatorAlerts(alerts = alerts)
        }
    }
}

data class SpectatorAlertCheckResult(
    val active: Boolean,
    val groupName: String?,
    val unloggedParticipants: List<SpectatorAlertTarget>
) {
    companion object {
        fun fromJson(obj: JSONObject): SpectatorAlertCheckResult {
            val arr = obj.optJSONArray("unlogged_participants") ?: JSONArray()
            val participants = buildList {
                for (i in 0 until arr.length()) {
                    add(SpectatorAlertTarget.fromJson(arr.getJSONObject(i)))
                }
            }
            return SpectatorAlertCheckResult(
                active = obj.optBoolean("active", false),
                groupName = optJsonString(obj, "group_name"),
                unloggedParticipants = participants
            )
        }
    }
}

data class TodayPrayerSlot(
    val prayer: PrayerName,
    val state: String,
    val windowEnd: String? = null
) {
    companion object {
        const val STATE_UPCOMING = "upcoming"
        const val STATE_OPEN = "open"
        const val STATE_MISSED = "missed"
        const val STATE_ON_TIME = "on_time"
        const val STATE_LATE = "late"
        const val STATE_LATER_DAY = "later_day"

        fun fromJson(obj: JSONObject): TodayPrayerSlot? {
            val prayerRaw = optJsonString(obj, "prayer") ?: return null
            val prayer = PrayerName.entries.firstOrNull {
                it.apiKey.equals(prayerRaw, ignoreCase = true)
            } ?: return null
            val state = optJsonString(obj, "state")?.lowercase() ?: return null
            return TodayPrayerSlot(
                prayer = prayer,
                state = state,
                windowEnd = optJsonString(obj, "window_end")
            )
        }
    }
}

data class LeaderboardEntry(
    val rank: Int,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val role: String,
    val totalPoints: Int,
    val prayersLogged: Int,
    val onTimeCount: Int,
    val lateCount: Int,
    val perPrayerPoints: Map<PrayerName, Int>,
    val activeStreak: Int = 0,
    val streakStatus: StreakStatus = StreakStatus.INACTIVE,
    val weeklyMultiplier: Double = 1.0,
    val weeklyMultiplierPct: Int = 100,
    val completedDaysCount: Int = 0,
    val dayCompletionBonusPoints: Int = 0,
    val memberTimezone: String? = null,
    val todayPrayerDate: String? = null,
    val todayPrayers: List<GroupPrayerLogItem> = emptyList(),
    val todayPrayerSlots: List<TodayPrayerSlot> = emptyList()
) {
    companion object {
        fun fromJson(e: JSONObject): LeaderboardEntry {
            val perPrayerJson = e.optJSONObject("per_prayer_points") ?: JSONObject()
            val perPrayer = PrayerName.entries.associateWith { p ->
                perPrayerJson.optInt(p.apiKey, 0)
            }
            val rawMult = if (e.has("weekly_multiplier") && !e.isNull("weekly_multiplier")) {
                e.optDouble("weekly_multiplier", 1.0)
            } else {
                null
            }
            val multPct = if (e.has("weekly_multiplier_pct") && !e.isNull("weekly_multiplier_pct")) {
                e.optInt("weekly_multiplier_pct", 100)
            } else if (rawMult != null) {
                (rawMult * 100.0).roundToInt()
            } else {
                100
            }
            val mult = rawMult ?: (multPct / 100.0)
            val todayPrayersArr = e.optJSONArray("today_prayers")
            val todayPrayers = if (todayPrayersArr != null) {
                buildList {
                    for (i in 0 until todayPrayersArr.length()) {
                        todayPrayersArr.optJSONObject(i)?.let { itemJson ->
                            add(GroupPrayerLogItem.fromJson(itemJson))
                        }
                    }
                }
            } else {
                emptyList()
            }
            val todaySlotsArr = e.optJSONArray("today_prayer_slots")
            val todayPrayerSlots = if (todaySlotsArr != null) {
                buildList {
                    for (i in 0 until todaySlotsArr.length()) {
                        todaySlotsArr.optJSONObject(i)?.let { slotJson ->
                            TodayPrayerSlot.fromJson(slotJson)?.let { add(it) }
                        }
                    }
                }
            } else {
                emptyList()
            }
            return LeaderboardEntry(
                rank = e.getInt("rank"),
                userId = e.getString("user_id"),
                displayName = e.getString("display_name"),
                avatarUrl = optJsonString(e, "avatar_url"),
                role = e.getString("role"),
                totalPoints = e.getInt("total_points"),
                prayersLogged = e.getInt("prayers_logged"),
                onTimeCount = e.getInt("on_time_count"),
                lateCount = e.getInt("late_count"),
                perPrayerPoints = perPrayer,
                activeStreak = e.optInt("active_streak", 0),
                streakStatus = StreakStatus.fromApi(
                    e.optString("streak_status", StreakStatus.INACTIVE.apiKey)
                ),
                weeklyMultiplier = mult,
                weeklyMultiplierPct = multPct,
                completedDaysCount = e.optInt("completed_days_count", 0),
                dayCompletionBonusPoints = e.optInt("day_completion_bonus_points", 0),
                memberTimezone = optJsonString(e, "member_timezone"),
                todayPrayerDate = optJsonString(e, "today_prayer_date"),
                todayPrayers = todayPrayers,
                todayPrayerSlots = todayPrayerSlots
            )
        }
    }
}

private fun optJsonString(obj: JSONObject, key: String): String? =
    if (!obj.has(key) || obj.isNull(key)) {
        null
    } else {
        obj.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

data class LeaderboardResponse(
    val groupId: String,
    val month: String,
    val timezone: String,
    val isMonthComplete: Boolean,
    val winnerUserId: String?,
    val entries: List<LeaderboardEntry>,
    val asOfDate: String? = null,
    val isHistoricalSnapshot: Boolean = false
) {
    companion object {
        fun fromJson(json: JSONObject): LeaderboardResponse {
            val arr = json.optJSONArray("entries") ?: JSONArray()
            val entries = buildList {
                for (i in 0 until arr.length()) {
                    add(LeaderboardEntry.fromJson(arr.getJSONObject(i)))
                }
            }
            return LeaderboardResponse(
                groupId = json.getString("group_id"),
                month = json.getString("month"),
                timezone = json.getString("timezone"),
                isMonthComplete = json.optBoolean("is_month_complete", false),
                winnerUserId = optJsonString(json, "winner_user_id"),
                entries = entries,
                asOfDate = optJsonString(json, "as_of_date"),
                isHistoricalSnapshot = json.optBoolean("is_historical_snapshot", false)
            )
        }
    }
}

enum class TimingStatus(val apiKey: String, val label: String) {
    ON_TIME("on_time", "On Time"),
    LATE("late", "Late"),
    LATER_DAY("later_day", "Later Day");

    companion object {
        fun fromApi(value: String): TimingStatus =
            entries.firstOrNull { it.apiKey.equals(value, ignoreCase = true) } ?: ON_TIME
    }
}

enum class GroupPrayerLogSort(val apiKey: String, val label: String) {
    RECENT("recent", "Recent"),
    PRAYER_TIME("prayer_time", "Prayer Time");

    companion object {
        fun fromApi(value: String): GroupPrayerLogSort =
            entries.firstOrNull { it.apiKey.equals(value, ignoreCase = true) } ?: RECENT
    }
}

data class GroupPrayerLogsSummary(
    val totalLogs: Int = 0,
    val onTimeCount: Int = 0,
    val lateCount: Int = 0,
    val laterDayCount: Int = 0,
    val totalPrayerPoints: Int = 0,
    val completedDaysCount: Int = 0,
    val dayCompletionBonusPoints: Int = 0
) {
    companion object {
        fun fromJson(obj: JSONObject): GroupPrayerLogsSummary = GroupPrayerLogsSummary(
            totalLogs = obj.optInt("total_logs", 0),
            onTimeCount = obj.optInt("on_time_count", 0),
            lateCount = obj.optInt("late_count", 0),
            laterDayCount = obj.optInt("later_day_count", 0),
            totalPrayerPoints = obj.optInt("total_prayer_points", 0),
            completedDaysCount = obj.optInt("completed_days_count", 0),
            dayCompletionBonusPoints = obj.optInt("day_completion_bonus_points", 0)
        )
    }
}

data class GroupPrayerLogItem(
    val id: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val role: String,
    val memberTimezone: String? = null,
    val prayerDate: String,
    val prayer: PrayerName,
    val prayedAt: String,
    val loggedAt: String,
    val windowStart: String,
    val windowEnd: String,
    val isLate: Boolean,
    val timingStatus: TimingStatus,
    val elapsedMinutes: Int = 0,
    val inGracePeriod: Boolean = false,
    val minutesLate: Int? = null,
    val loggedDelayMinutes: Int = 0,
    val isBackdated: Boolean = false,
    val basePoints: Int = 0,
    val multiplierPct: Int = 100,
    val points: Int = 0,
    val dayLoggedCount: Int = 0,
    val dayOnTimeCount: Int = 0,
    val dayIsCompleted: Boolean = false,
    val dayIsPreserved: Boolean = false,
    val dayCompletionBonus: Int = 0
) {
    companion object {
        fun fromJson(obj: JSONObject): GroupPrayerLogItem {
            val isLate = obj.optBoolean("is_late", false)
            val rawStatus = optJsonString(obj, "timing_status")
            val timingStatus = if (rawStatus != null) {
                TimingStatus.fromApi(rawStatus)
            } else if (isLate) {
                TimingStatus.LATE
            } else {
                TimingStatus.ON_TIME
            }
            val minutesLate = if (obj.has("minutes_late") && !obj.isNull("minutes_late")) {
                obj.optInt("minutes_late")
            } else {
                null
            }
            return GroupPrayerLogItem(
                id = obj.getString("id"),
                userId = obj.getString("user_id"),
                displayName = obj.getString("display_name"),
                avatarUrl = optJsonString(obj, "avatar_url"),
                role = obj.optString("role", "member"),
                memberTimezone = optJsonString(obj, "member_timezone"),
                prayerDate = obj.getString("prayer_date"),
                prayer = PrayerName.fromApi(obj.getString("prayer")),
                prayedAt = obj.getString("prayed_at"),
                loggedAt = obj.getString("logged_at"),
                windowStart = obj.getString("window_start"),
                windowEnd = obj.getString("window_end"),
                isLate = isLate,
                timingStatus = timingStatus,
                elapsedMinutes = obj.optInt("elapsed_minutes", 0),
                inGracePeriod = obj.optBoolean("in_grace_period", false),
                minutesLate = minutesLate,
                loggedDelayMinutes = obj.optInt("logged_delay_minutes", 0),
                isBackdated = obj.optBoolean("is_backdated", false),
                basePoints = obj.optInt("base_points", 0),
                multiplierPct = obj.optInt("multiplier_pct", 100),
                points = obj.optInt("points", 0),
                dayLoggedCount = obj.optInt("day_logged_count", 0),
                dayOnTimeCount = obj.optInt("day_on_time_count", 0),
                dayIsCompleted = obj.optBoolean("day_is_completed", false),
                dayIsPreserved = obj.optBoolean("day_is_preserved", false),
                dayCompletionBonus = obj.optInt("day_completion_bonus", 0)
            )
        }
    }
}

data class GroupPrayerLogsResponse(
    val groupId: String,
    val month: String,
    val timezone: String,
    val isMonthComplete: Boolean,
    val sort: GroupPrayerLogSort,
    val summary: GroupPrayerLogsSummary,
    val items: List<GroupPrayerLogItem>,
    val nextCursor: String? = null,
    val hasMore: Boolean = false
) {
    companion object {
        fun fromJson(json: JSONObject): GroupPrayerLogsResponse {
            val summaryObj = json.optJSONObject("summary") ?: JSONObject()
            val itemsArr = json.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until itemsArr.length()) {
                    add(GroupPrayerLogItem.fromJson(itemsArr.getJSONObject(i)))
                }
            }
            return GroupPrayerLogsResponse(
                groupId = json.getString("group_id"),
                month = json.getString("month"),
                timezone = json.getString("timezone"),
                isMonthComplete = json.optBoolean("is_month_complete", false),
                sort = GroupPrayerLogSort.fromApi(
                    json.optString("sort", GroupPrayerLogSort.RECENT.apiKey)
                ),
                summary = GroupPrayerLogsSummary.fromJson(summaryObj),
                items = items,
                nextCursor = optJsonString(json, "next_cursor"),
                hasMore = json.optBoolean("has_more", false)
            )
        }
    }
}

/**
 * Mirrors the Rust backend scoring logic for live preview in the Admin scoring editor.
 */
fun previewPoints(rule: PrayerScoringRule, windowMinutes: Int, elapsedMinutes: Int): Int {
    if (elapsedMinutes <= 0) return rule.maxPoints
    if (windowMinutes <= 0) return rule.minPoints

    return when (val curve = rule.curve) {
        is DecayCurve.Flat -> rule.maxPoints
        is DecayCurve.Stepped -> {
            curve.steps
                .sortedBy { it.withinMinutes }
                .firstOrNull { elapsedMinutes <= it.withinMinutes }
                ?.points ?: rule.minPoints
        }
        is DecayCurve.Linear, is DecayCurve.Power -> {
            if (elapsedMinutes <= rule.graceMinutes || rule.graceMinutes >= windowMinutes) {
                rule.maxPoints
            } else {
                val effective = (windowMinutes - rule.graceMinutes).coerceAtLeast(1).toDouble()
                val progress = ((elapsedMinutes - rule.graceMinutes) / effective).coerceIn(0.0, 1.0)
                val curved = when (curve) {
                    is DecayCurve.Power -> progress.pow(curve.exponent)
                    else -> progress
                }
                val span = (rule.maxPoints - rule.minPoints).toDouble()
                (rule.maxPoints - span * curved).roundToInt().coerceIn(rule.minPoints, rule.maxPoints)
            }
        }
    }
}

/**
 * Mirrors the backend weekly streak multiplier schedule (Sunday -> Saturday).
 * - priorStreakDaysThisWeek == 0 (Day 1 / Sunday): 100% (1.0x)
 * - priorStreakDaysThisWeek >= 1 (Day 2..7): startPct + stepPct * (priorStreakDaysThisWeek - 1)
 */
fun weeklyMultiplierPctForPriorDays(
    priorStreakDaysThisWeek: Int,
    startPct: Int = GroupScoringConfig.DEFAULT_STREAK_MULTIPLIER_START_PCT,
    stepPct: Int = GroupScoringConfig.DEFAULT_STREAK_MULTIPLIER_STEP_PCT
): Int {
    if (priorStreakDaysThisWeek <= 0) return 100
    val safeStart = startPct.coerceAtLeast(100)
    val safeStep = stepPct.coerceAtLeast(0)
    return safeStart + safeStep * (priorStreakDaysThisWeek - 1)
}

/**
 * Returns the 7-day Sunday..Saturday multiplier percentages for a continuous week streak.
 */
fun weeklyMultiplierSchedulePct(
    startPct: Int = GroupScoringConfig.DEFAULT_STREAK_MULTIPLIER_START_PCT,
    stepPct: Int = GroupScoringConfig.DEFAULT_STREAK_MULTIPLIER_STEP_PCT
): List<Int> = (0..6).map { priorDays ->
    weeklyMultiplierPctForPriorDays(priorDays, startPct, stepPct)
}

/**
 * Locale-independent multiplier formatter (e.g., 100 -> "1.0×", 170 -> "1.7×", 125 -> "1.25×").
 */
fun formatMultiplierPct(pct: Int): String = "${formatMultiplierInput(pct)}×"

/**
 * Locale-independent decimal representation of an integer percentage for text inputs
 * (e.g., 150 -> "1.5", 10 -> "0.1", 125 -> "1.25").
 */
fun formatMultiplierInput(pct: Int): String {
    val safe = pct.coerceAtLeast(0)
    val whole = safe / 100
    val frac = safe % 100
    return if (frac % 10 == 0) {
        "$whole.${frac / 10}"
    } else {
        "$whole.${frac.toString().padStart(2, '0')}"
    }
}

/**
 * Parses a decimal multiplier input (e.g. "1.5", "0.1", "1.75×") into an integer percentage.
 */
fun parseMultiplierToPct(raw: String): Int? {
    val cleaned = raw.trim()
        .removeSuffix("×")
        .removeSuffix("x")
        .removeSuffix("X")
        .replace(',', '.')
        .trim()
    if (cleaned.isEmpty()) return null
    val parsed = cleaned.toDoubleOrNull() ?: return null
    if (!parsed.isFinite() || parsed < 0.0) return null
    return (parsed * 100.0).roundToInt()
}

/**
 * Applies an integer percentage multiplier to base points using half-up integer rounding.
 */
fun applyMultiplierPoints(basePoints: Int, multiplierPct: Int): Int {
    if (basePoints <= 0) return 0
    val safePct = multiplierPct.coerceAtLeast(0)
    return ((basePoints.toLong() * safePct.toLong() + 50L) / 100L).toInt()
}
