package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

/** How a character talks when the app itself finds the words, and what a model is told about it. */
enum class Manner(val labelEn: String, val prompt: String) {
    WARM("Warm", "warm, caring and encouraging"),
    PLAYFUL("Playful", "playful, teasing in a friendly way, full of energy and little jokes"),
    CALM("Calm", "calm and slow, with few soft words"),
    COACH("Coach", "a motivating coach: direct, confident, sets small goals and praises progress");

    val label: String get() = tr(labelEn)
}

/** Someone the person can talk to: a name, a way of talking, and how far it may go. */
@Serializable
data class Persona(
    val id: String,
    val name: String,
    val manner: Manner = Manner.WARM,
    /** The person's own words about who this is and how to behave; only a model can follow them. */
    val about: String = "",
    /** It never goes above this level. */
    val maxLevel: Int = Command.MODE_COUNT,
    /** Changes things by itself during a session instead of asking first. */
    val steers: Boolean = true,
    val builtIn: Boolean = false,
    /** When the person last changed it, epoch ms; 0 = never. */
    val changedAt: Long = 0,
) {
    /** For a model: who it is. */
    fun prompt(): String = buildString {
        append("Your name is $name. You are ${manner.prompt}.")
        if (about.isNotBlank()) append(" ").append(about.trim().replace(Regex("\\s+"), " ").take(MAX_ABOUT)).append(if (about.trimEnd().lastOrNull() in listOf('.', '!', '?')) "" else ".")
    }

    fun tidy(): Persona = copy(
        name = cleanName(name) ?: "Nova",
        about = about.trim().take(MAX_ABOUT),
        maxLevel = maxLevel.coerceIn(1, Command.MODE_COUNT),
    )

    companion object {
        const val MAX_NAME = 20
        const val MAX_ABOUT = 600

        val BUILT_IN = listOf(
            Persona("nova", "Nova", Manner.PLAYFUL, builtIn = true),
            Persona("luna", "Luna", Manner.CALM, builtIn = true),
            Persona("sunny", "Sunny", Manner.WARM, builtIn = true),
            Persona("max", "Max", Manner.COACH, builtIn = true),
        )

        fun cleanName(text: String): String? =
            text.filterNot { it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim().ifEmpty { null }
    }
}

object Personas {
    private const val MAX = 30
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(list: List<Persona>): String = json.encodeToString(list)

    /** The saved characters. Built-in ones the person changed keep their changes; missing ones come back. */
    fun decode(text: String?): List<Persona> {
        val saved = text?.let { runCatching { json.decodeFromString<List<Persona>>(it) }.getOrNull() }.orEmpty().map { it.tidy() }
        val builtIn = Persona.BUILT_IN.map { b -> saved.firstOrNull { it.id == b.id }?.copy(builtIn = true) ?: b }
        return (builtIn + saved.filter { s -> builtIn.none { it.id == s.id } }.map { it.copy(builtIn = false) }).distinctBy { it.id }.take(MAX)
    }
}

/** Being called by name: "Hey Nova, a bit softer". */
object CalledName {
    private val GREETINGS = setOf("hey", "hi", "hello", "ok", "okay", "yo", "oh", "嘿", "喂", "嗨", "哎", "诶", "你好", "哈喽", "好")

    /** How Chinese speech services write the names of the built-in characters. */
    private val SOUNDS = mapOf("nova" to listOf("诺娃", "诺瓦", "诺华"), "luna" to listOf("露娜", "卢娜", "鲁娜"), "sunny" to listOf("桑尼", "珊妮", "三尼"), "max" to listOf("麦克斯", "马克斯", "迈克斯"))

    /**
     * What was said to [name], without the name; null when it was not addressed at all.
     * Empty when only the name was said. Speech services spell names their own way, so
     * a small difference is forgiven.
     */
    fun heard(text: String, name: String): String? {
        if (Hears.isChinese(text)) {
            val sounds = SOUNDS[letters(name)].orEmpty() + listOf(name).filter(Hears::isChinese)
            sounds.firstNotNullOfOrNull { chinese(text, it) }?.let { return it }
        }
        val words = Hears.apart(text).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val wanted = letters(name)
        if (words.isEmpty() || wanted.isEmpty()) return null
        val count = name.trim().split(Regex("\\s+")).size
        // At the start, perhaps after a greeting, or at the very end ("softer, Nova").
        for (skip in 0..1) {
            if (skip == 1 && letters(words[0]) !in GREETINGS) break
            for (n in listOf(count, count + 1)) {
                if (skip + n > words.size) continue
                if (alike(words.subList(skip, skip + n).joinToString("") { letters(it) }, wanted)) {
                    return tidy(words.drop(skip + n))
                }
            }
        }
        if (words.size > count && alike(words.takeLast(count).joinToString("") { letters(it) }, wanted)) return tidy(words.dropLast(count))
        return null
    }

    private fun tidy(words: List<String>) = tidy(words.joinToString(" "))

    private fun tidy(text: String) = text.trim(' ', ',', '.', '!', '?', ':', ';', '-', '，', '。', '！', '？', '：', '；', '、', '～')

    /** Chinese has no spaces, so the name is looked for at the start (perhaps after a greeting) and at the end. */
    private fun chinese(text: String, name: String): String? {
        val s = tidy(text)
        val start = GREETINGS.firstOrNull { Hears.isChinese(it) && s.startsWith(it) }?.let { tidy(s.removePrefix(it)) } ?: s
        return when {
            start.startsWith(name) -> tidy(start.removePrefix(name))
            s.endsWith(name) -> tidy(s.removeSuffix(name))
            else -> null
        }
    }

    private fun letters(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun alike(a: String, b: String): Boolean {
        if (a == b) return true
        val allowed = when {
            b.length <= 3 -> 0
            b.length <= 6 -> 1
            else -> 2
        }
        // The first sound is what people and speech services keep.
        return allowed > 0 && a.isNotEmpty() && a[0] == b[0] && distance(a, b) <= allowed
    }

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }
}
