package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Something the AI knows how to do, written in plain words. The file format is the usual
 * one for such skills: a short header with name and description, then the instructions.
 */
@Serializable
data class Skill(
    val id: String,
    val name: String,
    /** When to use it; compared with what is said. */
    val description: String,
    val instructions: String,
    val on: Boolean = true,
    /** Used in every answer, whatever is said. */
    val always: Boolean = false,
    val builtIn: Boolean = false,
    val changedAt: Long = 0,
) {
    fun tidy() = copy(
        name = name.lines().joinToString(" ").trim().take(MAX_NAME),
        description = description.lines().joinToString(" ").trim().take(MAX_DESCRIPTION),
        instructions = instructions.trim().take(MAX_TEXT),
    )

    fun problem(): String? = when {
        name.isBlank() -> tr("Give it a name")
        instructions.isBlank() -> tr("Write what the AI should do")
        !always && description.isBlank() -> tr("Say when it should be used")
        else -> null
    }

    companion object {
        const val MAX_NAME = 40
        const val MAX_DESCRIPTION = 300
        const val MAX_TEXT = 4_000

        val BUILT_IN = listOf(
            Skill("winding-down", "Winding down", "Use when the person is tired, stressed, wants to relax, sleep or calm down in the evening.", "Speak slowly and softly in short sentences. Suggest levels 1 to 3, slow waves, 10 to 20 minutes. Never suggest going stronger. Ask one simple question at a time and remind them to breathe out slowly.", builtIn = true),
            Skill("trainer", "Trainer", "Use when the person talks about training, goals, progress, exercises, sets or getting better.", "Think in sets and rests, like a coach: for example 3 rounds of 2 minutes with 1 minute rest. Name the goal in one sentence, praise finished rounds, and suggest only a small step more than last time.", builtIn = true),
            Skill("story", "Story", "Use when the person asks for a story, an adventure, a scene or role play.", "Tell a short story in parts of two or three sentences. Let the level follow it: calm places are low, exciting ones higher. End every part with two choices for what happens next.", builtIn = true),
            Skill("dares", "Dares", "Use when the person is bored, wants a game, a dare, a challenge or something fun.", "Offer one small, harmless dare at a time that can be done where they are, such as staying still for 20 seconds. Keep it light, count down, and celebrate when it is done. Skip it without a comment if they do not want to.", builtIn = true),
        )
    }
}

/** Reads and writes skill files (Markdown with a header between two lines of ---). */
object SkillFile {
    fun parse(text: String, id: String, now: Long = 0): Skill? {
        val clean = text.replace("\r\n", "\n").removePrefix("\uFEFF").trim()
        if (clean.isEmpty() || clean.length > 100_000) return null
        val head = Regex("^---\\n(.*?)\\n---\\s*(?:\\n|$)", RegexOption.DOT_MATCHES_ALL).find(clean)
        val fields = head?.groupValues?.get(1)?.let(::fields).orEmpty()
        val body = clean.substring(head?.range?.last?.plus(1) ?: 0).trim()
        val title = Regex("^#+ (.+)").find(body)?.groupValues?.get(1)?.trim()
        val skill = Skill(
            id = id,
            name = fields["name"]?.replace('-', ' ')?.replaceFirstChar { it.titlecase(Locale.ROOT) } ?: title ?: return null,
            description = fields["description"].orEmpty(),
            instructions = body,
            always = fields["always"].equals("true", true),
            changedAt = now,
        ).tidy()
        return skill.takeIf { it.instructions.isNotBlank() }
    }

    /** Only "key: text", also over several indented lines; that is all such headers use. */
    private fun fields(header: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        var key: String? = null
        for (line in header.lines()) {
            val m = Regex("^([A-Za-z][\\w-]*):\\s*(.*)$").find(line)
            if (m != null) {
                key = m.groupValues[1].lowercase(Locale.ROOT)
                out[key] = m.groupValues[2].trim().takeUnless { it in setOf(">", "|", ">-", "|-") }.orEmpty()
            } else if (key != null && line.startsWith(" ")) {
                out[key] = (out[key].orEmpty() + " " + line.trim()).trim()
            }
        }
        return out.mapValues { it.value.trim().removeSurrounding("\"").removeSurrounding("'") }
    }

