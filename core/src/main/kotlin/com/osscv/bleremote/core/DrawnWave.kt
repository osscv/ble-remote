package com.osscv.bleremote.core

import kotlin.math.roundToInt

/**
 * A wave drawn by hand: levels over time, as [POINTS] evenly spaced values from 0 (pause)
 * to 9. Every change makes a new one, so undo is just going back.
 */
data class DrawnWave(val points: List<Float>, val seconds: Int = 60) {

    /** Draws from one place to another; x is 0..1 over the time, y a level 0..9. */
    fun draw(fromX: Float, fromLevel: Float, toX: Float, toLevel: Float): DrawnWave {
        val a = index(fromX)
        val b = index(toX)
        val out = points.toMutableList()
        if (a == b) {
            out[b] = level(toLevel)
        } else {
            for (i in minOf(a, b)..maxOf(a, b)) out[i] = level(fromLevel + (toLevel - fromLevel) * (i - a) / (b - a))
        }
        return copy(points = out)
    }

    /** Takes off the corners; the ends stay where they are. */
    fun smooth(): DrawnWave = copy(
        points = points.mapIndexed { i, _ ->
            val near = points.subList((i - SMOOTH).coerceAtLeast(0), (i + SMOOTH + 1).coerceAtMost(points.size))
            level(near.average().toFloat())
        },
    )

    /** Nothing above [max]. */
    fun capped(max: Int): DrawnWave = copy(points = points.map { it.coerceAtMost(max.toFloat()) })

    val empty: Boolean get() = points.all { it.roundToInt() == 0 }

    /** Steps with whole levels, at least a second each and never more than a program can have. */
    fun toProgram(name: String, repeat: Int): ProgramSpec.Custom {
        val each = seconds * 1000L / points.size
        val changes = points.mapIndexed { i, p -> i * each to p.roundToInt() }
            .fold(mutableListOf<Pair<Long, Int>>()) { list, c -> if (list.lastOrNull()?.second != c.second) list += c; list }
        val steps = SessionMeter.condense(changes, seconds * 1000L).toMutableList()
        // Whole seconds add up a little off; the longest steps make up for it.
        val drawn = seconds - (points.indexOfFirst { it.roundToInt() > 0 }.coerceAtLeast(0) + points.reversed().indexOfFirst { it.roundToInt() > 0 }.coerceAtLeast(0)) * each / 1000f
        repeat(ProgramSpec.MAX_STEPS) {
            val off = steps.sumOf { it.seconds } - drawn.roundToInt()
            val longest = steps.indices.maxByOrNull { steps[it].seconds } ?: return@repeat
            if (off == 0 || off > 0 && steps[longest].seconds == 1) return@repeat
            steps[longest] = steps[longest].copy(seconds = steps[longest].seconds - if (off > 0) 1 else -1)
        }
        return ProgramSpec.Custom(name.trim().take(ProgramSpec.MAX_NAME), steps, repeat.coerceIn(0, ProgramSpec.MAX_REPEAT))
    }

    private fun index(x: Float) = (x.coerceIn(0f, 1f) * (points.size - 1)).roundToInt()

    private fun level(y: Float) = y.coerceIn(0f, Command.MODE_COUNT.toFloat())

    companion object {
        const val POINTS = 120
        private const val SMOOTH = 3
        val LENGTHS = listOf(15, 30, 60, 120, 300, 600)

        val EMPTY = DrawnWave(List(POINTS) { 0f })

        /** Shapes to start from. */
        val SHAPES: List<Pair<String, DrawnWave>> get() = shapes.map { (name, wave) -> tr(name) to wave }

        private val shapes = listOf(
            "Hill" to of { x -> 1 + 6 * kotlin.math.sin(x * Math.PI).toFloat() },
            "Waves" to of { x -> 4 - 3 * kotlin.math.cos(x * Math.PI * 6).toFloat() },
            "Stairs" to of { x -> 1f + (x * 5.99f).toInt() },
            "Heartbeat" to of { x -> val p = x * 8 % 1f; if (p < .12f || p in .24f..<.36f) 6f else 2f },
        )

        private fun of(f: (Float) -> Float) = DrawnWave(List(POINTS) { f(it / (POINTS - 1f)) })

        /** A saved program as a drawing, to change it by hand. */
        fun from(program: ProgramSpec.Custom): DrawnWave {
            val total = program.steps.sumOf { it.seconds }.coerceAtLeast(1)
            val points = List(POINTS) { i ->
                val at = (i + 0.5f) / POINTS * total
                var passed = 0
                program.steps.first { s -> passed += s.seconds; at < passed || s === program.steps.last() }.mode.toFloat()
            }
            return DrawnWave(points, total)
        }
    }
}
