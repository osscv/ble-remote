package com.osscv.bleremote.core

import java.util.Locale

/** How strong it gets over the session. */
enum class Arc(val labelEn: String) {
    BUILD("builds up slowly"),
    STEADY("stays even"),
    WAVY("goes up and down"),
    SURPRISE("full of surprises");

    val label: String get() = tr(labelEn)
}

/**
 * What the person expects from a session, read from their own words: "twenty minutes,
 * start gentle, never above 5, no pulses, surprise me near the end". Everything that was
 * not said is null; the words themselves are kept for a model.
 */
data class SessionBrief(
    val words: String,
    val minutes: Int? = null,
    /** It never goes above this. */
    val maxLevel: Int? = null,
    val startLevel: Int? = null,
    val arc: Arc? = null,
    val pattern: GuidePattern? = null,
    val speed: GuideSpeed? = null,
    val avoid: Set<GuidePattern> = emptySet(),
    val tasks: Boolean? = null,
    /** True: steer by yourself. False: ask me every time. */
    val steers: Boolean? = null,
    val mood: Mood? = null,
) {
    /** Something in the words was understood, beyond the mood. */
    val says: Boolean
        get() = minutes != null || maxLevel != null || startLevel != null || arc != null || pattern != null || speed != null || avoid.isNotEmpty()

    /** What was understood, as short points to show back. */
    fun points(names: ModeNames = ModeNames.DEFAULT): List<String> = listOfNotNull(
        minutes?.let { if (it == 0) tr("Until you stop it") else Durations.short(it * 60) },
        startLevel?.let { tr("Starts with {0}", names.mode(it)) },
        maxLevel?.let { tr("Never above {0}", names.mode(it)) },
        arc?.label?.let(::capital),
        pattern?.let { p -> capital(p.label) + (speed?.let { comma + it.label } ?: "") }
            ?: speed?.let { tr("{0} changes¦speed", capital(it.label)) },
        avoid.takeIf { it.isNotEmpty() }?.let { a -> tr("No {0}", a.joinToString(comma) { it.label }) },
        tasks?.let { if (it) tr("With tasks") else tr("No tasks") },
        steers?.let { if (it) tr("I decide what comes next") else tr("I ask before I change anything") },
    )

    companion object {
        const val MAX_WORDS = 500

        fun read(text: String, names: ModeNames = ModeNames.DEFAULT): SessionBrief {
            val s = " " + digits((if (Hears.isChinese(text)) names.toModes(text) else text).lowercase(Locale.ROOT).replace('’', '\'')) + " "
            fun has(pattern: String) = Regex("\\b(?:$pattern)\\b").containsMatchIn(s)
            val avoid = GuidePattern.entries.filter { p ->
                val word = when (p) {
                    GuidePattern.WAVES -> "waves?|up and down"
                    GuidePattern.PULSES -> "puls\\w*|bursts?|on and off"
                    GuidePattern.STEADY -> "steady|boring|monotone"
                }
                has("(?:no|without|not|don't like|don't want|hate|avoid)(?: any| the)? (?:$word)")
            }.toSet()
            val wanted = when {
                GuidePattern.WAVES !in avoid && has("waves?|wavy|rolling") -> GuidePattern.WAVES
                GuidePattern.PULSES !in avoid && has("puls\\w*|bursts?|beats?|rhythm\\w*") -> GuidePattern.PULSES
                GuidePattern.STEADY !in avoid && has("steady|constant|even") -> GuidePattern.STEADY
                else -> null
            }
            return SessionBrief(
                words = text.trim().replace(Regex("\\s+"), " ").take(MAX_WORDS),
                minutes = if (has("until i (?:say )?stop|no limit|as long as|open end|forever")) 0 else minutes(s),
                maxLevel = ceiling(s),
                startLevel = start(s),
                arc = when {
                    has("surpris\\w*|unpredictable|random|spontaneous|anything goes") -> Arc.SURPRISE
                    has("build\\w*|stronger and stronger|slowly (?:get|go|become)\\w*|step by step|little by little|gradual\\w*|increase\\w*|work up") -> Arc.BUILD
                    has("up and down|tease\\w*|back and forth|come and go") -> Arc.WAVY
                    has("same (?:level|strength)|stays? (?:the same|even)|steady|constant") -> Arc.STEADY
                    else -> null
                },
                pattern = wanted,
                speed = when {
                    has("slow(?! down)|slowly(?! (?:build|get|go|becom|increas|rais|climb|ris|work))|calm|relax\\w*") -> GuideSpeed.SLOW
                    has("fast|quick\\w*|rapid") -> GuideSpeed.FAST
                    else -> null
                },
                avoid = avoid,
                tasks = when {
                    has("(?:no|without|skip the) (?:tasks?|games?|challenges?)") -> false
                    has("tasks?|challenges?|dares?") -> true
                    else -> null
                },
                steers = when {
                    has("ask (?:me )?(?:first|before|every time|each time)|check with me|don't decide|i decide|i'm in control") -> false
                    has("you decide|take (?:the lead|control|over)|surprise me|up to you|you're in control|lead me|do what you want|your choice") -> true
                    else -> null
                },
                mood = MoodReader.fromWords(text),
            )
        }

        /**
         * "never above 5", "not stronger than 4", "max 6", "stay below 7". Used for every
         * wish, also ones a model turns into a program, so a limit said in words holds.
         */
        fun ceiling(text: String): Int? {
            val s = " " + digits(Hears.english(text).lowercase(Locale.ROOT).replace('’', '\'')) + " "
            BELOW.find(s)?.let { return (it.groupValues[1].toInt() - 1).coerceAtLeast(1) }
            return AT_MOST.find(s)?.groupValues?.get(1)?.toInt()
        }

        /** [text] without the words [ceiling] reads, so "not above 6" is not taken for a wish for level 6. */
        internal fun withoutCeiling(text: String): String = AT_MOST.replace(BELOW.replace(text, " "), " ")

        private val BELOW: Regex
        private val AT_MOST: Regex
        init {
            val level = "(?:mode |level |number )?([1-9])\\b(?! ?(?:min|sec|s\\b|h\\b|hour|times|x\\b|%|:))"
            BELOW = Regex("\\b(?:below|under|less than|lower than) $level")
            val words = "(?:never|not|don't|do not|no|nothing)(?: \\w+)?(?: \\w+)? (?:above|over|past|beyond|higher than|stronger than|more than)|max(?:imum)?(?: of| is| at)?|at most|no more than|up to at most|limit(?: of| is| at)?|cap(?: of| at| is)?"
            AT_MOST = Regex("\\b(?:$words) $level")
        }

        private fun start(s: String): Int? {
            Regex("\\b(?:start|begin)\\w*(?: \\w+){0,3}? (?:mode |level )?([1-9])\\b(?! ?(?:min|sec|s\\b|h\\b|hour|:))").find(s)?.let { return it.groupValues[1].toInt() }
            val m = Regex("\\b(?:start|begin)\\w*(?: \\w+){0,2}? (gentl\\w*|soft\\w*|low|easy|light\\w*|calm\\w*|slow\\w*|medium|middle|strong\\w*|hard|high)\\b").find(s) ?: return null
            return when (m.groupValues[1].take(3)) {
                "med", "mid" -> 4
                "str", "har", "hig" -> 6
                else -> 2
            }
        }

        private fun minutes(s: String): Int? {
            if (Regex("\\bhalf an hour\\b").containsMatchIn(s)) return 30
            if (Regex("\\b(?:a )?quarter of an hour\\b").containsMatchIn(s)) return 15
            if (Regex("\\ban hour and a half\\b").containsMatchIn(s)) return 90
            Regex("\\b(\\d{1,2})(?:[.,](\\d))? ?(?:h|hours?|hrs?)\\b").find(s)?.let { m ->
                return ((m.groupValues[1] + "." + m.groupValues[2].ifEmpty { "0" }).toFloat() * 60).toInt().coerceIn(1, RunPlan.MAX_MINUTES)
            }
            if (Regex("\\ban hour\\b").containsMatchIn(s)) return 60
            // The longest time mentioned is the session; shorter ones are parts of it.
            return Regex("\\b(\\d{1,3}) ?(?:min\\w*|m)\\b").findAll(s).map { it.groupValues[1].toInt() }.maxOrNull()?.takeIf { it > 0 }?.coerceAtMost(RunPlan.MAX_MINUTES)
        }

        private fun digits(s: String): String {
            var out = s
            for ((word, digit) in NUMBERS) out = out.replace(Regex("\\b$word\\b"), digit)
            return out.replace(Regex("\\s+"), " ").trim()
        }

        private val NUMBERS = listOf(
            "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
            "nine" to "9", "ten" to "10", "fifteen" to "15", "twenty" to "20", "thirty" to "30", "forty" to "40", "fifty" to "50", "sixty" to "60",
        )
    }
}
