package com.example.bleremote.core

import java.util.Locale
import kotlin.math.roundToInt

/** A question the app asks, answered by tapping an option or typing something else. */
data class Ask(
    val id: String,
    val text: String,
    val options: List<AskOption>,
    /** Offer "Other…" for a typed answer. */
    val allowOther: Boolean = true,
)

/**
 * One answer to tap. [code] is what the app understands ("len:20", "more"…); null means
 * the label itself is the answer (as typed), to be interpreted.
 */
data class AskOption(val label: String, val code: String? = null)

/**
 * Finds out what a short description leaves open (how long, how strong, how it moves,
 * how fast) and asks about it, then builds a program from the description and answers.
 * A detailed description ("mode 3 2 min, pause 20 s…") needs no questions.
 */
object Clarifier {

    enum class Strength(val label: String, val low: Int, val high: Int) {
        GENTLE("gentle", 1, 3),
        MEDIUM("medium", 4, 6),
        STRONG("strong", 7, 9),
        BUILD("gentle to strong", 1, 9),
    }

    enum class Shape(val label: String) {
        STEADY("steady"),
        WAVES("in waves"),
        PULSES("in pulses with breaks"),
        BUILD("building up"),
        RANDOM("with surprising changes"),
    }

    enum class Pace(val label: String) { SLOW("slowly"), MEDIUM("at a medium pace"), FAST("quickly") }

    /** What is known so far, from the description and the answers. */
    data class Facts(
        /** Seconds; 0 = until stopped; null = unknown. */
        val lengthSeconds: Int? = null,
        val strength: Strength? = null,
        /** Modes named in the description, e.g. "between 3 and 6". */
        val modes: IntRange? = null,
        val shape: Shape? = null,
        val pace: Pace? = null,
        /** Answers typed in "Other…", passed on to the AI as they are. */
        val notes: List<String> = emptyList(),
    )

    /** Codes for "doesn't matter". */
    const val SKIP = "skip"

    /**
     * True when [text] says enough to build as written: times together with modes, a
     * range, "every …" or a shape ("mode 3 2 min, pause 20 s", "ramp 1 to 9, 30 s each",
     * "build up over 5 minutes, then hold"). Anything vaguer, and anything without a
     * time, gets questions first.
     */
    fun isDetailed(text: String, names: ModeNames = ModeNames.DEFAULT): Boolean {
        val s = normalize(text, names)
        if (Regex("^(sequence|ramp|random)\\b").containsMatchIn(s)) return true
        if (!DURATION.containsMatchIn(s)) return false
        val structure = MODE.containsMatchIn(s) ||
            Regex("\\b\\d\\s*(?:to|-)\\s*\\d\\b").containsMatchIn(s) ||
            Regex("\\bevery\\s*\\d").containsMatchIn(s)
        return structure || shapeIn(s) != null
    }

    /** What the description itself says. */
    fun factsFrom(text: String, names: ModeNames = ModeNames.DEFAULT): Facts {
        val s = normalize(text, names)
        return Facts(
            lengthSeconds = lengthIn(s),
            strength = strengthIn(s),
            modes = modesIn(s),
            shape = shapeIn(s),
            pace = paceIn(s),
        )
    }

    /** The next question worth asking, or null when there is enough to build. */
    fun next(facts: Facts, asked: Set<String>): Ask? {
        if (facts.lengthSeconds == null && "length" !in asked) return LENGTH
        if (facts.strength == null && facts.modes == null && "strength" !in asked) return STRENGTH
        if (facts.shape == null && facts.strength != Strength.BUILD && "shape" !in asked) return SHAPE
        val moving = facts.shape in listOf(Shape.WAVES, Shape.PULSES, Shape.RANDOM)
        if (moving && facts.pace == null && "pace" !in asked) return PACE
        return null
    }

