package com.osscv.bleremote.core

import kotlin.math.max
import kotlin.random.Random

/** What the person changed about the program that plays; for the controls on the player. */
data class Tuned(
    /** How many levels above (or below) the program it plays. */
    val shift: Int,
    val paused: Boolean,
    /** It is on its way down to its end. */
    val windingDown: Boolean,
    val canSoften: Boolean,
    val canStrengthen: Boolean,
    /** What is left of it, or null when it plays until STOP. Stands still while paused. */
    val leftMs: Long?,
)

/** What to do now. [endsAtMs] is when to ask again; null means when something changes. */
sealed interface PlayNow {
    val endsAtMs: Long?

    data class Send(val command: Command, override val endsAtMs: Long?, val progress: String?) : PlayNow

    /** The program itself has a pause here. */
    data class Rest(override val endsAtMs: Long?, val progress: String?) : PlayNow

    /** The person paused it. */
    data object Held : PlayNow {
        override val endsAtMs: Long? = null
    }

    data object Done : PlayNow {
        override val endsAtMs: Long? = null
    }
}

/**
 * Plays [program] step by step and lets the person change it meanwhile: softer, stronger,
 * paused, longer, or gently down to the end. The program keeps its shape, and nothing goes
 * above [highest]. Times are on one monotonic clock; ask [next] at the start, whenever the
 * time it gave is over, and after every change.
 */
class ProgramPlayer(private val program: ProgramSpec, private val highest: Int, startMs: Long, private val random: Random = Random.Default) {

    private var cursor = StepCursor(program.expand(random))
    private var step: Step? = null

    /** What is left of [step] (null: it has no end), counted from [since]. */
    private var left: Long? = 0
    private var since = startMs

    private var shift = 0
    private var heldSince: Long? = null
    private var windingDown = false

    /** When it ends by itself, if that is known, and when the person wants it to end. */
    private var naturalEnd: Long? = ProgramLength.seconds(program)?.let { startMs + it * 1_000L }
    private var chosenEnd: Long? = null

    /** When it started, moved along by the time it was paused. */
    var startedAtMs = startMs
        private set

    val paused: Boolean get() = heldSince != null

    /** When it will be over, or null when that is open or while it is paused. */
    val endsAtMs: Long? get() = if (paused) null else chosenEnd ?: naturalEnd

    fun next(now: Long): PlayNow {
        if (paused) return PlayNow.Held
        settle(now)
        chosenEnd?.let { if (now >= it) return PlayNow.Done }
        if (step == null || left.let { it != null && it <= 0 }) {
            val following = cursor.next() ?: again() ?: return PlayNow.Done
            step = following
            left = lengthOf(following)
        }
        val end = listOfNotNull(left?.let { now + it }, chosenEnd).minOrNull()
        return when (val s = step!!) {
            is Step.Send -> PlayNow.Send(tuned(s.command), end, s.progress)
            is Step.Pause -> PlayNow.Rest(end, s.progress)
        }
    }

    fun softer() = move(-1)

    fun stronger() = move(1)

    fun pause(now: Long) {
        if (paused) return
        settle(now)
        heldSince = now
    }

    fun resume(now: Long) {
        val from = heldSince ?: return
        val waited = now - from
        naturalEnd = naturalEnd?.plus(waited)
        chosenEnd = chosenEnd?.plus(waited)
        startedAtMs += waited
        since = now
        heldSince = null
    }

    /** It ends in [ms] from now: what is over by then starts again, what is not is cut short. */
    fun endIn(ms: Long, now: Long) {
        if (windingDown) return
        chosenEnd = (heldSince ?: now) + ms.coerceIn(0, MAX_MS)
    }

    /** Adds [ms] to what is left. For a program without an end it means: end in [ms]. */
    fun longer(ms: Long, now: Long) = endIn((leftMs(now) ?: 0) + ms, now)

