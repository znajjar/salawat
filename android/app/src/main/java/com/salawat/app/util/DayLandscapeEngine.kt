package com.salawat.app.util

import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class PrayerAnchors(
    val fajr: Double,
    val sunrise: Double,
    val duha: Double,
    val dhuhr: Double,
    val asr: Double,
    val maghrib: Double,
    val isha: Double
)

/**
 * Pure ARGB color palette (0xFFRRGGBB Longs) so JVM unit tests run without Android graphics.
 */
data class LandscapePalette(
    val sky: List<Long>,
    val horizon: Pair<Long, Long>,
    val horizonOpacity: Float,
    val sunOrb: List<Long>,
    val sunGlow: Pair<Long, Long>,
    val cloud: Pair<Long, Long>,
    val cloudOpacity: Float,
    val mtnFar: Pair<Long, Long>,
    val mtnMid: Pair<Long, Long>,
    val mist: Long,
    val mistOpacity: Float,
    val water: Pair<Long, Long>,
    val hillLeft: List<Long>,
    val hillRight: List<Long>,
    val rim: Long,
    val rimOpacity: Float,
    val trees: Long,
    val birdsOpacity: Float,
    val starsOpacity: Float,
    val mosqueGlow: Float,
    val accentDot: Long
)

data class CelestialPositions(
    val sunX: Float,
    val sunY: Float,
    val sunOpacity: Float,
    val moonX: Float,
    val moonY: Float,
    val moonOpacity: Float,
    val horizonGlowX: Float,
    val reflectX: Float,
    val reflectColor: Long,
    val reflectOpacity: Float
)

data class DayLandscapeFrame(
    val minutesOfDay: Double,
    val phaseLabel: String,
    val palette: LandscapePalette,
    val celestial: CelestialPositions
)

data class CurrentPrayerBannerInfo(
    val title: String,
    val periodText: String?,
    val progress: Float,
    val prayer: PrayerName? = null,
    val isActive: Boolean = false,
    val segmentProgresses: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val activeSegmentIndex: Int? = null,
    val countdownText: String? = null,
    val activePrayer: PrayerName? = null,
    val isActivePrayerLogged: Boolean = false
) {
    val loggableActivePrayer: PrayerName?
        get() = if (activePrayer != null && !isActivePrayerLogged) activePrayer else null
}

data class StarSpec(
    val x: Float,
    val y: Float,
    val r: Float,
    val color: Long,
    val phaseRad: Float,
    val baseOpacity: Float
)

data class DiamondStarSpec(
    val x: Float,
    val y: Float,
    val size: Float,
    val phaseRad: Float
)

data class WaterShimmerSpec(
    val y: Float,
    val width: Float,
    val height: Float,
    val opacity: Float,
    val phaseOffset: Float
)

object DayLandscapeEngine {

    val CANONICAL_ANCHORS = PrayerAnchors(
        fajr = 285.0,
        sunrise = 375.0,
        duha = 562.0,
        dhuhr = 750.0,
        asr = 945.0,
        maghrib = 1090.0,
        isha = 1205.0
    )

    private val PALETTE_DEEP_NIGHT = LandscapePalette(
        sky = listOf(0xFF050D12, 0xFF091A22, 0xFF0F2D35, 0xFF174046),
        horizon = 0xFF3E8F85 to 0xFF174046,
        horizonOpacity = 0.24f,
        sunOrb = listOf(0xFFFFF6D6, 0xFFFFCA66, 0xFFE5883A),
        sunGlow = 0xFFFFE6A3 to 0xFFFFAE5C,
        cloud = 0xFF2D545E to 0xFF11252D,
        cloudOpacity = 0.26f,
        mtnFar = 0xFF13333A to 0xFF0C2429,
        mtnMid = 0xFF0E282D to 0xFF081B1F,
        mist = 0xFF4EA698,
        mistOpacity = 0.14f,
        water = 0xFF163B43 to 0xFF09191E,
        hillLeft = listOf(0xFF0E2D2C, 0xFF092020, 0xFF051414),
        hillRight = listOf(0xFF0B2525, 0xFF071A1B, 0xFF041011),
        rim = 0xFF6CD9BC,
        rimOpacity = 0.34f,
        trees = 0xFF030C0D,
        birdsOpacity = 0f,
        starsOpacity = 0.96f,
        mosqueGlow = 0.95f,
        accentDot = 0xFF6CD9BC
    )

