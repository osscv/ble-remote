package com.osscv.bleremote.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** How a video's or song's sound becomes levels. */
enum class SoundStyle(val labelEn: String, val helpEn: String) {
    LOUDNESS("Loudness", "Louder parts are stronger"),
    BEAT("Beat", "Kicks in on beats and sudden sounds"),
    FLOW("Flow", "Slow, smooth changes with the mood");

    val label: String get() = tr(labelEn)
    val help: String get() = tr(helpEn)
}

/** Levels over time that play in sync with a file. */
class LevelTrack(private val levels: ByteArray, val stepMs: Int) {
    val durationMs: Long get() = levels.size.toLong() * stepMs
    val isSilent: Boolean get() = levels.all { it.toInt() == 0 }

    /** Level at [positionMs]; 0 before the start and after the end. */
    fun levelAt(positionMs: Long): Int = if (positionMs < 0) 0 else levels.getOrNull((positionMs / stepMs).toInt())?.toInt() ?: 0

    /** Changes as steps, for a preview or to save; long files are condensed to the main changes. */
    fun steps(): List<SeqStep> {
        val changes = mutableListOf<Pair<Long, Int>>()
        for (i in levels.indices) if (changes.lastOrNull()?.second != levels[i].toInt()) changes += i.toLong() * stepMs to levels[i].toInt()
        return SessionMeter.condense(changes, durationMs)
    }

    /** An evenly spaced outline for drawing, as a program would look. */
    fun outline(points: Int = 120): List<Int> = List(points) { i ->
        val from = (levels.size.toLong() * i / points).toInt()
        val to = (levels.size.toLong() * (i + 1) / points).toInt().coerceAtLeast(from + 1).coerceAtMost(levels.size)
        if (from >= to) 0 else (from until to).maxOf { levels[it].toInt() }
    }
}

/**
 * Turns a loudness curve (one dB value per [WINDOW_MS]) into levels. Files are recorded
 * at very different volumes, so levels are set relative to the file's own quiet and loud
 * parts rather than to fixed values.
 */
object AudioMapper {
    const val WINDOW_MS = 50
    /** Commands change at most this often, which the radio can follow. */
    const val STEP_MS = 250
    private const val SILENCE_DB = -55f

    /** [strength] shifts the result: -2 softer … +2 stronger. */
    fun map(db: FloatArray, style: SoundStyle, strength: Int = 0, maxLevel: Int = Command.MODE_COUNT): LevelTrack {
        val perStep = STEP_MS / WINDOW_MS
        val count = (db.size + perStep - 1) / perStep
        if (count == 0) return LevelTrack(ByteArray(0), STEP_MS)
        val loud = FloatArray(count) { i -> (i * perStep until minOf((i + 1) * perStep, db.size)).maxOf { db[it] } }
        val heard = loud.filter { it > SILENCE_DB }.sorted()
        if (heard.isEmpty()) return LevelTrack(ByteArray(count), STEP_MS)
        val low = heard[(heard.size * 0.10).toInt()]
        // At least 12 dB between "quiet" and "loud", or a steady hum would jump around.
        val high = maxOf(heard[((heard.size - 1) * 0.97).toInt()], low + 12f)
        val amount = FloatArray(count) { i ->
            if (loud[i] <= SILENCE_DB) 0f else ((loud[i] - low) / (high - low)).coerceIn(0f, 1f)
        }
        val shaped = when (style) {
            SoundStyle.LOUDNESS -> follow(amount, up = 0.8f, down = 0.45f)
            SoundStyle.FLOW -> follow(amount, up = 0.08f, down = 0.06f)
            SoundStyle.BEAT -> {
                // How much louder than just before: a kick stands out, a wall of sound does not.
                val slow = follow(amount, up = 0.25f, down = 0.25f)
                val kicks = FloatArray(count) { i -> ((amount[i] - (if (i == 0) 0f else slow[i - 1])) * 2.2f + 0.35f * amount[i]).coerceIn(0f, 1f) }
                follow(kicks, up = 1f, down = 0.55f)
            }
        }
        val levels = ByteArray(count)
        var current = 0
        for (i in 0 until count) {
            val raw = if (loud[i] <= SILENCE_DB && shaped[i] < 0.08f) 0f else 1 + shaped[i] * (Command.MODE_COUNT - 1) + strength
            val next = raw.roundToInt()
            // Ignore wavering around the edge between two levels.
            if (raw == 0f) current = 0 else if (current == 0 || abs(raw - current) > 0.65f) current = next.coerceIn(1, maxLevel)
            levels[i] = current.toByte()
        }
        return LevelTrack(levels, STEP_MS)
    }

    private fun follow(values: FloatArray, up: Float, down: Float): FloatArray {
        val out = FloatArray(values.size)
        var v = values.firstOrNull() ?: 0f
        for (i in values.indices) {
            v += (if (values[i] > v) up else down) * (values[i] - v)
            out[i] = v
        }
        return out
    }
}

/** Collects decoded 16-bit sound into one loudness value per [AudioMapper.WINDOW_MS]. */
class LoudnessCurve(sampleRate: Int, channels: Int) {
    private val window = (sampleRate * channels * AudioMapper.WINDOW_MS / 1000).coerceAtLeast(1)
    private val buffer = ShortArray(window)
    private var filled = 0
    private var values = FloatArray(4_096)
    private var size = 0

    fun add(samples: ShortArray, count: Int = samples.size) {
        var i = 0
        while (i < count) {
            val n = minOf(count - i, window - filled)
            System.arraycopy(samples, i, buffer, filled, n)
            filled += n
            i += n
            if (filled == window) flush()
        }
    }

    private fun flush() {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = LiveLevels.rmsDb(buffer, filled)
        filled = 0
    }

    fun finish(): FloatArray {
        if (filled > window / 4) flush()
        return values.copyOf(size)
    }
}
