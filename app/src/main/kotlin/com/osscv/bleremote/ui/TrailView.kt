package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command

/** The last levels as one line with the newest on the right, and how strong it may get. */
class TrailView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val line = Path()
    private val area = Path()
    private var levels: List<Int> = emptyList()
    private var ceiling = 0

    fun show(levels: List<Int>, ceiling: Int) {
        this.levels = levels
        this.ceiling = ceiling
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val on = color(R.attr.onStage)
        val dot = context.dp(5).toFloat()
        val stroke = context.dp(3).toFloat()
        val bottom = height - dot
        val unit = (bottom - dot) / Command.MODE_COUNT
        if (ceiling in 1 until Command.MODE_COUNT) {
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(on, 90)
            val y = bottom - ceiling * unit
            canvas.drawRect(0f, y - context.dp(1) / 2f, width.toFloat(), y + context.dp(1) / 2f, paint)
        }
        if (levels.isEmpty()) return
        val slot = width / SLOTS
        val end = width - dot * 2
        fun x(i: Int) = end - (levels.lastIndex - i) * slot
        fun y(i: Int) = bottom - levels[i] * unit
        line.reset()
        line.moveTo(x(0), y(0))
        // Through the middle between two levels, so the line is smooth and never swings past them.
        for (i in 1 until levels.lastIndex) line.quadTo(x(i), y(i), (x(i) + x(i + 1)) / 2, (y(i) + y(i + 1)) / 2)
        line.lineTo(end, y(levels.lastIndex))
        area.set(line)
        area.lineTo(end, height.toFloat())
        area.lineTo(x(0), height.toFloat())
        area.close()
        paint.style = Paint.Style.FILL
        paint.color = on
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), ColorUtils.setAlphaComponent(on, 80), ColorUtils.setAlphaComponent(on, 0), Shader.TileMode.CLAMP)
        canvas.drawPath(area, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = ColorUtils.setAlphaComponent(on, 190)
        canvas.drawPath(line, paint)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(on, 70)
        canvas.drawCircle(end, y(levels.lastIndex), dot * 2, paint)
        paint.color = on
        canvas.drawCircle(end, y(levels.lastIndex), dot, paint)
    }

    private companion object {
        const val SLOTS = 40f
    }
}
