package com.example.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.bleremote.core.Command
import com.example.bleremote.core.Timeline
import com.google.android.material.color.MaterialColors
import kotlin.math.max

/**
 * Draws a program as bars: width is time, height is the mode number. Pauses are a thin
 * line. A trailing symbol shows whether the program loops (↻) or holds its last mode (→).
 */
class TimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var timeline: Timeline? = null
    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pausePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val rect = RectF()

    private val primary get() = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
    private val outline get() = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutline)

    fun setTimeline(value: Timeline?) {
        timeline = value
        contentDescription = value?.let { describe(it) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = timeline ?: return
        if (t.segments.isEmpty() || t.totalSeconds <= 0) return

        val markerWidth = if (t.ending == Timeline.Ending.STOPS) 0f else 20f * density
        val left = paddingLeft.toFloat()
        val right = width - paddingRight - markerWidth
        val top = paddingTop.toFloat()
        val bottom = (height - paddingBottom).toFloat()
        val available = right - left
        if (available <= 0f || bottom <= top) return

        val gap = if (t.segments.size * 3 * density < available / 2) 2f * density else 0f
        val radius = 3f * density
        val minHeight = (bottom - top) * 0.15f
        val color = primary
        pausePaint.color = outline

        var x = left
        for (segment in t.segments) {
            val w = max(available * segment.seconds / t.totalSeconds, 1.5f * density)
            val barRight = (x + w - gap).coerceAtLeast(x + 1f)
            if (segment.mode == 0) {
                val y = bottom - 1.5f * density
                rect.set(x, y, barRight, bottom)
                canvas.drawRoundRect(rect, radius, radius, pausePaint)
            } else {
                val level = segment.mode.coerceIn(1, Command.MODE_COUNT) / Command.MODE_COUNT.toFloat()
                val h = minHeight + (bottom - top - minHeight) * level
                barPaint.color = ColorUtils.setAlphaComponent(color, (90 + 165 * level).toInt())
                rect.set(x, bottom - h, barRight, bottom)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            x += w
        }

        if (markerWidth > 0f) {
            textPaint.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
            textPaint.textSize = 16f * density
            val symbol = if (t.ending == Timeline.Ending.LOOPS) "↻" else "→"
            val cy = (top + bottom) / 2 - (textPaint.descent() + textPaint.ascent()) / 2
            canvas.drawText(symbol, width - paddingRight - markerWidth / 2, cy, textPaint)
        }
    }

    private fun describe(t: Timeline): String {
        val steps = t.segments.joinToString(", ") { if (it.mode == 0) "pause" else "mode ${it.mode}" }
        val end = when (t.ending) {
            Timeline.Ending.STOPS -> "then stops"
            Timeline.Ending.LOOPS -> "then repeats"
            Timeline.Ending.HOLDS -> "then holds"
        }
        return "Preview: $steps, $end"
    }
}
