package com.osscv.bleremote.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Styles the generator can create. */
enum class GenStyle(val labelEn: String, val prompt: String, val low: Int, val high: Int) {
    GENTLE("Gentle", "gentle, calm and low", 1, 5),
    BUILD("Build-up¦style", "slowly building from gentle to strong", 1, 9),
    RHYTHM("Rhythm", "rhythmic, with waves and pulses", 2, 8),
    INTENSE("Intense", "strong and intense, with short dips", 5, 9),
    SURPRISE("Surprise", "unpredictable, with sudden changes", 1, 9),
    MIXED("Mixed", "varied, moving through different moods", 1, 9);

    val label: String get() = tr(labelEn)
}

/**
 * Creates new scenes of an exact length. [variety] 0..1 goes from calm and regular to
 * wild and unpredictable: more and bigger changes, uneven step lengths, more pauses.
 * The same seed always gives the same scene.
 */
object SceneGenerator {

    fun generate(style: GenStyle, minutes: Int, variety: Float, seed: Long): ProgramSpec.Custom {
        val total = minutes.coerceIn(1, RunPlan.MAX_MINUTES) * 60
        val v = variety.coerceIn(0f, 1f)
        val rng = Random(seed)
        val stepTarget = baseStepSeconds(style) * (1.3f - 0.7f * v)
        val count = (total / stepTarget).roundToInt().coerceIn(MIN_STEPS, MAX_GEN_STEPS).coerceAtMost(total / 2).coerceAtLeast(1)

        // Uneven step lengths with more variety, scaled to the exact total.
        val weights = List(count) { 1f + (rng.nextFloat() * 2 - 1) * 0.65f * v }
        val durations = distribute(total, weights)

        val sections = if (style == GenStyle.MIXED) sectionsFor(count, rng) else List(count) { style }
        val phase = rng.nextFloat() * 2 * PI.toFloat()
        val freq = 0.8f + rng.nextFloat() * (1.5f + 2.5f * v)
        var walk = (style.low + style.high) / 2f
        val steps = mutableListOf<SeqStep>()
        for (i in 0 until count) {
            val u = if (count == 1) 0f else i / (count - 1f)
            val s = sections[i]
            val noise = (rng.nextFloat() * 2 - 1) * 1.6f * v
            val base = when (s) {
                GenStyle.GENTLE -> 3f + (0.8f + v) * sin(2 * PI.toFloat() * freq * u + phase)
                GenStyle.BUILD -> s.low + (s.high - s.low) * easeIn(u) + 0.8f * v * sin(9f * u + phase)
                GenStyle.RHYTHM -> {
                    val wave = 5f + (2f + v) * sin(2 * PI.toFloat() * (freq * 2.5f) * u + phase)
                    if (v > 0.4f && i % 2 == 1) wave - (1f + 2f * v) else wave
                }
                GenStyle.INTENSE -> 7.6f + 1.4f * sin(2 * PI.toFloat() * freq * u + phase) -
                    if (rng.nextFloat() < 0.15f + 0.2f * v) 2.5f else 0f
                GenStyle.SURPRISE -> {
                    walk += (rng.nextFloat() * 2 - 1) * (2f + 5f * v)
                    walk = walk.coerceIn(s.low.toFloat(), s.high.toFloat())
                    walk
                }
                GenStyle.MIXED -> 5f
            }
            var level = (base + noise).roundToInt().coerceIn(s.low, s.high)
            val pauseChance = when (s) {
                GenStyle.RHYTHM, GenStyle.INTENSE, GenStyle.SURPRISE -> 0.04f + 0.14f * v
                GenStyle.GENTLE -> 0.02f * v
                else -> 0f
            }
            if (i in 1 until count - 1 && durations[i] >= 3 && rng.nextFloat() < pauseChance) level = 0
            steps += SeqStep(level, durations[i])
        }
        if (style == GenStyle.BUILD) {
            // End at the top.
            val last = steps.last()
            steps[steps.size - 1] = last.copy(mode = GenStyle.BUILD.high)
        }
        return ProgramSpec.Custom(name(style, seed, minutes), merge(steps), repeat = 1)
    }

    /** "Tide · 15 min" */
    fun name(style: GenStyle, seed: Long, minutes: Int): String {
        val words = NAMES.getValue(style).map { tr(it) }
        return "${words[abs(seed % words.size).toInt()]} · ${Durations.short(minutes * 60)}"
    }

    private fun baseStepSeconds(style: GenStyle) = when (style) {
        GenStyle.GENTLE -> 45f
        GenStyle.BUILD -> 35f
        GenStyle.RHYTHM -> 14f
        GenStyle.INTENSE -> 18f
        GenStyle.SURPRISE -> 16f
        GenStyle.MIXED -> 24f
    }

    private fun easeIn(u: Float) = u * u * (3 - 2 * u)

    private fun sectionsFor(count: Int, rng: Random): List<GenStyle> {
        val pool = listOf(GenStyle.GENTLE, GenStyle.BUILD, GenStyle.RHYTHM, GenStyle.INTENSE, GenStyle.SURPRISE)
        val parts = (2 + rng.nextInt(3)).coerceAtMost(count)
        val result = mutableListOf<GenStyle>()
        var previous: GenStyle? = null
        for (p in 0 until parts) {
            val style = pool.filter { it != previous }.random(rng)
            previous = style
            val size = if (p == parts - 1) count - result.size else max(1, count / parts)
            repeat(size) { result += style }
        }
        return result.take(count)
    }

    /** Whole seconds proportional to [weights], at least 1 each, summing exactly to [total]. */
    private fun distribute(total: Int, weights: List<Float>): List<Int> {
        val sum = weights.sum()
        val raw = weights.map { max(1, (total * it / sum).toInt()) }.toMutableList()
        var diff = total - raw.sum()
        var i = 0
        while (diff != 0 && raw.isNotEmpty()) {
            val idx = i % raw.size
            if (diff > 0) {
                raw[idx]++
                diff--
            } else if (raw[idx] > 1) {
                raw[idx]--
                diff++
            }
            i++
        }
        return raw
    }

    /** Joins neighbouring steps with the same mode; drops a leading pause. */
    private fun merge(steps: List<SeqStep>): List<SeqStep> {
        val out = mutableListOf<SeqStep>()
        for (s in steps) {
            val last = out.lastOrNull()
            if (last != null && last.mode == s.mode) out[out.size - 1] = last.copy(seconds = last.seconds + s.seconds)
            else out += s
        }
        if (out.size > 1 && out.first().isPause) {
            val pause = out.removeAt(0)
            out[0] = out[0].copy(seconds = out[0].seconds + pause.seconds)
        }
        if (out.none { !it.isPause }) return listOf(SeqStep(3, steps.sumOf { it.seconds }))
        return out
    }

    private const val MIN_STEPS = 4
    private const val MAX_GEN_STEPS = 48

    private val NAMES = mapOf(
        GenStyle.GENTLE to listOf("Drift", "Breeze", "Glow", "Calm", "Haze"),
        GenStyle.BUILD to listOf("Rise", "Climb", "Ascent", "Surge", "Crescendo"),
        GenStyle.RHYTHM to listOf("Tide", "Swing", "Echo", "Ripple", "Groove"),
        GenStyle.INTENSE to listOf("Blaze", "Rush", "Storm", "Spark", "Thunder"),
        GenStyle.SURPRISE to listOf("Wildcard", "Twist", "Shuffle", "Maze", "Jolt"),
        GenStyle.MIXED to listOf("Journey", "Medley", "Mosaic", "Story", "Voyage"),
    )
}
