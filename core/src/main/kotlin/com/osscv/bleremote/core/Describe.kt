package com.osscv.bleremote.core

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Turns a short description into a program, without any AI. Understands phrases like
 * "mode 3 for 2 min, pause 20 s, mode 6 1 min, repeat 3 times",
 * "ramp 1 to 9, 30 s each, then hold", "waves 2 to 8 every 15 s" or
 * "random 2 4 6 every 10-30 s for 10 min", plus words such as gentle, medium, strong.
 * Also reads the one-line format the on-device AI is asked to answer in.
 */
object ProgramText {

    /** Returns a valid program, or null if the text could not be understood. */
    fun parse(text: String, names: ModeNames = ModeNames.DEFAULT, name: String? = null): ProgramSpec? {
        val clean = normalize(text, names)
        if (clean.isBlank()) return null
        val most = SessionBrief.ceiling(clean)
        val wish = SessionBrief.withoutCeiling(clean).trim()
        if (wish.isEmpty()) return null
        val title = (name?.trim()?.takeIf { it.isNotEmpty() } ?: titleFrom(text)).take(ProgramSpec.MAX_NAME)
        val spec = when (kindOf(wish)) {
            Kind.RANDOM -> parseRandom(wish, title)
            Kind.RAMP -> parseRamp(wish, title)
            Kind.SEQUENCE -> parseSequence(wish, title)
        }
        return spec?.takeIf { it.validate() == null }?.let { if (most != null) it.capped(most) else it }
    }