    /** One level after the other down to the lowest over [ms], then it ends. */
    fun windDown(now: Long, ms: Long = WIND_DOWN_MS) {
        if (windingDown) return
        val s = step
        val from = if (paused || s !is Step.Send) null else tuned(s.command)
        val level = from?.mode ?: 0
        settle(now)
        chosenEnd = null
        shift = 0
        windingDown = true
        step = null
        if (from == null || level == 0) {
            // Nothing is playing at this moment, so there is nothing to bring down.
            heldSince = null
            cursor = StepCursor(emptySequence())
            naturalEnd = now
            return
        }
        val each = max(ms / level, MIN_STEP_MS)
        cursor = StepCursor((level downTo 1).asSequence().map { Step.Send(Command.mode(it, from.channel!!), each, WINDING_DOWN) })
        naturalEnd = now + each * level
    }

    fun tuned(now: Long): Tuned {
        val level = level()
        return Tuned(
            shift = shift,
            paused = paused,
            windingDown = windingDown,
            canSoften = !windingDown && !paused && (if (level != null) level > 1 else shift > -MAX_SHIFT),
            canStrengthen = !windingDown && !paused && (if (level != null) level < highest else shift < MAX_SHIFT),
            leftMs = leftMs(now),
        )
    }

    /** The steps after this one, for the wave, and whether it is over after them. */
    fun upcoming(maxSteps: Int, horizonMs: Long): Pair<List<WaveStep>, Boolean> {
        val end = chosenEnd
        var at = since + (left ?: return emptyList<WaveStep>() to (end != null))
        if (end != null && at >= end) return emptyList<WaveStep>() to true
        val out = mutableListOf<WaveStep>()
        for (s in cursor.peek(maxSteps, horizonMs)) {
            val ms = lengthOf(s)
            val level = if (s is Step.Send) LiveWave.levelOf(tuned(s.command)) else 0
            if (end != null && (ms == null || at + ms >= end)) {
                out += WaveStep(level, end - at)
                return out to true
            }
            out += WaveStep(level, ms)
            at += ms ?: break
        }
        // With a chosen end it starts again after its last step, so that is not the end.
        return out to (end == null && cursor.peekedAll)
    }

    private fun leftMs(now: Long): Long? = (chosenEnd ?: naturalEnd)?.let { (it - (heldSince ?: now)).coerceAtLeast(0) }

    private fun settle(now: Long) {
        if (!paused) left = left?.minus(now - since)
        since = now
    }

    /** From the start again while the person wants more than it has. */
    private fun again(): Step? {
        if (chosenEnd == null || windingDown) return null
        cursor = StepCursor(program.expand(random))
        return cursor.next()
    }

    /** STOP needs a moment to be heard, so a pause is never shorter than that. */
    private fun lengthOf(s: Step): Long? = if (s is Step.Pause) s.durationMs?.let { max(it, AdvertisingFormat.STOP_DURATION_MS) } else s.durationMs

    private fun tuned(command: Command): Command {
        val mode = command.mode?.takeIf { it > 0 } ?: return command
        return Command.mode((mode + shift).coerceIn(1, highest), command.channel!!)
    }

    /** The level that plays now, or null in a pause. */
    private fun level(): Int? = (step as? Step.Send)?.let { tuned(it.command).mode }?.takeIf { it > 0 }

    /** Every press is felt: it counts from what plays, not from what the program says. */
    private fun move(by: Int) {
        if (windingDown || paused) return
        val now = level()
        val asked = (step as? Step.Send)?.command?.mode
        shift = if (now != null && asked != null) (now + by).coerceIn(1, highest) - asked else (shift + by).coerceIn(-MAX_SHIFT, MAX_SHIFT)
    }

    companion object {
        const val WIND_DOWN_MS = 60_000L
        const val WINDING_DOWN = "winding down"
        private const val MIN_STEP_MS = 5_000L
        private const val MAX_SHIFT = Command.MODE_COUNT - 1
        private const val MAX_MS = ProgramSpec.MAX_STEP_SECONDS * 1_000L
    }
}