    private val PALETTE_FAJR = LandscapePalette(
        sky = listOf(0xFF0E1730, 0xFF242B52, 0xFF644869, 0xFFD18275),
        horizon = 0xFFF5B08C to 0xFFB76870,
        horizonOpacity = 0.64f,
        sunOrb = listOf(0xFFFFF2D6, 0xFFFFB673, 0xFFD96D59),
        sunGlow = 0xFFFFCE9E to 0xFFE37E6E,
        cloud = 0xFFF2BAA6 to 0xFF5A4364,
        cloudOpacity = 0.54f,
        mtnFar = 0xFF463C5D to 0xFF2A2942,
        mtnMid = 0xFF2A2C43 to 0xFF161F30,
        mist = 0xFFE69F8A,
        mistOpacity = 0.26f,
        water = 0xFF78576D to 0xFF1D2334,
        hillLeft = listOf(0xFF1B303C, 0xFF11242D, 0xFF09161D),
        hillRight = listOf(0xFF152832, 0xFF0D1E26, 0xFF071218),
        rim = 0xFFF2B89B,
        rimOpacity = 0.62f,
        trees = 0xFF071016,
        birdsOpacity = 0.2f,
        starsOpacity = 0.42f,
        mosqueGlow = 0.82f,
        accentDot = 0xFFE8A28F
    )

    private val PALETTE_SUNRISE = LandscapePalette(
        sky = listOf(0xFF1F5D73, 0xFF528D99, 0xFFE6A87C, 0xFFFFE2AC),
        horizon = 0xFFFFEAB3 to 0xFFF4A96A,
        horizonOpacity = 0.78f,
        sunOrb = listOf(0xFFFFFDF0, 0xFFFFD77A, 0xFFF2A343),
        sunGlow = 0xFFFFF0B8 to 0xFFFFB55E,
        cloud = 0xFFFFF1D6 to 0xFFD49A7E,
        cloudOpacity = 0.68f,
        mtnFar = 0xFF6E968E to 0xFF3D6D65,
        mtnMid = 0xFF3A6F64 to 0xFF1D4D44,
        mist = 0xFFFFE3B0,
        mistOpacity = 0.34f,
        water = 0xFFCFA684 to 0xFF2A5952,
        hillLeft = listOf(0xFF246E5D, 0xFF155043, 0xFF0B332A),
        hillRight = listOf(0xFF1B5C4D, 0xFF0F4337, 0xFF082821),
        rim = 0xFFFFE7AD,
        rimOpacity = 0.85f,
        trees = 0xFF07221C,
        birdsOpacity = 0.56f,
        starsOpacity = 0f,
        mosqueGlow = 0.14f,
        accentDot = 0xFFFFD678
    )

    private val PALETTE_DUHA = LandscapePalette(
        sky = listOf(0xFF197387, 0xFF4EAAB5, 0xFF9BDAD4, 0xFFE3F6EE),
        horizon = 0xFFF3FCF7 to 0xFFA7E6D7,
        horizonOpacity = 0.45f,
        sunOrb = listOf(0xFFFFFFFF, 0xFFFFF1BD, 0xFFF7C95C),
        sunGlow = 0xFFFFFBE0 to 0xFFFFE494,
        cloud = 0xFFFFFFFF to 0xFFBCE3DE,
        cloudOpacity = 0.74f,
        mtnFar = 0xFF78B7A6 to 0xFF468F7C,
        mtnMid = 0xFF438F7B to 0xFF216A58,
        mist = 0xFFD9F5EC,
        mistOpacity = 0.28f,
        water = 0xFF8ED4C8 to 0xFF2C7565,
        hillLeft = listOf(0xFF237E69, 0xFF14614F, 0xFF0B4134),
        hillRight = listOf(0xFF1A6D5A, 0xFF0F5243, 0xFF08352B),
        rim = 0xFFC8F8E7,
        rimOpacity = 0.65f,
        trees = 0xFF072C24,
        birdsOpacity = 0.32f,
        starsOpacity = 0f,
        mosqueGlow = 0f,
        accentDot = 0xFF74DFC3
    )

