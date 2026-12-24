package com.osscv.bleremote.core

import java.util.Locale
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Geometry for drawing a program as a smooth wave: x is time, level is the mode (0 = pause).
 * Short steps become one smooth curve; long steps keep a flat plateau so durations stay
 * readable. Tangents follow Fritsch–Carlson, so the curve never overshoots its points
 * (it stays within 0..9 and never invents a dip or peak).
 */
object WaveShape {

    data class Point(val x: Float, val level: Float)

    /**
     * Control points across [width]. A step keeps a flat plateau (two points, with room to
     * curve at each end) only when it is long: at least [plateauMinWidth] wide and a sixth
     * of one cycle ([cycleSeconds], which differs from the total when a loop is drawn
     * repeated). Shorter steps get one point at their centre, so ramps, waves and quick
     * changes read as one smooth curve.
     */
    fun points(
        timeline: Timeline,
        width: Float,
        plateauMinWidth: Float,
        cycleSeconds: Int = timeline.totalSeconds,
    ): List<Point> {
        val total = timeline.totalSeconds
        val segments = timeline.segments
        if (segments.isEmpty() || total <= 0 || width <= 0f) return emptyList()

        val raw = mutableListOf(Point(0f, segments.first().mode.toFloat()))
        val smoothable = mutableListOf(false)
        var x = 0f
        for (segment in segments) {
            val w = width * segment.seconds / total
            val level = segment.mode.toFloat()
            if (w >= plateauMinWidth && segment.seconds * PLATEAU_SHARE >= cycleSeconds) {
                val inset = min(w * PLATEAU_INSET, plateauMinWidth / 2)
                raw += Point(x + inset, level)
                raw += Point(x + w - inset, level)
                smoothable += false
                smoothable += false
            } else {
                raw += Point(x + w / 2, level)
                smoothable += true
            }
            x += w
        }
        smoothRuns(raw, smoothable)
        // A stop falls to zero; loops and holds end level (the view marks them with ↻ / →).
        raw += when (timeline.ending) {
            Timeline.Ending.STOPS -> Point(width, 0f)
            Timeline.Ending.LOOPS, Timeline.Ending.HOLDS -> Point(width, segments.last().mode.toFloat())
        }

        // Keep x strictly increasing; points closer than MIN_GAP are merged into the later one.
        val result = mutableListOf<Point>()
        for (p in raw) {
            val last = result.lastOrNull()
            if (last != null && p.x - last.x < MIN_GAP) {
                if (result.size > 1) result[result.size - 1] = Point(maxOf(p.x, last.x), p.level)
            } else {
                result += p
            }
        }
        return result
    }

    /**
     * Rounds gradual runs (short steps that change by at most one mode, as in ramps and
     * waves) into a softer, wave-like line: two passes of a small blur, then rescaled so
     * the run keeps its true lowest and highest level. Jumps, pulses and pauses stay exact.
     */
    private fun smoothRuns(points: MutableList<Point>, smoothable: List<Boolean>) {
        fun gradual(i: Int) = kotlin.math.abs(points[i + 1].level - points[i].level) <= 1f
        var start = 0
        while (start < points.size) {
            if (!smoothable[start]) {
                start++
                continue
            }
            var end = start
            while (end + 1 < points.size && smoothable[end + 1] && gradual(end)) end++
            if (end - start >= 2) {
                val original = (start..end).map { points[it].level }
                var values = original
                repeat(SMOOTH_PASSES) {
                    values = values.indices.map { i ->
                        val prev = values[(i - 1).coerceAtLeast(0)]
                        val next = values[(i + 1).coerceAtMost(values.size - 1)]
                        0.25f * prev + 0.5f * values[i] + 0.25f * next
                    }
                }
                val oMin = original.min()
                val oMax = original.max()
                val sMin = values.min()
                val sMax = values.max()
                if (sMax - sMin > 1e-4f) {
                    for ((k, i) in (start..end).withIndex()) {
                        val level = oMin + (values[k] - sMin) * (oMax - oMin) / (sMax - sMin)
                        points[i] = points[i].copy(level = level)
                    }
                }
            }
            start = end + 1
        }
    }

    /** Monotone tangents (slope dLevel/dx) for each point. */
    fun tangents(points: List<Point>): FloatArray {
        val n = points.size
        val m = FloatArray(n)
        if (n < 2) return m
        val d = FloatArray(n - 1) { i ->
            (points[i + 1].level - points[i].level) / (points[i + 1].x - points[i].x)
        }
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] > 0f) (d[i - 1] + d[i]) / 2 else 0f
        for (i in 0 until n - 1) {
            if (d[i] == 0f) {
                m[i] = 0f
                m[i + 1] = 0f
                continue
            }
            val a = m[i] / d[i]
            val b = m[i + 1] / d[i]
            val s = a * a + b * b
            if (s > 9f) {
                val t = 3f / sqrt(s)
                m[i] = t * a * d[i]
                m[i + 1] = t * b * d[i]
            }
        }
        return m
    }

    /** The wave as the data of an SVG path; level 9 is at the top edge and a pause at the bottom. */
    fun svg(timeline: Timeline, width: Float, height: Float): String {
        val points = points(timeline.preview(), width, width / 6, timeline.totalSeconds)
        if (points.isEmpty()) return ""
        val m = tangents(points)
        val scale = height / Command.MODE_COUNT
        fun n(v: Float) = String.format(Locale.ROOT, "%.1f", v)
        fun at(x: Float, y: Float) = "${n(x)} ${n(y)}"
        return buildString {
            append("M").append(at(points[0].x, height - points[0].level * scale))
            for (i in 0 until points.size - 1) {
                val a = points[i]
                val b = points[i + 1]
                val h = (b.x - a.x) / 3
                append("C").append(at(a.x + h, height - (a.level + m[i] * h) * scale))
                append(" ").append(at(b.x - h, height - (b.level - m[i + 1] * h) * scale))
                append(" ").append(at(b.x, height - b.level * scale))
            }
        }
    }

    /** Level of the curve at [x], for tests and hit-testing. */
    fun levelAt(points: List<Point>, tangents: FloatArray, x: Float): Float {
        if (points.isEmpty()) return 0f
        if (x <= points.first().x) return points.first().level
        if (x >= points.last().x) return points.last().level
        val i = points.indexOfLast { it.x <= x }.coerceAtMost(points.size - 2)
        val p0 = points[i]
        val p1 = points[i + 1]
        val h = p1.x - p0.x
        val t = (x - p0.x) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * p0.level + (t3 - 2 * t2 + t) * h * tangents[i] +
            (-2 * t3 + 3 * t2) * p1.level + (t3 - t2) * h * tangents[i + 1]
    }

    private const val PLATEAU_INSET = 0.2f
    private const val PLATEAU_SHARE = 6
    private const val SMOOTH_PASSES = 2
    private const val MIN_GAP = 0.5f
}
