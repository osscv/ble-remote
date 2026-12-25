package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.osscv.bleremote.R
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.MapCamera
import com.osscv.bleremote.core.Mercator
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.PlacedTile
import com.osscv.bleremote.core.Spot
import kotlin.math.hypot
import kotlin.math.sqrt
import com.google.android.material.R as M

/**
 * The person's own spots, places and ways on a street map. Spots and ways are drawn here and never
 * leave the phone; [streets] only gets to know which part of the world is in view. Without it
 * there is a plain grid. North is up; one finger moves, two fingers or a double tap zoom.
 */
class MapView(
    context: Context,
    private val spots: List<Spot>,
    tracks: List<List<GeoPoint>>,
    private val places: List<PlaceMode> = emptyList(),
    private val streets: StreetTiles? = null,
    /** Where to start, as [look] gave it; otherwise everything fits in. */
    private val start: Pair<GeoPoint, Double>? = null,
    /** A small picture for each spot; 0 for none. */
    private val icon: (Spot) -> Int = { 0 },
) : View(context) {
    /** A tap: the spot that was hit, if any, and the point on the ground. */
    var onTap: (Spot?, GeoPoint) -> Unit = { _, _ -> }
    var onHold: (GeoPoint) -> Unit = {}

    /** Street pictures are missing because they could not be loaded, or are there again. */
    var onTrouble: (Boolean) -> Unit = {}

    /** Where the person is right now, once they asked for it. */
    var here: GeoPoint? = null
        set(value) {
            field = value
            invalidate()
        }

    /** The middle and the zoom. */
    val look: Pair<GeoPoint, Double>? get() = camera?.let { it.center to it.zoom }

    private val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(if (night) dark() else ColorMatrix().apply { setSaturation(0.85f) }) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = ResourcesCompat.getFont(context, R.font.jakarta_medium)
        strokeJoin = Paint.Join.ROUND
    }
    private val ways = tracks.map { t -> DoubleArray(t.size) { Mercator.x(t[it].lon) } to DoubleArray(t.size) { Mercator.y(t[it].lat) } }
    private val points = spots.map { it.center } + places.mapNotNull { it.spot } + tracks.flatten()
    private var camera: MapCamera? = null
    private var picked: Spot? = null
    private val path = Path()
    private val icons = mutableMapOf<Int, android.graphics.drawable.Drawable?>()
    private val taken = mutableListOf<RectF>()
    private val from = Rect()
    private val to = RectF()

    private val scroller = OverScroller(context)
    private var flingX = 0
    private var flingY = 0

    private val pinch = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoomAt(d.scaleFactor, d.focusX, d.focusY)
                return true
            }
        },
    ).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                scroller.forceFinished(true)
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                camera?.pan(-distanceX, -distanceY)
                invalidate()
                return true
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                flingX = 0
                flingY = 0
                scroller.fling(0, 0, velocityX.toInt(), velocityY.toInt(), -FAR, FAR, -FAR, FAR)
                postInvalidateOnAnimation()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val ground = camera?.at(e.x, e.y) ?: return false
                picked = spots.map { it to camera!!.place(it.center).let { (a, b) -> hypot(a - e.x, b - e.y) } }
                    .filter { (s, d) -> d <= maxOf(radius(s), context.dp(24).toFloat()) }.minByOrNull { it.second }?.first
                onTap(picked, ground)
                invalidate()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                zoomAt(2f, e.x, e.y)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (pinch.isInProgress) return
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                camera?.let { onHold(it.at(e.x, e.y)) }
            }
        },
    )

    init {
        contentDescription = spots.joinToString(". ") { "${it.name ?: context.getString(R.string.map_unnamed)}: ${it.sessions}" }.ifEmpty { context.getString(R.string.map_title) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        streets?.onChange = {
            post {
                onTrouble(streets?.trouble == true)
                invalidate()
            }
            if (streets?.trouble == true) postInvalidateDelayed(StreetTiles.RETRY_MS + 500)
        }
    }

    override fun onDetachedFromWindow() {
        streets?.want(emptyList())
        super.onDetachedFromWindow()
    }

    fun zoomBy(factor: Float) = zoomAt(factor, width / 2f, height / 2f)

    /** Everything in view again. */
    fun fit() {
        camera?.let(::fitIn)
        invalidate()
    }

    fun go(at: GeoPoint, zoom: Double = 15.0) {
        camera?.look(at, zoom)
        invalidate()
    }

    private fun fitIn(c: MapCamera) = if (points.isEmpty()) c.look(WORLD, MapCamera.FARTHEST) else c.fit(points, context.dp(44).toFloat(), covered = context.dp(TOOLS).toFloat())

    private fun zoomAt(factor: Float, x: Float, y: Float) {
        camera?.zoomBy(factor, x, y)
        invalidate()
    }

    private fun radius(s: Spot) = context.dp(11) + context.dp(11) * sqrt(s.sessions / spots.maxOf { it.sessions }.toFloat())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val before = look ?: start
        camera = MapCamera(w.toFloat(), h.toFloat(), resources.displayMetrics.density).also { c -> if (before != null) c.look(before.first, before.second) else fitIn(c) }
    }

    override fun computeScroll() {
        if (!scroller.computeScrollOffset()) return
        camera?.pan((scroller.currX - flingX).toFloat(), (scroller.currY - flingY).toFloat())
        flingX = scroller.currX
        flingY = scroller.currY
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = camera ?: return
        val primary = color(androidx.appcompat.R.attr.colorPrimary)
        val ink = color(M.attr.colorOnSurface)
        val paper = color(M.attr.colorSurfaceContainerLowest)
        // The bar shows how far things are apart; without streets a grid as wide helps with that too.
        val (metres, bar) = c.bar(width * 0.3f)
        if (streets == null) grid(canvas, bar) else streets(canvas, c)

        for (p in places) {
            val spot = p.spot ?: continue
            val (x, y) = c.place(spot)
            val r = c.pixels(p.radius.toDouble(), spot)
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(primary, 36)
            canvas.drawCircle(x, y, r, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        for ((xs, ys) in ways) {
            path.rewind()
            for (i in xs.indices) if (i == 0) path.moveTo(c.left(xs[i]), c.top(ys[i])) else path.lineTo(c.left(xs[i]), c.top(ys[i]))
            paint.strokeWidth = context.dp(6).toFloat()
            paint.color = ColorUtils.setAlphaComponent(paper, 200)
            canvas.drawPath(path, paint)
            paint.strokeWidth = context.dp(3).toFloat()
            paint.color = ColorUtils.setAlphaComponent(primary, if (ways.size > 1) 190 else 255)
            canvas.drawPath(path, paint)
        }

        label.textAlign = Paint.Align.CENTER
        // Names keep clear of each other and of the circles; where there is no room, zooming in shows them.
        taken.clear()
        for (s in spots) c.place(s.center).let { (x, y) -> radius(s).let { r -> taken += RectF(x - r, y - r, x + r, y + r) } }
        for (p in places) {
            // Those with sessions are drawn as spots below.
            if (p.spot == null || spots.any { it.name == p.name }) continue
            val (x, y) = c.place(p.spot!!)
            dot(canvas, x, y, context.dp(5).toFloat(), paper, primary)
            name(canvas, p.name, x, y, context.dp(5).toFloat(), ink, paper)
        }
        val byUse = spots.sortedWith(compareByDescending<Spot> { it == picked }.thenByDescending { it.sessions })
        for (s in byUse.reversed()) {
            val (x, y) = c.place(s.center)
            val r = radius(s)
            dot(canvas, x, y, r, paper, if (picked == null || s == picked) primary else ColorUtils.blendARGB(paper, primary, 0.45f))
            picture(canvas, icon(s), x, y, r * 0.62f, paper)
        }
        for (s in byUse) s.name?.let { n -> c.place(s.center).let { (x, y) -> name(canvas, n, x, y, radius(s), ink, paper, must = s == picked) } }
        here?.let {
            val (x, y) = c.place(it)
            dot(canvas, x, y, context.dp(7).toFloat(), paper, ContextCompat.getColor(context, Hue.MINT.ink))
        }

        val left = context.dp(16).toFloat()
        val top = context.dp(16).toFloat() - label.ascent()
        label.textAlign = Paint.Align.LEFT
        halo(canvas, if (metres < 1_000) "$metres m" else "${metres / 1_000} km", left, top, ink, paper)
        val line = top + context.dp(8)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(5).toFloat()
        paint.color = ColorUtils.setAlphaComponent(paper, 220)
        canvas.drawLine(left, line, left + bar, line, paint)
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = ink
        canvas.drawLine(left, line, left + bar, line, paint)
    }

    private fun grid(canvas: Canvas, step: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = color(M.attr.colorOutlineVariant)
        val (x0, y0) = points.firstOrNull()?.let { camera!!.place(it) } ?: (0f to 0f)
        var x = ((x0 % step) + step) % step
        while (x < width) { canvas.drawLine(x, 0f, x, height.toFloat(), paint); x += step }
        var y = ((y0 % step) + step) % step
        while (y < height) { canvas.drawLine(0f, y, width.toFloat(), y, paint); y += step }
    }

    private fun streets(canvas: Canvas, c: MapCamera) {
        val tiles = c.tiles()
        streets!!.want(tiles.map { it.tile })
        for (t in tiles) tile(canvas, t)
    }

    /** The picture itself, or a part of the one farther out until it is there. */
    private fun tile(canvas: Canvas, t: PlacedTile) {
        var at = t.tile
        var parts = 1
        to.set(t.left, t.top, t.left + t.size, t.top + t.size)
        while (parts <= 32) {
            val bitmap = streets!![at]
            if (bitmap != null) {
                val w = bitmap.width / parts
                val h = bitmap.height / parts
                val x = t.tile.x % parts * w
                val y = t.tile.y % parts * h
                from.set(x, y, x + w, y + h)
                canvas.drawBitmap(bitmap, from, to, picture)
                return
            }
            at = at.parent ?: return
            parts *= 2
        }
    }

    private fun dot(canvas: Canvas, x: Float, y: Float, r: Float, rim: Int, fill: Int) {
        paint.style = Paint.Style.FILL
        paint.color = rim
        canvas.drawCircle(x, y, r + context.dp(2), paint)
        paint.color = fill
        canvas.drawCircle(x, y, r, paint)
    }

    private fun picture(canvas: Canvas, id: Int, x: Float, y: Float, half: Float, tint: Int) {
        if (id == 0) return
        val d = icons.getOrPut(id) { ContextCompat.getDrawable(context, id)?.mutate() } ?: return
        d.setTint(tint)
        d.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
        d.draw(canvas)
    }

    /** Below its circle of [r], or else above or beside it. */
    private fun name(canvas: Canvas, text: String, x: Float, y: Float, r: Float, ink: Int, paper: Int, must: Boolean = false) {
        val half = label.measureText(text) / 2 + context.dp(3)
        val high = label.descent() - label.ascent()
        val gap = context.dp(3)
        // Kept readable at the edge, but only while its spot is in view.
        val at = if (x in 0f..width.toFloat()) x.coerceIn(half, (width - half).coerceAtLeast(half)) else x
        val spaces = listOf(at to y + r + gap, at to y - r - gap - high, x + r + gap + half to y - high / 2, x - r - gap - half to y - high / 2)
            .map { (cx, top) -> RectF(cx - half, top, cx + half, top + high) }
        val free = spaces.filterIndexed { i, s -> (i < 2 || s.left >= 0 && s.right <= width) && taken.none { RectF.intersects(it, s) } }.firstOrNull() ?: if (must) spaces[0] else return
        taken += free
        halo(canvas, text, free.centerX(), free.top - label.ascent(), ink, paper)
    }

    /** Letters with a light rim, so they can be read on any street. */
    private fun halo(canvas: Canvas, text: String, x: Float, y: Float, ink: Int, paper: Int) {
        label.style = Paint.Style.STROKE
        label.strokeWidth = context.dp(4).toFloat()
        label.color = ColorUtils.setAlphaComponent(paper, 230)
        canvas.drawText(text, x, y, label)
        label.style = Paint.Style.FILL
        label.color = ink
        canvas.drawText(text, x, y, label)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (camera == null) return false
        // The map moves, not the page it is on.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    private companion object {
        const val FAR = 100_000

        /** The buttons that lie on the right of the map, in dp. */
        const val TOOLS = 48

        /** Shows all lived-in parts when there is nothing to fit in. */
        val WORLD = GeoPoint(25.0, 15.0)

        /** Light streets for a dark screen: brightness turned around, colours kept. */
        fun dark() = ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)).apply {
            postConcat(ColorMatrix(floatArrayOf(-0.574f, 1.43f, 0.144f, 0f, 0f, 0.426f, 0.43f, 0.144f, 0f, 0f, 0.426f, 1.43f, -0.856f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
            postConcat(ColorMatrix().apply { setSaturation(0.5f) })
            postConcat(ColorMatrix(floatArrayOf(0.78f, 0f, 0f, 0f, 16f, 0f, 0.78f, 0f, 0f, 20f, 0f, 0f, 0.78f, 0f, 16f, 0f, 0f, 0f, 1f, 0f)))
        }
    }
}
