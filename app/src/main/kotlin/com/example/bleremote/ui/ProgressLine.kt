package com.example.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils

/** A thin rounded progress line: [fraction] 0..1 of the width is filled with [color]. */
class ProgressLine @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    var fraction: Float = 0f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (v != field) {
                field = v
                invalidate()
            }
        }

    var color: Int = 0xFF000000.toInt()
        set(value) {
            field = value
            fillPaint.color = value
            trackPaint.color = ColorUtils.setAlphaComponent(value, 50)
            invalidate()
        }

    init {
        color = color
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val radius = h / 2
        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        if (fraction > 0f) {
            rect.set(0f, 0f, (width * fraction).coerceAtLeast(h), h)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }
    }
}
