package com.example.bleremote.core

/**
 * Timer settings for a session.
 *
 * - [runMinutes] = 0: run until STOP is tapped.
 * - [pauseMinutes] = 0: after the run time, send STOP and end.
 * - [pauseMinutes] > 0: run, STOP, pause, and repeat until STOP is tapped.
 */
data class RunPlan(val runMinutes: Int, val pauseMinutes: Int) {

    init {
        require(runMinutes in 0..MAX_MINUTES) { "run minutes out of range" }
        require(pauseMinutes in 0..MAX_MINUTES) { "pause minutes out of range" }
    }

    val isUnlimited: Boolean get() = runMinutes == 0

    /** True when the session cycles run -> pause -> run until stopped. */
    val repeats: Boolean get() = runMinutes > 0 && pauseMinutes > 0

    val runMillis: Long get() = runMinutes * MINUTE_MS

    val pauseMillis: Long get() = pauseMinutes * MINUTE_MS

    companion object {
        const val MAX_MINUTES = 24 * 60
        const val MINUTE_MS = 60_000L

        val UNLIMITED = RunPlan(0, 0)

        /** Parses a minutes field. Blank means 0. Returns null if not a number in range. */
        fun parseMinutes(text: String?): Int? {
            val t = text?.trim().orEmpty()
            if (t.isEmpty()) return 0
            val v = t.toIntOrNull() ?: return null
            return v.takeIf { it in 0..MAX_MINUTES }
        }
    }
}
