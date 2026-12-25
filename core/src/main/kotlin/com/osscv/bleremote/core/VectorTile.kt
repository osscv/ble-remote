package com.osscv.bleremote.core

import java.io.IOException

/**
 * A piece of map as data instead of a picture (the open "vector tile" format): named layers of things
 * with tags and a shape. Only the layers asked for are read. Never trusts the lengths in the file.
 */
class VectorTile private constructor(val layers: Map<String, Layer>) {

    class Layer(val extent: Int, val things: List<Thing>)

    /** [parts] are lists of x, y, x, y… in the units of [Layer.extent]; for an area each part is a ring. */
    class Thing(val shape: Shape, val tags: Map<String, String>, val parts: List<IntArray>) {

        /** Inside the area; holes in it do not count. */
        fun holds(x: Double, y: Double): Boolean {
            if (shape != Shape.AREA) return false
            var inside = false
            for (p in parts) {
                var j = p.size - 2
                for (i in p.indices step 2) {
                    if ((p[i + 1] > y) != (p[j + 1] > y) && x < (p[j] - p[i]).toDouble() * (y - p[i + 1]) / (p[j + 1] - p[i + 1]) + p[i]) inside = !inside
                    j = i
                }
            }
            return inside
        }

        /** How far the closest corner or edge is. */
        fun distance(x: Double, y: Double): Double {
            var best = Double.MAX_VALUE
            for (p in parts) {
                if (p.size == 2) best = minOf(best, Math.hypot(p[0] - x, p[1] - y))
                for (i in 0 until p.size - 2 step 2) best = minOf(best, off(x, y, p[i], p[i + 1], p[i + 2], p[i + 3]))
                if (shape == Shape.AREA && p.size > 4) best = minOf(best, off(x, y, p[p.size - 2], p[p.size - 1], p[0], p[1]))
            }
            return best
        }

        private fun off(x: Double, y: Double, ax: Int, ay: Int, bx: Int, by: Int): Double {
            val dx = (bx - ax).toDouble()
            val dy = (by - ay).toDouble()
            val len = dx * dx + dy * dy
            val t = if (len == 0.0) 0.0 else (((x - ax) * dx + (y - ay) * dy) / len).coerceIn(0.0, 1.0)
            return Math.hypot(x - ax - t * dx, y - ay - t * dy)
        }
    }

    enum class Shape { POINT, LINE, AREA }

    /** Reads the few parts of the format that are needed here. */
    private class Reader(private val b: ByteArray, private var at: Int, private val end: Int) {
        val more get() = at < end

        fun number(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                if (at >= end || shift > 63) throw IOException(tr("Broken map data"))
                val c = b[at++].toInt()
                value = value or ((c and 127).toLong() shl shift)
                if (c >= 0) return value
                shift += 7
            }
        }

        fun part(): Reader {
            val n = number()
            if (n < 0 || n > end - at) throw IOException(tr("Broken map data"))
            return Reader(b, at, at + n.toInt()).also { at += n.toInt() }
        }

        fun text() = String(b, at, end - at, Charsets.UTF_8).also { at = end }

        fun skip(kind: Int) {
            when (kind) {
                0 -> number()
                1 -> at += 8
                2 -> part()
                5 -> at += 4
                else -> throw IOException(tr("Broken map data"))
            }
            if (at > end) throw IOException(tr("Broken map data"))
        }
    }

    companion object {
        @Throws(IOException::class)
        fun read(bytes: ByteArray, wanted: Set<String>): VectorTile {
            val layers = mutableMapOf<String, Layer>()
            val all = Reader(bytes, 0, bytes.size)
            while (all.more) {
                val key = all.number().toInt()
                if (key == LAYER) layer(all.part(), wanted)?.let { (name, l) -> layers[name] = l } else all.skip(key and 7)
            }
            return VectorTile(layers)
        }

        private const val LAYER = 3 shl 3 or 2

        private fun layer(r: Reader, wanted: Set<String>): Pair<String, Layer>? {
            var name = ""
            var extent = 4096
            val keys = mutableListOf<String>()
            val values = mutableListOf<String?>()
            val things = mutableListOf<Reader>()
            while (r.more) {
                val key = r.number().toInt()
                when (key) {
                    1 shl 3 or 2 -> {
                        name = r.part().text()
                        if (name !in wanted) return null
                    }
                    2 shl 3 or 2 -> things += r.part()
                    3 shl 3 or 2 -> keys += r.part().text()
                    4 shl 3 or 2 -> values += value(r.part())
                    5 shl 3 -> extent = r.number().toInt().coerceIn(1, 1 shl 20)
                    else -> r.skip(key and 7)
                }
            }
            if (name !in wanted) return null
            return name to Layer(extent, things.mapNotNull { thing(it, keys, values) })
        }

        /** Texts are all that is used; numbers are kept as text where they are simple. */
        private fun value(r: Reader): String? {
            var text: String? = null
            while (r.more) {
                val key = r.number().toInt()
                when (key) {
                    1 shl 3 or 2 -> text = r.part().text()
                    4 shl 3, 5 shl 3, 7 shl 3 -> text = r.number().toString()
                    else -> r.skip(key and 7)
                }
            }
            return text
        }

        private fun thing(r: Reader, keys: List<String>, values: List<String?>): Thing? {
            val tags = mutableMapOf<String, String>()
            var shape: Shape? = null
            var drawn: Reader? = null
            while (r.more) {
                val key = r.number().toInt()
                when (key) {
                    2 shl 3 or 2 -> r.part().let { t ->
                        while (t.more) {
                            val k = keys.getOrNull(t.number().toInt())
                            val v = if (t.more) values.getOrNull(t.number().toInt()) else null
                            if (k != null && !v.isNullOrEmpty()) tags[k] = v
                        }
                    }
                    3 shl 3 -> shape = when (r.number().toInt()) { 1 -> Shape.POINT; 2 -> Shape.LINE; 3 -> Shape.AREA; else -> null }
                    4 shl 3 or 2 -> drawn = r.part()
                    else -> r.skip(key and 7)
                }
            }
            return Thing(shape ?: return null, tags, parts(drawn ?: return null))
        }

        private fun parts(r: Reader): List<IntArray> {
            val done = mutableListOf<IntArray>()
            var line = IntArray(16)
            var n = 0
            var x = 0
            var y = 0
            fun put() {
                if (n > 0) done += line.copyOf(n)
                n = 0
            }
            fun step(value: Long) = (value ushr 1).toInt() xor -(value and 1).toInt()
            while (r.more) {
                val command = r.number()
                val times = (command ushr 3).toInt()
                when ((command and 7).toInt()) {
                    1, 2 -> for (i in 0 until times) {
                        x += step(r.number())
                        y += step(r.number())
                        if ((command and 7) == 1L) put()
                        if (n + 2 > line.size) line = line.copyOf(line.size * 2)
                        line[n++] = x
                        line[n++] = y
                    }
                    7 -> {}
                    else -> throw IOException(tr("Broken map data"))
                }
            }
            put()
            return done
        }
    }
}
