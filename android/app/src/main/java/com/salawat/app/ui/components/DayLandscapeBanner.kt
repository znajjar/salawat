package com.salawat.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.util.DayLandscapeEngine
import com.salawat.app.util.DayLandscapeFrame
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private class LandscapeGeometry {
    val crescentPath: Path = Path.combine(
        PathOperation.Difference,
        Path().apply { addOval(Rect(-19f, -19f, 19f, 19f)) },
        Path().apply { addOval(Rect(8f - 16.5f, -5f - 16.5f, 8f + 16.5f, -5f + 16.5f)) }
    )

    val cloudBack1: Path = Path().apply {
        moveTo(85f, 118f)
        lineTo(235f, 118f)
        cubicTo(242f, 118f, 242f, 108f, 232f, 107f)
        cubicTo(224f, 96f, 205f, 94f, 192f, 99f)
        cubicTo(181f, 84f, 152f, 84f, 142f, 99f)
        cubicTo(128f, 96f, 112f, 102f, 108f, 110f)
        cubicTo(96f, 110f, 80f, 112f, 85f, 118f)
        close()
    }

    val cloudBack2: Path = Path().apply {
        moveTo(520f, 96f)
        lineTo(688f, 96f)
        cubicTo(697f, 96f, 696f, 86f, 684f, 85f)
        cubicTo(674f, 74f, 654f, 73f, 640f, 79f)
        cubicTo(626f, 65f, 596f, 66f, 584f, 80f)
        cubicTo(570f, 78f, 552f, 83f, 546f, 89f)
        cubicTo(530f, 89f, 514f, 91f, 520f, 96f)
        close()
    }

    val cloudFront1: Path = Path().apply {
        moveTo(290f, 162f)
        lineTo(458f, 162f)
        cubicTo(466f, 162f, 465f, 154f, 454f, 153f)
        cubicTo(446f, 144f, 428f, 144f, 416f, 149f)
        cubicTo(405f, 138f, 380f, 139f, 370f, 150f)
        cubicTo(356f, 149f, 338f, 153f, 332f, 157f)
        cubicTo(314f, 157f, 284f, 158f, 290f, 162f)
        close()
    }

    val cloudFront2: Path = Path().apply {
        moveTo(620f, 176f)
        lineTo(752f, 176f)
        cubicTo(758f, 176f, 758f, 169f, 748f, 168f)
        cubicTo(740f, 161f, 726f, 161f, 716f, 165f)
        cubicTo(706f, 157f, 686f, 158f, 678f, 166f)
        cubicTo(664f, 166f, 648f, 169f, 642f, 172f)
        cubicTo(629f, 172f, 615f, 173f, 620f, 176f)
        close()
    }

    val birdsPath: Path = Path().apply {
        moveTo(176f, 145f); quadraticTo(181f, 140f, 186f, 145f); quadraticTo(191f, 140f, 196f, 145f)
        moveTo(205f, 158f); quadraticTo(209f, 154f, 213f, 158f); quadraticTo(217f, 154f, 221f, 158f)
        moveTo(152f, 162f); quadraticTo(155.5f, 158.5f, 159f, 162f); quadraticTo(162.5f, 158.5f, 166f, 162f)
        moveTo(232f, 146f); quadraticTo(235f, 143f, 238f, 146f); quadraticTo(241f, 143f, 244f, 146f)
    }

    val mtnFar: Path = Path().apply {
        moveTo(-10f, 278f)
        cubicTo(62f, 238f, 124f, 218f, 198f, 234f)
        cubicTo(268f, 249f, 326f, 262f, 412f, 260f)
        cubicTo(492f, 258f, 534f, 252f, 608f, 232f)
        cubicTo(672f, 215f, 742f, 222f, 810f, 238f)
        lineTo(810f, 405f)
        lineTo(-10f, 405f)
        close()
    }

    val mtnMid: Path = Path().apply {
        moveTo(-10f, 264f)
        cubicTo(90f, 250f, 178f, 272f, 274f, 282f)
        cubicTo(365f, 292f, 434f, 286f, 512f, 260f)
        cubicTo(565f, 243f, 622f, 240f, 686f, 254f)
        cubicTo(735f, 265f, 775f, 268f, 810f, 260f)
        lineTo(810f, 405f)
        lineTo(-10f, 405f)
        close()
    }

    val mosqueBody: Path = Path().apply {
        // Courtyard base
        moveTo(578f, 254f); lineTo(578f, 233f); lineTo(664f, 233f); lineTo(664f, 256f); close()
        // Left side dome
        moveTo(587f, 234f); cubicTo(587f, 223f, 605f, 223f, 605f, 234f); close()
        // Central pointed dome
        moveTo(604f, 234f)
        cubicTo(604f, 212f, 617f, 203f, 624f, 198f)
        cubicTo(631f, 203f, 644f, 212f, 644f, 234f)
        close()
        // Minaret shaft
        moveTo(650f, 235f); lineTo(651.6f, 190f); lineTo(656.4f, 190f); lineTo(658f, 235f); close()
        // Minaret balcony
        addRect(Rect(649f, 190f, 659f, 193.2f))
        // Upper lantern drum
        addRect(Rect(651.8f, 182.5f, 656.2f, 190f))
        // Spire
        moveTo(651.2f, 183f); lineTo(654f, 170.5f); lineTo(656.8f, 183f); close()
    }

    val hillLeft: Path = Path().apply {
        moveTo(-12f, 272f)
        cubicTo(120f, 266f, 265f, 296f, 442f, 352f)
        cubicTo(510f, 374f, 570f, 390f, 620f, 408f)
        lineTo(-12f, 408f)
        close()
    }

    val rimLeft: Path = Path().apply {
        moveTo(-12f, 272f)
        cubicTo(120f, 266f, 265f, 296f, 442f, 352f)
    }

    val hillRight: Path = Path().apply {
        moveTo(812f, 276f)
        cubicTo(665f, 278f, 520f, 314f, 336f, 368f)
        cubicTo(262f, 389f, 200f, 400f, 145f, 408f)
        lineTo(812f, 408f)
        close()
    }

    val rimRight: Path = Path().apply {
        moveTo(812f, 276f)
        cubicTo(665f, 278f, 520f, 314f, 336f, 368f)
    }

    val trees: Path = Path().apply {
        // Left cypresses
        moveTo(46f, 280f); cubicTo(42f, 268f, 43f, 248f, 47f, 236f); cubicTo(51f, 248f, 52f, 268f, 48f, 280f); close()
        moveTo(65f, 282f); cubicTo(62f, 272f, 63f, 257f, 66f, 248f); cubicTo(69f, 257f, 70f, 272f, 67f, 282f); close()
        moveTo(86f, 286f); cubicTo(83.5f, 279f, 84f, 268f, 86.5f, 261f); cubicTo(89f, 268f, 89.5f, 279f, 87f, 286f); close()
        // Right cypresses
        moveTo(736f, 286f); cubicTo(733f, 274f, 734f, 256f, 737.5f, 245f); cubicTo(741f, 256f, 742f, 274f, 739f, 286f); close()
        moveTo(756f, 283f); cubicTo(753.5f, 274f, 754f, 262f, 757f, 254f); cubicTo(760f, 262f, 760.5f, 274f, 758f, 283f); close()
    }

    val diamondStars: List<Path> = DayLandscapeEngine.LANDSCAPE_DIAMOND_STARS.map { st ->
        Path().apply {
            moveTo(st.x, st.y - st.size)
            quadraticTo(st.x, st.y, st.x + st.size, st.y)
            quadraticTo(st.x, st.y, st.x, st.y + st.size)
            quadraticTo(st.x, st.y, st.x - st.size, st.y)
            quadraticTo(st.x, st.y, st.x, st.y - st.size)
            close()
        }
    }
}