    fun write(s: Skill): String = buildString {
        appendLine("---")
        appendLine("name: ${s.name.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-')}")
        appendLine("description: ${s.description}")
        if (s.always) appendLine("always: true")
        appendLine("---")
        appendLine()
        appendLine(s.instructions)
    }
}

object SkillPicker {
    private val SMALL = setOf("the", "and", "use", "when", "this", "that", "with", "for", "you", "your", "person", "wants", "want", "talks", "about", "asks", "user", "should", "something", "some", "into", "from", "are", "has", "have", "can", "could", "would", "please", "make", "give", "play", "level", "mode", "getting", "better")

    private fun words(text: String): Set<String> =
        Regex("\\p{L}{3,}").findAll(Hears.english(text).lowercase(Locale.ROOT)).map { stem(it.value) }.filter { it !in SMALL }.toSet() + (Hears.pairs(text) - ZH_SMALL)

    private val ZH_SMALL = setOf("使用", "用户", "时候", "什么", "怎么", "可以", "一个", "一下", "我想", "想要", "这个", "那个", "一点", "现在", "今天", "时使", "对方", "想做", "要做", "有点")

    /** "relaxing", "relaxed" and "relax" are the same thing here. */
    private fun stem(w: String): String = listOf("ing", "ed", "es", "s").firstOrNull { w.endsWith(it) && w.length - it.length >= 4 }?.let { w.removeSuffix(it) } ?: w

    /** The skills that fit [said], best first; the ones that always count come first. */
    fun pick(skills: List<Skill>, said: String, most: Int = 2): List<Skill> {
        val spoken = words(said)
        val on = skills.filter { it.on }
        val fitting = on.filter { !it.always }.map { it to words(it.name + " " + it.description).intersect(spoken).size }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        return (on.filter { it.always } + fitting).take(most)
    }

    /** What a model is told. A skill is advice: it can neither start things nor lift a limit, and is told so. */
    fun prompt(skills: List<Skill>, short: Boolean): String? {
        if (skills.isEmpty()) return null
        val room = (if (short) 600 else 3_000) / skills.size
        return skills.joinToString("\n", prefix = "How to do this (limits and STOP always count more):\n") { "[${Lang.english { Lang.local(it.name) }}] " + Lang.english { Lang.local(it.instructions) }.replace(Regex("\\s+"), " ").take(room) }
    }
}

// --- Rules ---

enum class RuleScope(val labelEn: String) { EVERYWHERE("Everywhere"), CHAT("This chat"), PERSONA("One character"); val label: String get() = tr(labelEn) }

/** Something the person laid down for the AI, in their own words: "never above 5", "always ask first". */
@Serializable
data class Rule(
    val id: String,
    val text: String,
    val scope: RuleScope = RuleScope.EVERYWHERE,
    /** The chat or character it belongs to. */
    val target: String? = null,
    val on: Boolean = true,
    val changedAt: Long = 0,
) {
    fun applies(chatId: String?, personaId: String?) = on && when (scope) {
        RuleScope.EVERYWHERE -> true
        RuleScope.CHAT -> target != null && target == chatId
        RuleScope.PERSONA -> target != null && target == personaId
    }

    companion object {
        const val MAX_TEXT = 300
        const val MAX = 100
    }
}

