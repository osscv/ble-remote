package com.osscv.bleremote.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.R as M
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands

/**
 * STOP. Always in the same place: calm while nothing plays, a large red pill with a softly
 * pulsing ring while something does, and it says so while it is stopping.
 */
class StopButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    enum class State { IDLE, PLAYING, STOPPING }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.white) }
    private val shape = RectF()
    private val disc = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val icon = ImageView(context).apply {
        setImageResource(R.drawable.ic_stop)
        background = disc
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val label = TextView(context).apply {
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_bold)
        letterSpacing = 0.12f
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var pulse = 0f
    private val beat = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1_800
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    var state = State.IDLE
        set(value) {
            if (value == field) return
            field = value
            style()
        }

    init {
        setWillNotDraw(false)
        // Held down it is "Emergency off": see RemoteCommands.emergency.
        setOnLongClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            RemoteCommands.emergency(context)
            true
        }
        ViewCompat.replaceAccessibilityAction(this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK, context.getString(R.string.emergency_title), null)
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.stop_description)
        foreground = context.getDrawable(R.drawable.stop_ripple)
        addView(icon)
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        style()
    }

    private fun style() {
        val on = state != State.IDLE
        val red = context.getColor(R.color.stop_red)
        val size = context.dp(if (on) 50 else 38)
        icon.layoutParams = LayoutParams(size, size, Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = context.dp(if (on) 9 else 7) }
        val pad = size * 3 / 11
        icon.setPadding(pad, pad, pad, pad)
        disc.setColor(if (on) context.getColor(R.color.white) else color(M.attr.colorErrorContainer))
        icon.imageTintList = ColorStateList.valueOf(if (on) red else color(M.attr.colorOnErrorContainer))
        label.setText(if (state == State.STOPPING) R.string.state_stopping else R.string.stop)
        label.textSize = if (on) 19f else 15f
        label.setTextColor(if (on) context.getColor(R.color.white) else color(M.attr.colorOnSurface))
        minimumHeight = context.dp(if (on) 68 else 52)
        layoutParams?.let { it.height = minimumHeight; layoutParams = it }
        shade()
        if (state == State.PLAYING && isAttachedToWindow) beat.start() else beat.cancel()
        if (state != State.PLAYING) pulse = 0f
        invalidate()
    }

    private fun shade() {
        if (state == State.IDLE) {
            fill.shader = null
            fill.color = color(M.attr.colorSurfaceContainerHigh)
        } else {
            fill.shader = LinearGradient(0f, 0f, width.toFloat().coerceAtLeast(1f), height.toFloat(), context.getColor(R.color.stop_light), context.getColor(R.color.stop_deep), Shader.TileMode.CLAMP)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shade()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (state == State.PLAYING) beat.start()
    }

    override fun onDetachedFromWindow() {
        beat.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        shape.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(shape, height / 2f, height / 2f, fill)
        if (state != State.PLAYING) return
        // A ring that grows out of the white disc and fades; at rest it is a quiet halo.
        val x = (icon.left + icon.right) / 2f
        val y = (icon.top + icon.bottom) / 2f
        val r = icon.width / 2f
        ring.color = ColorUtils.setAlphaComponent(ring.color, 46)
        canvas.drawCircle(x, y, r + context.dp(5), ring)
        ring.color = ColorUtils.setAlphaComponent(ring.color, (70 * (1 - pulse)).toInt())
        canvas.save()
        canvas.clipRect(shape)
        canvas.drawCircle(x, y, r + context.dp(5) + context.dp(22) * pulse, ring)
        canvas.restore()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }
}