    /** Applies an answer (a tapped [code], or typed [text]) to the question [id]. */
    fun answer(facts: Facts, id: String, code: String?, text: String? = null): Facts {
        if (code == SKIP) return facts
        if (code != null) {
            val (key, value) = code.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            return when (key) {
                "len" -> facts.copy(lengthSeconds = (value.toIntOrNull() ?: return facts) * 60)
                "str" -> facts.copy(strength = Strength.entries.firstOrNull { it.name.equals(value, true) } ?: return facts)
                "shape" -> facts.copy(shape = Shape.entries.firstOrNull { it.name.equals(value, true) } ?: return facts)
                "pace" -> facts.copy(pace = Pace.entries.firstOrNull { it.name.equals(value, true) } ?: return facts)
                else -> facts
            }
        }
        val typed = text?.trim().orEmpty()
        if (typed.isEmpty()) return facts
        // Read what we can from the typed answer; keep the words for the AI either way.
        val s = normalize(typed, ModeNames.DEFAULT)
        val withNote = facts.copy(notes = facts.notes + typed)
        return when (id) {
            "length" -> withNote.copy(
                lengthSeconds = lengthIn(s) ?: DURATION.find(s)?.let(::seconds) ?: facts.lengthSeconds,
            )
            "strength" -> withNote.copy(strength = strengthIn(s) ?: facts.strength, modes = modesIn(s) ?: facts.modes)
            "shape" -> withNote.copy(shape = shapeIn(s) ?: facts.shape)
            "pace" -> withNote.copy(pace = paceIn(s) ?: facts.pace)
            else -> withNote
        }
    }

