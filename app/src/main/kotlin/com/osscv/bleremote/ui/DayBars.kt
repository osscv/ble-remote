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
import com.google.android.material.R as M

/**
 * One value for each day or month, in one colour. The highest one carries its number;
 * touching any other shows that one instead.
 */
class DayBars(
    context: Context,
    private val values: List<Float>,
    /** Shown below; an empty one is left out. */
    private val names: List<String>,
    /** Read out and shown when touched, e.g. "Mon 3 March: 1.2k tokens". */
    private val details: List<String>,
    private val format: (Float) -> String,
    private val onIndex: (Int) -> Unit = {},
    private val onPick: (String) -> Unit = {},
) : View(context) {
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
    }
    private val rect = RectF()
    private var picked = -1

    init {
        contentDescription = details.filterIndexed { i, _ -> values[i] > 0 }.joinToString(". ").ifEmpty { context.getString(R.string.chart_nothing) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val slot = width / values.size.toFloat()
        val barWidth = minOf(slot - context.dp(2), context.dp(22).toFloat())
        val textHeight = label.descent() - label.ascent()
        val top = textHeight + context.dp(4)
        val bottom = height - textHeight - context.dp(6)
        val most = values.max().coerceAtLeast(0.0001f)
        val shown = if (picked in values.indices) picked else values.indexOf(values.max()).takeIf { values.max() > 0 } ?: -1
        bar.color = color(M.attr.colorOutlineVariant)
        canvas.drawRect(0f, bottom, width.toFloat(), bottom + context.dp(1), bar)
        val fill = color(androidx.appcompat.R.attr.colorPrimary)
        for ((i, value) in values.withIndex()) {
            val x = slot * (i + 0.5f)
            if (value > 0) {
                val h = maxOf((bottom - top) * value / most, context.dp(3).toFloat())
                bar.color = if (picked < 0 || i == picked) fill else ColorUtils.setAlphaComponent(fill, 110)
                val r = minOf(barWidth / 2, context.dp(4).toFloat())
                rect.set(x - barWidth / 2, bottom - h, x + barWidth / 2, bottom + r)
                canvas.save()
                canvas.clipRect(0f, 0f, width.toFloat(), bottom)
                canvas.drawRoundRect(rect, r, r, bar)
                canvas.restore()
                if (i == shown) {
                    val words = format(value)
                    label.color = color(M.attr.colorOnSurface)
                    val half = label.measureText(words) / 2
                    canvas.drawText(words, x.coerceIn(half, width - half), bottom - h - context.dp(4) - label.descent(), label)
                }
            }
            val name = names.getOrNull(i).orEmpty()
            if (name.isNotEmpty()) {
                label.color = color(M.attr.colorOnSurfaceVariant)
                val half = label.measureText(name) / 2
                canvas.drawText(name, x.coerceIn(half, width - half), height - label.descent(), label)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val i = (event.x / width * values.size).toInt().coerceIn(values.indices)
                if (i != picked) {
                    picked = i
                    onIndex(i)
                    onPick(details[i])
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
