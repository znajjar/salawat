package com.salawat.app.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.salawat.app.util.DayLandscapeEngine
import com.salawat.app.util.DayLandscapeFrame
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders [DayLandscapeFrame] directly into a rounded-corner ARGB_8888 [Bitmap] for
 * Android home-screen AppWidget RemoteViews with 1:1 visual parity to the in-app Compose banner.
 */
object DayLandscapeBitmapRenderer {

    private const val MAX_WIDTH_PX = 480
    private const val MAX_HEIGHT_PX = 256
    private const val QUICK_LOG_BUTTON_CANVAS_DP = 66f
    private const val MAX_QUICK_LOG_BUTTON_PX = 198

    data class SegmentBarDimensions(
        val widthPx: Int,
        val heightPx: Int,
        val gapPx: Float,
        val segmentWidthPx: Float
    )

    fun computeBitmapDimensions(
        widthDp: Int,
        heightDp: Int,
        density: Float
    ): Pair<Int, Int> {
        val safeW = widthDp.coerceIn(160, 560)
        val safeH = heightDp.coerceIn(72, 340)
        val rawW = (safeW * density).roundToInt().coerceAtLeast(240)
        val rawH = (safeH * density).roundToInt().coerceAtLeast(110)

        val downscale = max(
            1f,
            max(rawW.toFloat() / MAX_WIDTH_PX, rawH.toFloat() / MAX_HEIGHT_PX)
        )
        val outW = (rawW / downscale).roundToInt().coerceAtLeast(180)
        val outH = (rawH / downscale).roundToInt().coerceAtLeast(90)
        return outW to outH
    }

    fun computeSegmentBarDimensions(
        widthDp: Int,
        density: Float,
        barHeightDp: Float = 6f,
        gapDp: Float = 6f,
        segmentCount: Int = 5
    ): SegmentBarDimensions {
        val safeCount = segmentCount.coerceAtLeast(1)
        val safeDensity = density.coerceAtLeast(1f)
        val innerWidthDp = (widthDp - 32).coerceIn(140, 520)
        val rawW = (innerWidthDp * safeDensity).roundToInt().coerceAtLeast(180)
        val downscale = max(1f, rawW.toFloat() / MAX_WIDTH_PX)
        val widthPx = (rawW / downscale).roundToInt().coerceAtLeast(150)
        val heightPx = (barHeightDp * safeDensity / downscale).roundToInt().coerceIn(8, 24)
        val gapPx = (gapDp * safeDensity / downscale).coerceIn(3f, widthPx / (safeCount * 4f))
        val segmentWidthPx = ((widthPx - gapPx * (safeCount - 1)) / safeCount.toFloat()).coerceAtLeast(8f)
        return SegmentBarDimensions(
            widthPx = widthPx,
            heightPx = heightPx,
            gapPx = gapPx,
            segmentWidthPx = segmentWidthPx
        )
    }

    fun renderSegmentProgressBar(
        segmentProgresses: List<Float>,
        activeSegmentIndex: Int?,
        accentColor: Long,
        dims: SegmentBarDimensions
    ): Bitmap {
        val count = 5
        val w = dims.widthPx.coerceAtLeast(100)
        val h = dims.heightPx.coerceAtLeast(6)
        val gap = dims.gapPx.coerceIn(2f, w / 20f)
        val segW = (w - gap * (count - 1)) / count.toFloat()
        val radius = h / 2f

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(66, 255, 255, 255)
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        for (i in 0 until count) {
            val left = i * (segW + gap)
            val right = left + segW
            val trackRect = RectF(left, 0f, right, h.toFloat())
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

            val progress = segmentProgresses.getOrElse(i) { 0f }.coerceIn(0f, 1f)
            if (progress > 0f) {
                val clipPath = Path().apply {
                    addRoundRect(trackRect, radius, radius, Path.Direction.CW)
                }
                val save = canvas.save()
                canvas.clipPath(clipPath)
                val fillRight = left + (segW * progress)
                val fillRect = RectF(left, 0f, fillRight, h.toFloat())
                if (activeSegmentIndex == i) {
                    fillPaint.shader = LinearGradient(
                        left,
                        0f,
                        max(left + 1f, fillRight),
                        0f,
                        withAlpha(accentColor, 0.96f),
                        Color.argb(250, 255, 255, 255),
                        Shader.TileMode.CLAMP
                    )
                } else {
                    fillPaint.shader = null
                    fillPaint.color = Color.argb(235, 255, 255, 255)
                }
                canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
                fillPaint.shader = null
                canvas.restoreToCount(save)
            }
        }
        return bitmap
    }

