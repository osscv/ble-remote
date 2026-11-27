package com.example.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.bleremote.core.LiveLevels
import com.example.bleremote.core.ModeNames
import com.google.android.material.color.MaterialColors

/**
 * A tall pad of ten bands: Pause at the bottom, then Mode 1..9 upwards. With
 * [interactive], sliding a finger picks the level; otherwise it only shows the level
 * chosen by tilt or sound.
 */
class LevelPadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        fun onLevelTouched(level: Int)
        fun onReleased()
    }

    var listener: Listener? = null
    var interactive = true

    /** Level shown as active (0..9), or null for none. */
    var level: Int? = null
        set(value) {
            if (value != field) {
                field = value
                contentDescription = value?.let { "Level ${labelFor(it)}" } ?: "Live pad"
                invalidate()
            }
        }

    private var names = ModeNames.DEFAULT
    private val density = resources.displayMetrics.density
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var touching = false

    fun setNames(value: ModeNames) {
        names = value
        invalidate()
    }

    private fun labelFor(level: Int) = if (level == LiveLevels.PAUSED) "Pause" else names.mode(level)

    private fun levelAt(y: Float): Int {
        val bands = LiveLevels.MAX + 1
        val fromBottom = ((height - y) / height * bands).toInt()
        return fromBottom.coerceIn(0, LiveLevels.MAX)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || !isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val l = levelAt(event.y)
                if (!touching || l != level) {
                    if (l != level) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    touching = true
                    level = l
                    listener?.onLevelTouched(l)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                listener?.onReleased()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bands = LiveLevels.MAX + 1
        val gap = 3f * density
        val bandHeight = (height - gap * (bands - 1)) / bands
        val radius = 10f * density
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        val onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)
        val surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
        val active = level
        textPaint.textSize = 14f * density

        for (i in 0 until bands) {
            val top = height - (i + 1) * bandHeight - i * gap
            rect.set(0f, top, width.toFloat(), top + bandHeight)
            val filled = active != null && active != LiveLevels.PAUSED && i in 1..active
            bandPaint.color = when {
                i == active -> primary
                filled -> ColorUtils.setAlphaComponent(primary, 70 + 15 * i)
                else -> surface
            }
            canvas.drawRoundRect(rect, radius, radius, bandPaint)
            textPaint.color = if (i == active) onPrimary else onSurface
            textPaint.isFakeBoldText = i == active
            val label = labelFor(i)
            val baseline = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2
            canvas.drawText(label, 16f * density, baseline, textPaint)
        }
    }
}
