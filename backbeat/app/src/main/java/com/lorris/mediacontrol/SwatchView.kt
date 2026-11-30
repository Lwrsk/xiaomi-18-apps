package com.lorris.mediacontrol

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.view.View

/**
 * A round colour swatch for the colour picker. [color] null draws "Auto": a soft wheel of the
 * colours a cover can give. The selected one gets a ring in [ringColor].
 */
class SwatchView(context: Context, private val color: Int?, private val ringColor: Int) : View(context) {

    var isChosen: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ringColor
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0x22000000
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (40 * density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = width / 2f - 6f * density
        if (color == null) {
            fill.shader = SweepGradient(
                cx, cy,
                intArrayOf(0xFFD9A05B.toInt(), 0xFFE0565B.toInt(), 0xFFB07CD8.toInt(), 0xFF6E9BFF.toInt(), 0xFF5FB98E.toInt(), 0xFFD9A05B.toInt()),
                null,
            )
        } else {
            fill.shader = null
            fill.color = color
        }
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r, edge)
        if (color == null) {
            // "A" for Auto.
            fill.shader = null
            fill.color = Color.WHITE
            fill.textAlign = Paint.Align.CENTER
            fill.textSize = r * 0.95f
            fill.isFakeBoldText = true
            canvas.drawText("A", cx, cy - (fill.ascent() + fill.descent()) / 2f, fill)
        }
        if (isChosen) canvas.drawCircle(cx, cy, r + 3.5f * density, ring)
    }
}
