package com.lorris.mediacontrol

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val NAVY = 0xFF050816.toInt()
private val NAVY2 = 0xFF111A4D.toInt()
private val BLACKISH = 0xFF020309.toInt()
private val CYAN = 0xFF00E5FF.toInt()
private val MAGENTA = 0xFFFF2BD6.toInt()
private val VIOLET = 0xFF8B5CFF.toInt()
private val TEXT = 0xFFF2F6FF.toInt()
private val LILAC = 0xFFB9A6FF.toInt()
private val DIM = 0xFF7C86B8.toInt()

private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

/**
 * The neon player, drawn by hand so it fits any screen shape (the rear display, or the
 * preview in the app).
 *
 * Visualizer view: floating holographic cassette (or the cover) in pulsing soundwave rings,
 * title, progress, controls. Badge view: the continuous playback counter and a minimal pill.
 *
 * Touch the background to switch views. Swipe left / right: -10 s / +10 s. Long press: close
 * ([longPressAction]).
 */
class NeonPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class Mode { VISUALIZER, BADGE }

    var mode: Mode = Mode.VISUALIZER
        set(value) {
            if (field == value) return
            field = value
            onModeChanged?.invoke(value)
            invalidate()
        }

    var onModeChanged: ((Mode) -> Unit)? = null
    var longPressAction: (() -> Unit)? = null

    private var st = MediaHub.State()
    private val hubListener: (MediaHub.State) -> Unit = { s ->
        st = s
        invalidate()
    }

    // Geometry, set in layoutFor().
    private var u = 1f
    private val artRect = RectF()
    private var artCx = 0f
    private var artCy = 0f
    private var ringBase = 0f
    private var infoL = 0f
    private var infoR = 0f
    private var yApp = 0f
    private var yTitle = 0f
    private var yArtist = 0f
    private var yBar = 0f
    private var yTimes = 0f
    private var sApp = 0f
    private var sTitle = 0f
    private var sArtist = 0f
    private var sTimes = 0f
    private var rPlay = 0f
    private val playRect = RectF()
    private val prevRect = RectF()
    private val nextRect = RectF()
    private val barRect = RectF()
    private var sTimer = 0f
    private var yTimer = 0f
    private var yTimerLabel = 0f
    private val pillRect = RectF()

    private var bgVisualizer: Shader? = null
    private var bgBadge: Shader? = null
    private var barShader: Shader? = null
    private var playShader: Shader? = null
    private var pillShader: Shader? = null
    private var artShader: BitmapShader? = null
    private var artShaderBitmap: Bitmap? = null

    // Animation.
    private var energy = 0f
    private var reelAngle = 0f
    private var lastFrame = 0L
    private var flashText: String? = null
    private var flashUntil = 0L

    private val bg = Paint()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val tmp = RectF()
    private val bold = Typeface.create(Typeface.SANS_SERIF, 700, false)
    private val medium = Typeface.create(Typeface.SANS_SERIF, 500, false)
    private val regular = Typeface.create(Typeface.SANS_SERIF, 400, false)

    private val strBrand = context.getString(R.string.np_brand)
    private val strAccessNeeded = context.getString(R.string.np_access_needed)
    private val strAccessHint = context.getString(R.string.np_access_hint)
    private val strNothing = context.getString(R.string.np_nothing)
    private val strNothingHint = context.getString(R.string.np_nothing_hint)
    private val strLive = context.getString(R.string.np_live)
    private val strContinuous = context.getString(R.string.np_continuous)
    private val strAccessBadge = context.getString(R.string.np_access_badge)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            handleTap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val action = longPressAction ?: return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            action()
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val start = e1 ?: return false
            val dx = e2.x - start.x
            val dy = e2.y - start.y
            if (abs(dx) < u * 10f || abs(dx) < abs(dy) * 1.4f || !st.active) return false
            val forward = dx > 0f
            MediaHub.seekBy(if (forward) SEEK_STEP_MS else -SEEK_STEP_MS)
            flash(if (forward) "+10 s" else "−10 s")
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            return true
        }
    })

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MediaHub.addListener(context, hubListener)
    }

    override fun onDetachedFromWindow() {
        MediaHub.removeListener(hubListener)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutFor(w.toFloat(), h.toFloat())
    }

    private fun layoutFor(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        u = min(w, h) / 100f
        val pad = u * 9f // the rear display has big rounded corners
        val boxTop: Float
        val boxBottom: Float
        if (w > h * 1.05f) {
            val side = min(h - 2f * pad, w * 0.34f)
            val left = pad + u * 2f
            artRect.set(left, (h - side) / 2f, left + side, (h + side) / 2f)
            infoL = artRect.right + u * 13f
            infoR = w - pad
            boxTop = pad
            boxBottom = h - pad
        } else {
            val side = min(w - 2f * pad, h * 0.40f)
            val top = pad + u * 2f
            artRect.set((w - side) / 2f, top, (w + side) / 2f, top + side)
            infoL = pad
            infoR = w - pad
            boxTop = artRect.bottom + u * 13f
            boxBottom = h - pad
        }
        artCx = artRect.centerX()
        artCy = artRect.centerY()
        ringBase = artRect.width() / 2f + u * 1.5f

        val bh = boxBottom - boxTop
        val k = min(bh, (infoR - infoL) * 0.9f)
        sApp = k * 0.065f
        sTitle = k * 0.115f
        sArtist = k * 0.08f
        sTimes = k * 0.06f
        yApp = boxTop + bh * 0.10f
        yTitle = boxTop + bh * 0.29f
        yArtist = boxTop + bh * 0.43f
        yBar = boxTop + bh * 0.56f
        yTimes = boxTop + bh * 0.67f
        val ctrlY = boxTop + bh * 0.86f
        rPlay = k * 0.125f
        val rSide = k * 0.085f
        val cx = (infoL + infoR) / 2f
        val gap = rPlay + rSide + u * 6f
        playRect.set(cx - rPlay, ctrlY - rPlay, cx + rPlay, ctrlY + rPlay)
        prevRect.set(cx - gap - rSide, ctrlY - rSide, cx - gap + rSide, ctrlY + rSide)
        nextRect.set(cx + gap - rSide, ctrlY - rSide, cx + gap + rSide, ctrlY + rSide)
        barRect.set(infoL, yBar - u * 6f, infoR, yBar + u * 6f)

        sTimer = min(h * 0.17f, w * 0.15f)
        yTimer = h * 0.40f
        yTimerLabel = yTimer + sTimer * 0.48f
        val pw = min(w - 2f * pad, w * 0.82f)
        val ph = min(h * 0.24f, pw * 0.2f)
        pillRect.set((w - pw) / 2f, h * 0.56f, (w + pw) / 2f, h * 0.56f + ph)

        val stops = floatArrayOf(0f, 0.55f, 1f)
        val colors = intArrayOf(NAVY2, NAVY, BLACKISH)
        bgVisualizer = RadialGradient(artCx, artCy, max(w, h) * 0.9f, colors, stops, Shader.TileMode.CLAMP)
        bgBadge = RadialGradient(w / 2f, h * 0.5f, max(w, h) * 0.8f, colors, stops, Shader.TileMode.CLAMP)
        barShader = LinearGradient(infoL, 0f, infoR, 0f, CYAN, MAGENTA, Shader.TileMode.CLAMP)
        playShader = LinearGradient(
            playRect.left, playRect.top, playRect.right, playRect.bottom, CYAN, VIOLET, Shader.TileMode.CLAMP,
        )
        pillShader = LinearGradient(
            pillRect.left, 0f, pillRect.right, 0f, intArrayOf(CYAN, VIOLET, MAGENTA), null, Shader.TileMode.CLAMP,
        )
        artShader = null
        artShaderBitmap = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0f else (now - lastFrame).coerceAtMost(100L) / 1000f
        lastFrame = now
        val t = (now % 3_600_000L) / 1000f
        val target = if (st.playing) 1f else 0f
        energy += (target - energy) * min(1f, dt * 4f)
        reelAngle = (reelAngle + dt * 160f * energy) % 360f

        when (mode) {
            Mode.VISUALIZER -> drawVisualizer(canvas, t)
            Mode.BADGE -> drawBadge(canvas, t)
        }
        drawFlash(canvas, now)

        // ~30 fps while something moves; nothing at all while paused, to spare the battery.
        if (st.playing || energy > 0.01f || now < flashUntil) postInvalidateDelayed(FRAME_MS) else lastFrame = 0L
    }

    // Visualizer view

    private fun drawVisualizer(c: Canvas, t: Float) {
        bg.shader = bgVisualizer
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        drawRings(c, t)
        val bmp = st.art
        if (st.active && bmp != null && !bmp.isRecycled) drawArtwork(c, bmp) else drawCassette(c, t)

        val app = if (st.active) st.appLabel.uppercase(Locale.getDefault()) else strBrand
        val title = when {
            !st.access -> strAccessNeeded
            st.active -> st.title.ifBlank { st.appLabel }
            else -> strNothing
        }
        val sub = when {
            !st.access -> strAccessHint
            st.active -> st.artist
            else -> strNothingHint
        }

        val eqW = sApp * 1.6f
        val eqL = infoR - eqW
        textStyle(sApp, CYAN, medium, withAlpha(CYAN, 170), u * 2f, 0.18f)
        c.drawText(ellipsize(app, eqL - infoL - u * 3f), infoL, yApp, tp)
        drawEqualizer(c, eqL, yApp, eqW, sApp, t)

        textStyle(sTitle, TEXT, bold, withAlpha(MAGENTA, 150), u * 2.5f)
        drawMarquee(c, title, infoL, infoR, yTitle, t)

        textStyle(sArtist, LILAC, regular)
        c.drawText(ellipsize(sub, infoR - infoL), infoL, yArtist, tp)

        drawProgress(c)
        drawControls(c)
    }

    private fun drawRings(c: Canvas, t: Float) {
        stroke.shader = null
        stroke.strokeWidth = u * 0.7f
        stroke.color = withAlpha(CYAN, 90 + (70 * energy).toInt())
        stroke.setShadowLayer(u * 3f, 0f, 0f, CYAN)
        c.drawCircle(artCx, artCy, ringBase, stroke)
        val colors = intArrayOf(CYAN, MAGENTA, VIOLET)
        for (i in 0 until 3) {
            val phase = (t * 0.45f + i / 3f) % 1f
            val amp = 7f + 5f * wave(t, i + 7)
            val r = ringBase + phase * u * amp * (0.4f + 0.6f * energy)
            val a = ((1f - phase) * (35f + 180f * energy)).toInt()
            stroke.strokeWidth = u * (0.4f + 0.9f * (1f - phase))
            stroke.color = withAlpha(colors[i], a)
            stroke.setShadowLayer(u * 2.5f, 0f, 0f, withAlpha(colors[i], a))
            c.drawCircle(artCx, artCy, r, stroke)
        }
        stroke.clearShadowLayer()
    }

    private fun drawArtwork(c: Canvas, bmp: Bitmap) {
        val r = artRect.width() / 2f
        if (artShaderBitmap !== bmp || artShader == null) {
            val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = max(artRect.width() / bmp.width, artRect.height() / bmp.height)
            val m = Matrix()
            m.setScale(scale, scale)
            m.postTranslate(artCx - bmp.width * scale / 2f, artCy - bmp.height * scale / 2f)
            shader.setLocalMatrix(m)
            artShader = shader
            artShaderBitmap = bmp
        }
        fill.shader = null
        fill.color = NAVY
        fill.setShadowLayer(u * 5f, 0f, 0f, withAlpha(CYAN, 110 + (90 * energy).toInt()))
        c.drawCircle(artCx, artCy, r, fill)
        fill.clearShadowLayer()
        artPaint.shader = artShader
        c.drawCircle(artCx, artCy, r, artPaint)
        stroke.shader = null
        stroke.strokeWidth = u * 0.6f
        stroke.color = withAlpha(TEXT, 70)
        c.drawCircle(artCx, artCy, r, stroke)
    }

    /** The floating holographic cassette, for media without a cover. */
    private fun drawCassette(c: Canvas, t: Float) {
        val r = artRect.width() / 2f
        fill.shader = null
        fill.color = 0xFF0A0F2E.toInt()
        fill.setShadowLayer(u * 5f, 0f, 0f, withAlpha(VIOLET, 90 + (110 * energy).toInt()))
        c.drawCircle(artCx, artCy, r, fill)
        fill.clearShadowLayer()

        val bob = sin(t * 1.6f) * u * 1.4f
        val w = r * 1.5f
        val h = w * 0.64f
        val cx = artCx
        val cy = artCy + bob
        tmp.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val corner = w * 0.07f
        fill.color = withAlpha(CYAN, 28)
        c.drawRoundRect(tmp, corner, corner, fill)
        stroke.shader = null
        stroke.strokeWidth = u * 0.7f
        stroke.color = CYAN
        stroke.setShadowLayer(u * 2.5f, 0f, 0f, CYAN)
        c.drawRoundRect(tmp, corner, corner, stroke)

        // Label stripe.
        fill.color = withAlpha(MAGENTA, 150)
        c.drawRoundRect(
            tmp.left + w * 0.08f, tmp.top + h * 0.12f, tmp.right - w * 0.08f, tmp.top + h * 0.30f,
            h * 0.04f, h * 0.04f, fill,
        )
        // Window.
        val wt = tmp.top + h * 0.42f
        val wb = tmp.top + h * 0.80f
        stroke.color = VIOLET
        stroke.setShadowLayer(u * 2f, 0f, 0f, VIOLET)
        c.drawRoundRect(tmp.left + w * 0.20f, wt, tmp.right - w * 0.20f, wb, h * 0.08f, h * 0.08f, stroke)
        // Reels, turning while it plays.
        val rr = h * 0.13f
        val ry = (wt + wb) / 2f
        val rx1 = tmp.left + w * 0.33f
        val rx2 = tmp.right - w * 0.33f
        stroke.color = CYAN
        stroke.setShadowLayer(u * 2f, 0f, 0f, CYAN)
        for (rx in floatArrayOf(rx1, rx2)) {
            c.drawCircle(rx, ry, rr, stroke)
            for (spoke in 0 until 3) {
                val a = Math.toRadians((reelAngle + spoke * 120f).toDouble())
                c.drawLine(rx, ry, rx + (cos(a) * rr * 0.8f).toFloat(), ry + (sin(a) * rr * 0.8f).toFloat(), stroke)
            }
        }
        stroke.clearShadowLayer()
        stroke.color = withAlpha(TEXT, 120)
        c.drawLine(rx1, ry + rr, rx2, ry + rr, stroke)
    }

    private fun drawEqualizer(c: Canvas, left: Float, baseline: Float, w: Float, size: Float, t: Float) {
        val n = 5
        val step = w / n
        val bw = step * 0.6f
        fill.shader = null
        fill.color = MAGENTA
        fill.setShadowLayer(u * 2f, 0f, 0f, withAlpha(MAGENTA, 160))
        for (i in 0 until n) {
            val level = 0.18f + 0.82f * energy * wave(t, i)
            val bh = size * level
            val x = left + i * step + (step - bw) / 2f
            c.drawRoundRect(x, baseline - bh, x + bw, baseline, bw / 2f, bw / 2f, fill)
        }
        fill.clearShadowLayer()
    }

    private fun drawProgress(c: Canvas) {
        val dur = st.durationMs
        val pos = st.positionNow()
        stroke.shader = null
        stroke.clearShadowLayer()
        stroke.strokeWidth = u * 1.1f
        stroke.color = withAlpha(DIM, 80)
        c.drawLine(infoL, yBar, infoR, yBar, stroke)
        if (st.active && dur > 0L) {
            val f = (pos.toFloat() / dur).coerceIn(0f, 1f)
            val x = infoL + (infoR - infoL) * f
            stroke.shader = barShader
            stroke.color = Color.WHITE
            c.drawLine(infoL, yBar, max(infoL + 0.5f, x), yBar, stroke)
            stroke.shader = null
            fill.shader = null
            fill.color = TEXT
            fill.setShadowLayer(u * 2.5f, 0f, 0f, MAGENTA)
            c.drawCircle(x, yBar, u * 1.7f, fill)
            fill.clearShadowLayer()
        }
        textStyle(sTimes, DIM, regular)
        c.drawText(if (st.active) fmt(pos) else "--:--", infoL, yTimes, tp)
        textStyle(sTimes, DIM, regular, align = Paint.Align.RIGHT)
        val right = when {
            st.active && dur > 0L -> fmt(dur)
            st.active -> strLive
            else -> "--:--"
        }
        c.drawText(right, infoR, yTimes, tp)
        if (st.active) {
            textStyle(sTimes, withAlpha(CYAN, 210), medium, align = Paint.Align.CENTER)
            c.drawText("⏱ " + fmt(MediaHub.sessionPlayMs()), (infoL + infoR) / 2f, yTimes, tp)
        }
        tp.textAlign = Paint.Align.LEFT
    }

    private fun drawControls(c: Canvas) {
        val enabled = st.active
        val sideColor = if (enabled) CYAN else withAlpha(DIM, 120)
        drawSideButton(c, prevRect, forward = false, skip = MediaHub.canPrevious(), color = sideColor)
        drawSideButton(c, nextRect, forward = true, skip = MediaHub.canNext(), color = sideColor)

        if (enabled) {
            fill.shader = playShader
            fill.color = Color.WHITE
            fill.setShadowLayer(u * (3f + 3f * energy), 0f, 0f, MAGENTA)
        } else {
            fill.shader = null
            fill.color = withAlpha(DIM, 90)
        }
        c.drawCircle(playRect.centerX(), playRect.centerY(), rPlay, fill)
        fill.clearShadowLayer()
        fill.shader = null
        fill.color = NAVY
        if (st.playing) {
            drawPause(c, playRect.centerX(), playRect.centerY(), rPlay * 0.8f)
        } else {
            drawPlay(c, playRect.centerX() + rPlay * 0.06f, playRect.centerY(), rPlay * 0.8f)
        }
    }

    /** Skip button when the app supports it, else a ±10 s seek button. */
    private fun drawSideButton(c: Canvas, r: RectF, forward: Boolean, skip: Boolean, color: Int) {
        stroke.shader = null
        stroke.strokeWidth = u * 0.6f
        stroke.color = withAlpha(color, 150)
        stroke.setShadowLayer(u * 2f, 0f, 0f, withAlpha(color, 160))
        c.drawCircle(r.centerX(), r.centerY(), r.width() / 2f, stroke)
        stroke.clearShadowLayer()
        if (skip) {
            fill.shader = null
            fill.color = color
            fill.setShadowLayer(u * 1.5f, 0f, 0f, color)
            drawSkip(c, r.centerX(), r.centerY(), r.width() * 0.42f, forward)
            fill.clearShadowLayer()
        } else {
            textStyle(r.width() * 0.3f, color, bold, color, u * 1.5f, align = Paint.Align.CENTER)
            val y = r.centerY() - (tp.ascent() + tp.descent()) / 2f
            c.drawText(if (forward) "+10" else "−10", r.centerX(), y, tp)
            tp.textAlign = Paint.Align.LEFT
            tp.clearShadowLayer()
        }
    }

    // Badge view

    private fun drawBadge(c: Canvas, t: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        bg.shader = bgBadge
        c.drawRect(0f, 0f, w, h, bg)

        textStyle(sTimer, CYAN, bold, withAlpha(CYAN, 170), u * (3f + 2f * energy), 0.02f, Paint.Align.CENTER)
        c.drawText(fmtLong(MediaHub.sessionPlayMs()), w / 2f, yTimer, tp)
        val n = MediaHub.sessionItems()
        val label = when {
            !st.access -> strAccessBadge
            n > 0 -> "$strContinuous · " + resources.getQuantityString(R.plurals.np_media_count, n, n)
            else -> strContinuous
        }
        textStyle(sTimer * 0.2f, DIM, medium, spacing = 0.2f, align = Paint.Align.CENTER)
        c.drawText(ellipsize(label, w * 0.9f), w / 2f, yTimerLabel, tp)
        tp.textAlign = Paint.Align.LEFT

        val pr = pillRect.height() / 2f
        fill.shader = null
        fill.color = withAlpha(NAVY2, 230)
        fill.setShadowLayer(u * (3f + 3f * energy), 0f, 0f, withAlpha(MAGENTA, 90 + (120 * energy).toInt()))
        c.drawRoundRect(pillRect, pr, pr, fill)
        fill.clearShadowLayer()
        stroke.shader = pillShader
        stroke.color = Color.WHITE
        stroke.strokeWidth = u * 0.6f
        c.drawRoundRect(pillRect, pr, pr, stroke)
        stroke.shader = null

        val dcx = pillRect.left + pr
        val dcy = pillRect.centerY()
        val dr = pr * (0.62f + 0.08f * energy * wave(t, 3))
        fill.color = if (st.active) CYAN else withAlpha(DIM, 120)
        fill.setShadowLayer(u * 3f, 0f, 0f, withAlpha(CYAN, 170))
        c.drawCircle(dcx, dcy, dr, fill)
        fill.clearShadowLayer()
        fill.color = NAVY
        if (st.playing) drawPause(c, dcx, dcy, dr * 0.95f) else drawPlay(c, dcx + dr * 0.08f, dcy, dr * 0.95f)

        val tl = pillRect.left + pr * 2f + u * 2f
        val tr = pillRect.right - pr * 0.8f
        val title = when {
            st.active -> st.title.ifBlank { st.appLabel }
            st.access -> strNothing
            else -> strAccessNeeded
        }
        textStyle(pillRect.height() * 0.24f, TEXT, bold)
        drawMarquee(c, title, tl, tr, dcy - pillRect.height() * 0.02f, t)
        val sub = if (st.active) listOf(st.appLabel, st.artist).filter { it.isNotBlank() }.joinToString(" · ") else context.getString(R.string.app_name)
        textStyle(pillRect.height() * 0.17f, LILAC, regular)
        c.drawText(ellipsize(sub, tr - tl), tl, dcy + pillRect.height() * 0.26f, tp)
    }

    // Touch

    private fun handleTap(x: Float, y: Float) {
        when (mode) {
            Mode.VISUALIZER -> when {
                st.active && hit(playRect, x, y) -> MediaHub.playPause()
                st.active && hit(prevRect, x, y) -> {
                    if (MediaHub.canPrevious()) MediaHub.previous() else seekWithFlash(-SEEK_STEP_MS)
                }
                st.active && hit(nextRect, x, y) -> {
                    if (MediaHub.canNext()) MediaHub.next() else seekWithFlash(SEEK_STEP_MS)
                }
                st.active && st.durationMs > 0L && hit(barRect, x, y, 0f) -> {
                    MediaHub.seekToFraction((x - barRect.left) / barRect.width())
                }
                else -> {
                    mode = Mode.BADGE
                }
            }
            Mode.BADGE -> {
                if (st.active && hit(pillRect, x, y)) {
                    MediaHub.playPause()
                } else {
                    mode = Mode.VISUALIZER
                }
            }
        }
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    private fun seekWithFlash(delta: Long) {
        MediaHub.seekBy(delta)
        flash(if (delta > 0) "+10 s" else "−10 s")
    }

    private fun hit(r: RectF, x: Float, y: Float, slop: Float = u * 3f): Boolean =
        x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop

    private fun flash(s: String) {
        flashText = s
        flashUntil = SystemClock.uptimeMillis() + FLASH_MS
        invalidate()
    }

    private fun drawFlash(c: Canvas, now: Long) {
        val s = flashText ?: return
        if (now >= flashUntil) {
            flashText = null
            return
        }
        val a = ((flashUntil - now) / FLASH_MS.toFloat()).coerceIn(0f, 1f)
        textStyle(
            min(width, height) * 0.14f, withAlpha(TEXT, (255 * a).toInt()), bold,
            withAlpha(MAGENTA, (200 * a).toInt()), u * 4f, align = Paint.Align.CENTER,
        )
        c.drawText(s, width / 2f, height * 0.5f + tp.textSize * 0.35f, tp)
        tp.textAlign = Paint.Align.LEFT
    }

    // Drawing helpers

    private fun textStyle(
        size: Float,
        color: Int,
        face: Typeface,
        glow: Int = 0,
        glowRadius: Float = 0f,
        spacing: Float = 0f,
        align: Paint.Align = Paint.Align.LEFT,
    ) {
        tp.textSize = size
        tp.color = color
        tp.typeface = face
        tp.letterSpacing = spacing
        tp.textAlign = align
        if (glow != 0 && glowRadius > 0f) tp.setShadowLayer(glowRadius, 0f, 0f, glow) else tp.clearShadowLayer()
    }

    /** One line that scrolls when it's too long (only while playing), else cut with "…". */
    private fun drawMarquee(c: Canvas, s: String, left: Float, right: Float, baseline: Float, t: Float) {
        val avail = right - left
        val textWidth = tp.measureText(s)
        if (textWidth <= avail || !st.playing) {
            c.drawText(ellipsize(s, avail), left, baseline, tp)
            return
        }
        val gap = avail * 0.3f
        val cycle = textWidth + gap
        val speed = u * 8f
        val hold = speed * 1.5f // a short pause at the start of each pass
        val raw = (t * speed) % (cycle + hold)
        val offset = max(0f, raw - hold)
        c.save()
        c.clipRect(left, baseline - tp.textSize * 1.2f, right, baseline + tp.textSize * 0.45f)
        c.drawText(s, left - offset, baseline, tp)
        c.drawText(s, left - offset + cycle, baseline, tp)
        c.restore()
    }

    private fun ellipsize(s: String, maxWidth: Float): String {
        if (s.isEmpty() || tp.measureText(s) <= maxWidth) return s
        val dots = "…"
        val dotsWidth = tp.measureText(dots)
        var lo = 0
        var hi = s.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (tp.measureText(s, 0, mid) + dotsWidth <= maxWidth) lo = mid else hi = mid - 1
        }
        return s.substring(0, lo).trimEnd() + dots
    }

    private fun drawPlay(c: Canvas, cx: Float, cy: Float, s: Float) {
        path.reset()
        path.moveTo(cx - s * 0.32f, cy - s * 0.42f)
        path.lineTo(cx + s * 0.42f, cy)
        path.lineTo(cx - s * 0.32f, cy + s * 0.42f)
        path.close()
        c.drawPath(path, fill)
    }

    private fun drawPause(c: Canvas, cx: Float, cy: Float, s: Float) {
        val bw = s * 0.22f
        val gap = s * 0.12f
        val r = bw * 0.35f
        c.drawRoundRect(cx - gap - bw, cy - s * 0.4f, cx - gap, cy + s * 0.4f, r, r, fill)
        c.drawRoundRect(cx + gap, cy - s * 0.4f, cx + gap + bw, cy + s * 0.4f, r, r, fill)
    }

    private fun drawSkip(c: Canvas, cx: Float, cy: Float, s: Float, forward: Boolean) {
        val d = if (forward) 1f else -1f
        path.reset()
        path.moveTo(cx - d * s * 0.42f, cy - s * 0.42f)
        path.lineTo(cx + d * s * 0.22f, cy)
        path.lineTo(cx - d * s * 0.42f, cy + s * 0.42f)
        path.close()
        c.drawPath(path, fill)
        val x1 = cx + d * s * 0.26f
        val x2 = cx + d * s * 0.42f
        c.drawRoundRect(min(x1, x2), cy - s * 0.42f, max(x1, x2), cy + s * 0.42f, s * 0.05f, s * 0.05f, fill)
    }

    /** Smooth pseudo-random level in 0..1, different for each [i]. */
    private fun wave(t: Float, i: Int): Float {
        val v = 0.5f + 0.25f * sin(t * 6.1f + i * 1.7f) + 0.15f * sin(t * 11.3f + i * 2.9f) +
            0.1f * sin(t * 17.9f + i * 0.6f)
        return v.coerceIn(0f, 1f)
    }

    private fun fmt(ms: Long): String {
        val s = max(0L, ms / 1000L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return if (h > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
        } else {
            String.format(Locale.ROOT, "%d:%02d", m, sec)
        }
    }

    private fun fmtLong(ms: Long): String {
        val s = max(0L, ms / 1000L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return if (h > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", m, sec)
        }
    }

    private companion object {
        const val FRAME_MS = 33L
        const val FLASH_MS = 700L
        const val SEEK_STEP_MS = 10_000L
    }
}
