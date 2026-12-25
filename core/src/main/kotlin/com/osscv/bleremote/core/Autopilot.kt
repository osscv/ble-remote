package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random

/** Ways to play by itself, second by second. */
enum class PlayStyle(val labelEn: String, val aboutEn: String) {
    TEASE("Tease", "Climbs, then drops just before the top. Every climb goes a little higher."),
    BUILD("Build", "Slowly stronger until the end, with short breathers."),
    WAVES("Waves", "Rolls up and down without a hard edge."),
    SURPRISE("Surprise", "You never know what comes next."),
    LAZY("Lazy", "Soft, long and quiet."),
    LEARN("Learns you", "Tries things out and does more of what you like.");

    val label: String get() = tr(labelEn)
    val about: String get() = tr(aboutEn)
}

/** Small movements the autopilot puts together. */
enum class Phrase(val labelEn: String) {
    HOLD("holds"), WAVE("waves"), STAIRS("steps up"), PULSES("pulses"), DROP("drops"), REST("rests");

    val label: String get() = tr(labelEn)
}

enum class Reaction { MORE, GOOD, LESS, TOO_MUCH, BORED }

/** What has been liked so far: a score for every movement and speed. Small, and only numbers. */
@Serializable
data class Taste(val scores: Map<String, Float> = emptyMap()) {
    fun of(key: String) = scores[key] ?: 0f

    /** Old likes fade a little with every new one, so it follows when the person changes. */
    fun learn(keys: List<String>, by: Float): Taste =
        Taste((scores.mapValues { it.value * 0.985f } + keys.associateWith { ((scores[it] ?: 0f) + by).coerceIn(-LIMIT, LIMIT) }))

    val favourite: Phrase? get() = Phrase.entries.filter { of(it.name) > 0.8f }.maxByOrNull { of(it.name) }

    companion object {
        const val LIMIT = 6f
    }
}

/**
 * Plays by itself and listens: it chooses movements by style and by what the person liked
 * before, and moves its own ceiling with every reaction. The ceiling never passes
 * [maxLevel]; it rises one level at a time and only after a "more" or a good while, and
 * "too much" brings it down at once.
 */
