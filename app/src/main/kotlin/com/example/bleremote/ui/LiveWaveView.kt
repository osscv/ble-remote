package com.example.bleremote.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.example.bleremote.core.Command
import com.example.bleremote.core.LiveWave
import com.example.bleremote.core.WaveShape
import kotlin.math.PI
import kotlin.math.sin

/**
 * The "now playing" wave: what has played scrolls off to the left, what comes next
 * approaches from the right, and a pulsing dot rides the curve at the present moment.
 * Height is the mode (pauses touch the baseline). It animates only while it is shown.
 */
class LiveWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Foreground colour, matching the card's text. */
    var color: Int = Color.BLACK
        set(value) {
            field = value
            invalidate()
        }

    /** When false (paused or stopping), the dot stops pulsing. */
    var playing: Boolean = true

    /** The monotonic clock the wave's times are on (replaceable for previews). */
    var clock: () -> Long = SystemClock::elapsedRealtime

    private var wave: LiveWave? = null
    private val density = resources.displayMetrics.density

    // The curve is built in time units (LiveWave.UNIT_MS) on x and pixels on y, then
    // scaled and scrolled each frame.
    private val basePath = Path()
    private val baseArea = Path()
    private val drawPath = Path()
    private val drawArea = Path()
    private val matrix = Matrix()
    private var points: List<WaveShape.Point> = emptyList()
    private var tangents = FloatArray(0)
    private var originMs = 0L
    private var builtUntilMs = 0L
    private var builtForHeight = 0
    private var targetWindowMs = LiveWave.DEFAULT_WINDOW_MS.toFloat()
    private var shownWindowMs = 0f
    private var lastFrameMs = 0L

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var fadeShaderWidth = 0
    private var fillShaderFor: Pair<Int, Int>? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setWave(value: LiveWave?) {
        if (value == wave) return
        wave = value
        builtUntilMs = 0L
        if (value != null) {
            targetWindowMs = value.windowMs().toFloat()
            if (shownWindowMs == 0f) shownWindowMs = targetWindowMs
        } else {
            shownWindowMs = 0f
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = wave ?: return
        if (width == 0 || height == 0) return
        val now = clock()
        val animate = ValueAnimator.areAnimatorsEnabled()

        // Ease the zoom when the step length changes, instead of jumping.
        val dt = (now - lastFrameMs).coerceIn(0, 100)
        lastFrameMs = now
        shownWindowMs = if (!animate || shownWindowMs == 0f) {
            targetWindowMs
        } else {
            shownWindowMs + (targetWindowMs - shownWindowMs) * (1 - Math.exp(-dt / 350.0)).toFloat()
        }
        val window = shownWindowMs
        val pxPerUnit = width * LiveWave.UNIT_MS / window
        val nowX = width * NOW_AT

        val stroke = 2.6f * density
        val top = paddingTop + stroke + PULSE_DP * density * 0.4f
        val bottom = height - paddingBottom - stroke / 2
        if (bottom <= top) return

        val futureMs = (window * (1 - NOW_AT)).toLong()
        if (builtForHeight != height || now + futureMs + 1_000 > builtUntilMs) {
            build(w, now + futureMs * 2 + 5_000, top, bottom, pxPerUnit)
        }

        val nowUnits = (now - originMs).toFloat() / LiveWave.UNIT_MS
        matrix.setScale(pxPerUnit, 1f)
        matrix.postTranslate(nowX - nowUnits * pxPerUnit, 0f)
        basePath.transform(matrix, drawPath)
        baseArea.transform(matrix, drawArea)

        val saved = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)

        // Baseline and a faint middle guide.
        linePaint.pathEffect = null
        linePaint.strokeWidth = 1f * density
        linePaint.color = ColorUtils.setAlphaComponent(color, 60)
        canvas.drawLine(0f, bottom, width.toFloat(), bottom, linePaint)

        if (fillShaderFor != color to height) {
            fillShaderFor = color to height
            fillPaint.shader = LinearGradient(
                0f, top, 0f, bottom,
                ColorUtils.setAlphaComponent(color, 80),
                ColorUtils.setAlphaComponent(color, 6),
                Shader.TileMode.CLAMP,
            )
        }
        strokePaint.strokeWidth = stroke

        // What has played: solid.
        canvas.save()
        canvas.clipRect(0f, 0f, nowX, height.toFloat())
        canvas.drawPath(drawArea, fillPaint)
        strokePaint.color = color
        canvas.drawPath(drawPath, strokePaint)
        canvas.restore()

        // What comes next: lighter.
        canvas.save()
        canvas.clipRect(nowX, 0f, width.toFloat(), height.toFloat())
        fillPaint.alpha = 110
        canvas.drawPath(drawArea, fillPaint)
        fillPaint.alpha = 255
        strokePaint.color = ColorUtils.setAlphaComponent(color, 120)
        canvas.drawPath(drawPath, strokePaint)
        canvas.restore()

        // Now: a hairline and a dot on the curve that pulses while playing.
        linePaint.color = ColorUtils.setAlphaComponent(color, 70)
        canvas.drawLine(nowX, top - PULSE_DP * density * 0.4f, nowX, bottom, linePaint)
        val level = WaveShape.levelAt(points, tangents, nowUnits).coerceIn(0f, Command.MODE_COUNT.toFloat())
        val y = bottom - (bottom - top) * level / Command.MODE_COUNT
        val dot = 4.5f * density
        if (playing && animate) {
            val phase = (now % PULSE_MS).toFloat() / PULSE_MS
            dotPaint.color = ColorUtils.setAlphaComponent(color, (110 * (1 - phase)).toInt())
            canvas.drawCircle(nowX, y, dot + PULSE_DP * density * phase, dotPaint)
            // A gentle shimmer on the stroke near the dot.
            val glow = 0.5f + 0.5f * sin(2 * PI * phase).toFloat()
            dotPaint.color = ColorUtils.setAlphaComponent(color, (40 + 40 * glow).toInt())
            canvas.drawCircle(nowX, y, dot * 1.9f, dotPaint)
        }
        dotPaint.color = color
        canvas.drawCircle(nowX, y, dot, dotPaint)

        // Fade both edges.
        if (fadeShaderWidth != width) {
            fadeShaderWidth = width
            fadePaint.shader = LinearGradient(
                0f, 0f, width.toFloat(), 0f,
                intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, 0.12f, 0.9f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fadePaint)
        canvas.restoreToCount(saved)

        if (animate && isShown) postInvalidateOnAnimation()
    }

    private fun build(w: LiveWave, untilMs: Long, top: Float, bottom: Float, pxPerUnit: Float) {
        basePath.reset()
        baseArea.reset()
        builtUntilMs = untilMs
        builtForHeight = height
        val (origin, timeline) = w.timeline(untilMs) ?: run {
            points = emptyList()
            tangents = FloatArray(0)
            return
        }
        originMs = origin
        val total = timeline.totalSeconds.toFloat()
        val windowUnits = (targetWindowMs / LiveWave.UNIT_MS).toInt().coerceAtLeast(1)
        // Steps wider than about 40 dp (and a sixth of the view) keep a flat top.
        points = WaveShape.points(timeline, total, PLATEAU_MIN_DP * density / pxPerUnit, windowUnits)
        tangents = WaveShape.tangents(points)
        if (points.isEmpty()) return
        val scaleY = (bottom - top) / Command.MODE_COUNT
        fun y(level: Float) = bottom - level * scaleY
        basePath.moveTo(points[0].x, y(points[0].level))
        for (i in 0 until points.size - 1) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val h = p1.x - p0.x
            basePath.cubicTo(
                p0.x + h / 3, y(p0.level) - tangents[i] * h / 3 * scaleY,
                p1.x - h / 3, y(p1.level) + tangents[i + 1] * h / 3 * scaleY,
                p1.x, y(p1.level),
            )
        }
        baseArea.addPath(basePath)
        baseArea.lineTo(points.last().x, bottom)
        baseArea.lineTo(points.first().x, bottom)
        baseArea.close()
    }

    private companion object {
        /** Where "now" sits, as a share of the width: more room for what comes next. */
        const val NOW_AT = 0.38f
        const val PULSE_MS = 1_600L
        const val PULSE_DP = 9f
        const val PLATEAU_MIN_DP = 40f
    }
}