    /** Extra words for the AI, e.g. "lasts 20 minutes, gentle (modes 1 to 3), in waves, slowly". */
    fun details(facts: Facts): String = listOfNotNull(
        facts.lengthSeconds?.let { if (it == 0) "keeps going until stopped" else "lasts ${Durations.short(it)}" },
        facts.modes?.let { "modes ${it.first} to ${it.last}" }
            ?: facts.strength?.let { "${it.label} (modes ${it.low} to ${it.high})" },
        facts.shape?.label,
        facts.pace?.label,
        facts.notes.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "also: "),
    ).joinToString(", ")

    /**
     * Builds a program from what is known; unknowns get sensible defaults (medium,
     * steady, 15 minutes). The result lasts exactly the chosen length.
     */
    fun build(facts: Facts, name: String): ProgramSpec {
        val range = facts.modes ?: facts.strength?.let { it.low..it.high } ?: Strength.MEDIUM.let { it.low..it.high }
        val low = range.first.coerceIn(1, Command.MODE_COUNT)
        val high = range.last.coerceIn(low, Command.MODE_COUNT)
        val center = ((low + high) / 2.0).roundToInt()
        val shape = facts.shape ?: if (facts.strength == Strength.BUILD) Shape.BUILD else Shape.STEADY
        val pace = facts.pace ?: Pace.MEDIUM
        val length = facts.lengthSeconds ?: DEFAULT_LENGTH_SECONDS
        val untilStopped = length == 0
        val title = name.take(ProgramSpec.MAX_NAME).ifBlank { "Described" }

        val spec: ProgramSpec = when (shape) {
            Shape.STEADY -> ProgramSpec.Custom(
                title,
                listOf(SeqStep(center, if (untilStopped) 3_600 else length)),
                repeat = if (untilStopped) 0 else 1,
            )
            Shape.WAVES -> {
                val (from, to) = widen(low, high)
                ProgramSpec.Ramp(title, from, to, stepSeconds = waveStep(pace), andBack = true, ending = RampEnding.REPEAT)
            }
            Shape.PULSES -> {
                val (on, off) = pulse(pace)
                val rest = if (low >= 4 && high - low >= 2) low else 0
                ProgramSpec.Custom(title, listOf(SeqStep(high, on), SeqStep(rest, off)), repeat = 0)
            }
            Shape.BUILD -> {
                val (from, to) = widen(low, high)
                val count = to - from + 1
                // Reach the top at about four fifths of the time, then hold it.
                val step = if (untilStopped) buildStep(pace) else (length * 0.8 / count).roundToInt()
                ProgramSpec.Ramp(
                    title, from, to,
                    stepSeconds = step.coerceIn(1, ProgramSpec.MAX_RAMP_STEP_SECONDS),
                    ending = RampEnding.HOLD,
                )
            }
            Shape.RANDOM -> {
                val (min, max) = randomInterval(pace)
                val (from, to) = widen(low, high)
                ProgramSpec.RandomMix(title, (from..to).toList(), min, max, totalMinutes = 0)
            }
        }
        return if (untilStopped) spec else ProgramLength.fit(spec, length)
    }

    // --- Questions ---

    private val LENGTH = Ask(
        "length",
        "How long should it last?",
        listOf(5, 10, 15, 20, 30).map { AskOption("$it min", "len:$it") } + AskOption("Until I stop", "len:0"),
    )
    private val STRENGTH = Ask(
        "strength",
        "How strong?",
        listOf(
            AskOption("Gentle", "str:gentle"),
            AskOption("Medium", "str:medium"),
            AskOption("Strong", "str:strong"),
            AskOption("Gentle to strong", "str:build"),
        ),
    )
    private val SHAPE = Ask(
        "shape",
        "How should it move?",
        listOf(
            AskOption("Steady", "shape:steady"),
            AskOption("Waves", "shape:waves"),
            AskOption("Pulses with breaks", "shape:pulses"),
            AskOption("Build up", "shape:build"),
            AskOption("Surprise me", "shape:random"),
        ),
    )
    private val PACE = Ask(
        "pace",
        "How quickly should it change?",
        listOf(AskOption("Slowly", "pace:slow"), AskOption("Medium", "pace:medium"), AskOption("Quickly", "pace:fast")),
    )

    // --- Reading the description ---

    private fun normalize(text: String, names: ModeNames): String {
        var s = " " + text.lowercase(Locale.ROOT) + " "
        (1..Command.MODE_COUNT)
            .map { it to names.mode(it).lowercase(Locale.ROOT) }
            .filter { it.second != "mode ${it.first}" }
            .sortedByDescending { it.second.length }
            .forEach { (n, label) -> s = s.replace(Regex("(?<![\\p{L}])" + Regex.escape(label) + "(?![\\p{L}])"), " mode $n ") }
        for ((word, digit) in NUMBER_WORDS) s = s.replace(Regex("\\b$word\\b"), digit)
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private val NUMBER_WORDS = listOf(
        "half an hour" to "30 min", "an hour" to "60 min", "a minute" to "1 min",
        "five" to "5", "ten" to "10", "fifteen" to "15", "twenty" to "20", "thirty" to "30",
        "forty five" to "45", "forty-five" to "45", "forty" to "40", "sixty" to "60",
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "six" to "6", "seven" to "7",
        "eight" to "8", "nine" to "9",
    )

    private val DURATION = Regex("(\\d+(?:[.,]\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b")
    private val MODE = Regex("\\b(?:mode|level)\\s*(\\d)\\b")

    private fun seconds(m: MatchResult): Int {
        val value = m.groupValues[1].replace(',', '.').toDouble()
        val unit = m.groupValues[2]
        val factor = when {
            unit.startsWith("h") -> 3600
            unit.startsWith("m") -> 60
            else -> 1
        }
        return (value * factor).roundToInt()
    }

    /** A total length: "for 20 min", "20 minutes", "until I stop"; null if none. */
    private fun lengthIn(s: String): Int? {
        if (Regex("\\b(until (i |you )?stop\\w*|forever|endless\\w*|non ?stop|keep going|on repeat|loop\\w*)\\b").containsMatchIn(s)) return 0
        val durations = DURATION.findAll(s).toList()
        // One duration in a short description is its total length; several are step times.
        if (durations.size == 1 && MODE.findAll(s).count() <= 1) return seconds(durations[0]).takeIf { it > 0 }
        return Regex("\\b(?:for|lasting|about|around)\\s+(\\d+(?:[.,]\\d+)?\\s*(?:hours?|hrs?|h|minutes?|mins?|m))\\b")
            .find(s)?.let { DURATION.find(it.groupValues[1])?.let(::seconds) }
    }

    private fun strengthIn(s: String): Strength? = when {
        Regex("\\b(build\\w*|ramp\\w*|escalat\\w*|gentle to strong|soft to strong|increas\\w*|get\\w* stronger|stronger and stronger)\\b").containsMatchIn(s) -> Strength.BUILD
        Regex("\\b(max\\w*|full|strong\\w*|intense|hard|high|powerful|heavy)\\b").containsMatchIn(s) -> Strength.STRONG
        Regex("\\b(medium|moderate|middle|normal|average)\\b").containsMatchIn(s) -> Strength.MEDIUM
        Regex("\\b(gentle|gently|soft\\w*|light\\w*|low|weak|easy|calm\\w*|mild|relax\\w*|subtle|slight\\w*)\\b").containsMatchIn(s) -> Strength.GENTLE
        else -> null
    }

    private fun modesIn(s: String): IntRange? {
        Regex("\\b(?:between|from)\\s*(?:mode|level)?\\s*(\\d)\\s*(?:and|to|-)\\s*(?:mode|level)?\\s*(\\d)\\b").find(s)?.let {
            val a = it.groupValues[1].toInt()
            val b = it.groupValues[2].toInt()
            if (a in 1..9 && b in 1..9) return minOf(a, b)..maxOf(a, b)
        }
        val named = MODE.findAll(s).map { it.groupValues[1].toInt() }.filter { it in 1..9 }.toList()
        return if (named.isEmpty()) null else named.min()..named.max()
    }

    private fun shapeIn(s: String): Shape? = when {
        Regex("\\b(random\\w*|surpris\\w*|shuffl\\w*|unpredictabl\\w*|mix\\w*|variet\\w*|varied)\\b").containsMatchIn(s) -> Shape.RANDOM
        Regex("\\b(waves?|wavy|rise and fall|up and down|rolling|swell\\w*)\\b").containsMatchIn(s) -> Shape.WAVES
        Regex("\\b(puls\\w*|beats?|bursts?|breaks?|pauses?|on and off|interval\\w*|throb\\w*)\\b").containsMatchIn(s) -> Shape.PULSES
        Regex("\\b(build\\w*|ramp\\w*|climb\\w*|ris\\w*|escalat\\w*|increas\\w*)\\b").containsMatchIn(s) -> Shape.BUILD
        Regex("\\b(steady|constant\\w*|same|continuous\\w*|even\\w*|stable)\\b").containsMatchIn(s) -> Shape.STEADY
        else -> null
    }

    private fun paceIn(s: String): Pace? = when {
        Regex("\\bevery\\s*\\d").containsMatchIn(s) -> Pace.MEDIUM
        Regex("\\b(fast|quick\\w*|rapid\\w*|short|snappy)\\b").containsMatchIn(s) -> Pace.FAST
        Regex("\\b(slow\\w*|gradual\\w*|long|lazy|leisurely)\\b").containsMatchIn(s) -> Pace.SLOW
        else -> null
    }

    private fun widen(low: Int, high: Int): Pair<Int, Int> {
        if (high - low >= 2) return low to high
        val from = (low - 1).coerceAtLeast(1)
        val to = (high + 1).coerceAtMost(Command.MODE_COUNT)
        return if (to - from >= 2) from to to else (to - 2).coerceAtLeast(1) to (from + 2).coerceAtMost(Command.MODE_COUNT)
    }

    private fun waveStep(pace: Pace) = when (pace) {
        Pace.SLOW -> 30
        Pace.MEDIUM -> 15
        Pace.FAST -> 6
    }

    private fun pulse(pace: Pace) = when (pace) {
        Pace.SLOW -> 30 to 15
        Pace.MEDIUM -> 12 to 6
        Pace.FAST -> 5 to 3
    }

    private fun buildStep(pace: Pace) = when (pace) {
        Pace.SLOW -> 60
        Pace.MEDIUM -> 30
        Pace.FAST -> 10
    }

    private fun randomInterval(pace: Pace) = when (pace) {
        Pace.SLOW -> 30 to 90
        Pace.MEDIUM -> 10 to 40
        Pace.FAST -> 4 to 15
    }

    private const val DEFAULT_LENGTH_SECONDS = 15 * 60
}