    private val PALETTE_DHUHR = LandscapePalette(
        sky = listOf(0xFF14667B, 0xFF3E9BA8, 0xFF89CFC8, 0xFFD7F1E7),
        horizon = 0xFFEEFAF4 to 0xFF98DFD1,
        horizonOpacity = 0.42f,
        sunOrb = listOf(0xFFFFFFFF, 0xFFFFF4C7, 0xFFF6CC63),
        sunGlow = 0xFFFFFFFF to 0xFFFFE89E,
        cloud = 0xFFFFFFFF to 0xFFB5DFDA,
        cloudOpacity = 0.66f,
        mtnFar = 0xFF69A899 to 0xFF39816F,
        mtnMid = 0xFF357F6C to 0xFF195E4D,
        mist = 0xFFD0F0E6,
        mistOpacity = 0.24f,
        water = 0xFF7AC5BA to 0xFF216758,
        hillLeft = listOf(0xFF1B745E, 0xFF105A48, 0xFF093B2F),
        hillRight = listOf(0xFF146350, 0xFF0C4C3D, 0xFF062F25),
        rim = 0xFFB2F3DC,
        rimOpacity = 0.58f,
        trees = 0xFF05271F,
        birdsOpacity = 0.14f,
        starsOpacity = 0f,
        mosqueGlow = 0f,
        accentDot = 0xFF6CD9BC
    )

    private val PALETTE_ASR = LandscapePalette(
        sky = listOf(0xFF255A70, 0xFF638C8B, 0xFFD8B173, 0xFFF9DA98),
        horizon = 0xFFFFE6A6 to 0xFFE5A85C,
        horizonOpacity = 0.68f,
        sunOrb = listOf(0xFFFFF9DF, 0xFFFFD06E, 0xFFE89B3C),
        sunGlow = 0xFFFFE9A6 to 0xFFF2AE52,
        cloud = 0xFFFFF0CC to 0xFFC59A6E,
        cloudOpacity = 0.64f,
        mtnFar = 0xFF899577 to 0xFF556E5B,
        mtnMid = 0xFF4D6C59 to 0xFF274A3D,
        mist = 0xFFF8D494,
        mistOpacity = 0.30f,
        water = 0xFFCCA674 to 0xFF315347,
        hillLeft = listOf(0xFF2C5F4E, 0xFF1B4639, 0xFF0E2D24),
        hillRight = listOf(0xFF225041, 0xFF14392E, 0xFF0A231C),
        rim = 0xFFFFE099,
        rimOpacity = 0.78f,
        trees = 0xFF091E18,
        birdsOpacity = 0.62f,
        starsOpacity = 0f,
        mosqueGlow = 0.08f,
        accentDot = 0xFFF0C060
    )

    private val PALETTE_MAGHRIB = LandscapePalette(
        sky = listOf(0xFF181F40, 0xFF5A3256, 0xFFC25852, 0xFFF59E5B),
        horizon = 0xFFFFC170 to 0xFFE06B50,
        horizonOpacity = 0.84f,
        sunOrb = listOf(0xFFFFF1CC, 0xFFFFB25B, 0xFFDF5E3A),
        sunGlow = 0xFFFFC678 to 0xFFE56D4C,
        cloud = 0xFFFFD1A8 to 0xFF8D4960,
        cloudOpacity = 0.72f,
        mtnFar = 0xFF693F54 to 0xFF3B2A40,
        mtnMid = 0xFF3D2D42 to 0xFF1D2030,
        mist = 0xFFFA9F64,
        mistOpacity = 0.32f,
        water = 0xFFC46C5D to 0xFF28273B,
        hillLeft = listOf(0xFF253140, 0xFF16252F, 0xFF0C181E),
        hillRight = listOf(0xFF1D2A37, 0xFF101F27, 0xFF081318),
        rim = 0xFFFFB96E,
        rimOpacity = 0.86f,
        trees = 0xFF071015,
        birdsOpacity = 0.44f,
        starsOpacity = 0.24f,
        mosqueGlow = 0.86f,
        accentDot = 0xFFF59E5B
    )

    private val PALETTE_ISHA = LandscapePalette(
        sky = listOf(0xFF08131D, 0xFF0F2432, 0xFF183C47, 0xFF235156),
        horizon = 0xFF4A9B90 to 0xFF1D464C,
        horizonOpacity = 0.32f,
        sunOrb = listOf(0xFFFFE5B0, 0xFFF0A458, 0xFFC86442),
        sunGlow = 0xFFF6B87A to 0xFFC86442,
        cloud = 0xFF38616D to 0xFF152B35,
        cloudOpacity = 0.34f,
        mtnFar = 0xFF1A3C44 to 0xFF102A31,
        mtnMid = 0xFF122F35 to 0xFF0A2024,
        mist = 0xFF58B5A6,
        mistOpacity = 0.16f,
        water = 0xFF1E464E to 0xFF0B1E23,
        hillLeft = listOf(0xFF113332, 0xFF0A2525, 0xFF061718),
        hillRight = listOf(0xFF0D2A2A, 0xFF081E1F, 0xFF041213),
        rim = 0xFF6CD9BC,
        rimOpacity = 0.42f,
        trees = 0xFF040F10,
        birdsOpacity = 0f,
        starsOpacity = 0.88f,
        mosqueGlow = 0.96f,
        accentDot = 0xFF6CD9BC
    )

