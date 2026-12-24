package com.osscv.bleremote.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Live control levels: 0 = paused, 1..9 = Mode 1..9. */
object LiveLevels {
    const val PAUSED = 0
    const val MAX = Command.MODE_COUNT

    /** Tilt from flat (0°) towards upright (90°). Flat pauses; steeper is higher. */
    fun fromTilt(angleDegrees: Float, previous: Int): Int {
        val raw = when {
            angleDegrees < TILT_START -> 0f
            angleDegrees >= TILT_FULL -> MAX.toFloat()
            else -> 1 + (angleDegrees - TILT_START) / (TILT_FULL - TILT_START) * (MAX - 1)
        }
        return withHysteresis(raw, previous)
    }

    /** Angle between the screen and the horizontal, from accelerometer readings. */
    fun tiltAngle(x: Float, y: Float, z: Float): Float {
        val deg = Math.toDegrees(atan2(sqrt(x * x + y * y).toDouble(), z.toDouble())).toFloat()
        return deg.coerceIn(0f, 180f).let { if (it > 90f) 180f - it else it }
    }

    /**
     * Sound level in dBFS to a live level. [sensitivity] 0..1: higher reacts to quieter sound.
     * Below the floor the level is 0 (paused).
     */
    fun fromSound(db: Float, sensitivity: Float, previous: Int): Int {
        val floor = SOUND_FLOOR_LOW - (SOUND_FLOOR_LOW - SOUND_FLOOR_HIGH) * sensitivity.coerceIn(0f, 1f)
        val raw = if (db < floor) 0f else 1 + (db - floor) / SOUND_RANGE * (MAX - 1)
        return withHysteresis(raw.coerceAtMost(MAX.toFloat()), previous)
    }

    /** RMS of 16-bit PCM samples in dBFS (−90 for silence). */
    fun rmsDb(samples: ShortArray, count: Int = samples.size): Float {
        if (count <= 0) return -90f
        var sum = 0.0
        for (i in 0 until count) {
            val v = samples[i] / 32768.0
            sum += v * v
        }
        val rms = sqrt(sum / count)
        return if (rms <= 1e-5) -90f else (20 * log10(rms)).toFloat()
    }

    /** Rounds [raw] to a level, but keeps [previous] unless [raw] is clearly past the boundary. */
    private fun withHysteresis(raw: Float, previous: Int): Int {
        val rounded = raw.roundToInt().coerceIn(0, MAX)
        return if (previous in 0..MAX && abs(raw - previous) < HYSTERESIS) previous else rounded
    }

    private const val TILT_START = 15f
    private const val TILT_FULL = 75f
    private const val SOUND_FLOOR_LOW = -40f
    private const val SOUND_FLOOR_HIGH = -70f
    private const val SOUND_RANGE = 40f
    private const val HYSTERESIS = 0.7f
}

/** Accepts a new level only after it has been steady for [holdMs], so jitter does not flood commands. */
class LevelStabilizer(private val holdMs: Long) {
    private var candidate = -1
    private var since = 0L
    var current = -1
        private set

    /** Feeds a reading; returns the new stable level when it changes, else null. */
    fun feed(level: Int, nowMs: Long): Int? {
        if (level != candidate) {
            candidate = level
            since = nowMs
        }
        if (candidate != current && nowMs - since >= holdMs) {
            current = candidate
            return current
        }
        return null
    }
}

/** Records live levels over time and turns them into a sequence program. */
class LiveRecorder {
    private val changes = mutableListOf<Pair<Long, Int>>()
    private var startMs = 0L
    var isRecording = false
        private set

    fun start(nowMs: Long, level: Int) {
        changes.clear()
        startMs = nowMs
        changes += nowMs to level
        isRecording = true
    }

    fun record(nowMs: Long, level: Int) {
        if (isRecording && changes.lastOrNull()?.second != level) changes += nowMs to level
    }

    /** Stops and returns the recorded steps (mode 0 = pause), trimmed of leading/trailing pauses. */
    fun stop(nowMs: Long): List<SeqStep> {
        isRecording = false
        return toSteps(changes.toList(), nowMs)
    }

    fun elapsedMs(nowMs: Long): Long = if (isRecording) nowMs - startMs else 0

