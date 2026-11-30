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

// A camera lens, for the preview: dark glass rings.
private val LENS_COLORS = intArrayOf(
    0xFF04050A.toInt(), 0xFF0A0D16.toInt(), 0xFF1B2030.toInt(), 0xFF090B12.toInt(), 0xFF2B3140.toInt(), 0xFF101218.toInt(),
)
private val LENS_STOPS = floatArrayOf(0f, 0.55f, 0.66f, 0.76f, 0.88f, 1f)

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

    /**
     * The camera areas, in a [sourceWidth] × [sourceHeight] picture of the screen this view shows
     * (scaled to the view). [drawGlass]: draw the lenses too, for the preview in the app.
     */
    fun setCamera(rects: List<RectF>, sourceWidth: Int, sourceHeight: Int, drawGlass: Boolean) {
        cameraSource = rects
        cameraSourceW = sourceWidth
        cameraSourceH = sourceHeight
        drawLensGlass = drawGlass
        if (width > 0 && height > 0) layoutFor(width.toFloat(), height.toFloat())
        invalidate()
    }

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
    private var artPulse = 0f // how far the rings round the cover may travel
    private val content = RectF() // the screen minus the camera and the rounded corners
    private var textL = 0f
    private var textR = 0f
    private var barL = 0f
    private var barR = 0f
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

    // Camera lenses on the rear display: the player keeps clear of them and rings them in neon.
    private var cameraSource: List<RectF> = emptyList()
    private var cameraSourceW = 0
    private var cameraSourceH = 0
    private var drawLensGlass = false
    private val lenses = mutableListOf<FloatArray>() // cx, cy, r in view pixels
    private val lensAuras = mutableListOf<Shader>()
    private val lensGlass = mutableListOf<Shader>()
    private var camL = 0f
    private var camT = 0f
    private var camR = 0f
    private var camB = 0f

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
        computeCamera(w, h)

        // Content area: clear of the camera, and of the big rounded corners elsewhere.
        val pad = u * 7f
        val near = u * 6f
        val cl = if (camL > 0f) camL + near else pad + u * 2f
        val ct = if (camT > 0f) camT + near else pad
        val cr = w - if (camR > 0f) camR + near else pad + u * 2f
        val cb = h - if (camB > 0f) camB + near else pad
        content.set(cl, ct, cr, cb)
        val cw = content.width()
        val ch = content.height()
        val ctrlY: Float
        val ctrlCx: Float
        val rSide: Float

        if (cw >= ch * 1.45f) {
            // Wide: the cover on the left, everything else in a column on its right.
            val side = min(ch, cw * 0.36f)
            artRect.set(cl + u * 2f, content.centerY() - side / 2f, cl + u * 2f + side, content.centerY() + side / 2f)
            textL = artRect.right + u * 13f
            textR = cr
            barL = textL
            barR = cr
            val k = min(ch, (textR - textL) * 0.9f)
            sApp = k * 0.065f
            sTitle = k * 0.115f
            sArtist = k * 0.08f
            sTimes = k * 0.06f
            yApp = ct + ch * 0.10f
            yTitle = ct + ch * 0.29f
            yArtist = ct + ch * 0.43f
            yBar = ct + ch * 0.56f
            yTimes = ct + ch * 0.67f
            ctrlY = ct + ch * 0.86f
            rPlay = k * 0.125f
            rSide = k * 0.085f
            ctrlCx = (textL + textR) / 2f
            artPulse = u * 12f
        } else if (cw >= ch * 0.8f) {
            // Squarish (beside the lenses): cover and titles on top, progress and controls below.
            val k = min(cw, ch)
            val side = min(ch * 0.4f, cw * 0.36f)
            artRect.set(cl, ct + ch * 0.02f, cl + side, ct + ch * 0.02f + side)
            textL = artRect.right + u * 5f
            textR = cr
            barL = cl
            barR = cr
            sApp = k * 0.058f
            sTitle = k * 0.1f
            sArtist = k * 0.07f
            sTimes = k * 0.055f
            yApp = artRect.top + side * 0.27f
            yTitle = artRect.top + side * 0.6f
            yArtist = artRect.top + side * 0.88f
            yBar = ct + ch * 0.57f
            yTimes = ct + ch * 0.675f
            ctrlY = ct + ch * 0.85f
            rPlay = k * 0.115f
            rSide = k * 0.08f
            ctrlCx = content.centerX()
            artPulse = u * 3f
        } else {
            // Tall: the cover centred on top.
            val side = min(cw, ch * 0.40f)
            artRect.set(content.centerX() - side / 2f, ct + u * 2f, content.centerX() + side / 2f, ct + u * 2f + side)
            textL = cl
            textR = cr
            barL = cl
            barR = cr
            val top = artRect.bottom + u * 10f
            val bh = cb - top
            val k = min(bh, cw * 0.9f)
            sApp = k * 0.065f
            sTitle = k * 0.115f
            sArtist = k * 0.08f
            sTimes = k * 0.06f
            yApp = top + bh * 0.10f
            yTitle = top + bh * 0.29f
            yArtist = top + bh * 0.43f
            yBar = top + bh * 0.56f
            yTimes = top + bh * 0.67f
            ctrlY = top + bh * 0.86f
            rPlay = k * 0.125f
            rSide = k * 0.085f
            ctrlCx = content.centerX()
            artPulse = u * 8f
        }
        // With the lenses ringed, the cover keeps a quieter halo.
        if (lenses.isNotEmpty()) artPulse = 0f
        artCx = artRect.centerX()
        artCy = artRect.centerY()
        ringBase = artRect.width() / 2f + u * 1.5f

        val gap = rPlay + rSide + u * 6f
        playRect.set(ctrlCx - rPlay, ctrlY - rPlay, ctrlCx + rPlay, ctrlY + rPlay)
        prevRect.set(ctrlCx - gap - rSide, ctrlY - rSide, ctrlCx - gap + rSide, ctrlY + rSide)
        nextRect.set(ctrlCx + gap - rSide, ctrlY - rSide, ctrlCx + gap + rSide, ctrlY + rSide)
        barRect.set(barL, yBar - u * 6f, barR, yBar + u * 6f)

        // Badge view, in the content area too.
        sTimer = min(ch * 0.2f, cw * 0.15f)
        yTimer = ct + ch * 0.36f
        yTimerLabel = yTimer + sTimer * 0.48f
        val pw = cw * 0.96f
        val ph = min(ch * 0.26f, pw * 0.22f)
        pillRect.set(content.centerX() - pw / 2f, ct + ch * 0.56f, content.centerX() + pw / 2f, ct + ch * 0.56f + ph)

        val stops = floatArrayOf(0f, 0.55f, 1f)
        val colors = intArrayOf(NAVY2, NAVY, BLACKISH)
        bgVisualizer = RadialGradient(artCx, artCy, max(w, h) * 0.9f, colors, stops, Shader.TileMode.CLAMP)
        bgBadge = RadialGradient(content.centerX(), content.centerY(), max(w, h) * 0.8f, colors, stops, Shader.TileMode.CLAMP)
        barShader = LinearGradient(barL, 0f, barR, 0f, CYAN, MAGENTA, Shader.TileMode.CLAMP)
        playShader = LinearGradient(
            playRect.left, playRect.top, playRect.right, playRect.bottom, CYAN, VIOLET, Shader.TileMode.CLAMP,
        )
        pillShader = LinearGradient(
            pillRect.left, 0f, pillRect.right, 0f, intArrayOf(CYAN, VIOLET, MAGENTA), null, Shader.TileMode.CLAMP,
        )
        artShader = null
        artShaderBitmap = null
    }

    /** Scales the camera areas to the view, and finds the lenses in them. */
    private fun computeCamera(w: Float, h: Float) {
        lenses.clear()
        lensAuras.clear()
        lensGlass.clear()
        camL = 0f
        camT = 0f
        camR = 0f
        camB = 0f
        if (cameraSource.isEmpty() || cameraSourceW <= 0 || cameraSourceH <= 0) return
        val sx = w / cameraSourceW
        val sy = h / cameraSourceH
        for (src in cameraSource) {
            val r = RectF(src.left * sx, src.top * sy, src.right * sx, src.bottom * sy)
            if (r.width() <= 0f || r.height() <= 0f) continue
            // Which edge the camera sits against, and how far it reaches in.
            val dl = r.left
            val dr = w - r.right
            val dt = r.top
            val db = h - r.bottom
            when (minOf(dl, dr, dt, db)) {
                dl -> camL = max(camL, r.right)
                dr -> camR = max(camR, w - r.left)
                dt -> camT = max(camT, r.bottom)
                else -> camB = max(camB, h - r.top)
            }
            // A long strip holds two lenses side by side along it; anything squarer, one.
            val long = max(r.width(), r.height())
            val short = min(r.width(), r.height())
            if (long > short * 1.6f) {
                val gap = long * 0.06f
                val d = min(short * 0.86f, (long - gap) / 2f * 0.94f)
                val off = d / 2f + gap / 2f
                if (r.height() >= r.width()) {
                    lenses += floatArrayOf(r.centerX(), r.centerY() - off, d / 2f)
                    lenses += floatArrayOf(r.centerX(), r.centerY() + off, d / 2f)
                } else {
                    lenses += floatArrayOf(r.centerX() - off, r.centerY(), d / 2f)
                    lenses += floatArrayOf(r.centerX() + off, r.centerY(), d / 2f)
                }
            } else {
                lenses += floatArrayOf(r.centerX(), r.centerY(), short * 0.43f)
            }
        }
        for ((i, l) in lenses.withIndex()) {
            val tint = if (i % 2 == 0) CYAN else MAGENTA
            lensAuras += RadialGradient(
                l[0], l[1], l[2] * 1.9f,
                intArrayOf(withAlpha(tint, 0), withAlpha(tint, 0), withAlpha(tint, 110), withAlpha(tint, 0)),
                floatArrayOf(0f, 0.5f, 0.56f, 1f), Shader.TileMode.CLAMP,
            )
            lensGlass += RadialGradient(l[0], l[1], l[2], LENS_COLORS, LENS_STOPS, Shader.TileMode.CLAMP)
        }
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
        drawLenses(c, t)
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
        val eqL = textR - eqW
        textStyle(sApp, CYAN, medium, withAlpha(CYAN, 170), u * 2f, 0.18f)
        c.drawText(ellipsize(app, eqL - textL - u * 3f), textL, yApp, tp)
        drawEqualizer(c, eqL, yApp, eqW, sApp, t)

        textStyle(sTitle, TEXT, bold, withAlpha(MAGENTA, 150), u * 2.5f)
        drawMarquee(c, title, textL, textR, yTitle, t)

        textStyle(sArtist, LILAC, regular)
        c.drawText(ellipsize(sub, textR - textL), textL, yArtist, tp)

        drawProgress(c)
        drawControls(c)
    }

    /**
     * The camera lenses, ringed in neon: a glow, a steady rim, and soundwave rings that pulse out
     * of each lens with the music. In the app's preview the lenses themselves are drawn too.
     */
    private fun drawLenses(c: Canvas, t: Float) {
        if (lenses.isEmpty()) return
        val colors = intArrayOf(CYAN, MAGENTA, VIOLET)
        for ((i, l) in lenses.withIndex()) {
            val cx = l[0]
            val cy = l[1]
            val r = l[2]
            fill.shader = lensAuras[i]
            fill.alpha = (70 + 185 * energy * (0.6f + 0.4f * wave(t, i + 11))).toInt().coerceIn(0, 255)
            c.drawCircle(cx, cy, r * 1.9f, fill)
            fill.shader = null
            fill.alpha = 255
            if (drawLensGlass) {
                fill.shader = lensGlass[i]
                c.drawCircle(cx, cy, r, fill)
                fill.shader = null
                fill.color = 0x664A5B80
                c.drawCircle(cx - r * 0.3f, cy - r * 0.32f, r * 0.16f, fill)
            }
            val rim = if (i % 2 == 0) CYAN else MAGENTA
            stroke.shader = null
            stroke.strokeWidth = u * 0.6f
            stroke.color = withAlpha(rim, 120 + (110 * energy).toInt())
            stroke.setShadowLayer(u * 3f, 0f, 0f, rim)
            c.drawCircle(cx, cy, r + u * 1.2f, stroke)
            for (k in 0 until 3) {
                val phase = (t * 0.5f + k / 3f + i * 0.17f) % 1f
                val reach = u * (3f + 3f * wave(t, k + i * 5))
                val rr = r + u * 1.6f + phase * reach * (0.35f + 0.65f * energy)
                val a = ((1f - phase) * (30f + 190f * energy)).toInt()
                val col = colors[(k + i) % 3]
                stroke.strokeWidth = u * (0.35f + 0.8f * (1f - phase))
                stroke.color = withAlpha(col, a)
                stroke.setShadowLayer(u * 2.5f, 0f, 0f, withAlpha(col, a))
                c.drawCircle(cx, cy, rr, stroke)
            }
        }
        stroke.clearShadowLayer()
    }

    private fun drawRings(c: Canvas, t: Float) {
        stroke.shader = null
        stroke.strokeWidth = u * 0.7f
        stroke.color = withAlpha(CYAN, 90 + (70 * energy).toInt())
        stroke.setShadowLayer(u * 3f, 0f, 0f, CYAN)
        c.drawCircle(artCx, artCy, ringBase, stroke)
        val colors = intArrayOf(CYAN, MAGENTA, VIOLET)
        for (i in 0 until if (artPulse > 0f) 3 else 0) {
            val phase = (t * 0.45f + i / 3f) % 1f
            val amp = 0.6f + 0.4f * wave(t, i + 7)
            val r = ringBase + phase * artPulse * amp * (0.4f + 0.6f * energy)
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
        c.drawLine(barL, yBar, barR, yBar, stroke)
        if (st.active && dur > 0L) {
            val f = (pos.toFloat() / dur).coerceIn(0f, 1f)
            val x = barL + (barR - barL) * f
            stroke.shader = barShader
            stroke.color = Color.WHITE
            c.drawLine(barL, yBar, max(barL + 0.5f, x), yBar, stroke)
            stroke.shader = null
            fill.shader = null
            fill.color = TEXT
            fill.setShadowLayer(u * 2.5f, 0f, 0f, MAGENTA)
            c.drawCircle(x, yBar, u * 1.7f, fill)
            fill.clearShadowLayer()
        }
        textStyle(sTimes, DIM, regular)
        c.drawText(if (st.active) fmt(pos) else "--:--", barL, yTimes, tp)
        textStyle(sTimes, DIM, regular, align = Paint.Align.RIGHT)
        val right = when {
            st.active && dur > 0L -> fmt(dur)
            st.active -> strLive
            else -> "--:--"
        }
        c.drawText(right, barR, yTimes, tp)
        if (st.active) {
            textStyle(sTimes, withAlpha(CYAN, 210), medium, align = Paint.Align.CENTER)
            c.drawText("⏱ " + fmt(MediaHub.sessionPlayMs()), (barL + barR) / 2f, yTimes, tp)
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
        drawLenses(c, t)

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