class Autopilot(
    val style: PlayStyle,
    private val maxLevel: Int = Command.MODE_COUNT,
    /** Length in seconds, or null for open end. */
    private val length: Int? = null,
    taste: Taste = Taste(),
    private val random: Random = Random.Default,
    start: Int = 3,
) {
    /** One level for a few seconds. */
    data class Beat(val level: Int, val seconds: Int, val phrase: Phrase)

    var taste: Taste = taste
        private set
    var ceiling: Int = start.coerceIn(1, maxLevel)
        private set

    private val queue = ArrayDeque<Beat>()
    private var played = 0
    private var last = 0
    private var phrase = Phrase.HOLD
    private var fast = false
    private var climb = 0
    private var sinceRise = 0
    /** After "too much" it stays down for a while, whatever the style wants. */
    private var calmFor = 0

    val progress: Float get() = length?.let { (played.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    val over: Boolean get() = length != null && played >= length

    /** The next level and how long to stay there. */
    fun next(): Beat {
        if (queue.isEmpty()) compose()
        val b = queue.removeFirst()
        // Never more than two levels up at once; down is always fine.
        val level = b.level.coerceIn(0, minOf(ceiling, last + 2))
        last = level
        played += b.seconds
        sinceRise += b.seconds
        calmFor = (calmFor - b.seconds).coerceAtLeast(0)
        return b.copy(level = level)
    }

    fun react(r: Reaction) {
        val keys = listOf(phrase.name, if (fast) "FAST" else "SLOW")
        when (r) {
            Reaction.GOOD -> taste = taste.learn(keys, 1f)
            Reaction.MORE -> {
                taste = taste.learn(keys, 0.5f)
                rise()
            }
            Reaction.LESS -> {
                taste = taste.learn(keys, -0.5f)
                lower(1)
            }
            Reaction.TOO_MUCH -> {
                taste = taste.learn(keys, -1.5f)
                lower(2)
                calmFor = CALM_SECONDS
            }
            Reaction.BORED -> {
                taste = taste.learn(keys, -1f)
                queue.clear()
            }
        }
    }

    private fun rise() {
        if (calmFor > 0) return
        ceiling = (ceiling + 1).coerceAtMost(maxLevel)
        sinceRise = 0
    }

    private fun lower(by: Int) {
        ceiling = (ceiling - by).coerceAtLeast(1)
        climb = 0
        sinceRise = 0
        queue.clear()
    }

    private fun compose() {
        val p = progress
        // It may try one level more by itself, but not soon after the last change.
        val patience = when (style) {
            PlayStyle.BUILD -> 60
            PlayStyle.TEASE -> 90
            PlayStyle.LAZY -> 300
            else -> 120
        }
        if (sinceRise > patience && ceiling < maxLevel && p < 0.9f) rise()
        phrase = choose()
        fast = when (style) {
            PlayStyle.LAZY -> false
            PlayStyle.SURPRISE -> random.nextBoolean()
            else -> random.nextFloat() < 0.35f + 0.08f * (taste.of("FAST") - taste.of("SLOW"))
        }
        val top = when (style) {
            PlayStyle.BUILD -> (ceiling * (0.5f + 0.5f * p)).roundToInt()
            PlayStyle.LAZY -> (ceiling + 1) / 2
            else -> ceiling
        }.coerceIn(1, ceiling)
        val beat = if (fast) 1 + random.nextInt(2) else 3 + random.nextInt(3)
        when (phrase) {
            Phrase.HOLD -> queue += Beat(top, (if (fast) 8 else 15) + random.nextInt(10), phrase)
            Phrase.WAVE -> {
                val steps = 8
                repeat(2) { for (i in 0 until steps) queue += Beat((1 + (top - 1) * (0.5 - 0.5 * kotlin.math.cos(2 * PI * i / steps))).roundToInt(), beat, phrase) }
            }
            Phrase.STAIRS -> for (l in (top - 3).coerceAtLeast(1)..top) queue += Beat(l, beat + 2, phrase)
            Phrase.PULSES -> repeat(6 + random.nextInt(5)) {
                queue += Beat(top, beat.coerceAtMost(3), phrase)
                queue += Beat((top / 2).coerceAtLeast(1), beat.coerceAtMost(3), phrase)
            }
            Phrase.DROP -> {
                // A climb that stops one short of the top, further up every time, then nothing.
                climb = (climb + 1).coerceAtMost(3)
                val peak = (top - 3 + climb).coerceIn(1, top)
                for (l in 1..peak) queue += Beat(l, beat, phrase)
                queue += Beat(0, 4 + random.nextInt(5), phrase)
            }
            Phrase.REST -> queue += Beat((top / 3).coerceAtLeast(1), 10 + random.nextInt(10), phrase)
        }
    }

    private fun choose(): Phrase {
        val base = when (style) {
            PlayStyle.TEASE -> mapOf(Phrase.DROP to 5f, Phrase.STAIRS to 1f, Phrase.WAVE to 1f, Phrase.REST to 1f)
            PlayStyle.BUILD -> mapOf(Phrase.HOLD to 3f, Phrase.STAIRS to 3f, Phrase.WAVE to 2f, Phrase.PULSES to 1f + 2f * progress, Phrase.REST to 1f - 0.8f * progress)
            PlayStyle.WAVES -> mapOf(Phrase.WAVE to 7f, Phrase.REST to 1f, Phrase.HOLD to 1f)
            PlayStyle.SURPRISE -> Phrase.entries.associateWith { 1f }
            PlayStyle.LAZY -> mapOf(Phrase.HOLD to 3f, Phrase.WAVE to 3f, Phrase.REST to 2f)
            PlayStyle.LEARN -> Phrase.entries.associateWith { 1f }
        }
        // How much what was liked counts against the style.
        val trust = if (style == PlayStyle.LEARN) 0.7f else if (style == PlayStyle.SURPRISE) 0f else 0.3f
        val weights = base.mapValues { (p, w) ->
            // Not the same movement again and again, unless the style is about it.
            val again = if (p == phrase && style != PlayStyle.WAVES && style != PlayStyle.TEASE) 0.5f else 1f
            val calm = if (calmFor > 0 && p != Phrase.REST && p != Phrase.WAVE) 0.05f else 1f
            (w * exp(taste.of(p.name) * trust) * again * calm).coerceAtLeast(0.001f)
        }
        var left = random.nextFloat() * weights.values.sum()
        for ((p, w) in weights) {
            left -= w
            if (left <= 0) return p
        }
        return weights.keys.last()
    }

    companion object {
        const val CALM_SECONDS = 60

        /** A finished program of [seconds], for playing it without anybody reacting. */
        fun program(style: PlayStyle, seconds: Int, maxLevel: Int, taste: Taste = Taste(), random: Random = Random.Default): ProgramSpec.Custom {
            val pilot = Autopilot(style, maxLevel, seconds, taste, random)
            val steps = mutableListOf<SeqStep>()
            var left = seconds
            while (left > 0 && steps.size < ProgramSpec.MAX_STEPS) {
                val b = pilot.next()
                val s = minOf(b.seconds, left)
                left -= s
                val previous = steps.lastOrNull()
                if (previous?.mode == b.level) steps[steps.lastIndex] = SeqStep(b.level, previous.seconds + s) else steps += SeqStep(b.level, s)
            }
            return ProgramSpec.Custom(style.label, steps)
        }
    }
}