    val LANDSCAPE_STARS: List<StarSpec> = buildDeterministicStars()

    val LANDSCAPE_DIAMOND_STARS: List<DiamondStarSpec> = listOf(
        DiamondStarSpec(142f, 58f, 4.5f, 0.4f),
        DiamondStarSpec(465f, 42f, 5.2f, 1.7f),
        DiamondStarSpec(692f, 68f, 4.0f, 2.9f)
    )

    val WATER_SHIMMER_BARS: List<WaterShimmerSpec> = List(8) { i ->
        WaterShimmerSpec(
            y = 295f + i * 5.3f,
            width = max(16f, 70f - i * 6.4f),
            height = if (i < 3) 2.3f else 1.9f,
            opacity = 0.76f - i * 0.068f,
            phaseOffset = (if (i % 2 == 0) 1f else -1f) * (2.5f + i * 0.55f)
        )
    }

    private fun buildDeterministicStars(): List<StarSpec> {
        var seed = 4219L
        fun nextRand(): Double {
            seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
            return seed.toDouble() / 4294967296.0
        }
        return List(42) { i ->
            val x = (18.0 + nextRand() * 764.0).toFloat()
            val y = (14.0 + nextRand() * 190.0).toFloat()
            val r = (0.75 + nextRand() * 1.3).toFloat()
            val baseOpacity = (0.48 + nextRand() * 0.52).toFloat()
            val phaseRad = (nextRand() * 2.0 * PI).toFloat()
            nextRand() // match sequence progression
            StarSpec(
                x = x,
                y = y,
                r = r,
                color = if (i % 5 == 0) 0xFFC7F6E6 else 0xFFFFFFFF,
                phaseRad = phaseRad,
                baseOpacity = baseOpacity
            )
        }
    }

    fun getMinutesOfDay(instant: Instant, zoneId: ZoneId): Double {
        val local = ZonedDateTime.ofInstant(instant, zoneId).toLocalTime()
        return local.hour * 60.0 + local.minute + local.second / 60.0
    }

    fun extractPrayerAnchors(
        prayers: List<PrayerScheduleItem>?,
        zoneId: ZoneId
    ): PrayerAnchors {
        if (prayers.isNullOrEmpty()) return CANONICAL_ANCHORS

        val byName = prayers.associateBy { it.prayer }
        val fajrItem = byName[PrayerName.FAJR] ?: return CANONICAL_ANCHORS
        val dhuhrItem = byName[PrayerName.DHUHR] ?: return CANONICAL_ANCHORS
        val asrItem = byName[PrayerName.ASR] ?: return CANONICAL_ANCHORS
        val maghribItem = byName[PrayerName.MAGHRIB] ?: return CANONICAL_ANCHORS
        val ishaItem = byName[PrayerName.ISHA] ?: return CANONICAL_ANCHORS

        fun parseMin(iso: String): Double? = try {
            getMinutesOfDay(Instant.parse(iso), zoneId)
        } catch (_: Exception) {
            null
        }

        val fajr = parseMin(fajrItem.windowStart) ?: return CANONICAL_ANCHORS
        val sunrise = parseMin(fajrItem.windowEnd) ?: return CANONICAL_ANCHORS
        val dhuhr = parseMin(dhuhrItem.windowStart) ?: return CANONICAL_ANCHORS
        val asr = parseMin(asrItem.windowStart) ?: return CANONICAL_ANCHORS
        val maghrib = parseMin(maghribItem.windowStart) ?: return CANONICAL_ANCHORS
        val rawIsha = parseMin(ishaItem.windowStart) ?: return CANONICAL_ANCHORS

        val isha = if (rawIsha <= maghrib) min(1425.0, maghrib + 90.0) else rawIsha

        val validOrder = fajr > 15.0 &&
            sunrise > fajr + 15.0 &&
            dhuhr > sunrise + 30.0 &&
            asr > dhuhr + 20.0 &&
            maghrib > asr + 20.0 &&
            isha > maghrib + 15.0 &&
            isha < 1435.0

        if (!validOrder) return CANONICAL_ANCHORS

        return PrayerAnchors(
            fajr = fajr,
            sunrise = sunrise,
            duha = (sunrise + dhuhr) / 2.0,
            dhuhr = dhuhr,
            asr = asr,
            maghrib = maghrib,
            isha = isha
        )
    }

