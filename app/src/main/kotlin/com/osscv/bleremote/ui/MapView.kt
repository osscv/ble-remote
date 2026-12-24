package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.MapFrame
import com.osscv.bleremote.core.Spot
import kotlin.math.hypot
import kotlin.math.sqrt
import com.google.android.material.R as M

/**
 * The person's own spots and ways, drawn by the app itself. There is no map behind them on
 * purpose: every online map would learn from its own server where the person is. North is up;
 * two fingers zoom, one moves it.
 */
class MapView(context: Context, private val spots: List<Spot>, private val tracks: List<List<GeoPoint>>, private val onPick: (Spot?) -> Unit = {}) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
    }
    private val points = spots.map { it.center } + tracks.flatten()
    private var frame: MapFrame? = null
    private var zoom = 1f
    private var dx = 0f
    private var dy = 0f
    private var picked: Spot? = null
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val pinch = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoomAt(d.scaleFactor, d.focusX, d.focusY)
                moved = true
                return true
            }
        },
    )

    init {
        contentDescription = spots.joinToString(". ") { "${it.name ?: context.getString(R.string.map_unnamed)}: ${it.sessions}" }.ifEmpty { context.getString(R.string.chart_nothing) }
    }

    fun zoomBy(factor: Float) = zoomAt(factor, width / 2f, height / 2f)

    private fun zoomAt(factor: Float, x: Float, y: Float) {
        val next = (zoom * factor).coerceIn(1f, 60f)
        dx = x - (x - dx) * next / zoom
        dy = y - (y - dy) * next / zoom
        zoom = next
        if (zoom == 1f) {
            dx = 0f
            dy = 0f
        }
        invalidate()
    }

    private fun at(p: GeoPoint): Pair<Float, Float> = frame!!.place(p).let { (x, y) -> x * zoom + dx to y * zoom + dy }

    private fun radius(s: Spot) = context.dp(8) + context.dp(16) * sqrt(s.sessions / spots.maxOf { it.sessions }.toFloat())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (points.isNotEmpty() && w > 0 && h > 0) frame = MapFrame(points, w.toFloat(), h.toFloat(), context.dp(44).toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        val primary = color(androidx.appcompat.R.attr.colorPrimary)
        val ink = color(M.attr.colorOnSurface)
        // A faint grid as wide as the scale bar gives a feeling for distance.
        val (metres, base) = f.bar(width * 0.3f / zoom)
        val bar = base * zoom
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = color(M.attr.colorOutlineVariant)
        var x = ((dx % bar) + bar) % bar
        while (x < width) { canvas.drawLine(x, 0f, x, height.toFloat(), paint); x += bar }
        var y = ((dy % bar) + bar) % bar
        while (y < height) { canvas.drawLine(0f, y, width.toFloat(), y, paint); y += bar }

        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = context.dp(3).toFloat()
        paint.color = ColorUtils.setAlphaComponent(primary, if (tracks.size > 1) 150 else 255)
        for (t in tracks) {
            val path = Path()
            t.forEachIndexed { i, p -> at(p).let { (a, b) -> if (i == 0) path.moveTo(a, b) else path.lineTo(a, b) } }
            canvas.drawPath(path, paint)
        }
        for (s in spots.sortedByDescending { it.sessions }) {
            val (cx, cy) = at(s.center)
            val r = radius(s)
            paint.style = Paint.Style.FILL
            paint.color = color(M.attr.colorSurfaceContainerLowest)
            canvas.drawCircle(cx, cy, r + context.dp(2), paint)
            paint.color = if (picked == null || s == picked) primary else ColorUtils.blendARGB(color(M.attr.colorSurfaceContainerLowest), primary, 0.45f)
            canvas.drawCircle(cx, cy, r, paint)
            val name = s.name ?: continue
            label.textAlign = Paint.Align.CENTER
            label.color = ink
            canvas.drawText(name, cx.coerceIn(label.measureText(name) / 2, (width - label.measureText(name) / 2).coerceAtLeast(label.measureText(name) / 2)), cy + r + context.dp(4) - label.ascent(), label)
        }
        // Scale
        val left = context.dp(14).toFloat()
        val bottom = height - context.dp(14).toFloat()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = ink
        canvas.drawLine(left, bottom, left + bar, bottom, paint)
        label.textAlign = Paint.Align.LEFT
        label.color = ink
        canvas.drawText(Geo.metres(metres), left, bottom - context.dp(6), label)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (frame == null) return false
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                moved = false
                // Unzoomed, one finger scrolls the page.
                parent?.requestDisallowInterceptTouchEvent(zoom > 1f)
            }
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1 && !pinch.isInProgress && zoom > 1f) {
                if (!moved && hypot(event.x - lastX, event.y - lastY) < slop) return true
                moved = true
                dx += event.x - lastX
                dy += event.y - lastY
                lastX = event.x
                lastY = event.y
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // The finger that stays goes on from where it is.
                val i = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(i)
                lastY = event.getY(i)
            }
            MotionEvent.ACTION_UP -> if (!moved && hypot(event.x - lastX, event.y - lastY) < slop) {
                picked = spots.map { it to at(it.center).let { (a, b) -> hypot(a - event.x, b - event.y) } }
                    .filter { (s, d) -> d <= maxOf(radius(s), context.dp(24).toFloat()) }.minByOrNull { it.second }?.first
                onPick(picked)
                invalidate()
            }
        }
        return true
    }
}
