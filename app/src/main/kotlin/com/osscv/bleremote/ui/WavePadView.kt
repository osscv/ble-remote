package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DrawnWave
import com.osscv.bleremote.core.Durations

/** A wave to draw with the finger: from left to right is time, up is stronger. Any part can be drawn again. */
class WavePadView(context: Context, wave: DrawnWave) : View(context) {

    var wave: DrawnWave = wave
        set(value) {
            field = value
            describe()
            invalidate()
        }

    /** Told once a stroke is finished, with how the wave was before it. */
    var onStroke: ((before: DrawnWave) -> Unit)? = null

    /** 0..1 while the wave plays, or null. */
    var playhead: Float? = null
        set(value) {
            field = value
            invalidate()
        }

    private var before = wave
    private var lastX = 0f
    private var lastLevel = 0f
    private val path = Path()
    private val area = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = context.dp(4).toFloat()
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
    }
    private val left get() = context.dp(28).toFloat()
    private val right get() = width - context.dp(14).toFloat()
    private val top get() = context.dp(18).toFloat()
    private val bottom get() = height - context.dp(30).toFloat()

    init {
        background = StageDrawable.of(context, corner = 28, reach = 460)
        describe()
    }

    private fun describe() {
        contentDescription = context.getString(
            R.string.wave_pad, Durations.short(wave.seconds),
            (0..4).joinToString(", ") { Math.round(wave.points[it * (wave.points.size - 1) / 4]).toString() },
        )
    }

    private fun x(event: MotionEvent) = ((event.x - left) / (right - left)).coerceIn(0f, 1f)
    private fun level(event: MotionEvent) = ((bottom - event.y) / (bottom - top) * Command.MODE_COUNT).coerceIn(0f, Command.MODE_COUNT.toFloat())

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                before = wave
                lastX = x(event)
                lastLevel = level(event)
                wave = wave.draw(lastX, lastLevel, lastX, lastLevel)
            }
            MotionEvent.ACTION_MOVE -> {
                val x = x(event)
                val y = level(event)
                wave = wave.draw(lastX, lastLevel, x, y)
                lastX = x
                lastLevel = y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (wave != before) onStroke?.invoke(before)
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val on = color(R.attr.onStage)
        label.color = color(R.attr.onStageSoft)
        fill.color = ColorUtils.setAlphaComponent(on, 45)
        for (l in listOf(0, 3, 6, 9)) {
            val y = bottom - (bottom - top) * l / Command.MODE_COUNT
            canvas.drawRect(left, y, right, y + context.dp(1), fill)
            canvas.drawText(l.toString(), context.dp(12).toFloat(), y + label.textSize / 3, label)
        }
        for (i in 0..4) {
            val words = Durations.short(wave.seconds * i / 4)
            val at = left + (right - left) * i / 4
            val w = label.measureText(words)
            canvas.drawText(words, (at - w / 2).coerceIn(left, right - w), height - context.dp(10).toFloat(), label)
        }
        path.rewind()
        wave.points.forEachIndexed { i, p ->
            val x = left + (right - left) * i / (wave.points.size - 1)
            val y = bottom - (bottom - top) * p / Command.MODE_COUNT
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        area.set(path)
        area.lineTo(right, bottom)
        area.lineTo(left, bottom)
        area.close()
        fill.color = ColorUtils.setAlphaComponent(on, 40)
        canvas.drawPath(area, fill)
        line.color = on
        canvas.drawPath(path, line)
        if (wave.empty) {
            val words = context.getString(R.string.wave_empty)
            canvas.drawText(words, (width - label.measureText(words)) / 2, height / 2f, label)
        }
        playhead?.let {
            fill.color = ColorUtils.setAlphaComponent(on, 200)
            val x = left + (right - left) * it
            canvas.drawRect(x, top, x + context.dp(2), bottom, fill)
        }
    }
}
