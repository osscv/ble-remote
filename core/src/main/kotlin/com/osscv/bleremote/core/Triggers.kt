package com.osscv.bleremote.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Turns on when a condition has held for [onHoldMs], off when it has been gone for [offHoldMs]. */
class HoldTrigger(private val onHoldMs: Long, private val offHoldMs: Long) {

    enum class Change { ON, OFF }

    var isOn = false
        private set
    private var since: Long? = null

    /** Feeds the condition; returns a change when the trigger flips. */
    fun feed(active: Boolean, nowMs: Long): Change? {
        if (active == isOn) {
            since = null
            return null
        }
        val start = since ?: nowMs.also { since = it }
        if (nowMs - start < (if (active) onHoldMs else offHoldMs)) return null
        since = null
        isOn = active
        return if (active) Change.ON else Change.OFF
    }

    fun reset() {
        isOn = false
        since = null
    }
}

/**
 * Counts steps from the accelerometer (no extra permission): each step is a push above
 * the resting level followed by a dip, at a pace people can actually walk or run.
 */
class CadenceMeter {
    private var average = GRAVITY
    private var armed = true
    private val steps = ArrayDeque<Long>()

    /** Feeds one reading in m/s². */
    fun feed(x: Float, y: Float, z: Float, nowMs: Long) {
        val g = sqrt(x * x + y * y + z * z)
        average += SMOOTHING * (g - average)
        val swing = g - average
        if (armed && swing > STEP_THRESHOLD) {
            val last = steps.lastOrNull()
            if (last == null || nowMs - last >= MIN_STEP_GAP_MS) {
                steps.addLast(nowMs)
                armed = false
            }
        } else if (swing < 0) {
            armed = true
        }
        prune(nowMs)
    }

    /** Steps per minute over the last few seconds; 0 when standing still or just fidgeting. */
    fun stepsPerMinute(nowMs: Long): Int {
        prune(nowMs)
        if (steps.size < MIN_STEPS) return 0
        val gaps = steps.zipWithNext { a, b -> b - a }
        val mean = gaps.average()
        // Walking is regular; random handling of the phone is not.
        val spread = gaps.sumOf { abs(it - mean) } / gaps.size
        if (spread > mean * 0.45) return 0
        return (60_000.0 / mean).roundToInt()
    }

    private fun prune(nowMs: Long) {
        while (steps.isNotEmpty() && nowMs - steps.first() > WINDOW_MS) steps.removeFirst()
        // A long gap means the walk ended.
        if (steps.isNotEmpty() && nowMs - steps.last() > MAX_STEP_GAP_MS) steps.clear()
    }

    companion object {
        const val WALKING_SPM = 60
        private const val GRAVITY = 9.81f
        private const val SMOOTHING = 0.05f
        private const val STEP_THRESHOLD = 1.1f
        private const val MIN_STEP_GAP_MS = 250L
        private const val MAX_STEP_GAP_MS = 2_000L
        private const val WINDOW_MS = 6_000L
        private const val MIN_STEPS = 5

        /** A walking pace as a level: a slow walk is Mode 1, a run is Mode 9, standing still pauses. */
        fun level(stepsPerMinute: Int): Int {
            if (stepsPerMinute < WALKING_SPM) return LiveLevels.PAUSED
            return (1 + (stepsPerMinute - WALKING_SPM) / 110f * (LiveLevels.MAX - 1)).roundToInt().coerceIn(1, LiveLevels.MAX)
        }
    }
}

/** What can start a session by itself while the app is waiting. */
enum class AutoTrigger(val labelEn: String) { NOISE("noise"), WALKING("walking"); val label: String get() = tr(labelEn) }

/** Loudness as 0..100 for a meter, and the threshold a sensitivity setting stands for. */
object NoiseLevel {
    fun percent(db: Float): Int = ((db + 70f) / 60f * 100).roundToInt().coerceIn(0, 100)

    /** [sensitivity] 0..100: at 100 a whisper is enough, at 0 it takes a shout. */
    fun thresholdDb(sensitivity: Int): Float = -18f - 34f * sensitivity.coerceIn(0, 100) / 100f
}
