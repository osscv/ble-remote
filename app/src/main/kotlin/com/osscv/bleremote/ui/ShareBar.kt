package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.google.android.material.R as M

/** One bar in several parts next to each other. [whole] is what the full width stands for. */
class ShareBar(context: Context, private val parts: List<Pair<Float, Int>>, private val whole: Float = parts.sumOf { it.first.toDouble() }.toFloat()) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        // The numbers stand next to it as text.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val round = context.dp(4).toFloat()
        val gap = context.dp(2).toFloat()
        val h = height.toFloat()
        paint.color = color(M.attr.colorSurfaceContainerHighest)
        rect.set(0f, 0f, width.toFloat(), h)
        canvas.drawRoundRect(rect, round, round, paint)
        val shown = parts.filter { it.first > 0 }
        if (shown.isEmpty() || whole <= 0) return
        // The gaps between the parts are the card showing through.
        val surface = color(M.attr.colorSurfaceContainerLowest)
        var x = 0f
        for ((i, part) in shown.withIndex()) {
            val w = (width * part.first / whole).coerceAtLeast(context.dp(6).toFloat())
            val end = (x + w).coerceAtMost(width.toFloat())
            if (i > 0) {
                paint.color = surface
                canvas.drawRect(x, 0f, x + gap, h, paint)
            }
            rect.set(if (i > 0) x + gap else x, 0f, end, h)
            paint.color = part.second
            canvas.drawRoundRect(rect, round, round, paint)
            x = end
        }
    }
}
