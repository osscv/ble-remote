package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale

/** What a spoken phrase does. */
sealed interface VoiceAction {
    data object Stop : VoiceAction
    data object Pause : VoiceAction
    data object Resume : VoiceAction
    data object More : VoiceAction
    data object Less : VoiceAction
    data class Level(val level: Int) : VoiceAction
    data class Play(val target: StartTarget) : VoiceAction
    /** A built-in scene, by id. */
    data class Scene(val id: String) : VoiceAction

    fun encode(): String = when (this) {
        Stop -> "stop"
        Pause -> "pause"
        Resume -> "resume"
        More -> "more"
        Less -> "less"
        is Level -> "level:$level"
        is Play -> "play:${target.encode()}"
        is Scene -> "scene:$id"
    }

    companion object {
        fun decode(text: String): VoiceAction? {
            val value = text.substringAfter(':', "")
            return when (text.substringBefore(':')) {
                "stop" -> Stop
                "pause" -> Pause
                "resume" -> Resume
                "more" -> More
                "less" -> Less
                "level" -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let(::Level)
                "play" -> StartTarget.decode(value)?.let(::Play)
                "scene" -> value.takeIf { Scenes.byId(it) != null }?.let(::Scene)
                else -> null
            }
        }
    }
}

/** A keyword the person made up, e.g. "sunshine" → start a program. */
@Serializable
data class VoiceKeyword(val phrase: String, val action: String)

/**
 * Understands short spoken commands. STOP words win over everything else in what was said;
 * then the person's own keywords, then the built-in words.
 */
class VoiceCommands(private val keywords: List<VoiceKeyword> = emptyList(), private val names: ModeNames = ModeNames.DEFAULT) {

    private val own = keywords
        .mapNotNull { k -> VoiceAction.decode(k.action)?.let { normalize(k.phrase) to it } }
        .filter { it.first.isNotEmpty() }
        .sortedByDescending { it.first.length }

    fun read(spoken: String): VoiceAction? {
        // Names stand apart, so their characters are not read as parts of other words.
        val s = normalize(Hears.apart(spoken, keywords.map { it.phrase } + (1..Command.MODE_COUNT).filter(names::own).map(names::mode) + Scenes.all.map { it.title }))
        if (s.isEmpty()) return null
        fun has(phrase: String) = " $s ".contains(" $phrase ")
        fun any(vararg phrases: String) = phrases.any(::has)

        if (any(*STOP_WORDS) || s.endsWith("no more")) return VoiceAction.Stop
        own.firstOrNull { has(it.first) }?.let { return it.second }
        if (any("pause", "hold on", "wait")) return VoiceAction.Pause
        if (any("continue", "resume", "go on", "carry on")) return VoiceAction.Resume
        // Before the number: "mode 8 is too strong" does not ask for mode 8.
        if (any("too strong", "too much", "too intense", "too hard", "too high")) return VoiceAction.Less

        // "Mode five", "level 5", "five", or the mode's own name.
        val number = Regex("(?:mode|level|number) ([1-9])\\b").find(s)?.groupValues?.get(1)?.toInt()
            ?: s.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }
        if (number != null) return VoiceAction.Level(number)
        for (n in 1..Command.MODE_COUNT) {
            val label = names.mode(n)
            if (names.own(n) && has(normalize(label))) return VoiceAction.Level(n)
        }

        if (any("maximum", "full power")) return VoiceAction.Level(Command.MODE_COUNT)
        if (any("minimum", "lowest")) return VoiceAction.Level(1)
        // "Warm up" and "cool down" are scenes, although they have "up" and "down" in them.
        val asked = s.replace(Regex("^(?:(?:play|start|put on|please|the|some|a bit of|i want) )+"), "")
        Scenes.all.firstOrNull { asked == normalize(it.title) }?.let { return VoiceAction.Scene(it.id) }
        if (any("less", "softer", "slower", "lower", "down", "weaker", "gentler")) return VoiceAction.Less
        if (any("more", "stronger", "harder", "faster", "higher", "up") && !refusesMore(s)) return VoiceAction.More
        return Scenes.all.firstOrNull { has(normalize(it.title)) }?.let { VoiceAction.Scene(it.id) }
    }

    companion object {
        const val MAX_KEYWORDS = 30
        const val MAX_PHRASE = 30
        private val STOP_WORDS = arrayOf("stop", "red", "enough", "off", "turn off", "end it", "quit")

        /** The list shown to the person: what to say, what it does. */
        val HELP get() = listOf(
            tr("Stop · Enough · Off · Red") to tr("Stops everything at once"),
            tr("More · Stronger · Up") to tr("One mode up"),
            tr("Less · Softer · Down") to tr("One mode down"),
            tr("Mode 5 · Five") to tr("Goes to that mode (its own name works too)"),
            tr("Pause · Continue") to tr("Pauses and carries on"),
            tr("Waves · Pulses · Surprise…") to tr("Plays that scene"),
        )

        fun normalize(text: String): String {
            var s = Hears.english(text).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            for ((word, digit) in NUMBERS) s = s.replace(Regex("\\b$word\\b"), digit)
            return s.replace(Regex("\\s+"), " ").trim()
        }

        private val NUMBERS = listOf(
            "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
            "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
        )

        private val json = Json { ignoreUnknownKeys = true }
        private val list = ListSerializer(VoiceKeyword.serializer())
        fun encode(keywords: List<VoiceKeyword>): String = json.encodeToString(list, keywords)
        fun decode(text: String?): List<VoiceKeyword> =
            if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(list, text) }.getOrDefault(emptyList())

        /** A reason a new keyword cannot be used, or null. */
        fun problem(phrase: String, existing: List<VoiceKeyword>): String? {
            val p = normalize(phrase)
            return when {
                p.isEmpty() -> tr("Type a word or short phrase")
                p.length > MAX_PHRASE -> tr("Keep it short")
                STOP_WORDS.any { " $p ".contains(" $it ") } -> tr("Words that mean STOP cannot be changed")
                existing.any { normalize(it.phrase) == p } -> tr("You already use that one")
                existing.size >= MAX_KEYWORDS -> tr("At most {0} keywords", MAX_KEYWORDS)
                else -> null
            }
        }
    }
}

/** "Don't go stronger", "never higher", "no more": the opposite of asking for more. [s] is in lower case. */
internal fun refusesMore(s: String): Boolean = REFUSES_MORE.containsMatchIn(s)
private val REFUSES_MORE = Regex("(?<!why )\\b(?:no |(?:not|never|don ?'?t|do not|without) (?:\\w+ ){0,2})(?:more|stronger|harder|higher|faster|up)\\b")