    fun computeQuickLogButtonDimensions(density: Float): Pair<Int, Int> {
        val safeDensity = density.coerceIn(1f, 3f)
        val sizePx = (QUICK_LOG_BUTTON_CANVAS_DP * safeDensity)
            .roundToInt()
            .coerceIn(66, MAX_QUICK_LOG_BUTTON_PX)
        return sizePx to sizePx
    }

    /**
     * Renders Option 1 (Material 3 Medium Tonal Squircle FAB) into a shadow-padded `66dp × 66dp`
     * ARGB_8888 [Bitmap] (`viewBox="-6 -4 66 66"`, visible `54dp × 54dp` squircle with `18dp`
     * corner radius and baked M3 Level 3 dual drop shadow) so elevation looks identical across
     * all Android launchers.
     */
    fun renderQuickLogSquircleButton(
        density: Float,
        confirmed: Boolean
    ): Bitmap {
        val (w, h) = computeQuickLogButtonDimensions(density)
        val s = w / QUICK_LOG_BUTTON_CANVAS_DP
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bodyRect = RectF(6f * s, 4f * s, 60f * s, 58f * s)
        val cornerRadius = 18f * s

        // 1. Baked M3 Level 3 soft ambient drop shadow + tight contact shadow
        val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (confirmed) Color.parseColor("#0F8C78") else Color.parseColor("#96EBD2")
            setShadowLayer(4.5f * s, 0f, 3.5f * s, Color.argb(87, 0, 28, 22))
        }
        canvas.drawRoundRect(bodyRect, cornerRadius, cornerRadius, ambientShadowPaint)