    /** A short title from the first words of [text], e.g. "Start gentle build". */
    fun titleFrom(text: String): String {
        if (Hears.isChinese(text)) {
            // There are no spaces to count words by: the first part of the sentence.
            return text.trim().split(Regex("[，。,.;；!！?？\\n]")).first { it.isNotBlank() }.trim().take(14)
        }
        val words = text.trim().replace(Regex("[^\\p{L}\\p{N} &'-]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        val title = words.take(4).joinToString(" ").take(30)
        return capital(title).ifEmpty { tr("Described") }
    }

    // --- Normalising ---

    private val numberWords = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10", "fifteen" to "15",
        "twenty" to "20", "thirty" to "30", "forty" to "40", "fifty" to "50", "sixty" to "60",
        "half a minute" to "30 s", "a minute" to "1 min", "an hour" to "1 h", "a few seconds" to "5 s",
    )

    private fun normalize(text: String, names: ModeNames): String {
        var s = names.toModes(text)
        for ((word, digit) in numberWords.entries.sortedByDescending { it.key.length }) {
            s = s.replace(Regex("\\b" + Regex.escape(word) + "\\b"), digit)
        }
        s = s.replace("→", ",").replace("->", ",").replace(";", ",").replace("\n", ",")
            .replace(Regex("\\b(and then|then|followed by|after that|next)\\b"), ",")
            .replace("twice", "2 times")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    // --- Durations ---

    private val durationRegex =
        Regex("(\\d+(?:[.,]\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b|(\\d{1,3}):(\\d{2})\\b")

    private fun seconds(match: MatchResult): Int {
        val (amount, unit, mm, ss) = match.destructured
        if (mm.isNotEmpty()) return mm.toInt() * 60 + ss.toInt()
        val value = amount.replace(',', '.').toDouble()
        val factor = when {
            unit.startsWith("h") -> 3600
            unit.startsWith("m") -> 60
            else -> 1
        }
        return (value * factor).roundToInt()
    }

    private fun durations(s: String): List<Int> = durationRegex.findAll(s).map(::seconds).toList()

    private fun withoutDurations(s: String) = durationRegex.replace(s, " ")

    // --- Kinds ---

    private enum class Kind { SEQUENCE, RAMP, RANDOM }

    private fun kindOf(s: String): Kind = when {
        s.startsWith("random") || s.contains(Regex("\\b(random|randomly|shuffle|surprise|mix|unpredictable)\\b")) -> Kind.RANDOM
        s.startsWith("ramp") || s.startsWith("sequence") -> if (s.startsWith("ramp")) Kind.RAMP else Kind.SEQUENCE
        s.contains(Regex("\\b(ramp|build|builds|building|climb|climbs|increase|increasing|rise|rising|stronger|weaker|escalate|gradual|gradually|step up|step down|wave|waves|cool down|warm up)\\b")) &&
            !s.contains(Regex("\\b(pause|pauses|break|breaks|rest)\\b")) -> Kind.RAMP
        else -> Kind.SEQUENCE
    }

    // --- Sequence ---

    private val intensityWords = listOf(
        Regex("\\b(max|maximum|full|strongest|highest)\\b") to 9,
        Regex("\\b(strong|intense|high|hard|fast)\\b") to 8,
        Regex("\\b(medium|middle|moderate|normal)\\b") to 5,
        Regex("\\b(gentle|soft|low|light|slow|easy|weak)\\b") to 2,
        Regex("\\b(minimum|lowest|softest)\\b") to 1,
    )

    private fun parseSequence(s: String, title: String): ProgramSpec? {
        var repeat = 1
        val steps = mutableListOf<SeqStep>()
        val each = Regex("(${durationRegex.pattern})\\s*(?:each|per step)").find(s)?.let { durations(it.value).first() }
        var lastSeconds = each ?: DEFAULT_STEP_SECONDS
        for (raw in s.removePrefix("sequence").removePrefix(":").split(",")) {
            var part = raw.trim()
            if (part.isEmpty()) continue
            repeatOf(part)?.let {
                repeat = it
                part = part.replace(REPEAT_REGEX, " ").replace(LOOP_REGEX, " ").trim()
            }
            if (part.isEmpty()) continue
            val time = durations(part).firstOrNull()
            val rest = withoutDurations(part)
            val modes = when {
                rest.contains(Regex("\\b(pause|pauses|break|breaks|rest|rests|off|silence|nothing|stop)\\b")) -> listOf(0)
                else -> modesIn(rest).ifEmpty { intensityWords.firstOrNull { it.first.containsMatchIn(rest) }?.let { listOf(it.second) } ?: emptyList() }
            }
            if (modes.isEmpty()) continue
            val secs = (time ?: lastSeconds).coerceIn(1, ProgramSpec.MAX_STEP_SECONDS)
            lastSeconds = secs
            modes.forEach { steps += SeqStep(it, secs) }
        }
        if (steps.none { !it.isPause }) return null
        return ProgramSpec.Custom(title, steps.take(ProgramSpec.MAX_STEPS), repeat.coerceIn(0, ProgramSpec.MAX_REPEAT))
    }

    private val REPEAT_REGEX = Regex("\\b(?:repeat(?:ed)?\\s*(\\d+)(?:\\s*(?:x|times))?|(\\d+)\\s*(?:x|times))\\b")
    private val LOOP_REGEX = Regex("\\b(repeat|loop|loops|forever|until stop|until stopped|on repeat|continuously|again and again|alternat\\w+|taking turns)\\b")

    /** 0 for "loop/forever", N for "repeat N / N times", null if there is no repeat. */
    private fun repeatOf(part: String): Int? {
        REPEAT_REGEX.find(part)?.let { m ->
            val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull()
            if (n != null) return n
        }
        if (LOOP_REGEX.containsMatchIn(part)) return 0
        return null
    }

    /** "mode 3", "level 3", or bare digits 1..9 (durations already removed). */
    private fun modesIn(s: String): List<Int> {
        val explicit = Regex("\\b(?:mode|level|intensity|lvl)\\s*(\\d)\\b").findAll(s).map { it.groupValues[1].toInt() }.toList()
        if (explicit.isNotEmpty()) return explicit.filter { it in 1..Command.MODE_COUNT }
        return Regex("\\b(\\d)\\b").findAll(s).map { it.groupValues[1].toInt() }.filter { it in 1..Command.MODE_COUNT }.toList()
    }

    // --- Ramp ---

    private fun parseRamp(s: String, title: String): ProgramSpec? {
        val noTime = withoutDurations(s)
        val range = Regex("\\bfrom\\s*(?:mode\\s*|level\\s*)?(\\d)\\s*(?:to|-|up to|down to)\\s*(?:mode\\s*|level\\s*)?(\\d)\\b").find(noTime)
            ?: Regex("\\b(?:mode\\s*|level\\s*)?(\\d)\\s*(?:to|-)\\s*(?:mode\\s*|level\\s*)?(\\d)\\b").find(noTime)
        val down = s.contains(Regex("\\b(down|decreas\\w*|weaker|softer|cool down|step down|lower)\\b")) &&
            !s.contains(Regex("\\bup and down\\b"))
        var from = range?.groupValues?.get(1)?.toIntOrNull() ?: if (down) Command.MODE_COUNT else 1
        var to = range?.groupValues?.get(2)?.toIntOrNull() ?: if (down) 1 else Command.MODE_COUNT
        if (range == null && s.contains("warm up")) to = 5
        if (range == null && s.contains("cool down")) from = 7
        if (from !in 1..Command.MODE_COUNT || to !in 1..Command.MODE_COUNT) return null
        if (down && from < to) from = to.also { to = from }
        val andBack = s.contains(Regex("\\b(up and down|and back|back down|wave|waves)\\b"))
        val levels = kotlin.math.abs(to - from) + 1 + if (andBack) kotlin.math.abs(to - from) else 0

        val perStep = Regex("(${durationRegex.pattern})\\s*(?:each|per step|per level|a step|a level)").find(s)?.let { durations(it.value).first() }
            ?: Regex("\\bevery\\s*(${durationRegex.pattern})").find(s)?.let { durations(it.value).first() }
        val total = Regex("\\b(?:over|in|for|within|across)\\s*(${durationRegex.pattern})").find(s)?.let { durations(it.value).first() }
        val step = when {
            perStep != null -> perStep
            total != null -> ceil(total.toDouble() / levels).toInt()
            // "Slow waves, 20 min" is how long it lasts; "ramp 1 to 9, 30 s" is one step.
            else -> durations(s).firstOrNull()?.let { if (it >= WHOLE_FROM_SECONDS) ceil(it.toDouble() / levels).toInt() else it } ?: DEFAULT_RAMP_SECONDS
        }.coerceIn(1, ProgramSpec.MAX_RAMP_STEP_SECONDS)

        val ending = when {
            s.contains(Regex("\\b(hold|holds|stay|stays|keep|keeps|remain|remains|then hold)\\b")) -> RampEnding.HOLD
            s.contains(Regex("\\b(repeat|loop|forever|again|wave|waves|until stop)\\b")) -> RampEnding.REPEAT
            else -> RampEnding.STOP
        }
        return ProgramSpec.Ramp(title, from, to, step, andBack, ending)
    }

    // --- Random ---

    /** "from 3 to 5", "3-5", "between 3 and 5": all levels in between as well. */
    private val RANGE = Regex("(?:mode |level )?\\b([1-9]) ?(?:to|-) ?(?:mode |level )?([1-9])\\b|\\bbetween (?:mode |level )?([1-9]) and (?:mode |level )?([1-9])\\b")

    private fun parseRandom(s: String, title: String): ProgramSpec? {
        var rest = s
        // Interval: "every 10-30 s", "between 10 and 30 s", "every 20 s".
        var minS = DEFAULT_RANDOM_MIN
        var maxS = DEFAULT_RANDOM_MAX
        val rangeMatch = Regex("\\b(?:every|between|each)?\\s*(\\d+)\\s*(?:-|to|and)\\s*(${durationRegex.pattern})").find(rest)
        if (rangeMatch != null) {
            val high = durations(rangeMatch.groupValues[2]).first()
            val unitFactor = when {
                high >= 3600 && high % 3600 == 0 -> 3600
                Regex("\\bm|min").containsMatchIn(rangeMatch.groupValues[2]) -> 60
                else -> 1
            }
            minS = rangeMatch.groupValues[1].toInt() * unitFactor
            maxS = high
            rest = rest.replace(rangeMatch.value, " ")
        } else {
            Regex("\\bevery\\s*(${durationRegex.pattern})").find(rest)?.let {
                minS = durations(it.value).first()
                maxS = minS
                rest = rest.replace(it.value, " ")
            }
        }
        if (minS > maxS) minS = maxS.also { maxS = minS }

        val totalMinutes = when {
            rest.contains(Regex("\\b(until stop|until stopped|forever|no limit|endless)\\b")) -> 0
            else -> Regex("\\b(?:for|over|lasting)\\s*(${durationRegex.pattern})").find(rest)?.let {
                rest = rest.replace(it.value, " ")
                ceil(durations(it.value).first() / 60.0).toInt()
            } ?: durations(rest).firstOrNull { it >= 60 }?.let { it / 60 } ?: 0
        }

        val noTime = withoutDurations(rest)
        val modes = when {
            noTime.contains(Regex("\\ball\\b")) -> (1..Command.MODE_COUNT).toList()
            RANGE.containsMatchIn(noTime) -> RANGE.find(noTime)!!.groupValues.drop(1).filter { it.isNotEmpty() }.map { it.toInt() }.let { (a, b) -> (minOf(a, b)..maxOf(a, b)).toList() }
            modesIn(noTime).isNotEmpty() -> modesIn(noTime)
            noTime.contains(Regex("\\b(strong|high|intense)\\b")) -> (6..9).toList()
            noTime.contains(Regex("\\b(gentle|low|soft|light)\\b")) -> (1..4).toList()
            noTime.contains(Regex("\\b(medium|middle|moderate)\\b")) -> (3..7).toList()
            else -> (1..Command.MODE_COUNT).toList()
        }.distinct().sorted()

        return ProgramSpec.RandomMix(
            title,
            modes,
            minS.coerceIn(1, ProgramSpec.MAX_RANDOM_SECONDS),
            maxS.coerceIn(1, ProgramSpec.MAX_RANDOM_SECONDS),
            totalMinutes.coerceIn(0, RunPlan.MAX_MINUTES),
        )
    }

    private const val DEFAULT_STEP_SECONDS = 60
    private const val WHOLE_FROM_SECONDS = 180
    private const val DEFAULT_RAMP_SECONDS = 30
    private const val DEFAULT_RANDOM_MIN = 10
    private const val DEFAULT_RANDOM_MAX = 60
}

/** Prompt and answer handling for an on-device language model. */
object AssistantPrompt {

    /** The instruction sent to the model; it must answer in one of three one-line forms. */
    fun build(request: String, names: ModeNames = ModeNames.DEFAULT): String {
        val custom = (1..Command.MODE_COUNT)
            .filter { names.own(it) }
            .joinToString("; ") { "\"${names.mode(it)}\" is mode $it" }
        return buildString {
            appendLine("You write programs for a remote with 9 modes. Mode 1 is the gentlest, mode 9 the strongest.")
            if (custom.isNotEmpty()) appendLine("Mode names: $custom.")
            appendLine("Use the modes and times from the LAST request. Answer it with exactly ONE line, in one of these forms:")
            appendLine("SEQUENCE: mode <1-9> <time>, pause <time>, ... ; repeat <number or forever>")
            appendLine("RAMP: from <1-9> to <1-9>, over <total time>, <up, down or up and down>, then <stop, hold or repeat>")
            appendLine("RANDOM: modes <numbers>, every <min>-<max> s, for <minutes> min (or until stop)")
            appendLine("Times look like 30 s or 2 min. Keep the total under 60 minutes unless asked.")
            appendLine()
            appendLine("Request: short strong bursts with small breaks, keep going")
            appendLine("SEQUENCE: mode 8 10 s, mode 2 5 s ; repeat forever")
            appendLine("Request: from 3 up to 7 in 8 minutes, then keep it there")
            appendLine("RAMP: from 3 to 7, over 8 min, up, then hold")
            appendLine("Request: mode 2 for a minute, 4 for half a minute, a break of 10 seconds, all of it three times")
            appendLine("SEQUENCE: mode 2 1 min, mode 4 30 s, pause 10 s ; repeat 3")
            appendLine("Request: surprise me with medium to strong changes for ten minutes")
            appendLine("RANDOM: modes 5 6 7 8, every 10-40 s, for 10 min")
            appendLine("Request: waves between 2 and 5, not stronger, for twenty minutes")
            appendLine("RAMP: from 2 to 5, over 2 min, up and down, then repeat")
            appendLine()
            appendLine("Request: ${request.trim().replace('\n', ' ')}")
        }
    }

    /** Picks the program line out of a model answer and parses it. */
    fun parseAnswer(answer: String, names: ModeNames = ModeNames.DEFAULT, name: String): ProgramSpec? {
        val line = answer.lineSequence()
            .map { it.trim().trim('`', '*', '"') }
            .firstOrNull { it.matches(Regex("(?i)^(sequence|ramp|random)\\s*:.*")) }
        if (line != null) {
            ProgramText.parse(line, names, name)?.let { return it }
        }
        // Some models answer in JSON.
        val json = answer.substringAfter('{', "").substringBeforeLast('}', "")
        if (json.isNotEmpty()) {
            ProgramCodec.decode("{$json}")?.takeIf { it.validate() == null }?.let { spec ->
                return spec.withName(name)
            }
        }
        return null
    }

    /**
     * Asks the model for a new scene in [style] lasting about [minutes]. Higher [variety]
     * asks for more and bigger changes; [inspiration] (a few random words) nudges each
     * request somewhere different.
     */
    fun scene(style: GenStyle, minutes: Int, variety: Float, inspiration: String, names: ModeNames = ModeNames.DEFAULT): String {
        val steps = when {
            variety < 0.34f -> "6 to 12"
            variety < 0.67f -> "10 to 20"
            else -> "16 to 30"
        }
        val changes = when {
            variety < 0.34f -> "Keep changes small and smooth."
            variety < 0.67f -> "Mix small and big changes."
            else -> "Make it bold: big jumps, uneven step times and a few short pauses."
        }
        return buildString {
            appendLine("You design scenes for a remote with 9 modes. Mode 1 is the gentlest, mode 9 the strongest.")
            appendLine("Create a NEW, original scene that feels ${style.prompt}. It lasts about $minutes minutes.")
            appendLine("Use $steps steps. $changes Avoid simple counting patterns like 1 2 3 4 5.")
            appendLine("Let it be inspired by: $inspiration.")
            appendLine("Answer with exactly two lines and nothing else:")
            appendLine("SEQUENCE: mode <1-9> <time>, pause <time>, ... ; repeat 1")
            appendLine("NAME: <a short evocative name, 1 to 3 words>")
            appendLine()
            appendLine("Example:")
            appendLine("SEQUENCE: mode 2 40 s, mode 4 25 s, mode 3 30 s, mode 6 20 s, pause 5 s, mode 7 15 s, mode 5 35 s ; repeat 1")
            appendLine("NAME: Rolling Hills")
        }
    }

    /** Reads a scene answer and fits it to exactly [minutes]; null if it is unusable. */
    fun parseScene(answer: String, minutes: Int, fallbackName: String, names: ModeNames = ModeNames.DEFAULT): ProgramSpec.Custom? {
        val lines = answer.lineSequence().map { it.trim().trim('`', '*', '"').trim() }.toList()
        val name = lines.firstOrNull { it.matches(Regex("(?i)^name\\s*:.*")) }
            ?.substringAfter(':')?.trim()?.trim('"', '*', '.')
            ?.replace(Regex("[^\\p{L}\\p{N} &'-]"), "")
            ?.trim()
            ?.takeIf { it.length in 2..24 }
        val line = lines.firstOrNull { it.matches(Regex("(?i)^sequence\\s*:.*")) } ?: return null
        val parsed = ProgramText.parse(line, names, "Scene") as? ProgramSpec.Custom ?: return null
        val seconds = minutes.coerceIn(1, RunPlan.MAX_MINUTES) * 60
        val once = parsed.copy(repeat = 1)
        if (once.steps.count { !it.isPause } < 3) return null
        val fitted = ProgramLength.fit(once, seconds) as? ProgramSpec.Custom ?: return null
        val title = name?.let { ProgramLength.nameWith(it.replaceFirstChar { c -> c.titlecase(Locale.ROOT) }, seconds) } ?: fallbackName
        return fitted.copy(name = title.take(ProgramSpec.MAX_NAME)).takeIf { it.validate() == null }
    }

}
