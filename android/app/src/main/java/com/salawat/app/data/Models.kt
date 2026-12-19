package com.salawat.app.data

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

enum class CalculationMethodOption(val apiKey: String, val label: String) {
    MUSLIM_WORLD_LEAGUE("muslim_world_league", "Muslim World League"),
    UMM_AL_QURA("umm_al_qura", "Umm al-Qura (Makkah)"),
    NORTH_AMERICA("north_america", "ISNA (North America)"),
    EGYPTIAN("egyptian", "Egyptian General Authority"),
    KARACHI("karachi", "Univ. of Islamic Sciences, Karachi"),
    DUBAI("dubai", "Dubai"),
    MOONSIGHTING_COMMITTEE("moonsighting_committee", "Moonsighting Committee"),
    KUWAIT("kuwait", "Kuwait"),
    QATAR("qatar", "Qatar"),
    SINGAPORE("singapore", "Singapore"),
    TEHRAN("tehran", "Tehran"),
    TURKEY("turkey", "Turkey (Diyanet)");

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

data class CityPreset(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val method: CalculationMethodOption
)

val DEFAULT_CITY_PRESETS = listOf(
    CityPreset("Amman", 31.9539, 35.9106, "Asia/Amman", CalculationMethodOption.MUSLIM_WORLD_LEAGUE),
    CityPreset("Warsaw", 52.2297, 21.0122, "Europe/Warsaw", CalculationMethodOption.MUSLIM_WORLD_LEAGUE),
    CityPreset("Makkah", 21.4225, 39.8262, "Asia/Riyadh", CalculationMethodOption.UMM_AL_QURA),
    CityPreset("Riyadh", 24.7136, 46.6753, "Asia/Riyadh", CalculationMethodOption.UMM_AL_QURA),
    CityPreset("Cairo", 30.0444, 31.2357, "Africa/Cairo", CalculationMethodOption.EGYPTIAN),
    CityPreset("London", 51.5072, -0.1276, "Europe/London", CalculationMethodOption.MUSLIM_WORLD_LEAGUE),
    CityPreset("New York", 40.7128, -74.0059, "America/New_York", CalculationMethodOption.NORTH_AMERICA),
    CityPreset("Custom", 31.9539, 35.9106, "UTC", CalculationMethodOption.MUSLIM_WORLD_LEAGUE)
)

data class ServerConfig(
    val googleAuthEnabled: Boolean,
    val devAuthEnabled: Boolean,
    val publicBaseUrl: String
)

data class User(
    val id: String,
    val email: String?,
    val displayName: String,
    val avatarUrl: String?
)

data class AuthResponse(
    val token: String,
    val user: User
)

data class GroupSummary(
    val id: String,
    val name: String,
    val role: String,
    val memberCount: Int,
    val timezone: String,
    val calculationMethod: CalculationMethodOption,
    val madhab: MadhabOption
)

data class MemberLocation(
    val usesGroupDefault: Boolean,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val calculationMethod: CalculationMethodOption,
    val madhab: MadhabOption
)

data class GroupMember(
    val userId: String,
    val displayName: String,
    val email: String?,
    val avatarUrl: String?,
    val role: String,
    val joinedAt: String,
    val timezone: String,
    val hasCustomLocation: Boolean
)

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
    val latePoints: Int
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

    companion object {
        fun fromJson(obj: JSONObject): GroupScoringConfig = GroupScoringConfig(
            fajr = PrayerScoringRule.fromJson(obj.getJSONObject("fajr")),
            dhuhr = PrayerScoringRule.fromJson(obj.getJSONObject("dhuhr")),
            asr = PrayerScoringRule.fromJson(obj.getJSONObject("asr")),
            maghrib = PrayerScoringRule.fromJson(obj.getJSONObject("maghrib")),
            isha = PrayerScoringRule.fromJson(obj.getJSONObject("isha")),
            latePoints = obj.optInt("late_points", 0)
        )
    }
}

data class GroupDetail(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String,
    val calculationMethod: CalculationMethodOption,
    val madhab: MadhabOption,
    val scoringConfig: GroupScoringConfig,
    val myRole: String,
    val myLocation: MemberLocation,
    val members: List<GroupMember>
) {
    val isAdmin: Boolean get() = myRole == "admin"
}

data class InviteResponse(
    val code: String,
    val webLink: String,
    val appLink: String,
    val expiresAt: String?,
    val maxUses: Int?
)

data class PrayerLog(
    val id: String,
    val groupId: String,
    val userId: String,
    val prayerDate: String,
    val prayer: PrayerName,
    val prayedAt: String,
    val loggedAt: String,
    val windowStart: String,
    val windowEnd: String,
    val points: Int,
    val isLate: Boolean
)

data class PrayerScheduleItem(
    val prayer: PrayerName,
    val windowStart: String,
    val windowEnd: String,
    val rule: PrayerScoringRule,
    val log: PrayerLog?
)

data class DailySchedule(
    val groupId: String,
    val date: String,
    val timezone: String,
    val latePoints: Int,
    val prayers: List<PrayerScheduleItem>
)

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
    val perPrayerPoints: Map<PrayerName, Int>
)

data class LeaderboardResponse(
    val groupId: String,
    val month: String,
    val timezone: String,
    val isMonthComplete: Boolean,
    val winnerUserId: String?,
    val entries: List<LeaderboardEntry>
)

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
