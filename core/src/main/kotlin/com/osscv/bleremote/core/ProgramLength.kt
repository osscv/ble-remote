package com.osscv.bleremote.core

import kotlin.math.max
import kotlin.math.roundToLong

/** How long programs play, and adapting them to a length the user picks. */
object ProgramLength {

    /** Common choices, in minutes, for "how long". */
    val CHOICES_MINUTES = listOf(5, 10, 15, 20, 30, 60)

    /** The program's length in seconds, or null when it plays until stopped. */
    fun seconds(spec: ProgramSpec): Int? = when (spec) {
        is ProgramSpec.Timer -> if (spec.runMinutes > 0 && spec.pauseMinutes == 0) spec.runMinutes * 60 else null
        is ProgramSpec.Live -> null
        is ProgramSpec.Custom -> if (spec.repeat == 0) null else spec.roundSeconds * spec.repeat
        is ProgramSpec.Ramp -> if (spec.ending == RampEnding.STOP) spec.modes().size * spec.stepSeconds else null
        is ProgramSpec.RandomMix -> if (spec.totalMinutes == 0) null else spec.totalMinutes * 60
        is ProgramSpec.Limited -> spec.seconds
    }

    /** The program without a length set by [fit], or [spec] itself. */
    fun unwrap(spec: ProgramSpec): ProgramSpec = if (spec is ProgramSpec.Limited) spec.program else spec

    /**
     * Makes [spec] last exactly [seconds]. A program that plays once is stretched or
     * squeezed so its shape stays the same; one that loops is repeated until time is up;
     * a final hold fills the rest. The name is kept.
     */
    fun fit(spec: ProgramSpec, seconds: Int): ProgramSpec {
        val target = seconds.coerceIn(1, ProgramSpec.MAX_STEP_SECONDS)
        return when (spec) {
            is ProgramSpec.Limited -> fit(spec.program, target).let { fitted ->
                if (fitted is ProgramSpec.Limited) fitted.copy(name = spec.name) else fitted
            }
            is ProgramSpec.Live -> spec
            is ProgramSpec.Custom -> when {
                spec.repeat == 1 -> stretch(spec, target) ?: ProgramSpec.Limited(spec, target)
                spec.repeat > 1 -> ProgramSpec.Limited(spec.copy(repeat = 0), target, spec.name)
                else -> ProgramSpec.Limited(spec, target)
            }
            is ProgramSpec.Ramp -> when (spec.ending) {
                RampEnding.STOP -> {
                    val count = spec.modes().size
                    val step = ((target + count - 1) / count).coerceIn(1, ProgramSpec.MAX_RAMP_STEP_SECONDS)
                    val ramp = spec.copy(stepSeconds = step)
                    if (step * count == target) ramp else ProgramSpec.Limited(ramp, target)
                }
                RampEnding.HOLD, RampEnding.REPEAT -> ProgramSpec.Limited(spec, target)
            }
            is ProgramSpec.RandomMix ->
                if (target % 60 == 0 && target / 60 <= RunPlan.MAX_MINUTES) {
                    spec.copy(totalMinutes = target / 60)
                } else {
                    ProgramSpec.Limited(spec.copy(totalMinutes = 0), target)
                }
            is ProgramSpec.Timer -> ProgramSpec.Limited(spec, target)
        }
    }

    /** Makes [spec] last [seconds] without changing its speed: it repeats or is cut short. */
    fun fill(spec: ProgramSpec, seconds: Int): ProgramSpec {
        val inner = unwrap(spec)
        if (inner is ProgramSpec.Live) return spec
        if (seconds(inner) == seconds) return inner
        val open = if (inner is ProgramSpec.RandomMix) inner.copy(totalMinutes = 0) else inner
        return ProgramSpec.Limited(open, seconds.coerceIn(1, ProgramSpec.MAX_STEP_SECONDS), spec.name)
    }

    /**
     * A plain mode that starts at Mode 1 and rises to its level over [WARM_UP_SECONDS],
     * then stays there for its run time (15 minutes when it has none). For waking up.
     */
    fun warmUp(timer: ProgramSpec.Timer, name: String): ProgramSpec {
        val top = Command(timer.command).mode?.takeIf { it > 1 } ?: return timer
        val run = if (timer.runMinutes > 0) timer.runMinutes * 60 else 15 * 60
        val ramp = ProgramSpec.Ramp(name, 1, top, stepSeconds = WARM_UP_SECONDS / (top - 1), ending = RampEnding.HOLD)
        return ProgramSpec.Limited(ramp, WARM_UP_SECONDS + run, name)
    }

    const val WARM_UP_SECONDS = 300

    /** "Waves · 20 min" (kept within the name limit). */
    fun nameWith(name: String, seconds: Int): String {
        val suffix = " · " + Durations.short(seconds)
        return name.take(ProgramSpec.MAX_NAME - suffix.length).trimEnd() + suffix
    }

    /** Scales every step so the chain lasts [target]; null if the steps cannot fit. */
    private fun stretch(spec: ProgramSpec.Custom, target: Int): ProgramSpec.Custom? {
        val total = spec.roundSeconds
        if (total <= 0 || spec.steps.size > target) return null
        if (total == target) return spec
        // Cumulative rounding keeps the sum exact; every step gets at least a second.
        val out = mutableListOf<SeqStep>()
        var acc = 0L
        var placed = 0
        for ((i, step) in spec.steps.withIndex()) {
            acc += step.seconds
            val end = (acc * target.toDouble() / total).roundToLong().toInt()
            val stepsLeft = spec.steps.size - i - 1
            val secs = max(1, minOf(end - placed, target - placed - stepsLeft))
            out += step.copy(seconds = secs)
            placed += secs
        }
        val drift = target - placed
        if (drift != 0) {
            val i = out.indices.maxBy { out[it].seconds }
            out[i] = out[i].copy(seconds = out[i].seconds + drift)
        }
        if (out.any { it.seconds !in 1..ProgramSpec.MAX_STEP_SECONDS }) return null
        return spec.copy(steps = out)
    }
}
