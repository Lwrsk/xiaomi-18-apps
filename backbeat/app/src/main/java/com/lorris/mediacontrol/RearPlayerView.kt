package com.lorris.mediacontrol

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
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
import android.media.AudioManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val INK = 0xFF16110C.toInt()
private val NEUTRAL_TINT = 0xFFA8A29A.toInt()

// A camera lens, for the preview in the app: dark glass rings.
private val LENS_COLORS = intArrayOf(
    0xFF04050A.toInt(), 0xFF0A0D16.toInt(), 0xFF1B2030.toInt(), 0xFF090B12.toInt(), 0xFF2B3140.toInt(), 0xFF101218.toInt(),
)
private val LENS_STOPS = floatArrayOf(0f, 0.55f, 0.66f, 0.76f, 0.88f, 1f)

/** [color] with its alpha set to [a] (0..1). */
private fun alpha(color: Int, a: Float): Int = (color and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

/**
 * The player on the rear screen, in the style and colour chosen in the app (Aura, Graphite or
 * Chrono; Auto takes the colour of the cover or video). In every style the ring round the top
 * lens is the track's progress (drag it to seek) and the ring round the bottom lens is the
 * volume (drag it like a dial).
 */
class RearPlayerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var longPressAction: (() -> Unit)? = null

    private var st = MediaHub.State()
    private val hubListener: (MediaHub.State) -> Unit = { s -> onState(s) }

    // Look, from the app's settings.
    private var style = Prefs.style(context)
    private var accentChoice: Int? = Prefs.accent(context)
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.STYLE || key == Prefs.ACCENT) {
            style = Prefs.style(context)
            accentChoice = Prefs.accent(context)
            accent = resolveAccent()
            if (width > 0 && height > 0) layoutFor(width.toFloat(), height.toFloat())
            invalidate()
        }
    }

    // Camera lenses.
    private var cameraSource: List<RectF> = emptyList()
    private var cameraSourceW = 0
    private var cameraSourceH = 0
    private var drawLensGlass = false
    private val lenses = mutableListOf<FloatArray>() // cx, cy, r in view pixels, top first
    private val lensGlass = mutableListOf<Shader>()
    private var camL = 0f
    private var camT = 0f
    private var camR = 0f
    private var camB = 0f

    // Geometry (each style sets what it uses).
    private var u = 1f
    private val content = RectF()
    private val coverRect = RectF()
    private var coverRadius = 0f
    private var textL = 0f
    private var textR = 0f
    private var chipTop = 0f
    private var chipH = 0f
    private var sChip = 0f
    private var yLabel = 0f
    private var sLabel = 0f
    private var sTitle = 0f
    private var sArtist = 0f
    private var sTimes = 0f
    private var yTitle = 0f
    private var yArtist = 0f
    private val barRect = RectF()
    private var barRadius = 0f
    private var barPadX = 0f
    private var yTimes = 0f
    private var sBig = 0f
    private var yBig = 0f
    private var yHair = 0f
    private val playRect = RectF()
    private val prevRect = RectF()
    private val nextRect = RectF()
    private var ringOffset = 0f
    private var ringWidth = 0f

    // Colour.
    private var coverTint: Int? = null
    private var tintFor: Bitmap? = null
    private var tintChecked = false
    private var accent = resolveAccent()
    private var coverShader: BitmapShader? = null
    private var coverShaderFor: Bitmap? = null

    // Volume.
    private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var volume = 0f
    private var volumeMax = 15
    private var receiverRegistered = false
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (drag != Drag.VOLUME) {
                readVolume()
                invalidate()
            }
        }
    }

    // Dragging a ring.
    private enum class Drag { NONE, SEEK, VOLUME }
    private var drag = Drag.NONE
    private var dragFraction = 0f
    private var lastVolumeIndex = -1

    private var flashText: String? = null
    private var flashUntil = 0L
    private var marqueeRunning = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val oval = RectF()
    private val bold = Typeface.create(Typeface.DEFAULT, 700, false)
    private val semibold = Typeface.create(Typeface.DEFAULT, 600, false)
    private val medium = Typeface.create(Typeface.DEFAULT, 500, false)
    private val regular = Typeface.create(Typeface.DEFAULT, 400, false)
    private val light = Typeface.create(Typeface.DEFAULT, 300, false)
    private val thin = Typeface.create(Typeface.DEFAULT, 200, false)
    private val serifItalic = Typeface.create(Typeface.create(Typeface.SERIF, Typeface.ITALIC), 500, true)

    private val strAccessNeeded = context.getString(R.string.np_access_needed)
    private val strAccessHint = context.getString(R.string.np_access_hint)
    private val strNothing = context.getString(R.string.np_nothing)
    private val strNothingHint = context.getString(R.string.np_nothing_hint)
    private val strLive = context.getString(R.string.np_live)
    private val strPlaying = context.getString(R.string.np_playing)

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
            seekWithFlash(if (dx > 0f) SEEK_STEP_MS else -SEEK_STEP_MS)
            return true
        }
    })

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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Prefs.shared(context).registerOnSharedPreferenceChangeListener(prefsListener)
        style = Prefs.style(context)
        accentChoice = Prefs.accent(context)
        MediaHub.addListener(context, hubListener)
        readVolume()
        try {
            context.registerReceiver(
                volumeReceiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), Context.RECEIVER_EXPORTED,
            )
            receiverRegistered = true
        } catch (e: Exception) {
            AppLog.i("Suivi du volume indisponible : ${e.message}")
        }
    }

    override fun onDetachedFromWindow() {
        Prefs.shared(context).unregisterOnSharedPreferenceChangeListener(prefsListener)
        MediaHub.removeListener(hubListener)
        if (receiverRegistered) {
            try {
                context.unregisterReceiver(volumeReceiver)
            } catch (e: Exception) {
                // Already gone.
            }
            receiverRegistered = false
        }
        super.onDetachedFromWindow()
    }

    private fun onState(s: MediaHub.State) {
        st = s
        val art = s.art?.takeIf { !it.isRecycled }
        if (art !== tintFor || !tintChecked) {
            tintFor = art
            tintChecked = true
            coverTint = art?.let { extractTint(it) }
            accent = resolveAccent()
        }
        invalidate()
    }

    private fun readVolume() {
        val a = audio ?: return
        volumeMax = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volume = a.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / volumeMax
    }

    // Colour

    /** The accent: the chosen colour, or (Auto) the cover's, softened to suit the style. */
    private fun resolveAccent(): Int {
        accentChoice?.let { return it }
        val tint = coverTint
        return when (style) {
            Prefs.Style.AURA -> tint ?: 0xFFC8894A.toInt()
            Prefs.Style.GRAPHITE -> tint ?: 0xFFF5F5F7.toInt()
            Prefs.Style.CHRONO -> tint?.let { soften(it) } ?: 0xFFCDB38A.toInt()
        }
    }

    /** A paler, quieter version of [c], for Chrono's metal-like accents. */
    private fun soften(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[1] = min(hsv[1] * 0.55f, 0.42f)
        hsv[2] = 0.86f
        return Color.HSVToColor(hsv)
    }

    private fun darken(c: Int, factor: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] *= factor
        return Color.HSVToColor(hsv)
    }

    /** The cover's main colour, deep and soft enough to light the background. */
    private fun extractTint(bmp: Bitmap): Int = try {
        val source = if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
        val small = Bitmap.createScaledBitmap(source, 24, 24, true)
        val weight = FloatArray(12)
        val red = FloatArray(12)
        val green = FloatArray(12)
        val blue = FloatArray(12)
        val hsv = FloatArray(3)
        for (y in 0 until small.height) {
            for (x in 0 until small.width) {
                val c = small.getPixel(x, y)
                Color.colorToHSV(c, hsv)
                if (hsv[1] < 0.18f || hsv[2] < 0.18f) continue
                val bucket = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
                val w = hsv[1] * hsv[2]
                weight[bucket] += w
                red[bucket] += Color.red(c) * w
                green[bucket] += Color.green(c) * w
                blue[bucket] += Color.blue(c) * w
            }
        }
        val best = weight.indices.maxByOrNull { weight[it] } ?: 0
        if (weight[best] <= 0.5f) {
            NEUTRAL_TINT
        } else {
            val w = weight[best]
            val c = Color.rgb((red[best] / w).toInt(), (green[best] / w).toInt(), (blue[best] / w).toInt())
            Color.colorToHSV(c, hsv)
            hsv[1] = hsv[1].coerceIn(0.4f, 0.8f)
            hsv[2] = 0.8f
            Color.HSVToColor(hsv)
        }
    } catch (e: Throwable) {
        0xFFC8894A.toInt()
    }

    // Layout

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutFor(w.toFloat(), h.toFloat())
    }

    private fun layoutFor(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        u = min(w, h) / 100f
        computeCamera(w, h)

        // Clear of the camera, and of the big rounded corners elsewhere.
        val pad = u * 7f
        val near = u * 6f
        val cl = if (camL > 0f) camL + near else pad + u * 2f
        val ct = if (camT > 0f) camT + near else pad
        val cr = w - if (camR > 0f) camR + near else pad + u * 2f
        val cb = h - if (camB > 0f) camB + near else pad
        content.set(cl, ct, cr, cb)

        when (style) {
            Prefs.Style.AURA -> layoutAura()
            Prefs.Style.GRAPHITE -> layoutGraphite()
            Prefs.Style.CHRONO -> layoutChrono()
        }
        ringOffset = u * 2.6f
        ringWidth = if (style == Prefs.Style.GRAPHITE) u * 0.67f else u * 0.84f
        coverShader = null
        coverShaderFor = null
    }

    private fun placeControls(cy: Float, playD: Float, sideD: Float, gap: Float) {
        val cx = content.centerX()
        playRect.set(cx - playD / 2f, cy - playD / 2f, cx + playD / 2f, cy + playD / 2f)
        val off = playD / 2f + gap + sideD / 2f
        prevRect.set(cx - off - sideD / 2f, cy - sideD / 2f, cx - off + sideD / 2f, cy + sideD / 2f)
        nextRect.set(cx + off - sideD / 2f, cy - sideD / 2f, cx + off + sideD / 2f, cy + sideD / 2f)
    }

    /** Aura: cover and titles on top, controls in a frosted bar. */
    private fun layoutAura() {
        val cw = content.width()
        val ch = content.height()
        val k = min(ch * 0.41f, cw * 0.37f)
        coverRect.set(content.left, content.top, content.left + k, content.top + k)
        coverRadius = k * 0.15f
        textL = coverRect.right + u * 4.7f
        textR = content.right
        sChip = k * 0.086f
        chipH = k * 0.162f
        sTitle = k * 0.257f
        sArtist = k * 0.143f
        chipTop = content.top + k * 0.134f
        val titleTop = chipTop + chipH + k * 0.067f
        yTitle = titleTop + sTitle * 0.95f
        yArtist = titleTop + k * 0.308f + sArtist * 0.95f

        val barH = min(ch * 0.386f, k * 0.93f)
        barRect.set(content.left, content.bottom - barH, content.right, content.bottom)
        barRadius = barH * 0.214f
        barPadX = barH * 0.173f
        sTimes = barH * 0.102f
        yTimes = barRect.top + barH * 0.133f + sTimes * 0.95f
        val playD = barH * 0.51f
        placeControls(barRect.bottom - barH * 0.1f - playD / 2f, playD, barH * 0.41f, barH * 0.327f)
    }

    /** Graphite: black, white type, square cover; plain controls under the times. */
    private fun layoutGraphite() {
        val cw = content.width()
        val ch = content.height()
        val k = min(ch * 0.39f, cw * 0.36f)
        coverRect.set(content.left, content.top, content.left + k, content.top + k)
        coverRadius = k * 0.133f
        textL = coverRect.right + u * 4.4f
        textR = content.right
        sLabel = k * 0.102f
        sTitle = k * 0.276f
        sArtist = k * 0.153f
        val top = content.top + k * 0.17f
        yLabel = top + sLabel * 0.95f
        val titleTop = top + sLabel * 1.25f + k * 0.03f
        yTitle = titleTop + sTitle * 0.95f
        yArtist = titleTop + sTitle * 1.08f + k * 0.03f + sArtist * 0.95f

        sTimes = k * 0.112f
        yTimes = content.top + ch * 0.6f
        barRect.set(content.left, yTimes - sTimes, content.right, yTimes)
        barPadX = 0f
        val playD = ch * 0.244f
        placeControls(content.bottom - playD / 2f, playD, ch * 0.173f, ch * 0.114f)
    }

    /** Chrono: like a watch dial; serif title, big thin time, round cover like a sub-dial. */
    private fun layoutChrono() {
        val ch = content.height()
        val d = ch * 0.311f
        coverRect.set(content.right - d, content.top, content.right, content.top + d)
        textL = content.left
        textR = coverRect.left - u * 4f
        sLabel = ch * 0.0315f
        sTitle = ch * 0.134f
        sArtist = ch * 0.051f
        yLabel = content.top + ch * 0.05f
        yTitle = yLabel + ch * 0.024f + sTitle * 0.88f
        yArtist = yTitle + ch * 0.02f + sArtist * 1.15f
        sBig = ch * 0.189f
        yBig = content.top + ch * 0.516f
        yHair = content.top + ch * 0.59f
        val playD = ch * 0.213f
        placeControls(content.bottom - playD / 2f, playD, ch * 0.154f, ch * 0.11f)
    }

    /** Scales the camera areas to the view, and finds the lenses in them. */
    private fun computeCamera(w: Float, h: Float) {
        lenses.clear()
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
            // A long strip holds two lenses along it; anything squarer, one.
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
        // Top (or left) lens first: it carries the progress; the other one the volume.
        lenses.sortWith(compareBy<FloatArray>({ it[1] }, { it[0] }))
        for (l in lenses) lensGlass += RadialGradient(l[0], l[1], l[2], LENS_COLORS, LENS_STOPS, Shader.TileMode.CLAMP)
    }

    private val progressLens: FloatArray? get() = lenses.getOrNull(0)
    private val volumeLens: FloatArray? get() = lenses.getOrNull(1)

    // Drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val now = SystemClock.uptimeMillis()
        val t = (now % 3_600_000L) / 1000f
        marqueeRunning = false

        drawBackground(canvas)
        paintLensGlass(canvas)
        when (style) {
            Prefs.Style.AURA -> {
                drawRingsSmooth(canvas, glow = true)
                drawCover(canvas, round = false, shadow = alpha(accent, 0.5f))
                drawAuraTitles(canvas, t)
                drawAuraBar(canvas)
            }
            Prefs.Style.GRAPHITE -> {
                drawRingsSmooth(canvas, glow = false)
                drawCover(canvas, round = false, shadow = alpha(Color.BLACK, 0.6f))
                drawGraphiteTitles(canvas, t)
                drawGraphiteBottom(canvas)
            }
            Prefs.Style.CHRONO -> {
                drawRingsChrono(canvas)
                drawCover(canvas, round = true, shadow = 0)
                drawChronoText(canvas, t)
                drawChronoControls(canvas)
            }
        }
        drawFlash(canvas, now)

        // Smooth while a title scrolls or a flash fades; otherwise just enough for the clock.
        val delay = when {
            marqueeRunning || now < flashUntil -> 33L
            st.playing -> 250L
            else -> -1L
        }
        if (delay > 0) postInvalidateDelayed(delay)
    }

    private fun drawBackground(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val m = max(w, h)
        when (style) {
            Prefs.Style.AURA -> {
                c.drawColor(0xFF0B0A09.toInt())
                fill.shader = RadialGradient(w * 0.18f, h * 0.3f, m * 0.62f, alpha(accent, 0.42f), alpha(accent, 0f), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, fill)
                fill.shader = RadialGradient(w * 0.92f, h, m * 0.5f, alpha(accent, 0.22f), alpha(accent, 0f), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, fill)
            }
            Prefs.Style.GRAPHITE -> {
                c.drawColor(Color.BLACK)
                fill.shader = RadialGradient(w * 0.6f, 0f, m * 0.8f, 0xFF141416.toInt(), 0x00000000, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, fill)
            }
            Prefs.Style.CHRONO -> {
                c.drawColor(Color.BLACK)
                fill.shader = RadialGradient(w * 0.7f, h * 0.2f, m * 0.8f, 0xFF17140F.toInt(), 0x00000000, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, fill)
            }
        }
        fill.shader = null
    }

    private fun progressFraction(): Float {
        if (drag == Drag.SEEK) return dragFraction
        val d = st.durationMs
        return if (st.active && d > 0L) (st.positionNow().toFloat() / d).coerceIn(0f, 1f) else 0f
    }

    private fun volumeFraction(): Float = if (drag == Drag.VOLUME) dragFraction else volume

    private fun paintLensGlass(c: Canvas) {
        if (!drawLensGlass) return
        for ((i, l) in lenses.withIndex()) {
            fill.shader = lensGlass[i]
            c.drawCircle(l[0], l[1], l[2], fill)
            fill.shader = null
            fill.color = 0x664A5B80
            c.drawCircle(l[0] - l[2] * 0.3f, l[1] - l[2] * 0.32f, l[2] * 0.16f, fill)
        }
    }

    /** Aura and Graphite: a smooth ring per lens, with a dot at the end of each arc. */
    private fun drawRingsSmooth(c: Canvas, glow: Boolean) {
        stroke.shader = null
        stroke.strokeWidth = ringWidth
        progressLens?.let { l ->
            val r = l[2] + ringOffset
            oval.set(l[0] - r, l[1] - r, l[0] + r, l[1] + r)
            stroke.clearShadowLayer()
            stroke.color = alpha(Color.WHITE, 0.12f)
            c.drawCircle(l[0], l[1], r, stroke)
            val f = progressFraction()
            if (st.active && f > 0f) {
                stroke.color = accent
                if (glow) stroke.setShadowLayer(u * 2.2f, 0f, 0f, alpha(accent, 0.65f))
                c.drawArc(oval, -90f, 360f * f, false, stroke)
                stroke.clearShadowLayer()
            }
            if (st.active) drawDot(c, l[0], l[1], r, 360f * f, Color.WHITE, if (glow) alpha(accent, 0.6f) else 0)
        }
        volumeLens?.let { l ->
            val r = l[2] + ringOffset
            oval.set(l[0] - r, l[1] - r, l[0] + r, l[1] + r)
            stroke.clearShadowLayer()
            stroke.color = alpha(Color.WHITE, 0.13f)
            c.drawArc(oval, 135f, 270f, false, stroke)
            val v = volumeFraction()
            if (v > 0f) {
                stroke.color = alpha(Color.WHITE, 0.88f)
                c.drawArc(oval, 135f, 270f * v, false, stroke)
            }
            drawDot(c, l[0], l[1], r, 225f + 270f * v, Color.WHITE, if (glow) alpha(Color.WHITE, 0.45f) else 0)
        }
    }

    /** Chrono: watch bezels with minute ticks, and fine arcs just outside them. */
    private fun drawRingsChrono(c: Canvas) {
        stroke.shader = null
        stroke.clearShadowLayer()
        for (l in lenses) {
            val outer = l[2] + u * 2.85f
            for (i in 0 until 60) {
                val major = i % 5 == 0
                val inner = if (major) l[2] + u * 0.2f else outer - u * 1.85f
                val a = Math.toRadians((i * 6).toDouble())
                val sa = sin(a).toFloat()
                val ca = cos(a).toFloat()
                stroke.strokeWidth = if (major) u * 0.55f else u * 0.3f
                stroke.color = if (major) accent else alpha(accent, 0.45f)
                c.drawLine(l[0] + inner * sa, l[1] - inner * ca, l[0] + outer * sa, l[1] - outer * ca, stroke)
            }
        }
        stroke.strokeWidth = u * 0.5f
        progressLens?.let { l ->
            val r = l[2] + u * 3.7f
            oval.set(l[0] - r, l[1] - r, l[0] + r, l[1] + r)
            stroke.color = alpha(accent, 0.16f)
            c.drawCircle(l[0], l[1], r, stroke)
            val f = progressFraction()
            if (st.active && f > 0f) {
                stroke.color = accent
                c.drawArc(oval, -90f, 360f * f, false, stroke)
            }
            if (st.active) drawDot(c, l[0], l[1], r, 360f * f, accent, 0, u * 1f)
        }
        volumeLens?.let { l ->
            val r = l[2] + u * 3.7f
            oval.set(l[0] - r, l[1] - r, l[0] + r, l[1] + r)
            stroke.strokeWidth = u * 0.5f
            stroke.color = alpha(accent, 0.16f)
            c.drawArc(oval, 135f, 270f, false, stroke)
            val v = volumeFraction()
            if (v > 0f) {
                stroke.color = accent
                c.drawArc(oval, 135f, 270f * v, false, stroke)
            }
            drawDot(c, l[0], l[1], r, 225f + 270f * v, accent, 0, u * 1f)
        }
    }

    /** A dot on a ring at [degrees] clockwise from the top. */
    private fun drawDot(c: Canvas, cx: Float, cy: Float, r: Float, degrees: Float, color: Int, glow: Int, radius: Float = u * 1.35f) {
        val a = Math.toRadians(degrees.toDouble())
        fill.shader = null
        fill.color = color
        if (glow != 0) fill.setShadowLayer(u * 2f, 0f, 0f, glow)
        c.drawCircle(cx + (r * sin(a)).toFloat(), cy - (r * cos(a)).toFloat(), radius, fill)
        fill.clearShadowLayer()
    }

    private fun drawCover(c: Canvas, round: Boolean, shadow: Int) {
        val art = st.art?.takeIf { st.active && !it.isRecycled }
        val radius = if (round) coverRect.width() / 2f else coverRadius
        fill.shader = null
        if (round) {
            // A thin ring round the sub-dial.
            stroke.clearShadowLayer()
            stroke.strokeWidth = max(1f, u * 0.17f)
            stroke.color = alpha(accent, 0.55f)
            c.drawCircle(coverRect.centerX(), coverRect.centerY(), radius, stroke)
        }
        val inner = RectF(coverRect)
        if (round) inner.inset(coverRect.width() * 0.057f, coverRect.width() * 0.057f)
        val innerRadius = if (round) inner.width() / 2f else radius
        fill.color = 0xFF0B0A09.toInt()
        if (shadow != 0) fill.setShadowLayer(u * 8f, 0f, u * 3f, shadow)
        c.drawRoundRect(inner, innerRadius, innerRadius, fill)
        fill.clearShadowLayer()
        if (art != null) {
            if (coverShaderFor !== art || coverShader == null) {
                val shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val scale = max(inner.width() / art.width, inner.height() / art.height)
                val m = Matrix()
                m.setScale(scale, scale)
                m.postTranslate(inner.centerX() - art.width * scale / 2f, inner.centerY() - art.height * scale / 2f)
                shader.setLocalMatrix(m)
                coverShader = shader
                coverShaderFor = art
            }
            coverPaint.shader = coverShader
            c.drawRoundRect(inner, innerRadius, innerRadius, coverPaint)
        } else {
            // No cover: a soft tile in the accent with a record in it.
            fill.shader = LinearGradient(inner.left, inner.top, inner.right, inner.bottom, accent, darken(accent, 0.3f), Shader.TileMode.CLAMP)
            c.drawRoundRect(inner, innerRadius, innerRadius, fill)
            fill.shader = null
            stroke.clearShadowLayer()
            stroke.strokeWidth = u * 0.5f
            stroke.color = alpha(Color.WHITE, 0.35f)
            val r = inner.width() * 0.3f
            c.drawCircle(inner.centerX(), inner.centerY(), r, stroke)
            c.drawCircle(inner.centerX(), inner.centerY(), r * 0.62f, stroke)
            fill.color = alpha(Color.WHITE, 0.5f)
            c.drawCircle(inner.centerX(), inner.centerY(), r * 0.12f, fill)
        }
        if (!round) {
            stroke.strokeWidth = u * 0.2f
            stroke.color = alpha(Color.WHITE, 0.1f)
            c.drawRoundRect(inner, innerRadius, innerRadius, stroke)
        }
    }

    private fun titleText(): String = when {
        !st.access -> strAccessNeeded
        st.active -> st.title.ifBlank { st.appLabel }
        else -> strNothing
    }

    private fun subText(): String = when {
        !st.access -> strAccessHint
        st.active -> st.artist
        else -> strNothingHint
    }

    private fun drawAuraTitles(c: Canvas, t: Float) {
        if (st.active) {
            textStyle(sChip, alpha(Color.WHITE, 0.78f), semibold)
            val label = ellipsize(st.appLabel, textR - textL - chipH * 1.6f)
            val dotR = sChip * 0.25f
            val padX = sChip * 0.9f
            val chipW = padX + dotR * 2f + sChip * 0.55f + tp.measureText(label) + padX
            fill.shader = null
            fill.color = alpha(Color.WHITE, 0.09f)
            c.drawRoundRect(textL, chipTop, textL + chipW, chipTop + chipH, chipH / 2f, chipH / 2f, fill)
            fill.color = accent
            val cy = chipTop + chipH / 2f
            c.drawCircle(textL + padX + dotR, cy, dotR, fill)
            c.drawText(label, textL + padX + dotR * 2f + sChip * 0.55f, cy - (tp.ascent() + tp.descent()) / 2f, tp)
        }
        textStyle(sTitle, Color.WHITE, bold, -0.02f)
        drawMarquee(c, titleText(), textL, textR, yTitle, t)
        textStyle(sArtist, alpha(Color.WHITE, 0.6f), medium)
        c.drawText(ellipsize(subText(), textR - textL), textL, yArtist, tp)
    }

    private fun drawGraphiteTitles(c: Canvas, t: Float) {
        if (st.active) {
            textStyle(sLabel, 0xFF8E8E93.toInt(), medium, 0.04f)
            c.drawText(ellipsize(st.appLabel, textR - textL), textL, yLabel, tp)
        }
        textStyle(sTitle, 0xFFF5F5F7.toInt(), semibold, -0.02f)
        drawMarquee(c, titleText(), textL, textR, yTitle, t)
        textStyle(sArtist, 0xFFA1A1A6.toInt(), regular)
        c.drawText(ellipsize(subText(), textR - textL), textL, yArtist, tp)
    }

    private fun drawChronoText(c: Canvas, t: Float) {
        val label = if (st.active) "${st.appLabel} · $strPlaying" else "BACKBEAT"
        textStyle(sLabel, accent, medium, 0.32f)
        c.drawText(ellipsize(label.uppercase(Locale.getDefault()), textR - textL), textL, yLabel, tp)
        textStyle(sTitle, 0xFFF3EEE6.toInt(), serifItalic)
        drawMarquee(c, titleText(), textL, textR, yTitle, t)
        textStyle(sArtist, 0xFFA39D93.toInt(), light, 0.02f)
        c.drawText(ellipsize(subText(), textR - textL), textL, yArtist, tp)

        // Big thin elapsed time, the length after it, and a hairline under them.
        val d = st.durationMs
        val pos = if (drag == Drag.SEEK && d > 0L) (d * dragFraction).toLong() else st.positionNow()
        val big = if (st.active) fmt(pos) else "0:00"
        textStyle(sBig, 0xFFF3EEE6.toInt(), thin, -0.01f)
        c.drawText(big, content.left, yBig, tp)
        val bigW = tp.measureText(big)
        val tail = when {
            st.active && d > 0L -> "/ ${fmt(d)}"
            st.active -> "/ $strLive"
            else -> ""
        }
        textStyle(sBig * 0.29f, 0xFF8C867C.toInt(), light)
        c.drawText(tail, content.left + bigW + u * 2.4f, yBig, tp)
        stroke.clearShadowLayer()
        stroke.strokeWidth = max(1f, u * 0.17f)
        stroke.color = alpha(accent, 0.25f)
        c.drawLine(content.left, yHair, content.right, yHair, stroke)
        if (st.active && d > 0L) {
            stroke.strokeWidth = u * 0.5f
            stroke.color = accent
            stroke.strokeCap = Paint.Cap.BUTT
            c.drawLine(content.left, yHair, content.left + content.width() * progressFraction(), yHair, stroke)
            stroke.strokeCap = Paint.Cap.ROUND
        }
    }

    private fun drawTimes(c: Canvas, left: Float, right: Float, color: Int, face: Typeface) {
        val d = st.durationMs
        val pos = if (drag == Drag.SEEK && d > 0L) (d * dragFraction).toLong() else st.positionNow()
        val l = if (st.active) fmt(pos) else "--:--"
        val r = when {
            st.active && d > 0L -> if (style == Prefs.Style.GRAPHITE) "−" + fmt(d - pos) else fmt(d)
            st.active -> strLive
            else -> "--:--"
        }
        textStyle(sTimes, color, face)
        c.drawText(l, left, yTimes, tp)
        val rw = tp.measureText(r)
        c.drawText(r, right - rw, yTimes, tp)
        // A progress line here only when there's no lens ring to show it.
        if (progressLens == null && st.active && d > 0L) {
            val lineL = left + tp.measureText(l) + u * 3f
            val lineR = right - rw - u * 3f
            val y = yTimes - sTimes * 0.35f
            stroke.clearShadowLayer()
            stroke.strokeWidth = u * 1f
            stroke.color = alpha(Color.WHITE, 0.16f)
            c.drawLine(lineL, y, lineR, y, stroke)
            stroke.color = Color.WHITE
            c.drawLine(lineL, y, lineL + (lineR - lineL) * progressFraction(), y, stroke)
        }
    }

    private fun drawAuraBar(c: Canvas) {
        fill.shader = null
        fill.color = alpha(Color.WHITE, 0.08f)
        c.drawRoundRect(barRect, barRadius, barRadius, fill)
        stroke.clearShadowLayer()
        stroke.strokeWidth = max(1f, u * 0.17f)
        stroke.color = alpha(Color.WHITE, 0.12f)
        c.drawRoundRect(barRect, barRadius, barRadius, stroke)
        drawTimes(c, barRect.left + barPadX, barRect.right - barPadX, alpha(Color.WHITE, 0.6f), semibold)
        val on = st.active
        val side = if (on) Color.WHITE else alpha(Color.WHITE, 0.35f)
        drawSideGlyph(c, prevRect, false, side, 0.55f)
        drawSideGlyph(c, nextRect, true, side, 0.55f)
        drawPlayButton(c, if (on) Color.WHITE else alpha(Color.WHITE, 0.3f), INK, 0.44f)
    }

    private fun drawGraphiteBottom(c: Canvas) {
        drawTimes(c, content.left, content.right, 0xFF8E8E93.toInt(), medium)
        val on = st.active
        val side = if (on) 0xFFF5F5F7.toInt() else alpha(Color.WHITE, 0.35f)
        drawSideGlyph(c, prevRect, false, side, 0.55f)
        drawSideGlyph(c, nextRect, true, side, 0.55f)
        drawPlayButton(c, if (on) 0xFFF5F5F7.toInt() else alpha(Color.WHITE, 0.3f), 0xFF0A0A0B.toInt(), 0.4f)
    }

    private fun drawChronoControls(c: Canvas) {
        val on = st.active
        val color = if (on) accent else alpha(accent, 0.4f)
        stroke.clearShadowLayer()
        stroke.strokeWidth = max(1f, u * 0.17f)
        stroke.color = alpha(color, 0.5f)
        c.drawCircle(prevRect.centerX(), prevRect.centerY(), prevRect.width() / 2f, stroke)
        c.drawCircle(nextRect.centerX(), nextRect.centerY(), nextRect.width() / 2f, stroke)
        drawSideGlyph(c, prevRect, false, color, 0.44f)
        drawSideGlyph(c, nextRect, true, color, 0.44f)
        drawPlayButton(c, color, 0xFF0B0A08.toInt(), 0.39f)
    }

    private fun drawPlayButton(c: Canvas, bg: Int, glyph: Int, scale: Float) {
        fill.shader = null
        fill.color = bg
        c.drawCircle(playRect.centerX(), playRect.centerY(), playRect.width() / 2f, fill)
        fill.color = glyph
        val s = playRect.width() * scale
        if (st.playing) drawPause(c, playRect.centerX(), playRect.centerY(), s) else drawPlay(c, playRect.centerX() + s * 0.06f, playRect.centerY(), s)
    }

    /** Skip glyph when the app can skip, else a circular arrow with "10" (±10 s). */
    private fun drawSideGlyph(c: Canvas, r: RectF, forward: Boolean, color: Int, scale: Float) {
        val skip = if (forward) MediaHub.canNext() else MediaHub.canPrevious()
        val s = r.width() * scale
        val cx = r.centerX()
        val cy = r.centerY()
        if (skip) {
            fill.shader = null
            fill.color = color
            val d = if (forward) 1f else -1f
            path.reset()
            path.moveTo(cx - d * s * 0.36f, cy - s * 0.36f)
            path.lineTo(cx + d * s * 0.2f, cy)
            path.lineTo(cx - d * s * 0.36f, cy + s * 0.36f)
            path.close()
            c.drawPath(path, fill)
            val x1 = cx + d * s * 0.24f
            val x2 = cx + d * s * 0.36f
            c.drawRoundRect(min(x1, x2), cy - s * 0.36f, max(x1, x2), cy + s * 0.36f, s * 0.04f, s * 0.04f, fill)
        } else {
            stroke.clearShadowLayer()
            stroke.color = color
            stroke.strokeWidth = s * 0.075f
            val r0 = s * 0.38f
            oval.set(cx - r0, cy - r0, cx + r0, cy + r0)
            if (forward) c.drawArc(oval, -60f, 300f, false, stroke) else c.drawArc(oval, -120f, -300f, false, stroke)
            val ax = if (forward) cx + r0 * 0.5f else cx - r0 * 0.5f
            val ay = cy - r0 * 0.866f
            val dir = if (forward) 1f else -1f
            path.reset()
            path.moveTo(ax - dir * s * 0.16f, ay - s * 0.12f)
            path.lineTo(ax + dir * s * 0.02f, ay)
            path.lineTo(ax - dir * s * 0.14f, ay + s * 0.13f)
            c.drawPath(path, stroke)
            textStyle(s * 0.3f, color, bold, align = Paint.Align.CENTER)
            c.drawText("10", cx, cy - (tp.ascent() + tp.descent()) / 2f, tp)
            tp.textAlign = Paint.Align.LEFT
        }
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
        val bw = s * 0.24f
        val gap = s * 0.12f
        val r = bw * 0.3f
        c.drawRoundRect(cx - gap - bw, cy - s * 0.4f, cx - gap, cy + s * 0.4f, r, r, fill)
        c.drawRoundRect(cx + gap, cy - s * 0.4f, cx + gap + bw, cy + s * 0.4f, r, r, fill)
    }

    private fun drawFlash(c: Canvas, now: Long) {
        val s = flashText ?: return
        if (now >= flashUntil) {
            flashText = null
            return
        }
        val a = ((flashUntil - now) / FLASH_MS.toFloat()).coerceIn(0f, 1f)
        val size = min(width, height) * 0.1f
        textStyle(size, alpha(Color.WHITE, a), bold, align = Paint.Align.CENTER)
        val w = tp.measureText(s) + size * 1.2f
        val cx = content.centerX()
        val cy = content.centerY()
        fill.shader = null
        fill.color = alpha(Color.BLACK, 0.55f * a)
        c.drawRoundRect(cx - w / 2f, cy - size * 0.95f, cx + w / 2f, cy + size * 0.75f, size, size, fill)
        c.drawText(s, cx, cy + size * 0.3f, tp)
        tp.textAlign = Paint.Align.LEFT
    }

    // Touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag = ringAt(event.x, event.y)
                if (drag != Drag.NONE) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    lastVolumeIndex = (volume * volumeMax).roundToInt()
                    updateDrag(event.x, event.y)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> if (drag != Drag.NONE) {
                updateDrag(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP -> if (drag != Drag.NONE) {
                endDrag(commit = true)
                return true
            }
            MotionEvent.ACTION_CANCEL -> if (drag != Drag.NONE) {
                endDrag(commit = false)
                return true
            }
        }
        return gestures.onTouchEvent(event) || super.onTouchEvent(event)
    }

    /** Which ring, if any, is under the finger. */
    private fun ringAt(x: Float, y: Float): Drag {
        fun near(l: FloatArray?): Boolean {
            if (l == null) return false
            val d = hypot(x - l[0], y - l[1])
            return d >= l[2] * 0.55f && d <= l[2] + ringOffset + u * 9f
        }
        return when {
            near(progressLens) && st.active && st.durationMs > 0L -> Drag.SEEK
            near(volumeLens) && audio != null -> Drag.VOLUME
            else -> Drag.NONE
        }
    }

    /** Degrees clockwise from the top of [l]'s centre. */
    private fun angle(x: Float, y: Float, l: FloatArray): Float {
        val deg = Math.toDegrees(atan2((x - l[0]).toDouble(), (l[1] - y).toDouble())).toFloat()
        return (deg + 360f) % 360f
    }

    private fun updateDrag(x: Float, y: Float) {
        when (drag) {
            Drag.SEEK -> {
                val l = progressLens ?: return
                dragFraction = angle(x, y, l) / 360f
            }
            Drag.VOLUME -> {
                val l = volumeLens ?: return
                val rel = (angle(x, y, l) - 225f + 360f) % 360f
                dragFraction = when {
                    rel <= 270f -> rel / 270f
                    rel < 315f -> 1f
                    else -> 0f
                }
                val index = (dragFraction * volumeMax).roundToInt()
                if (index != lastVolumeIndex) {
                    lastVolumeIndex = index
                    try {
                        audio?.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
                    } catch (e: SecurityException) {
                        AppLog.i("Volume refusé : ${e.message}")
                    }
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            Drag.NONE -> return
        }
        invalidate()
    }

    private fun endDrag(commit: Boolean) {
        if (drag == Drag.SEEK && commit) {
            MediaHub.seekToFraction(dragFraction)
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        }
        if (drag == Drag.VOLUME) readVolume()
        drag = Drag.NONE
        invalidate()
    }

    private fun handleTap(x: Float, y: Float) {
        if (!st.active) return
        when {
            hit(playRect, x, y) -> MediaHub.playPause()
            hit(prevRect, x, y) -> if (MediaHub.canPrevious()) MediaHub.previous() else seekWithFlash(-SEEK_STEP_MS)
            hit(nextRect, x, y) -> if (MediaHub.canNext()) MediaHub.next() else seekWithFlash(SEEK_STEP_MS)
            else -> return
        }
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    private fun seekWithFlash(delta: Long) {
        MediaHub.seekBy(delta)
        flashText = if (delta > 0) "+10 s" else "−10 s"
        flashUntil = SystemClock.uptimeMillis() + FLASH_MS
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        invalidate()
    }

    private fun hit(r: RectF, x: Float, y: Float): Boolean {
        val slop = u * 3f
        return x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop
    }

    // Text helpers

    private fun textStyle(
        size: Float,
        color: Int,
        face: Typeface,
        spacing: Float = 0f,
        align: Paint.Align = Paint.Align.LEFT,
    ) {
        tp.textSize = size
        tp.color = color
        tp.typeface = face
        tp.letterSpacing = spacing
        tp.textAlign = align
        tp.clearShadowLayer()
    }

    /** One line that scrolls when it's too long (only while playing), else cut with "…". */
    private fun drawMarquee(c: Canvas, s: String, left: Float, right: Float, baseline: Float, t: Float) {
        val avail = right - left
        val textWidth = tp.measureText(s)
        if (textWidth <= avail || !st.playing) {
            c.drawText(ellipsize(s, avail), left, baseline, tp)
            return
        }
        marqueeRunning = true
        val gap = avail * 0.3f
        val cycle = textWidth + gap
        val speed = u * 7f
        val hold = speed * 2f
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

    private companion object {
        const val FLASH_MS = 700L
        const val SEEK_STEP_MS = 10_000L
    }
}
