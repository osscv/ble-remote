package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.core.Timeline
import com.osscv.bleremote.core.WaveShape
import com.osscv.bleremote.core.tr

/**
 * Draws a program as a smooth wave: time runs left to right, height is the mode, pauses
 * touch the baseline. Short steps blend into one curve; long steps show as plateaus.
 */
class TimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** For pictures: everything in this colour instead of the theme's. */
    var tint: Int? = null
        set(value) {
            field = value
            invalidate()
        }

    private var timeline: Timeline? = null
    private var cycleSeconds = 0
    private val density = resources.displayMetrics.density

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val wave = Path()
    private val area = Path()
    private var cachedFor: Triple<Timeline?, Int, Int>? = null

    fun setTimeline(value: Timeline?) {
        timeline = value?.preview()
        cycleSeconds = value?.totalSeconds ?: 0
        contentDescription = value?.let { describe(it) }
        cachedFor = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = timeline ?: return
        if (t.segments.isEmpty() || t.totalSeconds <= 0) return

        val primary = tint ?: MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        val outline = tint?.let { ColorUtils.setAlphaComponent(it, 90) } ?: MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
        val stroke = (if (height > 40 * density) 3f else 2.2f) * density
        val left = paddingLeft + stroke / 2
        val right = width - paddingRight - stroke / 2
        val top = paddingTop + stroke
        val bottom = height - paddingBottom - stroke / 2
        if (right <= left || bottom <= top) return

        if (cachedFor != Triple(t, width, height)) {
            buildPaths(t, left, right, top, bottom)
            cachedFor = Triple(t, width, height)
        }

        // Faint guides at the middle and top levels, and the baseline (pause).
        guidePaint.color = ColorUtils.setAlphaComponent(outline, 90)
        guidePaint.strokeWidth = 1f * density
        guidePaint.pathEffect = DashPathEffect(floatArrayOf(3 * density, 4 * density), 0f)
        val mid = levelY(5f, top, bottom)
        if (height > 40 * density) canvas.drawLine(left, mid, right, mid, guidePaint)
        baselinePaint.color = outline
        baselinePaint.strokeWidth = 1f * density
        canvas.drawLine(left, bottom, right, bottom, baselinePaint)

        fillPaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            ColorUtils.setAlphaComponent(primary, 110),
            ColorUtils.setAlphaComponent(primary, 12),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(area, fillPaint)

        strokePaint.color = primary
        strokePaint.strokeWidth = stroke
        canvas.drawPath(wave, strokePaint)
    }

    private fun levelY(level: Float, top: Float, bottom: Float) =
        bottom - (bottom - top) * (level / Command.MODE_COUNT)

    /** Builds the wave as cubic Bézier segments from the monotone curve. */
    private fun buildPaths(t: Timeline, left: Float, right: Float, top: Float, bottom: Float) {
        wave.reset()
        area.reset()
        val span = right - left
        val points = WaveShape.points(t, span, PLATEAU_MIN_DP * density, cycleSeconds.takeIf { it > 0 } ?: t.totalSeconds)
        val m = WaveShape.tangents(points)
        if (points.isEmpty()) return
        fun x(p: WaveShape.Point) = left + p.x
        fun y(level: Float) = levelY(level, top, bottom)
        val scaleY = (bottom - top) / Command.MODE_COUNT

        wave.moveTo(x(points[0]), y(points[0].level))
        for (i in 0 until points.size - 1) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val h = p1.x - p0.x
            // Hermite → Bézier: c1 = p0 + m0·h/3, c2 = p1 − m1·h/3 (screen y grows downward).
            wave.cubicTo(
                x(p0) + h / 3, y(p0.level) - m[i] * h / 3 * scaleY,
                x(p1) - h / 3, y(p1.level) + m[i + 1] * h / 3 * scaleY,
                x(p1), y(p1.level),
            )
        }
        area.addPath(wave)
        area.lineTo(x(points.last()), bottom)
        area.lineTo(x(points.first()), bottom)
        area.close()
    }

    private fun describe(t: Timeline): String {
        val steps = t.segments.joinToString(comma) { if (it.mode == 0) tr("pause") else tr("mode {0}", it.mode) }
        val end = when (t.ending) {
            Timeline.Ending.STOPS -> tr("then stops")
            Timeline.Ending.LOOPS -> tr("then repeats")
            Timeline.Ending.HOLDS -> tr("then holds")
        }
        return tr("Preview: {0}, {1}", steps, end)
    }

    private companion object {
        /** Steps narrower than this blend into the curve; wider ones keep a plateau. */
        const val PLATEAU_MIN_DP = 44f
    }
}
