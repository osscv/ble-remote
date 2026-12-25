package com.osscv.bleremote.core

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Who guides, what it knows about the person, and what was agreed before the start. */
data class GuideStyle(
    val persona: Persona = Persona.BUILT_IN.first(),
    /** What to call the person. */
    val callName: String? = null,
    val habits: Habits = Habits.NONE,
    val notes: List<MemoryNote> = emptyList(),
    /** The person's plan in their own words, if they wrote or said one. */
    val brief: SessionBrief? = null,
    /** Places to choose from, or empty to not ask. */
    val places: List<PlaceMode> = emptyList(),
    val place: PlaceMode? = null,
    val tasks: Boolean = false,
    val taskReward: Boolean = false,
    /** Skills the guide may use, and the person's rules. */
    val skills: List<Skill> = emptyList(),
    val rules: List<Rule> = emptyList(),
) {
    /** What the rules come down to; kept by the session itself, not left to a model. */
    val limits: RuleLimits by lazy { RuleBook.limits(rules) }
}

/** What the guide makes of the situation, for the card on screen. */
data class GuideAnalysis(val noticed: List<String>, val doing: String, val why: String)

/** The guide's idea for a session, shown before it starts. */
data class GuideOpening(val level: Int, val pattern: GuidePattern, val speed: GuideSpeed, val minutes: Int, val ceiling: Int, val arc: Arc) {

    fun softer() = copy(level = (level - 1).coerceAtLeast(1), ceiling = (ceiling - 1).coerceAtLeast(1)).fit()

    fun stronger(max: Int) = copy(level = (level + 1).coerceAtMost(max), ceiling = (ceiling + 1).coerceAtMost(max)).fit()

    private fun fit() = copy(level = level.coerceAtMost(ceiling))

    companion object {
        /** From the plan in words first, then mood, then what this person usually likes. */
        fun propose(mood: Mood?, style: GuideStyle): GuideOpening {
            val brief = style.brief
            val limit = limit(style)
            val usual = style.habits.goodLevel ?: style.habits.level
            val (level, pattern, speed, minutes) = when (mood) {
                Mood.STRESSED -> Idea(2, GuidePattern.WAVES, GuideSpeed.SLOW, 20)
                Mood.TIRED -> Idea(2, GuidePattern.STEADY, GuideSpeed.SLOW, 15)
                Mood.TOO_MUCH -> Idea(1, GuidePattern.STEADY, GuideSpeed.SLOW, 10)
                Mood.BORED -> Idea(4, GuidePattern.PULSES, GuideSpeed.FAST, 15)
                Mood.EXCITED -> Idea(4, GuidePattern.WAVES, GuideSpeed.MEDIUM, 20)
                Mood.RELAXED -> Idea(3, GuidePattern.WAVES, GuideSpeed.SLOW, 25)
                Mood.HAPPY -> Idea(3, GuidePattern.WAVES, GuideSpeed.MEDIUM, 20)
                null -> Idea(((usual ?: 4) - 1).coerceAtLeast(2), GuidePattern.WAVES, GuideSpeed.MEDIUM, style.habits.minutes?.coerceIn(10, 60) ?: 20)
            }
            val avoid = avoided(style)
            val liked = style.notes.filter { it.kind == MemoryKind.LIKE }.mapNotNull { SessionBrief.read(it.text).pattern }.firstOrNull { it !in avoid }
            val calm = mood == Mood.STRESSED || mood == Mood.TIRED || mood == Mood.TOO_MUCH
            val chosen = brief?.pattern ?: liked ?: pattern.takeIf { it !in avoid } ?: GuidePattern.entries.first { it !in avoid || it == GuidePattern.STEADY }
            // How far it may go without being told: a few levels above the start, less when calm is wanted.
            val reach = if (calm) 2 else 3
            val start = (brief?.startLevel ?: level).coerceAtMost(limit)
            val ceiling = brief?.maxLevel ?: maxOf(start + reach, (usual ?: 0).coerceAtMost(start + 4)).coerceAtMost(limit)
            return GuideOpening(
                level = start.coerceAtMost(ceiling),
                pattern = chosen,
                speed = brief?.speed ?: speed,
                minutes = style.limits.minutes(brief?.minutes ?: minutes),
                ceiling = ceiling.coerceAtMost(limit),
                arc = brief?.arc ?: if (calm) Arc.STEADY else if (mood == Mood.BORED) Arc.SURPRISE else Arc.BUILD,
            )
        }

        /** The lowest of all limits the person set. */
        fun limit(style: GuideStyle): Int =
            minOf(style.persona.maxLevel, style.place?.maxLevel ?: Command.MODE_COUNT, style.brief?.maxLevel ?: Command.MODE_COUNT, style.limits.maxLevel)

        fun avoided(style: GuideStyle): Set<GuidePattern> =
            style.brief?.avoid.orEmpty() + style.limits.avoid + style.notes.filter { it.kind == MemoryKind.DISLIKE }.flatMap { note ->
                GuidePattern.entries.filter { note.text.contains(it.label.trimEnd('s'), ignoreCase = true) }
            }

        private data class Idea(val level: Int, val pattern: GuidePattern, val speed: GuideSpeed, val minutes: Int)
    }
}

