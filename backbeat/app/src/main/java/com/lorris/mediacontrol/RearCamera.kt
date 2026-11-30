package com.lorris.mediacontrol

import android.graphics.RectF
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import kotlin.math.min

/**
 * Where the camera lenses sit on the rear display. HyperOS reports them as the display's cutout
 * (on the 17 Pro Max: a strip down the left side of its natural landscape, with two round lenses
 * stacked in it and the screen showing around them). If nothing is reported, that layout is assumed.
 */
object RearCamera {
    /** Width of the assumed strip, as a share of the display's short side. */
    private const val STRIP_SHARE = 0.52f

    /** Camera areas in [width] × [height] pixels; [reported] is false when they were assumed. */
    data class Camera(val rects: List<RectF>, val width: Int, val height: Int, val reported: Boolean)

    /** As [display] is turned right now: what the player on the rear display draws around. */
    @Suppress("DEPRECATION")
    fun current(display: Display): Camera {
        val m = DisplayMetrics()
        display.getRealMetrics(m)
        val w = m.widthPixels
        val h = m.heightPixels
        val reported = display.cutout?.boundingRects.orEmpty().filter { !it.isEmpty }.map { RectF(it) }
        if (reported.isNotEmpty()) return Camera(reported, w, h, true)
        val s = min(w, h) * STRIP_SHARE
        val strip = when (display.rotation) {
            Surface.ROTATION_90 -> RectF(0f, h - s, w.toFloat(), h.toFloat())
            Surface.ROTATION_180 -> RectF(w - s, 0f, w.toFloat(), h.toFloat())
            Surface.ROTATION_270 -> RectF(0f, 0f, w.toFloat(), s)
            else -> RectF(0f, 0f, s, h.toFloat())
        }
        return Camera(listOf(strip), w, h, false)
    }

    /** The same in the display's natural landscape, for the preview in the app. */
    fun natural(display: Display): Camera {
        val c = current(display)
        val rotation = display.rotation
        if (rotation == Surface.ROTATION_0) return c
        val turned = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val nw = if (turned) c.height else c.width
        val nh = if (turned) c.width else c.height
        val rects = c.rects.map { r ->
            when (rotation) {
                Surface.ROTATION_90 -> RectF(nw - r.bottom, r.left, nw - r.top, r.right)
                Surface.ROTATION_180 -> RectF(nw - r.right, nh - r.bottom, nw - r.left, nh - r.top)
                else -> RectF(r.top, nh - r.right, r.bottom, nh - r.left)
            }
        }
        return Camera(rects, nw, nh, c.reported)
    }

    fun describe(c: Camera): String =
        (if (c.reported) "signalée " else "supposée ") +
            c.rects.joinToString { "[%.0f,%.0f → %.0f,%.0f]".format(it.left, it.top, it.right, it.bottom) }
}