@Composable
fun DayLandscapeIllustration(
    frame: DayLandscapeFrame,
    modifier: Modifier = Modifier,
    showScrim: Boolean = true
) {
    val geom = remember { LandscapeGeometry() }
    val infiniteTransition = rememberInfiniteTransition(label = "dayLandscapeAmbient")
    val ambientAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 24_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambientAngle"
    )

    Canvas(modifier = modifier) {
        val scale = max(size.width / 800f, size.height / 400f)
        val dx = (size.width - 800f * scale) / 2f
        val dy = (size.height - 400f * scale) / 2f

        withTransform({
            translate(left = dx, top = dy)
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
            drawLandscapeScene(
                frame = frame,
                geom = geom,
                ambientAngle = ambientAngle,
                showScrim = showScrim
            )
        }
    }
}

private fun DrawScope.drawLandscapeScene(
    frame: DayLandscapeFrame,
    geom: LandscapeGeometry,
    ambientAngle: Float,
    showScrim: Boolean
) {
    val p = frame.palette
    val c = frame.celestial

    // 1. Multi-stop Sky Gradient
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to Color(p.sky[0]),
            0.38f to Color(p.sky[1]),
            0.70f to Color(p.sky[2]),
            1.0f to Color(p.sky[3]),
            startY = 0f,
            endY = 400f
        ),
        size = Size(800f, 400f)
    )

    // Atmospheric Horizon Scatter
    if (p.horizonOpacity > 0.01f) {
        withTransform({
            scale(scaleX = 1.6f, scaleY = 0.65f, pivot = Offset(c.horizonGlowX, 272f))
        }) {
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(p.horizon.first).copy(alpha = p.horizonOpacity),
                    0.52f to Color(p.horizon.second).copy(alpha = p.horizonOpacity * 0.32f),
                    1.0f to Color.Transparent,
                    center = Offset(c.horizonGlowX, 272f),
                    radius = 295f
                ),
                radius = 295f,
                center = Offset(c.horizonGlowX, 272f)
            )
        }
    }

    // 2. Twinkling Starfield
    if (p.starsOpacity > 0.01f) {
        for (st in DayLandscapeEngine.LANDSCAPE_STARS) {
            val twinkle = 0.56f + 0.44f * sin(ambientAngle * 4f + st.phaseRad)
            val alpha = (p.starsOpacity * st.baseOpacity * twinkle).coerceIn(0f, 1f)
            drawCircle(
                color = Color(st.color).copy(alpha = alpha),
                radius = st.r,
                center = Offset(st.x, st.y)
            )
        }
        DayLandscapeEngine.LANDSCAPE_DIAMOND_STARS.forEachIndexed { idx, st ->
            val twinkle = 0.6f + 0.4f * sin(ambientAngle * 3f + st.phaseRad)
            drawPath(
                path = geom.diamondStars[idx],
                color = Color(0xFFE8FFF7).copy(alpha = (p.starsOpacity * twinkle).coerceIn(0f, 1f))
            )
        }
    }

    // 3. Crescent Moon
    if (c.moonOpacity > 0.01f) {
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFD8F8EC).copy(alpha = 0.55f * c.moonOpacity),
                0.45f to Color(0xFF6CD9BC).copy(alpha = 0.16f * c.moonOpacity),
                1.0f to Color.Transparent,
                center = Offset(c.moonX, c.moonY),
                radius = 56f
            ),
            radius = 56f,
            center = Offset(c.moonX, c.moonY)
        )
        withTransform({
            translate(left = c.moonX, top = c.moonY)
            rotate(degrees = -24f, pivot = Offset.Zero)
        }) {
            drawPath(
                path = geom.crescentPath,
                color = Color(0xFFF2FCF7).copy(alpha = c.moonOpacity)
            )
        }
    }

    // 4. Sun (layered behind far mountains so it rises & sets behind the ridge)
    if (c.sunOpacity > 0.01f) {
        val sunCenter = Offset(c.sunX, c.sunY)
        val coronaPulse = 1f + 0.04f * sin(ambientAngle * 3f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(p.sunGlow.first).copy(alpha = 0.72f * c.sunOpacity),
                0.42f to Color(p.sunGlow.second).copy(alpha = 0.28f * c.sunOpacity),
                1.0f to Color.Transparent,
                center = sunCenter,
                radius = 142f
            ),
            radius = 142f,
            center = sunCenter
        )
        drawCircle(
            color = Color(p.sunGlow.first).copy(alpha = 0.24f * c.sunOpacity),
            radius = 52f * coronaPulse,
            center = sunCenter
        )
        drawCircle(
            brush = Brush.linearGradient(
                0.0f to Color(p.sunOrb[0]).copy(alpha = c.sunOpacity),
                0.58f to Color(p.sunOrb[1]).copy(alpha = c.sunOpacity),
                1.0f to Color(p.sunOrb[2]).copy(alpha = c.sunOpacity),
                start = Offset(c.sunX - 14f, c.sunY - 31f),
                end = Offset(c.sunX + 14f, c.sunY + 31f)
            ),
            radius = 31f,
            center = sunCenter
        )
    }

    // 5. Sculpted Drifting Clouds
    if (p.cloudOpacity > 0.01f) {
        val cloudBrushBack = Brush.verticalGradient(
            0.0f to Color(p.cloud.first).copy(alpha = 0.88f * p.cloudOpacity),
            1.0f to Color(p.cloud.second).copy(alpha = 0.48f * p.cloudOpacity),
            startY = 65f,
            endY = 122f
        )
        val cloudBrushFront = Brush.verticalGradient(
            0.0f to Color(p.cloud.first).copy(alpha = 0.70f * p.cloudOpacity),
            1.0f to Color(p.cloud.second).copy(alpha = 0.38f * p.cloudOpacity),
            startY = 136f,
            endY = 180f
        )
        val driftBack = sin(ambientAngle) * 16f
        val driftFront = cos(ambientAngle) * 20f
        withTransform({ translate(left = driftBack, top = 0f) }) {
            drawPath(geom.cloudBack1, brush = cloudBrushBack)
            drawPath(geom.cloudBack2, brush = cloudBrushBack, alpha = 0.82f)
        }
        withTransform({ translate(left = driftFront, top = 0f) }) {
            drawPath(geom.cloudFront1, brush = cloudBrushFront)
            drawPath(geom.cloudFront2, brush = cloudBrushFront, alpha = 0.78f)
        }
    }

    // 6. Gliding Birds
    if (p.birdsOpacity > 0.01f) {
        val bx = sin(ambientAngle * 2f) * 5f
        val by = cos(ambientAngle * 2f) * 2f
        withTransform({ translate(left = bx, top = by) }) {
            drawPath(
                path = geom.birdsPath,
                color = Color(p.mtnMid.first).copy(alpha = p.birdsOpacity),
                style = Stroke(width = 1.6f, cap = StrokeCap.Round)
            )
        }
    }

    // 7. Far Highland Mountains + Valley Mist
    drawPath(
        path = geom.mtnFar,
        brush = Brush.verticalGradient(
            0.0f to Color(p.mtnFar.first),
            1.0f to Color(p.mtnFar.second),
            startY = 215f,
            endY = 360f
        )
    )
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to Color(p.mist).copy(alpha = p.mistOpacity),
            1.0f to Color.Transparent,
            startY = 218f,
            endY = 310f
        ),
        topLeft = Offset(0f, 218f),
        size = Size(800f, 92f)
    )

    // 8. Midground Ridges + Minimalist Mosque Sanctuary
    val lanternPulse = 0.93f + 0.07f * sin(ambientAngle * 5f)
    if (p.mosqueGlow > 0.01f) {
        val haloAlpha = (p.mosqueGlow * 0.85f * lanternPulse).coerceIn(0f, 1f)
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0xFFFFD479).copy(alpha = 0.72f * haloAlpha),
                0.55f to Color(0xFFF6A244).copy(alpha = 0.22f * haloAlpha),
                1.0f to Color.Transparent,
                center = Offset(626f, 230f),
                radius = 60f
            ),
            radius = 60f,
            center = Offset(626f, 230f)
        )
    }

    val mosqueColor = Color(p.mtnMid.first)
    drawPath(geom.mosqueBody, color = mosqueColor)
    drawLine(mosqueColor, Offset(624f, 199f), Offset(624f, 188f), strokeWidth = 1.4f)
    drawLine(mosqueColor, Offset(654f, 171f), Offset(654f, 165.5f), strokeWidth = 1.2f)
    drawCircle(mosqueColor, radius = 2.1f, center = Offset(624f, 187.5f))

    drawPath(
        path = geom.mtnMid,
        brush = Brush.verticalGradient(
            0.0f to Color(p.mtnMid.first),
            1.0f to Color(p.mtnMid.second),
            startY = 240f,
            endY = 360f
        )
    )

    if (p.mosqueGlow > 0.01f) {
        val winAlpha = (p.mosqueGlow * lanternPulse).coerceIn(0f, 1f)
        drawRoundRect(
            color = Color(0xFFFFE094).copy(alpha = winAlpha),
            topLeft = Offset(612f, 236f),
            size = Size(4.4f, 6f),
            cornerRadius = CornerRadius(2.2f, 2.2f)
        )
        drawRoundRect(
            color = Color(0xFFFFF0BD).copy(alpha = winAlpha),
            topLeft = Offset(621.8f, 235f),
            size = Size(4.4f, 7f),
            cornerRadius = CornerRadius(2.2f, 2.2f)
        )
        drawRoundRect(
            color = Color(0xFFFFE094).copy(alpha = winAlpha),
            topLeft = Offset(631.6f, 236f),
            size = Size(4.4f, 6f),
            cornerRadius = CornerRadius(2.2f, 2.2f)
        )
        drawRoundRect(
            color = Color(0xFFFFF0BD).copy(alpha = winAlpha),
            topLeft = Offset(652.8f, 184.4f),
            size = Size(2.4f, 4.4f),
            cornerRadius = CornerRadius(1f, 1f)
        )
    }

    // 9. Still Valley Water Basin & Celestial Shimmer
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to Color(p.water.first),
            1.0f to Color(p.water.second),
            startY = 291f,
            endY = 368f
        ),
        topLeft = Offset(120f, 291f),
        size = Size(560f, 77f)
    )
    DayLandscapeEngine.WATER_SHIMMER_BARS.forEachIndexed { idx, bar ->
        val sway = sin(ambientAngle * 4f + idx * 0.9f) * 3.2f
        val barAlpha = (c.reflectOpacity * bar.opacity).coerceIn(0f, 1f)
        drawRoundRect(
            color = Color(c.reflectColor).copy(alpha = barAlpha),
            topLeft = Offset(c.reflectX - bar.width / 2f + bar.phaseOffset + sway, bar.y),
            size = Size(bar.width, bar.height),
            cornerRadius = CornerRadius(1.2f, 1.2f)
        )
    }

    // 10. Foreground Overlapping Sweeping Hills (Salawat App Icon Homage)
    drawPath(
        path = geom.hillLeft,
        brush = Brush.verticalGradient(
            0.0f to Color(p.hillLeft[0]),
            0.48f to Color(p.hillLeft[1]),
            1.0f to Color(p.hillLeft[2]),
            startY = 266f,
            endY = 408f
        )
    )
    drawPath(
        path = geom.rimLeft,
        brush = Brush.horizontalGradient(
            0.0f to Color(p.rim).copy(alpha = 0.08f),
            0.48f to Color(p.rim).copy(alpha = p.rimOpacity),
            1.0f to Color(p.rim).copy(alpha = 0.12f),
            startX = 0f,
            endX = 442f
        ),
        style = Stroke(width = 2.2f, cap = StrokeCap.Round)
    )

    drawPath(
        path = geom.hillRight,
        brush = Brush.verticalGradient(
            0.0f to Color(p.hillRight[0]),
            0.50f to Color(p.hillRight[1]),
            1.0f to Color(p.hillRight[2]),
            startY = 276f,
            endY = 408f
        )
    )
    drawPath(
        path = geom.rimRight,
        brush = Brush.horizontalGradient(
            0.0f to Color(p.rim).copy(alpha = 0.10f),
            0.46f to Color(p.rim).copy(alpha = p.rimOpacity * 0.95f),
            1.0f to Color(p.rim).copy(alpha = 0.18f),
            startX = 336f,
            endX = 812f
        ),
        style = Stroke(width = 2.2f, cap = StrokeCap.Round)
    )

    // Framing Cypresses
    drawPath(geom.trees, color = Color(p.trees))

    // Soft Legibility Scrim
    if (showScrim) {
        drawRect(
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF071613).copy(alpha = 0.44f),
                0.48f to Color(0xFF071613).copy(alpha = 0.12f),
                1.0f to Color(0xFF071613).copy(alpha = 0.58f),
                startY = 0f,
                endY = 400f
            ),
            size = Size(800f, 400f)
        )
    }
}

