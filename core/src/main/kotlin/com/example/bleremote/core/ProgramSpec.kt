package com.example.bleremote.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.random.Random

/** One unit of work for the run engine. */
sealed interface Step {
    /** How long the step lasts; null means until stopped. */
    val durationMs: Long?

    /** Short position text for the status line, e.g. "step 2/5". */
    val progress: String?

    /** Advertise [command] for [durationMs]. */
    data class Send(
        val command: Command,
        override val durationMs: Long?,
        override val progress: String? = null,
    ) : Step

    /**
     * Send STOP, then stay silent. The STOP transmission counts toward [durationMs];
     * null pauses until the next command.
     */
    data class Pause(
        override val durationMs: Long?,
        override val progress: String? = null,
    ) : Step
}

/** A step of a custom program. [mode] 1..9, or 0 for a pause. */
@Serializable
data class SeqStep(val mode: Int, val seconds: Int) {
    val isPause: Boolean get() = mode == 0
}

@Serializable
enum class RampEnding { STOP, HOLD, REPEAT }

/**
 * Everything the run engine can play. Serializable so programs can be saved as presets
 * and passed to the run service (or a future remote bridge) as JSON.
 */
@Serializable
sealed interface ProgramSpec {

    val name: String

    /** Title for the status line, or null for unnamed programs. */
    val title: String? get() = name.trim().ifEmpty { null }

    /** Lazily expands the program into steps. May be infinite. */
    fun expand(random: Random = Random.Default): Sequence<Step>

    /** Null if valid, otherwise a short reason. */
    fun validate(): String?

    fun describe(names: ModeNames = ModeNames.DEFAULT): String

    /** Shape of the program for previews. */
    fun timeline(): Timeline

    /** A single command with the Run/Pause timer from the main screen. */
    @Serializable
    @SerialName("timer")
    data class Timer(
        val command: Int,
        val runMinutes: Int = 0,
        val pauseMinutes: Int = 0,
        override val name: String = "",
    ) : ProgramSpec {

        override fun expand(random: Random): Sequence<Step> = sequence {
            val cmd = Command(command)
            when {
                runMinutes == 0 -> yield(Step.Send(cmd, null))
                pauseMinutes == 0 -> yield(Step.Send(cmd, runMinutes * MINUTE_MS, "then stops"))
                else -> {
                    val pause = Durations.short(pauseMinutes * 60)
                    var cycle = 1
                    while (true) {
                        yield(Step.Send(cmd, runMinutes * MINUTE_MS, "cycle $cycle · then pauses $pause"))
                        yield(Step.Pause(pauseMinutes * MINUTE_MS, "next: cycle ${cycle + 1}"))
                        cycle++
                    }
                }
            }
        }

        override fun validate(): String? = when {
            command !in 0..0xFF -> "Invalid command"
            Command(command).isStop -> "A stop command cannot be run"
            runMinutes !in 0..RunPlan.MAX_MINUTES -> "Run time out of range"
            pauseMinutes !in 0..RunPlan.MAX_MINUTES -> "Pause time out of range"
            else -> null
        }

        override fun describe(names: ModeNames): String =
            "${names.label(Command(command))}: ${StatusFormatter.planSummary(RunPlan(runMinutes, pauseMinutes))}"

        override fun timeline(): Timeline {
            val height = Command(command).mode?.takeIf { it in 1..Command.MODE_COUNT } ?: 5
            return when {
                runMinutes == 0 -> Timeline(listOf(TimelineSegment(height, 60)), Timeline.Ending.HOLDS)
                pauseMinutes == 0 -> Timeline(listOf(TimelineSegment(height, runMinutes * 60)), Timeline.Ending.STOPS)
                else -> Timeline(
                    listOf(TimelineSegment(height, runMinutes * 60), TimelineSegment(0, pauseMinutes * 60)),
                    Timeline.Ending.LOOPS,
                )
            }
        }
    }

    /**
     * Live control: advertise [command] until the next command, or pause (STOP, then
     * silence) when [command] is 0. The session and its auto-stop carry on either way.
     */
    @Serializable
    @SerialName("live")
    data class Live(val command: Int, override val name: String = "Live") : ProgramSpec {

        override fun expand(random: Random): Sequence<Step> = sequenceOf(
            if (command == 0) Step.Pause(null, "paused") else Step.Send(Command(command), null),
        )

        override fun validate(): String? = when {
            command == 0 -> null
            command !in 0..0xFF -> "Invalid command"
            Command(command).isStop -> "A stop command cannot be run"
            else -> null
        }

        override fun describe(names: ModeNames): String =
            if (command == 0) "Paused" else names.label(Command(command))

        override fun timeline(): Timeline = Timeline(
            listOf(TimelineSegment(Command(command).mode ?: 0, 60)),
            Timeline.Ending.HOLDS,
        )
    }

