package com.osscv.bleremote.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/** Small games that need only the phone; the device (if any) joins in with the level. */
enum class GameKind(val titleEn: String, val howToEn: String) {
    REACTION("Quick tap", "Wait for the buzz, then tap as fast as you can. Too early doesn't count. Five rounds."),
    RHYTHM("Keep the beat", "Feel the beat, then keep tapping along when it goes quiet."),
    STEADY("Steady hand", "Hold the phone still while it buzzes harder and harder. Three wobbles and it's over.");

    val title: String get() = tr(titleEn)
    val howTo: String get() = tr(howToEn)
}

/** Five rounds of "tap when it buzzes". */
class ReactionGame(private val random: Random = Random.Default) {
    val times = mutableListOf<Int>()
    var early = 0
        private set
    private var goAt: Long? = null

    val round: Int get() = times.size + 1
    val done: Boolean get() = times.size >= ROUNDS

    /** Starts a round; returns when to buzz. */
    fun arm(nowMs: Long): Long = (nowMs + random.nextLong(1_500, 5_000)).also { goAt = it }

    /** A tap: the reaction time in ms, or null when it was too early (the round starts over). */
    fun tap(nowMs: Long): Int? {
        val go = goAt ?: return null
        goAt = null
        if (nowMs < go + MIN_HUMAN_MS) {
            early++
            return null
        }
        return (nowMs - go).toInt().coerceAtMost(SLOWEST_MS).also { times += it }
    }

    /** 0..100: 200 ms or better is perfect, a second or slower is nothing; early taps cost a little. */
    val score: Int
        get() = if (times.isEmpty()) 0 else (100 - (times.average() - 200) / 8 - early * 5).roundToInt().coerceIn(0, 100)

    companion object {
        const val ROUNDS = 5
        private const val MIN_HUMAN_MS = 80
        private const val SLOWEST_MS = 2_000
    }
}

/** A beat to pick up and then keep going without help. */
class RhythmGame(val beatMs: Long, private val startMs: Long) {
    private val errors = mutableListOf<Long>()
    private var lastBeat = -1L

    /** Beats that are felt, then beats to keep alone. */
    val endMs: Long get() = startMs + (LEAD_BEATS + SOLO_BEATS) * beatMs

    /** Whether the beat numbered [i] is buzzed. */
    fun audible(i: Int): Boolean = i < LEAD_BEATS

    /** A tap; returns how far off it was in ms (negative = early), or null if it hit no new beat. */
    fun tap(nowMs: Long): Int? {
        if (nowMs > endMs + beatMs / 2) return null
        val beat = ((nowMs - startMs).toDouble() / beatMs).roundToInt().toLong()
        if (beat < 0 || beat <= lastBeat) return null
        lastBeat = beat
        val off = nowMs - (startMs + beat * beatMs)
        if (beat >= LEAD_BEATS) errors += abs(off)
        return off.toInt()
    }

    /** 0..100 from how close the solo taps were; missed beats count as fully off. */
    val score: Int
        get() {
            val worst = beatMs / 2.0
            val total = errors.take(SOLO_BEATS).sumOf { it.toDouble() } + (SOLO_BEATS - errors.size).coerceAtLeast(0) * worst
            return (100 * (1 - total / (SOLO_BEATS * worst))).roundToInt().coerceIn(0, 100)
        }

    companion object {
        const val LEAD_BEATS = 8
        const val SOLO_BEATS = 12
        fun beat(random: Random) = random.nextLong(480, 860)
    }
}

/** Holding still while the level climbs. */
class SteadyGame(private val startMs: Long) {
    var wobbles = 0
        private set
    var level = 1
        private set
    private var lastWobble = Long.MIN_VALUE / 2

    val over: Boolean get() = wobbles >= MAX_WOBBLES

    /** Feeds movement (0..1); returns true when it was counted as a wobble. */
    fun feed(movement: Float, nowMs: Long): Boolean {
        if (over) return false
        level = (1 + (nowMs - startMs) / LEVEL_MS).toInt().coerceIn(1, Command.MODE_COUNT)
        // A little more is allowed as the buzz itself gets stronger.
        val allowed = 0.16f + 0.015f * level
        if (nowMs - startMs < GRACE_MS || nowMs - lastWobble < COOLDOWN_MS || movement < allowed) return false
        lastWobble = nowMs
        wobbles++
        return true
    }

    fun seconds(nowMs: Long): Int = ((nowMs - startMs) / 1000).toInt()

    companion object {
        const val MAX_WOBBLES = 3
        private const val LEVEL_MS = 7_000L
        private const val GRACE_MS = 1_500L
        private const val COOLDOWN_MS = 1_200L
    }
}

/** How much the phone is moving, 0 (still) to 1, from its accelerometer. */
class MovementMeter {
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var primed = false
    var movement = 0f
        private set

    fun feed(ax: Float, ay: Float, az: Float): Float {
        if (!primed) {
            x = ax; y = ay; z = az
            primed = true
        }
        val change = maxOf(abs(ax - x), abs(ay - y), abs(az - z))
        x += 0.12f * (ax - x)
        y += 0.12f * (ay - y)
        z += 0.12f * (az - z)
        val raw = (change / 4f).coerceIn(0f, 1f)
        // Up at once, down slowly, so a short jolt is not missed.
        movement = if (raw > movement) raw else movement + 0.08f * (raw - movement)
        return movement
    }
}

/** Where a session is felt. */
enum class PlayOn(val labelEn: String) { DEVICE("Device"), PHONE("This phone"), BOTH("Both"); val label: String get() = tr(labelEn) }

/** How the phone's own vibration stands in for a level. */
object PhoneBuzz {
    /** Strength 1..255 for phones that can vary it. */
    fun amplitude(level: Int): Int = if (level <= 0) 0 else (40 + (level - 1) * 215 / 8).coerceIn(1, 255)

    /** On and off times in ms that repeat, for phones that can only buzz or not. */
    fun pattern(level: Int): LongArray {
        val on = 30L + 20L * level
        val off = (230L - 24L * level).coerceAtLeast(0)
        return longArrayOf(on, off)
    }
}

/** The same program with no mode above [max]; used for what guests start. */
fun ProgramSpec.capped(max: Int): ProgramSpec {
    val top = max.coerceIn(1, Command.MODE_COUNT)
    return when (this) {
        is ProgramSpec.Custom -> copy(steps = steps.map { if (it.mode > top) it.copy(mode = top) else it })
        is ProgramSpec.Ramp -> copy(fromMode = minOf(fromMode, top), toMode = minOf(toMode, top))
        is ProgramSpec.RandomMix -> copy(modes = modes.map { minOf(it, top) }.distinct())
        is ProgramSpec.Limited -> copy(program = program.capped(top))
        is ProgramSpec.Timer -> Command(command).let { c -> c.mode?.takeIf { it > top }?.let { copy(command = Command.mode(top, c.channel!!).code) } ?: this }
        is ProgramSpec.Live -> Command(command).let { c -> c.mode?.takeIf { it > top }?.let { copy(command = Command.mode(top, c.channel!!).code) } ?: this }
            .let { live -> live.points?.let { live.copy(points = it.map { l -> minOf(l, top) }) } ?: live }
    }
}