    fun getDayPhaseLabel(
        minutesOfDay: Double,
        anchors: PrayerAnchors = CANONICAL_ANCHORS
    ): String {
        val m = wrapMinutes(minutesOfDay)
        return when {
            m < anchors.fajr - 25.0 -> "Late Night"
            m < anchors.sunrise - 15.0 -> "Fajr Dawn"
            m < anchors.sunrise + 55.0 -> "Sunrise"
            m < anchors.dhuhr - 30.0 -> "Duha Morning"
            m < anchors.asr - 25.0 -> "Dhuhr"
            m < anchors.maghrib - 30.0 -> "Asr Golden"
            m < anchors.isha - 10.0 -> "Maghrib Dusk"
            else -> "Isha Night"
        }
    }

    fun computeFrame(
        minutesOfDay: Double,
        anchors: PrayerAnchors = CANONICAL_ANCHORS
    ): DayLandscapeFrame {
        val m = wrapMinutes(minutesOfDay)
        val preFajr = max(1.0, anchors.fajr - 55.0)
        val postIsha = min(1439.0, anchors.isha + 95.0)

        val keyframes = listOf(
            0.0 to PALETTE_DEEP_NIGHT,
            preFajr to PALETTE_DEEP_NIGHT,
            anchors.fajr to PALETTE_FAJR,
            anchors.sunrise to PALETTE_SUNRISE,
            anchors.duha to PALETTE_DUHA,
            anchors.dhuhr to PALETTE_DHUHR,
            anchors.asr to PALETTE_ASR,
            anchors.maghrib to PALETTE_MAGHRIB,
            anchors.isha to PALETTE_ISHA,
            postIsha to PALETTE_DEEP_NIGHT,
            1440.0 to PALETTE_DEEP_NIGHT
        )

        var a = keyframes[0]
        var b = keyframes[1]
        for (i in 0 until keyframes.size - 1) {
            if (m >= keyframes[i].first && m <= keyframes[i + 1].first) {
                a = keyframes[i]
                b = keyframes[i + 1]
                break
            }
        }

        val span = max(0.001, b.first - a.first)
        val t = smoothstep((m - a.first) / span).toFloat()
        val palette = lerpPalette(a.second, b.second, t)

        // Sun arc anchored directly to sunrise & maghrib
        val daySpan = max(120.0, anchors.maghrib - anchors.sunrise)
        val sunRiseEdge = anchors.sunrise - daySpan * 0.05
        val sunSetEdge = anchors.maghrib + daySpan * 0.048
        val sunProgress = (m - sunRiseEdge) / max(1.0, sunSetEdge - sunRiseEdge)
        val clampedP = sunProgress.coerceIn(-0.08, 1.08)
        val sunX = (248.0 + clampedP * 286.0).toFloat()
        val sunSin = sin(sunProgress.coerceIn(-0.12, 1.12) * PI)
        val sunY = (258.0 - sunSin * 174.0).toFloat()

        val sunOpacity = if (m in (sunRiseEdge - 28.0)..(sunSetEdge + 28.0)) {
            val fadeIn = smoothstep((m - (sunRiseEdge - 28.0)) / 46.0)
            val fadeOut = 1.0 - smoothstep((m - (sunSetEdge - 18.0)) / 46.0)
            (fadeIn * fadeOut).coerceIn(0.0, 1.0).toFloat()
        } else {
            0f
        }

        // Crescent moon arc spans Maghrib+15 through midnight until Sunrise-35
        val moonStart = min(1430.0, anchors.maghrib + 15.0)
        val moonEnd = max(10.0, anchors.sunrise - 35.0)
        val nightSpan = max(60.0, 1440.0 - moonStart + moonEnd)
        val nightElapsed = when {
            m >= moonStart -> m - moonStart
            m <= moonEnd -> m + (1440.0 - moonStart)
            else -> -1.0
        }

        var moonX = 240f
        var moonY = 250f
        var moonOpacity = 0f
        if (nightElapsed in 0.0..nightSpan) {
            val mp = nightElapsed / nightSpan
            moonX = (205.0 + mp * 340.0).toFloat()
            moonY = (228.0 - sin(mp * PI) * 144.0).toFloat()
            val mFadeIn = smoothstep(mp / 0.14)
            val mFadeOut = 1.0 - smoothstep((mp - 0.84) / 0.16)
            moonOpacity = (mFadeIn * mFadeOut).coerceIn(0.0, 1.0).toFloat()
        }

        val sunDominant = sunOpacity >= moonOpacity
        val horizonGlowX = if (sunOpacity > 0.1f) {
            lerp(400f, sunX, 0.55f)
        } else {
            lerp(400f, moonX, 0.35f)
        }
        val reflectX = (if (sunDominant) sunX else moonX).coerceIn(210f, 565f)
        val reflectColor = if (sunDominant) palette.sunOrb[1] else 0xFFB8F5E3
        val reflectOpacity = max(max(sunOpacity * 0.72f, moonOpacity * 0.56f), 0.22f)

        return DayLandscapeFrame(
            minutesOfDay = m,
            phaseLabel = getDayPhaseLabel(m, anchors),
            palette = palette,
            celestial = CelestialPositions(
                sunX = sunX,
                sunY = sunY,
                sunOpacity = sunOpacity,
                moonX = moonX,
                moonY = moonY,
                moonOpacity = moonOpacity,
                horizonGlowX = horizonGlowX,
                reflectX = reflectX,
                reflectColor = reflectColor,
                reflectOpacity = reflectOpacity
            )
        )
    }