        val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (confirmed) Color.parseColor("#0F8C78") else Color.parseColor("#96EBD2")
            setShadowLayer(1.4f * s, 0f, 1.0f * s, Color.argb(56, 0, 28, 22))
        }
        canvas.drawRoundRect(bodyRect, cornerRadius, cornerRadius, contactShadowPaint)

        // 2. Vertical tonal squircle fill
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                0f,
                bodyRect.top,
                0f,
                bodyRect.bottom,
                if (confirmed) Color.parseColor("#16A88D") else Color.parseColor("#B3F6E2"),
                if (confirmed) Color.parseColor("#0F8C78") else Color.parseColor("#96EBD2"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(bodyRect, cornerRadius, cornerRadius, fillPaint)

        // 3. Whisper-thin 1dp directional top specular rim (no harsh solid white border)
        val rimHalf = 0.5f * s
        val rimRect = RectF(
            bodyRect.left + rimHalf,
            bodyRect.top + rimHalf,
            bodyRect.right - rimHalf,
            bodyRect.bottom - rimHalf
        )
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * s
            shader = LinearGradient(
                0f,
                rimRect.top,
                0f,
                rimRect.bottom,
                if (confirmed) {
                    intArrayOf(
                        Color.argb(140, 167, 242, 217),
                        Color.argb(36, 255, 255, 255),
                        Color.argb(26, 0, 56, 45)
                    )
                } else {
                    intArrayOf(
                        Color.argb(140, 255, 255, 255),
                        Color.argb(15, 255, 255, 255),
                        Color.argb(26, 0, 56, 45)
                    )
                },
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rimRect, 17.5f * s, 17.5f * s, rimPaint)

        // 4. Bold centered checkmark (M17.5,27.5 L24.0,34.0 L36.8,20.4 inside 54x54 body)
        val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (if (confirmed) 3.5f else 3.3f) * s
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = if (confirmed) Color.WHITE else Color.parseColor("#00382D")
        }
        val checkPath = Path().apply {
            moveTo((6f + 17.5f) * s, (4f + 27.5f) * s)
            lineTo((6f + 24.0f) * s, (4f + 34.0f) * s)
            lineTo((6f + 36.8f) * s, (4f + 20.4f) * s)
        }
        canvas.drawPath(checkPath, checkPaint)

        return bitmap
    }

    fun render(
        frame: DayLandscapeFrame,
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        showScrim: Boolean = true
    ): Bitmap {
        val w = widthPx.coerceAtLeast(64)
        val h = heightPx.coerceAtLeast(48)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val clipPath = Path().apply {
            addRoundRect(
                RectF(0f, 0f, w.toFloat(), h.toFloat()),
                cornerRadiusPx,
                cornerRadiusPx,
                Path.Direction.CW
            )
        }

        val saveOuter = canvas.save()
        canvas.clipPath(clipPath)

        val scale = max(w / 800f, h / 400f)
        val dx = (w - 800f * scale) / 2f
        val dy = (h - 400f * scale) / 2f

        val saveScene = canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(scale, scale)
        drawScene(canvas, frame, showScrim)
        canvas.restoreToCount(saveScene)

        // Subtle glass-style hairline border
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.5f, cornerRadiusPx * 0.06f)
            color = Color.argb(46, 255, 255, 255)
        }
        val inset = borderPaint.strokeWidth / 2f
        canvas.drawRoundRect(
            RectF(inset, inset, w - inset, h - inset),
            cornerRadiusPx,
            cornerRadiusPx,
            borderPaint
        )

        canvas.restoreToCount(saveOuter)
        return bitmap
    }

    private fun drawScene(canvas: Canvas, frame: DayLandscapeFrame, showScrim: Boolean) {
        val p = frame.palette
        val c = frame.celestial
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        // 1. Multi-stop Sky Gradient
        fillPaint.shader = LinearGradient(
            0f, 0f, 0f, 400f,
            intArrayOf(
                p.sky[0].toInt(),
                p.sky[1].toInt(),
                p.sky[2].toInt(),
                p.sky[3].toInt()
            ),
            floatArrayOf(0f, 0.38f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 800f, 400f, fillPaint)
        fillPaint.shader = null

        // Atmospheric Horizon Scatter
        if (p.horizonOpacity > 0.01f) {
            val s = canvas.save()
            canvas.scale(1.6f, 0.65f, c.horizonGlowX, 272f)
            fillPaint.shader = RadialGradient(
                c.horizonGlowX, 272f, 295f,
                intArrayOf(
                    withAlpha(p.horizon.first, p.horizonOpacity),
                    withAlpha(p.horizon.second, p.horizonOpacity * 0.32f),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(c.horizonGlowX, 272f, 295f, fillPaint)
            fillPaint.shader = null
            canvas.restoreToCount(s)
        }

        // 2. Deterministic Starfield
        if (p.starsOpacity > 0.01f) {
            for (st in DayLandscapeEngine.LANDSCAPE_STARS) {
                fillPaint.color = withAlpha(st.color, (p.starsOpacity * st.baseOpacity).coerceIn(0f, 1f))
                canvas.drawCircle(st.x, st.y, st.r, fillPaint)
            }
            fillPaint.color = withAlpha(0xFFE8FFF7, p.starsOpacity)
            for (st in DayLandscapeEngine.LANDSCAPE_DIAMOND_STARS) {
                val path = Path().apply {
                    moveTo(st.x, st.y - st.size)
                    quadTo(st.x, st.y, st.x + st.size, st.y)
                    quadTo(st.x, st.y, st.x, st.y + st.size)
                    quadTo(st.x, st.y, st.x - st.size, st.y)
                    quadTo(st.x, st.y, st.x, st.y - st.size)
                    close()
                }
                canvas.drawPath(path, fillPaint)
            }
        }

        // 3. Crescent Moon
        if (c.moonOpacity > 0.01f) {
            fillPaint.alpha = 255
            fillPaint.shader = RadialGradient(
                c.moonX, c.moonY, 56f,
                intArrayOf(
                    withAlpha(0xFFD8F8EC, 0.55f * c.moonOpacity),
                    withAlpha(0xFF6CD9BC, 0.16f * c.moonOpacity),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(c.moonX, c.moonY, 56f, fillPaint)
            fillPaint.shader = null

            val outerMoon = Path().apply { addCircle(0f, 0f, 19f, Path.Direction.CW) }
            val cutoutMoon = Path().apply { addCircle(8f, -5f, 16.5f, Path.Direction.CW) }
            val crescent = Path().apply { op(outerMoon, cutoutMoon, Path.Op.DIFFERENCE) }

            val s = canvas.save()
            canvas.translate(c.moonX, c.moonY)
            canvas.rotate(-24f)
            fillPaint.color = withAlpha(0xFFF2FCF7, c.moonOpacity)
            canvas.drawPath(crescent, fillPaint)
            canvas.restoreToCount(s)
        }

        // 4. Sun (behind distant mountains so it rises/sets behind the valley saddle)
        if (c.sunOpacity > 0.01f) {
            fillPaint.alpha = 255
            fillPaint.shader = RadialGradient(
                c.sunX, c.sunY, 142f,
                intArrayOf(
                    withAlpha(p.sunGlow.first, 0.72f * c.sunOpacity),
                    withAlpha(p.sunGlow.second, 0.28f * c.sunOpacity),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(c.sunX, c.sunY, 142f, fillPaint)
            fillPaint.shader = null

            fillPaint.color = withAlpha(p.sunGlow.first, 0.24f * c.sunOpacity)
            canvas.drawCircle(c.sunX, c.sunY, 52f, fillPaint)

            fillPaint.alpha = 255
            fillPaint.shader = LinearGradient(
                c.sunX - 14f, c.sunY - 31f, c.sunX + 14f, c.sunY + 31f,
                intArrayOf(
                    withAlpha(p.sunOrb[0], c.sunOpacity),
                    withAlpha(p.sunOrb[1], c.sunOpacity),
                    withAlpha(p.sunOrb[2], c.sunOpacity)
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(c.sunX, c.sunY, 31f, fillPaint)
            fillPaint.shader = null
        }

        // 5. Sculpted Clouds
        if (p.cloudOpacity > 0.01f) {
            fillPaint.alpha = 255
            fillPaint.shader = LinearGradient(
                0f, 65f, 0f, 122f,
                withAlpha(p.cloud.first, 0.88f * p.cloudOpacity),
                withAlpha(p.cloud.second, 0.48f * p.cloudOpacity),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(buildCloudBack1(), fillPaint)
            fillPaint.shader = LinearGradient(
                0f, 65f, 0f, 122f,
                withAlpha(p.cloud.first, 0.72f * p.cloudOpacity),
                withAlpha(p.cloud.second, 0.40f * p.cloudOpacity),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(buildCloudBack2(), fillPaint)

            fillPaint.shader = LinearGradient(
                0f, 136f, 0f, 180f,
                withAlpha(p.cloud.first, 0.70f * p.cloudOpacity),
                withAlpha(p.cloud.second, 0.38f * p.cloudOpacity),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(buildCloudFront1(), fillPaint)
            canvas.drawPath(buildCloudFront2(), fillPaint)
            fillPaint.shader = null
        }

        // 6. Gliding Birds
        if (p.birdsOpacity > 0.01f) {
            strokePaint.shader = null
            strokePaint.color = withAlpha(p.mtnMid.first, p.birdsOpacity)
            strokePaint.strokeWidth = 1.6f
            canvas.drawPath(buildBirds(), strokePaint)
        }

        // 7. Far Highland Mountains + Valley Mist
        fillPaint.alpha = 255
        fillPaint.shader = LinearGradient(
            0f, 215f, 0f, 360f,
            p.mtnFar.first.toInt(),
            p.mtnFar.second.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildMtnFar(), fillPaint)
        fillPaint.shader = LinearGradient(
            0f, 218f, 0f, 310f,
            withAlpha(p.mist, p.mistOpacity),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 218f, 800f, 310f, fillPaint)
        fillPaint.shader = null

        // 8. Midground Ridge + Minimalist Mosque Sanctuary
        if (p.mosqueGlow > 0.01f) {
            val haloAlpha = (p.mosqueGlow * 0.85f).coerceIn(0f, 1f)
            fillPaint.shader = RadialGradient(
                626f, 230f, 60f,
                intArrayOf(
                    withAlpha(0xFFFFD479, 0.72f * haloAlpha),
                    withAlpha(0xFFF6A244, 0.22f * haloAlpha),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(626f, 230f, 60f, fillPaint)
            fillPaint.shader = null
        }

        val mosqueColor = p.mtnMid.first.toInt()
        fillPaint.color = mosqueColor
        canvas.drawPath(buildMosqueBody(), fillPaint)
        canvas.drawCircle(624f, 187.5f, 2.1f, fillPaint)

        strokePaint.color = mosqueColor
        strokePaint.strokeWidth = 1.4f
        canvas.drawLine(624f, 199f, 624f, 188f, strokePaint)
        strokePaint.strokeWidth = 1.2f
        canvas.drawLine(654f, 171f, 654f, 165.5f, strokePaint)

        fillPaint.shader = LinearGradient(
            0f, 240f, 0f, 360f,
            p.mtnMid.first.toInt(),
            p.mtnMid.second.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildMtnMid(), fillPaint)
        fillPaint.shader = null

        if (p.mosqueGlow > 0.01f) {
            val winAlpha = p.mosqueGlow.coerceIn(0f, 1f)
            fillPaint.color = withAlpha(0xFFFFE094, winAlpha)
            canvas.drawRoundRect(RectF(612f, 236f, 616.4f, 242f), 2.2f, 2.2f, fillPaint)
            canvas.drawRoundRect(RectF(631.6f, 236f, 636f, 242f), 2.2f, 2.2f, fillPaint)
            fillPaint.color = withAlpha(0xFFFFF0BD, winAlpha)
            canvas.drawRoundRect(RectF(621.8f, 235f, 626.2f, 242f), 2.2f, 2.2f, fillPaint)
            canvas.drawRoundRect(RectF(652.8f, 184.4f, 655.2f, 188.8f), 1f, 1f, fillPaint)
        }

        // 9. Still Valley Water Basin & Celestial Shimmer
        fillPaint.alpha = 255
        fillPaint.shader = LinearGradient(
            0f, 291f, 0f, 368f,
            p.water.first.toInt(),
            p.water.second.toInt(),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 291f, 800f, 368f, fillPaint)
        fillPaint.shader = null

        for (bar in DayLandscapeEngine.WATER_SHIMMER_BARS) {
            fillPaint.color = withAlpha(c.reflectColor, (c.reflectOpacity * bar.opacity).coerceIn(0f, 1f))
            val left = c.reflectX - bar.width / 2f + bar.phaseOffset
            canvas.drawRoundRect(
                RectF(left, bar.y, left + bar.width, bar.y + bar.height),
                1.2f, 1.2f, fillPaint
            )
        }

        // 10. Foreground Overlapping Sweeping Hills + Luminous Rim Lights
        fillPaint.alpha = 255
        fillPaint.shader = LinearGradient(
            0f, 266f, 0f, 408f,
            intArrayOf(p.hillLeft[0].toInt(), p.hillLeft[1].toInt(), p.hillLeft[2].toInt()),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildHillLeft(), fillPaint)

        strokePaint.strokeWidth = 2.2f
        strokePaint.shader = LinearGradient(
            0f, 0f, 442f, 0f,
            intArrayOf(
                withAlpha(p.rim, 0.08f),
                withAlpha(p.rim, p.rimOpacity),
                withAlpha(p.rim, 0.12f)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildRimLeft(), strokePaint)

        fillPaint.shader = LinearGradient(
            0f, 276f, 0f, 408f,
            intArrayOf(p.hillRight[0].toInt(), p.hillRight[1].toInt(), p.hillRight[2].toInt()),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildHillRight(), fillPaint)

        strokePaint.shader = LinearGradient(
            336f, 0f, 812f, 0f,
            intArrayOf(
                withAlpha(p.rim, 0.10f),
                withAlpha(p.rim, p.rimOpacity * 0.95f),
                withAlpha(p.rim, 0.18f)
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(buildRimRight(), strokePaint)
        strokePaint.shader = null

        // Framing Cypresses
        fillPaint.shader = null
        fillPaint.color = p.trees.toInt()
        canvas.drawPath(buildTrees(), fillPaint)

        // Soft Legibility Scrim
        if (showScrim) {
            fillPaint.alpha = 255
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, 400f,
                intArrayOf(
                    Color.argb(112, 7, 22, 19),
                    Color.argb(32, 7, 22, 19),
                    Color.argb(150, 7, 22, 19)
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, 800f, 400f, fillPaint)
            fillPaint.shader = null
        }
    }

    private fun withAlpha(argb: Long, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (argb.toInt() and 0x00FFFFFF)
    }

    private fun buildCloudBack1(): Path = Path().apply {
        moveTo(85f, 118f); lineTo(235f, 118f)
        cubicTo(242f, 118f, 242f, 108f, 232f, 107f)
        cubicTo(224f, 96f, 205f, 94f, 192f, 99f)
        cubicTo(181f, 84f, 152f, 84f, 142f, 99f)
        cubicTo(128f, 96f, 112f, 102f, 108f, 110f)
        cubicTo(96f, 110f, 80f, 112f, 85f, 118f); close()
    }

    private fun buildCloudBack2(): Path = Path().apply {
        moveTo(520f, 96f); lineTo(688f, 96f)
        cubicTo(697f, 96f, 696f, 86f, 684f, 85f)
        cubicTo(674f, 74f, 654f, 73f, 640f, 79f)
        cubicTo(626f, 65f, 596f, 66f, 584f, 80f)
        cubicTo(570f, 78f, 552f, 83f, 546f, 89f)
        cubicTo(530f, 89f, 514f, 91f, 520f, 96f); close()
    }

    private fun buildCloudFront1(): Path = Path().apply {
        moveTo(290f, 162f); lineTo(458f, 162f)
        cubicTo(466f, 162f, 465f, 154f, 454f, 153f)
        cubicTo(446f, 144f, 428f, 144f, 416f, 149f)
        cubicTo(405f, 138f, 380f, 139f, 370f, 150f)
        cubicTo(356f, 149f, 338f, 153f, 332f, 157f)
        cubicTo(314f, 157f, 284f, 158f, 290f, 162f); close()
    }

    private fun buildCloudFront2(): Path = Path().apply {
        moveTo(620f, 176f); lineTo(752f, 176f)
        cubicTo(758f, 176f, 758f, 169f, 748f, 168f)
        cubicTo(740f, 161f, 726f, 161f, 716f, 165f)
        cubicTo(706f, 157f, 686f, 158f, 678f, 166f)
        cubicTo(664f, 166f, 648f, 169f, 642f, 172f)
        cubicTo(629f, 172f, 615f, 173f, 620f, 176f); close()
    }

    private fun buildBirds(): Path = Path().apply {
        moveTo(176f, 145f); quadTo(181f, 140f, 186f, 145f); quadTo(191f, 140f, 196f, 145f)
        moveTo(205f, 158f); quadTo(209f, 154f, 213f, 158f); quadTo(217f, 154f, 221f, 158f)
        moveTo(152f, 162f); quadTo(155.5f, 158.5f, 159f, 162f); quadTo(162.5f, 158.5f, 166f, 162f)
        moveTo(232f, 146f); quadTo(235f, 143f, 238f, 146f); quadTo(241f, 143f, 244f, 146f)
    }

    private fun buildMtnFar(): Path = Path().apply {
        moveTo(-10f, 278f)
        cubicTo(62f, 238f, 124f, 218f, 198f, 234f)
        cubicTo(268f, 249f, 326f, 262f, 412f, 260f)
        cubicTo(492f, 258f, 534f, 252f, 608f, 232f)
        cubicTo(672f, 215f, 742f, 222f, 810f, 238f)
        lineTo(810f, 405f); lineTo(-10f, 405f); close()
    }

    private fun buildMtnMid(): Path = Path().apply {
        moveTo(-10f, 264f)
        cubicTo(90f, 250f, 178f, 272f, 274f, 282f)
        cubicTo(365f, 292f, 434f, 286f, 512f, 260f)
        cubicTo(565f, 243f, 622f, 240f, 686f, 254f)
        cubicTo(735f, 265f, 775f, 268f, 810f, 260f)
        lineTo(810f, 405f); lineTo(-10f, 405f); close()
    }

    private fun buildMosqueBody(): Path = Path().apply {
        moveTo(578f, 254f); lineTo(578f, 233f); lineTo(664f, 233f); lineTo(664f, 256f); close()
        moveTo(587f, 234f); cubicTo(587f, 223f, 605f, 223f, 605f, 234f); close()
        moveTo(604f, 234f)
        cubicTo(604f, 212f, 617f, 203f, 624f, 198f)
        cubicTo(631f, 203f, 644f, 212f, 644f, 234f); close()
        moveTo(650f, 235f); lineTo(651.6f, 190f); lineTo(656.4f, 190f); lineTo(658f, 235f); close()
        addRect(649f, 190f, 659f, 193.2f, Path.Direction.CW)
        addRect(651.8f, 182.5f, 656.2f, 190f, Path.Direction.CW)
        moveTo(651.2f, 183f); lineTo(654f, 170.5f); lineTo(656.8f, 183f); close()
    }

    private fun buildHillLeft(): Path = Path().apply {
        moveTo(-12f, 272f)
        cubicTo(120f, 266f, 265f, 296f, 442f, 352f)
        cubicTo(510f, 374f, 570f, 390f, 620f, 408f)
        lineTo(-12f, 408f); close()
    }

    private fun buildRimLeft(): Path = Path().apply {
        moveTo(-12f, 272f)
        cubicTo(120f, 266f, 265f, 296f, 442f, 352f)
    }

    private fun buildHillRight(): Path = Path().apply {
        moveTo(812f, 276f)
        cubicTo(665f, 278f, 520f, 314f, 336f, 368f)
        cubicTo(262f, 389f, 200f, 400f, 145f, 408f)
        lineTo(812f, 408f); close()
    }

    private fun buildRimRight(): Path = Path().apply {
        moveTo(812f, 276f)
        cubicTo(665f, 278f, 520f, 314f, 336f, 368f)
    }

    private fun buildTrees(): Path = Path().apply {
        moveTo(46f, 280f); cubicTo(42f, 268f, 43f, 248f, 47f, 236f); cubicTo(51f, 248f, 52f, 268f, 48f, 280f); close()
        moveTo(65f, 282f); cubicTo(62f, 272f, 63f, 257f, 66f, 248f); cubicTo(69f, 257f, 70f, 272f, 67f, 282f); close()
        moveTo(86f, 286f); cubicTo(83.5f, 279f, 84f, 268f, 86.5f, 261f); cubicTo(89f, 268f, 89.5f, 279f, 87f, 286f); close()
        moveTo(736f, 286f); cubicTo(733f, 274f, 734f, 256f, 737.5f, 245f); cubicTo(741f, 256f, 742f, 274f, 739f, 286f); close()
        moveTo(756f, 283f); cubicTo(753.5f, 274f, 754f, 262f, 757f, 254f); cubicTo(760f, 262f, 760.5f, 274f, 758f, 283f); close()
    }
}