/**
 * Decides the next change when the guide steers by itself. Never above the ceiling, never
 * up by more than one level at a time, only up while the person shows signs of being there
 * and nothing speaks against it, and down towards the end.
 */
class Steering(private val opening: GuideOpening, private val avoid: Set<GuidePattern>, private val random: Random = Random.Default) {

    data class Move(val plan: GuidePlan, val why: String)

    private var steps = 0

    /**
     * [progress] 0..1 through the session; [ceiling] may have been lowered since the start;
     * [mayRise] is false right after a change, or when the person did not react for a while.
     */
    fun next(now: GuidePlan, progress: Float, ceiling: Int, mood: Mood?, mayRise: Boolean): Move? {
        steps++
        val wanted = target(progress.coerceIn(0f, 1f), ceiling)
        val against = mood != null && !mood.good && mood != Mood.BORED
        val level = when {
            against -> minOf(now.level, wanted, (now.level - 1).coerceAtLeast(1))
            wanted > now.level && mayRise -> now.level + 1
            wanted < now.level -> now.level - 1
            else -> now.level
        }.coerceIn(1, ceiling)
        // Something else moves too now and then, sooner when it got boring.
        val refresh = if (against) steps % 3 == 0 else mood == Mood.BORED || opening.arc == Arc.SURPRISE || steps % 3 == 0
        var pattern = now.pattern
        var speed = now.speed
        if (refresh) {
            if (against) {
                speed = GuideSpeed.SLOW
            } else if (random.nextBoolean()) {
                pattern = GuidePattern.entries.filter { it != now.pattern && it !in avoid }.randomOrNull(random) ?: now.pattern
            } else {
                speed = GuideSpeed.entries.filter { it != now.speed }.random(random)
            }
        }
        val plan = now.copy(level = level, pattern = pattern, speed = speed, max = ceiling)
        if (plan == now) return null
        return Move(
            plan,
            when {
                against -> tr("you seem {0}, so I make it easier", mood!!.label)
                progress > EASE_FROM && level < now.level -> tr("we are close to the end, so I slow down")
                level > now.level && mood?.good == true -> tr("you seem {0}, and we are {1}% through", mood.label, (progress * 100).roundToInt())
                level > now.level -> tr("it is time for the next step")
                mood == Mood.BORED -> tr("you seemed bored, so I change the rhythm")
                level < now.level -> tr("a little rest before it goes on")
                else -> tr("some change keeps it interesting")
            },
        )
    }

    /** The level the session should have at this point. */
    private fun target(progress: Float, ceiling: Int): Int {
        val low = opening.level.coerceAtMost(ceiling)
        val room = ceiling - low
        if (progress > EASE_FROM) return low
        val through = progress / EASE_FROM
        return when (opening.arc) {
            Arc.STEADY -> low
            Arc.BUILD -> low + (room * through).roundToInt()
            Arc.WAVY -> low + (room * (0.5 - 0.5 * sin(through * 6 * PI + PI / 2))).roundToInt()
            Arc.SURPRISE -> random.nextInt((low - 1).coerceAtLeast(1), ceiling + 1)
        }.coerceIn(1, ceiling)
    }

    private companion object {
        /** The last part of the session goes back down. */
        const val EASE_FROM = 0.85f
    }
}
