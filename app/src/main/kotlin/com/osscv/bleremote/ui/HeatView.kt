package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.RecordFilter
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import com.google.android.material.R as M

/** When it happens: weekdays down, the time of day across. The stronger the colour, the more often. */
class HeatView(context: Context, private val counts: List<List<Int>>, private val onPick: (day: DayOfWeek, block: Int, count: Int) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
    }
    private val rect = RectF()
    private val most = counts.maxOf { it.max() }.coerceAtLeast(1)
    private var picked: Pair<Int, Int>? = null
    private val left = context.dp(38).toFloat()
    private val bottom = context.dp(20).toFloat()

    init {
        contentDescription = counts.flatMapIndexed { d, row -> row.mapIndexed { b, n -> Triple(d, b, n) } }.filter { it.third > 0 }.sortedByDescending { it.third }.take(5)
            .joinToString(". ") { (d, b, n) -> "${name(d, TextStyle.FULL)} ${RecordFilter.blockLabel(b)}: $n" }.ifEmpty { context.getString(R.string.chart_nothing) }
    }

    private fun name(d: Int, style: TextStyle) = DayOfWeek.of(d + 1).getDisplayName(style, Locale.getDefault())

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = (width - left) / 8
        val h = (height - bottom) / 7
        val gap = context.dp(2).toFloat()
        val r = context.dp(4).toFloat()
        val empty = color(M.attr.colorSurfaceContainerHigh)
        val full = color(androidx.appcompat.R.attr.colorPrimary)
        label.color = color(M.attr.colorOnSurfaceVariant)
        for (d in 0..6) {
            label.textAlign = Paint.Align.LEFT
            canvas.drawText(name(d, TextStyle.SHORT), 0f, h * d + h / 2 - (label.ascent() + label.descent()) / 2, label)
            for (b in 0..7) {
                val n = counts[d][b]
                rect.set(left + w * b + gap / 2, h * d + gap / 2, left + w * (b + 1) - gap / 2, h * (d + 1) - gap / 2)
                paint.style = Paint.Style.FILL
                paint.color = if (n == 0) empty else ColorUtils.blendARGB(empty, full, 0.3f + 0.7f * n / most)
                canvas.drawRoundRect(rect, r, r, paint)
                if (picked == d to b) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = context.dp(2).toFloat()
                    paint.color = color(M.attr.colorOnSurface)
                    canvas.drawRoundRect(rect, r, r, paint)
                }
            }
        }
        for (b in 0..8 step 2) {
            label.textAlign = if (b == 8) Paint.Align.RIGHT else if (b == 0) Paint.Align.LEFT else Paint.Align.CENTER
            canvas.drawText("%02d".format(b * 3), left + w * b, height - label.descent(), label)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_MOVE) return super.onTouchEvent(event)
        if (event.x < left || event.y > height - bottom) return true
        val cell = (event.y / ((height - bottom) / 7)).toInt().coerceIn(0, 6) to ((event.x - left) / ((width - left) / 8)).toInt().coerceIn(0, 7)
        if (cell != picked) {
            picked = cell
            onPick(DayOfWeek.of(cell.first + 1), cell.second, counts[cell.first][cell.second])
            invalidate()
        }
        return true
    }
}