    /** User-defined chain of modes and pauses, e.g. Mode 1 2 min → Mode 3 1 min. */
    @Serializable
    @SerialName("custom")
    data class Custom(
        override val name: String,
        val steps: List<SeqStep>,
        /** How many times to play the chain; 0 loops until STOP. */
        val repeat: Int = 1,
    ) : ProgramSpec {

        override fun expand(random: Random): Sequence<Step> = sequence {
            var round = 1
            while (repeat == 0 || round <= repeat) {
                for ((i, s) in steps.withIndex()) {
                    val progress = buildString {
                        if (repeat != 1) {
                            append("round ").append(round)
                            if (repeat > 1) append(" of ").append(repeat)
                            append(" · ")
                        }
                        append("step ").append(i + 1).append(" of ").append(steps.size)
                    }
                    val ms = s.seconds * SECOND_MS
                    yield(if (s.isPause) Step.Pause(ms, progress) else Step.Send(Command.mode(s.mode), ms, progress))
                }
                round++
            }
        }

        override fun validate(): String? = when {
            name.isBlank() -> "Enter a name"
            name.length > MAX_NAME -> "Name is too long"
            steps.isEmpty() -> "Add at least one step"
            steps.size > MAX_STEPS -> "At most $MAX_STEPS steps"
            steps.any { it.mode !in 0..Command.MODE_COUNT } -> "Invalid mode"
            steps.any { it.seconds !in 1..MAX_STEP_SECONDS } -> "Each step needs 1 s to 24 h"
            steps.all { it.isPause } -> "Add at least one mode"
            repeat !in 0..MAX_REPEAT -> "Repeat must be 0–$MAX_REPEAT"
            else -> null
        }

        override fun describe(names: ModeNames): String {
            val chain = steps.joinToString(" → ") {
                val what = if (it.isPause) "Pause" else names.mode(it.mode)
                "$what ${Durations.short(it.seconds)}"
            }
            val total = Durations.short(steps.sumOf { it.seconds })
            val times = when (repeat) {
                0 -> "loops until STOP"
                1 -> "plays once ($total)"
                else -> "plays $repeat× ($total each)"
            }
            return "$chain · $times"
        }

        /** Seconds for one pass through the chain. */
        val roundSeconds: Int get() = steps.sumOf { it.seconds }

        override fun timeline(): Timeline = Timeline(
            steps.map { TimelineSegment(it.mode, it.seconds) },
            if (repeat == 1) Timeline.Ending.STOPS else Timeline.Ending.LOOPS,
        )
    }

    /** Steps through modes on a schedule, like a gradient. */
    @Serializable
    @SerialName("ramp")
    data class Ramp(
        override val name: String,
        val fromMode: Int = 1,
        val toMode: Int = Command.MODE_COUNT,
        val stepSeconds: Int = 30,
        /** Go up to [toMode] and back down to [fromMode]. */
        val andBack: Boolean = false,
        val ending: RampEnding = RampEnding.STOP,
    ) : ProgramSpec {

        /** Modes visited in one pass. */
        fun modes(): List<Int> {
            val up = if (fromMode <= toMode) (fromMode..toMode).toList() else (fromMode downTo toMode).toList()
            return if (andBack) up + up.dropLast(1).reversed() else up
        }

        override fun expand(random: Random): Sequence<Step> = sequence {
            val pass = modes()
            // When looping up-and-back, skip the last step so the start mode doesn't repeat.
            val cycle = if (ending == RampEnding.REPEAT && andBack && pass.size > 1) pass.dropLast(1) else pass
            val ms = stepSeconds * SECOND_MS
            var round = 1
            do {
                for ((i, m) in cycle.withIndex()) {
                    val progress = if (ending == RampEnding.REPEAT) {
                        "round $round · step ${i + 1} of ${cycle.size}"
                    } else {
                        "step ${i + 1} of ${cycle.size}"
                    }
                    yield(Step.Send(Command.mode(m), ms, progress))
                }
                round++
            } while (ending == RampEnding.REPEAT)
            if (ending == RampEnding.HOLD) yield(Step.Send(Command.mode(pass.last()), null, "holding"))
        }

        override fun validate(): String? = when {
            name.isBlank() -> "Enter a name"
            name.length > MAX_NAME -> "Name is too long"
            fromMode !in 1..Command.MODE_COUNT || toMode !in 1..Command.MODE_COUNT -> "Invalid mode"
            stepSeconds !in 1..MAX_RAMP_STEP_SECONDS -> "Step time must be 1–$MAX_RAMP_STEP_SECONDS s"
            else -> null
        }

        override fun describe(names: ModeNames): String {
            val route = if (andBack) {
                "${names.mode(fromMode)} → ${names.mode(toMode)} → ${names.mode(fromMode)}"
            } else {
                "${names.mode(fromMode)} → ${names.mode(toMode)}"
            }
            val end = when (ending) {
                RampEnding.STOP -> "then stops (${Durations.short(modes().size * stepSeconds)})"
                RampEnding.HOLD -> "then holds ${names.mode(modes().last())}"
                RampEnding.REPEAT -> "repeats until STOP"
            }
            return "$route · ${Durations.short(stepSeconds)} per step · $end"
        }

        override fun timeline(): Timeline {
            val pass = modes()
            // Same as expand(): a looping up-and-back ramp does not repeat its start mode.
            val cycle = if (ending == RampEnding.REPEAT && andBack && pass.size > 1) pass.dropLast(1) else pass
            return Timeline(cycle.map { TimelineSegment(it, stepSeconds) }, timelineEnding())
        }

        private fun timelineEnding() =
            when (ending) {
                RampEnding.STOP -> Timeline.Ending.STOPS
                RampEnding.HOLD -> Timeline.Ending.HOLDS
                RampEnding.REPEAT -> Timeline.Ending.LOOPS
            }
    }