    fun resolveActivePrayerStatus(
        prayers: List<PrayerScheduleItem>?,
        now: Instant
    ): String? {
        if (prayers.isNullOrEmpty()) return null
        var nextItem: PrayerScheduleItem? = null
        var nextStart: Instant? = null

        for (item in prayers) {
            val start = try {
                Instant.parse(item.windowStart)
            } catch (_: Exception) {
                continue
            }
            val end = try {
                Instant.parse(item.windowEnd)
            } catch (_: Exception) {
                continue
            }
            if (!now.isBefore(start) && now.isBefore(end)) {
                val remMs = Duration.between(now, end).toMillis().coerceAtLeast(0L)
                return "${item.prayer.label} • ${formatDurationShort(remMs)} left"
            }
            if (now.isBefore(start) && nextItem == null) {
                nextItem = item
                nextStart = start
            }
        }

        if (nextItem != null && nextStart != null) {
            val remMs = Duration.between(now, nextStart).toMillis().coerceAtLeast(0L)
            return "Next: ${nextItem.prayer.label} in ${formatDurationShort(remMs)}"
        }
        return null
    }

    private val BANNER_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

    private val EMPTY_SEGMENTS: List<Float> = listOf(0f, 0f, 0f, 0f, 0f)
    private val FULL_SEGMENTS: List<Float> = listOf(1f, 1f, 1f, 1f, 1f)

