package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.core.DrawnLoop
import com.osscv.bleremote.core.LiveLevels
import kotlin.math.roundToInt

/**
 * A sheet to draw on: the height of the finger is the level while drawing, and when it
 * is lifted the drawing plays over and over. A dot shows where it is.
 */
class DrawPadView(context: Context) : View(context) {

    interface Listener {
        fun onDrawStart()
        fun onLevel(level: Int)
        fun onDrawEnd(loop: DrawnLoop)
    }

    var listener: Listener? = null
    val loop = DrawnLoop()

    /** Position in the drawing while it plays, or null. */
    var playheadMs: Long? = null
        set(value) {
            field = value
            invalidate()
        }

    private val trail = mutableListOf<Triple<Float, Float, Long>>()
    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = context.dp(6).toFloat()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        pathEffect = DashPathEffect(floatArrayOf(context.dp(4).toFloat(), context.dp(6).toFloat()), 0f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * resources.displayMetrics.scaledDensity }
    private var startedAt = 0L

    init {
        background = StageDrawable.of(context, corner = 28, reach = 460)
        label.typeface = ResourcesCompat.getFont(context, com.osscv.bleremote.R.font.jakarta_medium)
        contentDescription = context.getString(com.osscv.bleremote.R.string.draw_description)
    }

    fun clear() {
        loop.clear()
        trail.clear()
        path.reset()
        playheadMs = null
    }

    private fun levelFor(y: Float): Int = ((1 - y / height) * (LiveLevels.MAX + 0.6f)).roundToInt().coerceIn(0, LiveLevels.MAX)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                clear()
                startedAt = now
                path.moveTo(event.x, event.y)
                listener?.onDrawStart()
                mark(event.x, event.y, 0)
            }
            MotionEvent.ACTION_MOVE -> {
                path.lineTo(event.x, event.y)
                mark(event.x, event.y, now - startedAt)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> listener?.onDrawEnd(loop)
        }
        invalidate()
        return true
    }

    private fun mark(x: Float, y: Float, at: Long) {
        val level = levelFor(y)
        loop.add(at, level)
        trail += Triple(x, y, at)
        listener?.onLevel(level)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val primary = color(com.osscv.bleremote.R.attr.onStage)
        guide.color = ColorUtils.setAlphaComponent(primary, 70)
        label.color = color(com.osscv.bleremote.R.attr.onStageSoft)
        for (l in listOf(3, 6, 9)) {
            val y = height * (1 - l / (LiveLevels.MAX + 0.6f))
            canvas.drawLine(context.dp(16).toFloat(), y, width - context.dp(16).toFloat(), y, guide)
            canvas.drawText(l.toString(), context.dp(16).toFloat(), y - context.dp(4), label)
        }
        if (trail.isEmpty()) {
            label.textAlign = Paint.Align.CENTER
            canvas.drawText(context.getString(com.osscv.bleremote.R.string.draw_empty), width / 2f, height / 2f, label)
            label.textAlign = Paint.Align.LEFT
            return
        }
        line.color = ColorUtils.setAlphaComponent(primary, if (playheadMs == null) 255 else 130)
        canvas.drawPath(path, line)
        val at = playheadMs?.let { it % loop.durationMs.coerceAtLeast(1) } ?: return
        val spot = trail.last { it.third <= at || it === trail.first() }
        fill.color = ColorUtils.setAlphaComponent(primary, 60)
        canvas.drawCircle(spot.first, spot.second, context.dp(18).toFloat(), fill)
        fill.color = primary
        canvas.drawCircle(spot.first, spot.second, context.dp(9).toFloat(), fill)
    }
}
