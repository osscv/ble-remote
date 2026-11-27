package com.example.bleremote.core

/** A level change the engine made at [atMs] (monotonic clock). Level 0 = paused/stopped. */
data class WaveEvent(val atMs: Long, val level: Int)

/** A step the engine will play after the current one. Null duration = until the next command. */
data class WaveStep(val level: Int, val durationMs: Long?)

/**
 * What the "now playing" wave draws: recent level changes (the last one is the current
 * step), when the current step ends, and the steps after it.
 */
data class LiveWave(
    val history: List<WaveEvent>,
    val currentEndsAtMs: Long?,
    val upcoming: List<WaveStep>,
    /** True when the program stops after [upcoming]; the wave then falls to zero. */
    val endsAfterUpcoming: Boolean = false,
) {
    /**
     * Absolute timeline from the first event: segments in [UNIT_MS] units. Open-ended
     * steps run until [openEndMs], and so does the silence after a program ends. Returns
     * the start time and the timeline (ending HOLDS), or null when there is nothing to draw.
     */
    fun timeline(openEndMs: Long): Pair<Long, Timeline>? {
        if (history.isEmpty()) return null
        val origin = history.first().atMs
        val segments = mutableListOf<TimelineSegment>()
        var placed = 0
        // Boundaries are rounded from the start, not per step, so the wave never drifts from real time.
        fun addUntil(level: Int, endMs: Long) {
            val end = ((endMs - origin + UNIT_MS / 2) / UNIT_MS).toInt()
            val units = (end - placed).coerceAtLeast(1)
            segments += TimelineSegment(level.coerceIn(0, Command.MODE_COUNT), units)
            placed += units
        }
        for (i in 0 until history.size - 1) addUntil(history[i].level, history[i + 1].atMs)
        val current = history.last()
        val currentEnd = currentEndsAtMs ?: openEndMs
        addUntil(current.level, maxOf(currentEnd, current.atMs + UNIT_MS))
        if (currentEndsAtMs != null) {
            var t = currentEnd
            var complete = true
            for (step in upcoming) {
                if (t >= openEndMs) {
                    complete = false
                    break
                }
                t += step.durationMs ?: (openEndMs - t)
                addUntil(step.level, t)
            }
            if (complete && endsAfterUpcoming && t < openEndMs) addUntil(0, openEndMs)
        }
        return origin to Timeline(segments, Timeline.Ending.HOLDS)
    }

    /**
     * How much time the wave should show: about [STEPS_IN_VIEW] typical steps (the median
     * of recent, current and next step lengths), between 30 seconds and 8 minutes.
     */
    fun windowMs(): Long {
        val durations = mutableListOf<Long>()
        history.zipWithNext { a, b -> durations += b.atMs - a.atMs }
        while (durations.size > 6) durations.removeAt(0)
        val current = history.lastOrNull()
        if (current != null && currentEndsAtMs != null) durations += currentEndsAtMs - current.atMs
        upcoming.take(9).mapNotNullTo(durations) { it.durationMs }
        if (durations.isEmpty()) return DEFAULT_WINDOW_MS
        val median = durations.sorted()[durations.size / 2]
        return (median * STEPS_IN_VIEW).coerceIn(MIN_WINDOW_MS, MAX_WINDOW_MS)
    }

    companion object {
        const val UNIT_MS = 100L
        const val STEPS_IN_VIEW = 12
        const val MIN_WINDOW_MS = 30_000L
        const val MAX_WINDOW_MS = 8 * 60_000L
        const val DEFAULT_WINDOW_MS = 60_000L

        fun levelOf(command: Command): Int =
            if (command.isStop) 0 else command.mode?.takeIf { it in 1..Command.MODE_COUNT } ?: 5

        fun levelOf(step: Step): Int = when (step) {
            is Step.Send -> levelOf(step.command)
            is Step.Pause -> 0
        }
    }
}

/** Walks a lazy step sequence with look-ahead, for the live wave's upcoming steps. */
class StepCursor(steps: Sequence<Step>) {
    private val iterator = steps.iterator()
    private val buffer = ArrayDeque<Step>()

    fun next(): Step? = buffer.removeFirstOrNull() ?: if (iterator.hasNext()) iterator.next() else null

    /** True when no steps are left, buffered or not. */
    val isFinished: Boolean get() = buffer.isEmpty() && !iterator.hasNext()

    /** True when [peek] returned every remaining step. */
    val peekedAll: Boolean get() = !iterator.hasNext()

    /** Up to [maxSteps] upcoming steps, stopping early once [horizonMs] is covered. */
    fun peek(maxSteps: Int, horizonMs: Long): List<Step> {
        var covered = buffer.sumOf { it.durationMs ?: horizonMs }
        while (buffer.size < maxSteps && covered < horizonMs && iterator.hasNext()) {
            val step = iterator.next()
            buffer.addLast(step)
            covered += step.durationMs ?: horizonMs
        }
        return buffer.take(maxSteps)
    }
}