    /** Switches between [modes] at random intervals. */
    @Serializable
    @SerialName("random")
    data class RandomMix(
        override val name: String,
        val modes: List<Int> = (1..Command.MODE_COUNT).toList(),
        val minSeconds: Int = 10,
        val maxSeconds: Int = 60,
        /** Total length; 0 runs until STOP (or the session limit). */
        val totalMinutes: Int = 0,
    ) : ProgramSpec {

        override fun expand(random: Random): Sequence<Step> = sequence {
            val pool = modes.distinct().sorted()
            val totalMs = totalMinutes * MINUTE_MS
            var elapsed = 0L
            var previous = -1
            var count = 1
            while (totalMs == 0L || elapsed < totalMs) {
                val choices = if (pool.size > 1) pool.filter { it != previous } else pool
                val mode = choices[random.nextInt(choices.size)]
                var ms = random.nextInt(minSeconds, maxSeconds + 1) * SECOND_MS
                if (totalMs > 0) ms = min(ms, totalMs - elapsed)
                yield(Step.Send(Command.mode(mode), ms, "change $count"))
                elapsed += ms
                previous = mode
                count++
            }
        }

        override fun validate(): String? = when {
            name.isBlank() -> "Enter a name"
            name.length > MAX_NAME -> "Name is too long"
            modes.isEmpty() -> "Pick at least one mode"
            modes.any { it !in 1..Command.MODE_COUNT } -> "Invalid mode"
            minSeconds !in 1..MAX_RANDOM_SECONDS || maxSeconds !in 1..MAX_RANDOM_SECONDS ->
                "Intervals must be 1–$MAX_RANDOM_SECONDS s"
            minSeconds > maxSeconds -> "Shortest interval is longer than the longest"
            totalMinutes !in 0..RunPlan.MAX_MINUTES -> "Total time out of range"
            else -> null
        }

        override fun describe(names: ModeNames): String {
            val which = modes.distinct().sorted().joinToString(", ") { names.mode(it) }
            val every = if (minSeconds == maxSeconds) {
                "every ${Durations.short(minSeconds)}"
            } else {
                "every ${Durations.short(minSeconds)}–${Durations.short(maxSeconds)}"
            }
            val total = if (totalMinutes == 0) "until STOP" else "for ${Durations.short(totalMinutes * 60)}"
            return "$which · $every · $total"
        }

        /** An example run (the real order is random), at most 4 minutes long. */
        override fun timeline(): Timeline {
            val limit = if (totalMinutes == 0) EXAMPLE_SECONDS else min(totalMinutes * 60, EXAMPLE_SECONDS)
            val segments = mutableListOf<TimelineSegment>()
            var total = 0
            for (step in expand(Random(EXAMPLE_SEED))) {
                if (total >= limit) break
                val seconds = min(((step.durationMs ?: 0L) / SECOND_MS).toInt(), limit - total)
                segments += TimelineSegment((step as Step.Send).command.code, seconds)
                total += seconds
            }
            val ending = if (totalMinutes == 0) Timeline.Ending.LOOPS else Timeline.Ending.STOPS
            return Timeline(segments, ending, example = true)
        }
    }

    companion object {
        const val SECOND_MS = 1_000L
        const val MINUTE_MS = 60_000L
        const val MAX_NAME = 40
        const val MAX_STEPS = 50
        const val MAX_STEP_SECONDS = 24 * 60 * 60
        const val MAX_REPEAT = 99
        const val MAX_RAMP_STEP_SECONDS = 3_600
        const val MAX_RANDOM_SECONDS = 3_600
        private const val EXAMPLE_SECONDS = 240
        private const val EXAMPLE_SEED = 7
    }
}

/** One bar of a program preview: [mode] 1..9, or 0 for a pause. */
data class TimelineSegment(val mode: Int, val seconds: Int)

data class Timeline(
    val segments: List<TimelineSegment>,
    val ending: Ending,
    /** True when the timeline is only an example (random programs). */
    val example: Boolean = false,
) {
    enum class Ending { STOPS, LOOPS, HOLDS }

    val totalSeconds: Int get() = segments.sumOf { it.seconds }

    /**
     * For drawing only: a looping program is shown repeated a few times (2 to [maxCycles],
     * aiming for about [targetSegments] steps) so it reads as a wave or pulse train.
     */
    fun preview(targetSegments: Int = 16, maxCycles: Int = 6): Timeline {
        if (ending != Ending.LOOPS || segments.isEmpty() || example) return this
        val cycles = ((targetSegments + segments.size - 1) / segments.size).coerceIn(2, maxCycles)
        return copy(segments = List(cycles) { segments }.flatten())
    }
}

/** A saved program. */
@Serializable
data class Preset(val id: String, val spec: ProgramSpec)