/** What the app itself holds the AI to, whatever the AI makes of the words. The strictest rule counts. */
data class RuleLimits(
    val maxLevel: Int = Command.MODE_COUNT,
    val maxMinutes: Int? = null,
    val avoid: Set<GuidePattern> = emptySet(),
    /** Ask before every change. */
    val ask: Boolean = false,
    val noTasks: Boolean = false,
) {
    val any: Boolean get() = this != RuleLimits()

    /** [wanted] minutes (0 = open end) within the limit. */
    fun minutes(wanted: Int): Int = maxMinutes?.let { if (wanted == 0) it else minOf(wanted, it) } ?: wanted

    /** A finished program, held to the level and length. */
    fun apply(spec: ProgramSpec): ProgramSpec {
        val soft = if (maxLevel < Command.MODE_COUNT) spec.capped(maxLevel) else spec
        val most = maxMinutes?.times(60) ?: return soft
        val length = ProgramLength.seconds(soft)
        return if (length == null || length > most) ProgramLength.fit(soft, most) else soft
    }

    fun points(names: ModeNames = ModeNames.DEFAULT): List<String> = listOfNotNull(
        maxLevel.takeIf { it < Command.MODE_COUNT }?.let { tr("never above {0}", names.mode(it)) },
        maxMinutes?.let { tr("at most {0}", Durations.short(it * 60)) },
        avoid.takeIf { it.isNotEmpty() }?.let { a -> tr("no {0}", a.joinToString(comma) { it.label }) },
        if (ask) tr("asks before it changes anything") else null,
        if (noTasks) tr("no tasks") else null,
    )
}

object RuleBook {
    fun applying(rules: List<Rule>, chatId: String?, personaId: String?): List<Rule> = rules.filter { it.applies(chatId, personaId) }

    fun limits(rules: List<Rule>): RuleLimits = rules.fold(RuleLimits()) { sum, r ->
        val b = SessionBrief.read(r.text)
        RuleLimits(
            maxLevel = minOf(sum.maxLevel, b.maxLevel ?: Command.MODE_COUNT),
            maxMinutes = listOfNotNull(sum.maxMinutes, b.minutes?.takeIf { it > 0 && LONGEST.containsMatchIn(Hears.english(r.text)) }).minOrNull(),
            avoid = sum.avoid + b.avoid,
            ask = sum.ask || b.steers == false,
            noTasks = sum.noTasks || b.tasks == false,
        )
    }

    private val LONGEST = Regex("(?i)\\b(?:max\\w*|at most|not? (?:longer|more)|never|longest|up to|limit|within|stop after)\\b")

    /** For a model, newest first when there is little room. */
    fun prompt(rules: List<Rule>, short: Boolean): String? {
        if (rules.isEmpty()) return null
        val room = if (short) 400 else 1_500
        val lines = mutableListOf<String>()
        for (r in rules.sortedByDescending { it.changedAt }) {
            val line = "- " + r.text.replace(Regex("\\s+"), " ").trim()
            if (lines.sumOf { it.length } + line.length > room) break
            lines += line
        }
        return lines.joinToString("\n", prefix = "Rules from the person, always follow them:\n")
    }
}

/** The saved skills and rules. */
object SkillShelf {
    private const val MAX = 40
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(skills: List<Skill>): String = json.encodeToString(skills)

    /** Built-in ones keep the person's changes and never go missing. */
    fun decode(text: String?): List<Skill> {
        val saved = text?.let { runCatching { json.decodeFromString<List<Skill>>(it) }.getOrNull() }.orEmpty()
        val builtIn = Skill.BUILT_IN.map { b ->
            // What the person did not change follows the language of the app.
            (saved.firstOrNull { it.id == b.id }?.copy(builtIn = true) ?: b).let { it.copy(name = Lang.local(it.name), description = Lang.local(it.description), instructions = Lang.local(it.instructions)) }
        }
        return (builtIn + saved.filter { s -> builtIn.none { it.id == s.id } }.map { it.copy(builtIn = false) }).distinctBy { it.id }.take(MAX)
    }

    fun encodeRules(rules: List<Rule>): String = json.encodeToString(rules)
    fun decodeRules(text: String?): List<Rule> = text?.let { runCatching { json.decodeFromString<List<Rule>>(it) }.getOrNull() }.orEmpty().take(Rule.MAX)
}