    private fun parseInstantOrNull(iso: String): Instant? = try {
        Instant.parse(iso)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(iso).toInstant()
        } catch (_: Exception) {
            null
        }
    }

    private fun formatCountdownDuration(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        return if (safeMs < 60_000L) "< 1m" else formatDurationShort(safeMs)
    }

    fun computeWindowProgress(start: Instant, end: Instant, now: Instant): Float {
        val startMs = start.toEpochMilli()
        val endMs = end.toEpochMilli()
        val nowMs = now.toEpochMilli()
        if (endMs <= startMs) return if (nowMs >= endMs) 1f else 0f
        val raw = (nowMs - startMs).toDouble() / (endMs - startMs).toDouble()
        return raw.coerceIn(0.0, 1.0).toFloat()
    }

    fun isFuturePrayer(windowStartIso: String, now: Instant): Boolean {
        val start = parseInstantOrNull(windowStartIso) ?: return false
        return now.isBefore(start)
    }

    fun formatPrayerPeriod(
        windowStartIso: String,
        windowEndIso: String,
        zoneId: ZoneId,
        use24Hour: Boolean = true
    ): String {
        val start = formatInstantTime(windowStartIso, zoneId, use24Hour)
        val end = formatInstantTime(windowEndIso, zoneId, use24Hour)
        return "$start \u2013 $end"
    }

    fun resolveCurrentPrayerBannerInfo(
        prayers: List<PrayerScheduleItem>?,
        now: Instant,
        zoneId: ZoneId,
        use24Hour: Boolean = true,
        isToday: Boolean = true,
        selectedDate: LocalDate? = null
    ): CurrentPrayerBannerInfo {
        if (!isToday) {
            val dateLabel = selectedDate?.format(BANNER_DATE_FORMATTER)
            val isPast = when {
                selectedDate != null -> selectedDate.isBefore(now.atZone(zoneId).toLocalDate())
                else -> {
                    val lastEnd = prayers
                        ?.mapNotNull { parseInstantOrNull(it.windowEnd) }
                        ?.maxOrNull()
                        ?: return CurrentPrayerBannerInfo(
                            title = "Prayer Schedule",
                            periodText = null,
                            progress = 0f,
                            segmentProgresses = EMPTY_SEGMENTS
                        )
                    !now.isBefore(lastEnd)
                }
            }
            return CurrentPrayerBannerInfo(
                title = if (isPast) "Past Schedule" else "Upcoming Schedule",
                periodText = dateLabel,
                progress = if (isPast) 1f else 0f,
                segmentProgresses = if (isPast) FULL_SEGMENTS else EMPTY_SEGMENTS
            )
        }

        if (prayers.isNullOrEmpty()) {
            return CurrentPrayerBannerInfo(
                title = "Prayer Schedule",
                periodText = null,
                progress = 0f,
                segmentProgresses = EMPTY_SEGMENTS
            )
        }

        val byPrayer = prayers.associateBy { it.prayer }
        val segments = MutableList(PrayerName.entries.size) { 0f }
        var activeItem: PrayerScheduleItem? = null
        var activeEnd: Instant? = null
        var activeIdx: Int? = null
        var activeProgress = 0f
        var nextItem: PrayerScheduleItem? = null
        var nextStart: Instant? = null
        var validCount = 0

        PrayerName.entries.forEachIndexed { idx, prayerName ->
            val item = byPrayer[prayerName] ?: return@forEachIndexed
            val start = parseInstantOrNull(item.windowStart) ?: return@forEachIndexed
            val end = parseInstantOrNull(item.windowEnd) ?: return@forEachIndexed
            validCount++

            when {
                !now.isBefore(end) -> {
                    segments[idx] = 1f
                }
                !now.isBefore(start) -> {
                    val p = computeWindowProgress(start, end, now)
                    segments[idx] = p
                    if (activeItem == null) {
                        activeItem = item
                        activeEnd = end
                        activeIdx = idx
                        activeProgress = p
                    }
                }
                else -> {
                    segments[idx] = 0f
                    if (nextStart == null || start.isBefore(nextStart)) {
                        nextItem = item
                        nextStart = start
                    }
                }
            }
        }

        if (validCount == 0) {
            return CurrentPrayerBannerInfo(
                title = "Prayer Schedule",
                periodText = null,
                progress = 0f,
                segmentProgresses = EMPTY_SEGMENTS
            )
        }

        val active = activeItem
        val activeWindowEnd = activeEnd
        if (active != null && activeWindowEnd != null) {
            val isLogged = active.log != null
            val remMs = Duration.between(now, activeWindowEnd).toMillis().coerceAtLeast(0L)
            return CurrentPrayerBannerInfo(
                title = active.prayer.label,
                periodText = formatPrayerPeriod(active.windowStart, active.windowEnd, zoneId, use24Hour),
                progress = activeProgress,
                prayer = active.prayer,
                isActive = true,
                segmentProgresses = segments.toList(),
                activeSegmentIndex = activeIdx,
                countdownText = if (isLogged) null else "${formatCountdownDuration(remMs)} left",
                activePrayer = active.prayer,
                isActivePrayerLogged = isLogged
            )
        }

        val upcoming = nextItem
        val upcomingStart = nextStart
        if (upcoming != null && upcomingStart != null) {
            val remMs = Duration.between(now, upcomingStart).toMillis().coerceAtLeast(0L)
            return CurrentPrayerBannerInfo(
                title = "Next: ${upcoming.prayer.label}",
                periodText = formatPrayerPeriod(upcoming.windowStart, upcoming.windowEnd, zoneId, use24Hour),
                progress = 0f,
                prayer = upcoming.prayer,
                isActive = false,
                segmentProgresses = segments.toList(),
                activeSegmentIndex = null,
                countdownText = if (upcoming.log != null) null else "in ${formatCountdownDuration(remMs)}",
                activePrayer = null,
                isActivePrayerLogged = false
            )
        }

        return CurrentPrayerBannerInfo(
            title = "Day Complete",
            periodText = null,
            progress = 1f,
            prayer = null,
            isActive = false,
            segmentProgresses = FULL_SEGMENTS,
            activeSegmentIndex = null,
            countdownText = null
        )
    }

    fun formatClock(minutesOfDay: Double, use24Hour: Boolean = true): String {
        val total = wrapMinutes(minutesOfDay).toInt()
        val h = total / 60
        val m = total % 60
        return formatTime(h, m, use24Hour)
    }

    fun formatPrayerProgressSummary(
        completedCount: Int,
        onTimeCount: Int,
        lateCount: Int
    ): String = when {
        completedCount <= 0 -> "5 remaining"
        completedCount >= 5 && lateCount == 0 -> "All on time"
        lateCount <= 0 -> "$onTimeCount on time"
        onTimeCount <= 0 -> "$lateCount late"
        else -> "$onTimeCount on time · $lateCount late"
    }

    fun formatElapsedSinceStart(windowStartIso: String, prayedAtIso: String): String? {
        val start = try {
            Instant.parse(windowStartIso)
        } catch (_: Exception) {
            return null
        }
        val prayed = try {
            Instant.parse(prayedAtIso)
        } catch (_: Exception) {
            return null
        }
        val totalMin = Duration.between(start, prayed).toMinutes()
        if (totalMin < 0L) return null
        val h = totalMin / 60L
        val m = totalMin % 60L
        return when {
            h > 0L && m > 0L -> "+${h}h ${m}m"
            h > 0L -> "+${h}h"
            else -> "+${m}m"
        }
    }

    private fun formatDurationShort(ms: Long): String {
        val totalMin = max(0, ceil(ms / 60_000.0).toInt())
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    private fun wrapMinutes(minutes: Double): Double = ((minutes % 1440.0) + 1440.0) % 1440.0

    private fun smoothstep(t: Double): Double {
        val c = t.coerceIn(0.0, 1.0)
        return c * c * (3.0 - 2.0 * c)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpColor(c1: Long, c2: Long, t: Float): Long {
        val r1 = ((c1 shr 16) and 0xFF).toFloat()
        val g1 = ((c1 shr 8) and 0xFF).toFloat()
        val b1 = (c1 and 0xFF).toFloat()
        val r2 = ((c2 shr 16) and 0xFF).toFloat()
        val g2 = ((c2 shr 8) and 0xFF).toFloat()
        val b2 = (c2 and 0xFF).toFloat()
        val r = lerp(r1, r2, t).roundToInt().coerceIn(0, 255).toLong()
        val g = lerp(g1, g2, t).roundToInt().coerceIn(0, 255).toLong()
        val b = lerp(b1, b2, t).roundToInt().coerceIn(0, 255).toLong()
        return (0xFFL shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpPalette(a: LandscapePalette, b: LandscapePalette, t: Float): LandscapePalette =
        LandscapePalette(
            sky = a.sky.indices.map { i -> lerpColor(a.sky[i], b.sky[i], t) },
            horizon = lerpColor(a.horizon.first, b.horizon.first, t) to lerpColor(a.horizon.second, b.horizon.second, t),
            horizonOpacity = lerp(a.horizonOpacity, b.horizonOpacity, t),
            sunOrb = a.sunOrb.indices.map { i -> lerpColor(a.sunOrb[i], b.sunOrb[i], t) },
            sunGlow = lerpColor(a.sunGlow.first, b.sunGlow.first, t) to lerpColor(a.sunGlow.second, b.sunGlow.second, t),
            cloud = lerpColor(a.cloud.first, b.cloud.first, t) to lerpColor(a.cloud.second, b.cloud.second, t),
            cloudOpacity = lerp(a.cloudOpacity, b.cloudOpacity, t),
            mtnFar = lerpColor(a.mtnFar.first, b.mtnFar.first, t) to lerpColor(a.mtnFar.second, b.mtnFar.second, t),
            mtnMid = lerpColor(a.mtnMid.first, b.mtnMid.first, t) to lerpColor(a.mtnMid.second, b.mtnMid.second, t),
            mist = lerpColor(a.mist, b.mist, t),
            mistOpacity = lerp(a.mistOpacity, b.mistOpacity, t),
            water = lerpColor(a.water.first, b.water.first, t) to lerpColor(a.water.second, b.water.second, t),
            hillLeft = a.hillLeft.indices.map { i -> lerpColor(a.hillLeft[i], b.hillLeft[i], t) },
            hillRight = a.hillRight.indices.map { i -> lerpColor(a.hillRight[i], b.hillRight[i], t) },
            rim = lerpColor(a.rim, b.rim, t),
            rimOpacity = lerp(a.rimOpacity, b.rimOpacity, t),
            trees = lerpColor(a.trees, b.trees, t),
            birdsOpacity = lerp(a.birdsOpacity, b.birdsOpacity, t),
            starsOpacity = lerp(a.starsOpacity, b.starsOpacity, t),
            mosqueGlow = lerp(a.mosqueGlow, b.mosqueGlow, t),
            accentDot = lerpColor(a.accentDot, b.accentDot, t)
        )
}
