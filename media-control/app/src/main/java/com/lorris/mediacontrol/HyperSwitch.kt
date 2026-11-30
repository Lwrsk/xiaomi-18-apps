package com.lorris.mediacontrol

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.DecelerateInterpolator

/** A HyperOS-style switch: a pill track that turns blue, with a white knob. Its row handles taps. */
class HyperSwitch(context: Context) : View(context) {

    var isChecked: Boolean = false
        private set

    private var position = 0f // 0 = off, 1 = on
    private var animator: ValueAnimator? = null
    private val onColor = context.getColor(R.color.hyper_accent)
    private val offColor = context.getColor(R.color.hyper_switch_off)
    private val evaluator = ArgbEvaluator()
    private val density = resources.displayMetrics.density

    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(density * 1.5f, 0f, density * 0.5f, 0x33000000)
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setChecked(checked: Boolean, animate: Boolean) {
        if (checked == isChecked && animator == null) {
            position = if (checked) 1f else 0f
            invalidate()
            return
        }
        isChecked = checked
        animator?.cancel()
        val target = if (checked) 1f else 0f
        if (!animate || !isAttachedToWindow) {
            animator = null
            position = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(position, target).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                position = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((50 * density).toInt(), (30 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        track.color = evaluator.evaluate(position, offColor, onColor) as Int
        canvas.drawRoundRect(0f, 0f, w, h, h / 2f, h / 2f, track)
        val r = h / 2f - 3f * density
        val cx = h / 2f + position * (w - h)
        canvas.drawCircle(cx, h / 2f, r, knob)
    }
}