    companion object {
        /** Very short changes are folded into the step before them. */
        private const val MIN_STEP_MS = 700L

        fun toSteps(changes: List<Pair<Long, Int>>, endMs: Long): List<SeqStep> {
            val merged = mutableListOf<Pair<Int, Long>>() // level to duration
            for ((i, change) in changes.withIndex()) {
                val end = changes.getOrNull(i + 1)?.first ?: endMs
                val duration = end - change.first
                if (duration <= 0) continue
                val last = merged.lastOrNull()
                when {
                    last != null && last.first == change.second ->
                        merged[merged.size - 1] = last.first to last.second + duration
                    duration < MIN_STEP_MS && last != null ->
                        merged[merged.size - 1] = last.first to last.second + duration
                    else -> merged += change.second to duration
                }
            }
            while (merged.firstOrNull()?.first == 0) merged.removeAt(0)
            while (merged.lastOrNull()?.first == 0) merged.removeAt(merged.size - 1)
            return merged
                .map { (level, ms) -> SeqStep(level, ((ms + 500) / 1000).toInt().coerceAtLeast(1)) }
                .take(ProgramSpec.MAX_STEPS)
        }
    }
}

/** Detects a deliberate shake: two strong jolts within a short time. */
class ShakeDetector(
    private val thresholdG: Float = 2.6f,
    private val windowMs: Long = 600,
    private val cooldownMs: Long = 2_000,
) {
    private var firstJolt = 0L
    private var lastShake = -cooldownMs

    /** Feeds accelerometer values (m/s²); returns true when a shake is detected. */
    fun feed(x: Float, y: Float, z: Float, nowMs: Long): Boolean {
        val g = sqrt(x * x + y * y + z * z) / EARTH_GRAVITY
        if (g < thresholdG || nowMs - lastShake < cooldownMs) return false
        if (firstJolt != 0L && nowMs - firstJolt in JOLT_GAP_MS..windowMs) {
            firstJolt = 0L
            lastShake = nowMs
            return true
        }
        if (firstJolt == 0L || nowMs - firstJolt > windowMs) firstJolt = nowMs
        return false
    }

    private companion object {
        const val EARTH_GRAVITY = 9.81f
        const val JOLT_GAP_MS = 80L
    }
}

/** A line drawn by hand: levels over the time it took to draw, played again and again. */
class DrawnLoop {
    private val points = mutableListOf<Pair<Long, Int>>()

    /** How long one pass takes. */
    var durationMs = 0L
        private set

    val isEmpty: Boolean get() = durationMs < MIN_MS || points.all { it.second == 0 }

    fun clear() {
        points.clear()
        durationMs = 0
    }

    /** Adds the level under the finger, [atMs] after the drawing began. */
    fun add(atMs: Long, level: Int) {
        if (atMs > MAX_MS || atMs < durationMs) return
        durationMs = atMs
        if (points.lastOrNull()?.second != level) points += atMs to level.coerceIn(0, LiveLevels.MAX)
    }

    /** Level [elapsedMs] into the endless repetition. */
    fun levelAt(elapsedMs: Long): Int {
        if (points.isEmpty() || durationMs <= 0) return 0
        val t = elapsedMs % durationMs
        return points.last { it.first <= t || it === points.first() }.second
    }

    /** The drawing as a looping program (steps of at least a second), or null if it is empty. */
    fun toProgram(name: String): ProgramSpec.Custom? {
        if (isEmpty) return null
        // Programs have whole seconds: take the average level of each.
        val seconds = ((durationMs + 500) / 1000).toInt().coerceAtLeast(1)
        val steps = mutableListOf<SeqStep>()
        for (second in 0 until seconds) {
            val from = durationMs * second / seconds
            val to = durationMs * (second + 1) / seconds
            val level = (0 until 10).map { levelAt((from + (to - from) * it / 10).coerceAtMost(durationMs - 1)) }.average().roundToInt()
            val last = steps.lastOrNull()
            if (last?.mode == level) steps[steps.size - 1] = last.copy(seconds = last.seconds + 1) else steps += SeqStep(level, 1)
        }
        return ProgramSpec.Custom(name, steps.take(ProgramSpec.MAX_STEPS), repeat = 0).takeIf { it.validate() == null }
    }

    companion object {
        const val MAX_MS = 60_000L
        const val MIN_MS = 700L
    }
}
