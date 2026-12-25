package com.osscv.bleremote.core

import java.util.Locale

/** The languages of the app. */
enum class Language(val tag: String, val locale: Locale) {
    ENGLISH("en", Locale.US),
    CHINESE("zh", Locale.SIMPLIFIED_CHINESE),
}

/**
 * The language that is on. Texts in this code are written in English and shown through [tr];
 * the other languages are tables in lang/ (English, a tab, the translation). What a model is
 * told stays English, see [english], because small models follow it best.
 */
object Lang {
    @Volatile var current: Language = Language.ENGLISH
    private val forced = ThreadLocal<Language?>()

    val now: Language get() = forced.get() ?: current
    val chinese: Boolean get() = now == Language.CHINESE
    val locale: Locale get() = now.locale

    /** Everything inside gives English texts, whatever language is on. */
    fun <T> english(block: () -> T): T {
        val before = forced.get()
        forced.set(Language.ENGLISH)
        try {
            return block()
        } finally {
            forced.set(before)
        }
    }

    internal class Table(val texts: Map<String, String>, /** Names that end up in saved data, by both languages. */ val names: Map<String, String>)

    internal val zh: Table by lazy { read("zh") }

    private const val NAMES = "# names"

    private fun read(tag: String): Table {
        val texts = HashMap<String, String>()
        val names = HashMap<String, String>()
        var saved = false
        checkNotNull(Lang::class.java.getResourceAsStream("/lang/$tag.txt")).use { it.readBytes() }.decodeToString().lineSequence().forEach { line ->
            if (line.startsWith("#")) saved = line == NAMES
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEach
            val key = line.substring(0, tab).replace("\\n", "\n")
            val text = line.substring(tab + 1).replace("\\n", "\n")
            texts[key] = text
            if (saved) names[key.substringBefore('¦')] = text
        }
        return Table(texts, names)
    }

    private val backToEnglish: Map<String, String> by lazy { zh.names.entries.associate { (en, text) -> text to en } }

    /**
     * A name the app itself once gave ("Waves", "Home", "Finished") and that was saved since,
     * in the language that is on now. Names people chose come back as they are.
     */
    fun local(name: String): String {
        exact(name)?.let { return it }
        MODE.matchEntire(name)?.let { return tr("Mode {0}", it.groupValues[1]) }
        // "Waves (stronger, slower)"
        val m = TUNED.matchEntire(name) ?: return name
        val base = exact(m.groupValues[1]) ?: return name
        val how = m.groupValues[2].split(", ", "，").map { exact(it) ?: return name }
        return base + tr(" ({0})", how.joinToString(comma))
    }

    private fun exact(name: String): String? = if (chinese) zh.names[name] ?: name.takeIf { it in backToEnglish } else backToEnglish[name] ?: name.takeIf { it in zh.names }

    private val MODE = Regex("(?:Mode|模式) ([1-9])")
    private val TUNED = Regex("(.+?) ?[(（](.+)[)）]")

    /** For a model: which language to write in. Null for English, where nothing has to be said. */
    val answerIn: String? get() = if (chinese) "Write every word the person will read in Simplified Chinese (简体中文). Keep the format and its English keywords as they are." else null

}

/**
 * [text] in the language that is on; {0}, {1}… are replaced by [args]. What follows a ¦ only
 * tells apart texts that are the same in English and not in another language.
 */
fun tr(text: String, vararg args: Any?): String {
    val chinese = Lang.chinese
    var out = (if (chinese) Lang.zh.texts[text] else null) ?: text.substringBefore('¦')
    if (args.isEmpty()) return out
    for (i in args.indices) out = out.replace("{$i}", args[i].toString())
    return if (chinese) Hears.spaced(out) else out
}


/** Sentences one after the other: with a space between them in English, without in Chinese. */
fun sentences(parts: List<String>): String = parts.joinToString(if (Lang.chinese) "" else " ")

/** A comma between parts of a line. */
val comma: String get() = if (Lang.chinese) "，" else ", "

/** Between two sentences, and at the end of one. */
val stopMark: String get() = if (Lang.chinese) "。" else ". "

/** Between a name and what it is. */
val colon: String get() = if (Lang.chinese) "：" else ": "

/** With a capital first letter where the language has them. */
fun capital(text: String): String = text.replaceFirstChar { it.titlecase(Locale.ROOT) }