@Composable
fun DayLandscapeBanner(
    now: Instant,
    zoneId: ZoneId,
    prayers: List<PrayerScheduleItem>?,
    completedCount: Int,
    modifier: Modifier = Modifier,
    use24Hour: Boolean = true,
    isToday: Boolean = true,
    selectedDate: LocalDate? = null,
    topRightContent: (@Composable () -> Unit)? = null,
    rightCenterContent: (@Composable () -> Unit)? = null
) {
    val anchors = remember(prayers, zoneId) {
        DayLandscapeEngine.extractPrayerAnchors(prayers, zoneId)
    }
    val minutesOfDay = remember(now, zoneId) {
        DayLandscapeEngine.getMinutesOfDay(now, zoneId)
    }
    val frame = remember(minutesOfDay, anchors) {
        DayLandscapeEngine.computeFrame(minutesOfDay, anchors)
    }
    val bannerInfo = remember(prayers, now, zoneId, use24Hour, isToday, selectedDate) {
        DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = prayers,
            now = now,
            zoneId = zoneId,
            use24Hour = use24Hour,
            isToday = isToday,
            selectedDate = selectedDate
        )
    }
    val overallProgress = remember(bannerInfo.segmentProgresses) {
        (bannerInfo.segmentProgresses.sum() / 5f).coerceIn(0f, 1f)
    }
    val accentDotColor = Color(frame.palette.accentDot)
    val textShadow = Shadow(
        color = Color.Black.copy(alpha = 0.36f),
        offset = Offset(0f, 2f),
        blurRadius = 10f
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(196.dp),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        shadowElevation = 4.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            DayLandscapeIllustration(
                frame = frame,
                modifier = Modifier.fillMaxSize(),
                showScrim = true
            )

            val hasRightColumn = topRightContent != null ||
                rightCenterContent != null ||
                !bannerInfo.countdownText.isNullOrBlank() ||
                !bannerInfo.periodText.isNullOrBlank()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 15.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (isToday) "TODAY'S PRAYERS" else "DAILY PRAYERS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp,
                                    shadow = textShadow
                                ),
                                color = Color.White.copy(alpha = 0.86f)
                            )
                            Text(
                                text = "$completedCount / 5",
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    shadow = textShadow
                                ),
                                color = Color.White
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accentDotColor)
                            )
                            Text(
                                text = bannerInfo.title,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    shadow = textShadow
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (hasRightColumn) {
                        Column(
                            modifier = Modifier.fillMaxHeight(),
                            horizontalAlignment = Alignment.End
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterEnd
                            ) {
                                if (topRightContent != null) {
                                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                                        topRightContent()
                                    }
                                }
                                rightCenterContent?.invoke()
                            }

                            if (!bannerInfo.countdownText.isNullOrBlank() || !bannerInfo.periodText.isNullOrBlank()) {
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    bannerInfo.countdownText?.let { countdown ->
                                        BannerAccentPill(
                                            text = countdown,
                                            accentDotColor = accentDotColor
                                        )
                                    }
                                    bannerInfo.periodText?.let { period ->
                                        Text(
                                            text = period,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                                shadow = textShadow
                                            ),
                                            color = Color.White.copy(alpha = 0.94f),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                current = overallProgress,
                                range = 0f..1f
                            )
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    repeat(5) { idx ->
                        val targetFill = bannerInfo.segmentProgresses
                            .getOrElse(idx) { 0f }
                            .coerceIn(0f, 1f)
                        val animatedFill by animateFloatAsState(
                            targetValue = targetFill,
                            animationSpec = tween(durationMillis = 450),
                            label = "prayerSegmentProgress_$idx"
                        )
                        val isActiveSegment = bannerInfo.activeSegmentIndex == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.26f))
                        ) {
                            if (animatedFill > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(fraction = animatedFill)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            if (isActiveSegment) {
                                                Brush.horizontalGradient(
                                                    colors = listOf(
                                                        accentDotColor.copy(alpha = 0.96f),
                                                        Color.White.copy(alpha = 0.98f)
                                                    )
                                                )
                                            } else {
                                                Brush.horizontalGradient(
                                                    colors = listOf(
                                                        Color.White.copy(alpha = 0.92f),
                                                        Color.White.copy(alpha = 0.92f)
                                                    )
                                                )
                                            }
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BannerAccentPill(
    text: String,
    accentDotColor: Color
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFF081613).copy(alpha = 0.44f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.22f),
                shape = RoundedCornerShape(999.dp)
            )
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(accentDotColor)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.SemiBold
            ),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
