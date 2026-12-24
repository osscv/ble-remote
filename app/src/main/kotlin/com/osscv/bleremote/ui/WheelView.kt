package com.osscv.bleremote.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.content.res.ResourcesCompat
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Wheel
import kotlin.math.min
import com.google.android.material.R as M

/** A wheel that spins and stops where [Wheel] says. The pointer is at the top. */
class WheelView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
        textAlign = Paint.Align.RIGHT
    }
    private val rect = RectF()
    private var turned = 0f
    private var animator: ValueAnimator? = null
    val spinning: Boolean get() = animator != null

    var wheel: Wheel = Wheel.levels(9)
        set(value) {
            animator?.cancel()
            field = value
            turned = 0f
            won = null
            contentDescription = value.slices.joinToString(", ") { it.label }
            invalidate()
        }

    /** How long a spin takes. */
    var seconds = 4

    /** The field that won last, drawn stronger. */
    var won: Int? = null
        private set

    fun spin(then: (Int) -> Unit) {
        if (spinning) return
        won = null
        val index = wheel.spin()
        val end = wheel.turnTo(index, turned % 360f)
        val calm = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        var last = -1
        animator = ValueAnimator.ofFloat(turned % 360f, end).apply {
            duration = if (calm) 0 else seconds * 1_000L
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener {
                turned = it.animatedValue as Float
                val now = wheel.at(turned)
                if (now != last) {
                    last = now
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    if (cancelled) return
                    turned = end % 360f
                    won = index
                    invalidate()
                    then(index)
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - context.dp(10)
        rect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.save()
        canvas.rotate(turned, cx, cy)
        val n = wheel.slices.size
        for (i in 0 until n) {
            val (start, sweep) = wheel.arc(i)
            // The person's own colour, or the next one: never the same twice in a row, also where the last field meets the first.
            val hue = HUES[wheel.slices[i].color ?: if (i == n - 1 && i % HUES.size == 0 && n > 1) 1 + (i % 2) else i % HUES.size]
            val strong = won == i
            paint.style = Paint.Style.FILL
            paint.color = context.getColor(if (strong) hue.deep else hue.fill)
            canvas.drawArc(rect, start - 90f, sweep, true, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(2).toFloat()
            paint.color = color(M.attr.colorSurfaceContainerLowest)
            canvas.drawArc(rect, start - 90f, sweep, true, paint)
            canvas.save()
            canvas.rotate(start + sweep / 2 - 90f, cx, cy)
            label.color = if (strong) 0xFFFFFFFF.toInt() else context.getColor(hue.ink)
            label.textSize = context.dp(if (n <= 9) 16 else 12).toFloat()
            val room = r - context.dp(46)
            var text = wheel.slices[i].label
            while (label.measureText(text) > room && text.length > 2) text = text.dropLast(2).trimEnd() + "…"
            canvas.drawText(text, cx + r - context.dp(12), cy - (label.ascent() + label.descent()) / 2, label)
            canvas.restore()
        }
        canvas.restore()
        // Hub and pointer
        paint.style = Paint.Style.FILL
        paint.color = color(M.attr.colorSurfaceContainerLowest)
        canvas.drawCircle(cx, cy, context.dp(24).toFloat(), paint)
        paint.color = color(androidx.appcompat.R.attr.colorPrimary)
        canvas.drawCircle(cx, cy, context.dp(16).toFloat(), paint)
        val tip = Path().apply {
            moveTo(cx - context.dp(12), cy - r - context.dp(10))
            lineTo(cx + context.dp(12), cy - r - context.dp(10))
            lineTo(cx, cy - r + context.dp(14))
            close()
        }
        canvas.drawPath(tip, paint)
        paint.style = Paint.Style.STROKE
        paint.color = color(M.attr.colorSurfaceContainerLowest)
        canvas.drawPath(tip, paint)
    }

    companion object {
        /** The colours a field can have, in the order of [com.osscv.bleremote.core.WheelField.color]. */
        val HUES = listOf(Hue.LILAC, Hue.AMBER, Hue.MINT, Hue.ROSE, Hue.BLUE, Hue.SAND)
    }
}
