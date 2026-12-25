package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

enum class MemoryKind(val labelEn: String) {
    LIKE("Likes"),
    DISLIKE("Doesn't like"),
    ABOUT("About you");

    val label: String get() = tr(labelEn)
}

/** One thing the AI remembers. The person sees, changes and deletes them all. */
@Serializable
data class MemoryNote(
    val id: String,
    val kind: MemoryKind,
    /** "slow waves", "to be called Sam" */
    val text: String,
    /** When it was learned or last changed, epoch ms. */
    val at: Long,
    /** Written or changed by the person, rather than picked up from talking. */
    val byHand: Boolean = false,
) {
    /** [text] as the person sees it: what the app itself wrote is in their language. */
    val shown: String get() = if (text.startsWith(CALLED)) tr("Called {0}", text.removePrefix(CALLED)) else text

    companion object {
        internal const val CALLED = "Called "
    }
}

object Memories {
    const val MAX_TEXT = 120
    private const val MAX = 200
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(notes: List<MemoryNote>): String = json.encodeToString(notes)

    fun decode(text: String?): List<MemoryNote> =
        text?.let { runCatching { json.decodeFromString<List<MemoryNote>>(it) }.getOrNull() }.orEmpty()

    /** Adds [note], newest first. The same thing is kept once; liking it now replaces not liking it before. */
    fun add(notes: List<MemoryNote>, note: MemoryNote): List<MemoryNote> {
        val key = key(note.text)
        return (listOf(note) + notes.filterNot { key(it.text) == key && (it.kind == MemoryKind.ABOUT) == (note.kind == MemoryKind.ABOUT) || isName(it) && isName(note) }).take(MAX)
    }

    /** What to call the person, if they said so. */
    fun callName(notes: List<MemoryNote>): String? = notes.firstOrNull(::isName)?.text?.removePrefix(CALLED)

    private fun isName(n: MemoryNote) = n.kind == MemoryKind.ABOUT && n.text.startsWith(CALLED)

    private fun key(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private const val CALLED = MemoryNote.CALLED

    /**
     * Something worth remembering in what was said, or null: "I love slow waves",
     * "I don't like pulses", "call me Sam", "remember that my back hurts".
     */
    fun read(text: String, id: String, now: Long): MemoryNote? {
        val s = text.trim().trimEnd('.', '!').replace('’', '\'').replace(Regex("\\s+"), " ")
        if (Hears.isChinese(s)) return readChinese(s, id, now)
        // A question or a wish for right now is not a fact about the person.
        if (s.endsWith("?") || s.length > 200) return null
        fun note(kind: MemoryKind, raw: String): MemoryNote? {
            val clean = raw.trim(' ', ',', '.', '"').take(MAX_TEXT)
            val words = clean.split(' ')
            if (clean.length < 2 || words.first().lowercase() in EMPTY && words.size == 1) return null
            return MemoryNote(id, kind, clean, now)
        }
        CALL_ME.find(s)?.let { m ->
            val name = m.groupValues[1].trim().split(' ').take(2).joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }
            return MemoryNote(id, MemoryKind.ABOUT, CALLED + name, now)
        }
        REMEMBER.find(s)?.let { m -> return read(m.groupValues[1], id, now) ?: note(MemoryKind.ABOUT, m.groupValues[1]) }
        DISLIKE.find(s)?.let { return note(MemoryKind.DISLIKE, it.groupValues[1]) }
        LIKE.find(s)?.let { return note(MemoryKind.LIKE, it.groupValues[1]) }
        HABIT.find(s)?.let { return note(MemoryKind.ABOUT, it.value) }
        return null
    }

    /** "叫我小林", "我喜欢慢慢的波浪", "记住我腰不好", "我一般晚上用". */
    private fun readChinese(text: String, id: String, now: Long): MemoryNote? {
        val s = text.trimEnd('。', '！', '～', '~', ' ')
        if (s.length > 200 || s.last() in "?？吗呢么") return null
        fun note(kind: MemoryKind, raw: String): MemoryNote? {
            val clean = raw.trim(' ', ',', '，', '.', '。', '"', '“', '”').trimEnd('了', '的', '啊', '呀', '哦', '呢', '吧', '啦', '哈').take(MAX_TEXT)
            return if (clean.length < 2 || clean in ZH_EMPTY) null else MemoryNote(id, kind, clean, now)
        }
        ZH_CALL_ME.find(s)?.let { return MemoryNote(id, MemoryKind.ABOUT, CALLED + it.groupValues[1].trim(), now) }
        ZH_REMEMBER.find(s)?.let { m -> return readChinese(m.groupValues[1], id, now) ?: note(MemoryKind.ABOUT, m.groupValues[1]) }
        ZH_DISLIKE.find(s)?.let { return note(MemoryKind.DISLIKE, it.groupValues[1]) }
        ZH_LIKE.find(s)?.let { return note(MemoryKind.LIKE, it.groupValues[1]) }
        ZH_HABIT.find(s)?.let { return note(MemoryKind.ABOUT, it.value) }
        return null
    }

    private const val ZH_VERY = "(?:真的|真|很|挺|最|更|比较|特别|非常|超级|超|也|一直|就|都|其实|蛮|好)*"
    // "叫我起床" is an alarm, "叫我停" is not a name either.
    private val ZH_CALL_ME = Regex("^(?:以后|今后|你|可以|请|就|都|要|得|记得)*(?:叫我|我叫|我的名字是|我的名字叫|我名字叫|称呼我为|称呼我|喊我)\\s*(?!起|醒|停|来|去|别|不|做|一声|的时候)([\\p{L}\\p{N}·' -]{1,12}?)(?:吧|就好|就行|就可以|好了|哦|啊)*$")
    private val ZH_REMEMBER = Regex("^(?:请|你|帮我|要|可以)*(?:记住|记一下|记下来|记下)(?:一下|了)?[,，:：\\s]*(.+)$")
    private val ZH_DISLIKE = Regex("我${ZH_VERY}(?:不太喜欢|不怎么喜欢|不喜欢|不爱|讨厌|受不了|从来不|从不)(.+)$")
    private val ZH_LIKE = Regex("我${ZH_VERY}(?:喜欢|爱|偏爱|中意)(?!上了)(.+)$")
    private val ZH_HABIT = Regex("我(?:一般|通常|平时|经常|总是|大多|往往|习惯).+$")
    private val ZH_EMPTY = setOf("这个", "那个", "这样", "那样", "这种", "你", "它", "这些", "那些", "这里", "死了")

    private val CALL_ME = Regex("(?i)\\b(?:call me|my name is)\\s+([\\p{L}'-]+(?: [\\p{L}'-]+)?)$")
    private val REMEMBER = Regex("(?i)^(?:please )?remember(?: that)?,? (.+)$")
    private val DISLIKE = Regex("(?i)\\bi (?:really |just )?(?:don't|do not|can't stand|hate|dislike|never)(?: really)?(?: like| enjoy| love| want)? (.+)$")
    private val LIKE = Regex("(?i)\\bi (?:really |just |always |also )?(?:like|love|enjoy|prefer|adore) (.+)$")
    private val HABIT = Regex("(?i)\\bi (?:usually|always|mostly|often|normally) .+$")
    /** "I like it" says nothing on its own. */
    private val EMPTY = setOf("it", "this", "that", "you", "so", "these", "them")
}

/** What the records show about when, how long and how strong the person likes it. */
data class Habits(
    val sessions: Int,
    /** Usual length in minutes. */
    val minutes: Int?,
    /** Usual level, 1..9. */
    val level: Int?,
    val partOfDay: PartOfDay?,
    /** Only when one weekday clearly stands out. */
    val day: DayOfWeek?,
    val favourite: String?,
    /** The best rated one, when several were rated. */
    val feltBest: String?,
    /** Usual level of the sessions that felt good, when enough were rated. */
    val goodLevel: Int?,
) {
    enum class PartOfDay(val labelEn: String, val hours: IntRange) {
        MORNING("in the morning", 5..10),
        MIDDAY("around midday", 11..13),
        AFTERNOON("in the afternoon", 14..17),
        EVENING("in the evening", 18..22),
        NIGHT("at night", 23..28),
        ;

        val label: String get() = tr(labelEn)

        companion object {
            fun of(hour: Int) = entries.first { hour in it.hours || hour + 24 in it.hours }
        }
    }

    /** Plain sentences, for the memory screen and for a model. */
    fun sentences(): List<String> = listOfNotNull(
        partOfDay?.let { p -> day?.let { tr("Usually {0}, most often on {1}s", p.label, it.getDisplayName(TextStyle.FULL, Lang.locale)) } ?: tr("Usually {0}", p.label) },
        minutes?.let { tr("About {0} minutes at a time", it) },
        level?.let { tr("Mostly around level {0}", it) },
        favourite?.let { tr("Plays \"{0}\" most", it) },
        feltBest?.takeIf { it != favourite }?.let { tr("\"{0}\" felt best", it) },
    )

    companion object {
        /** Fewer sessions than this show no habit. */
        const val NEEDED = 3
        val NONE = Habits(0, null, null, null, null, null, null, null)

        fun of(records: List<SessionRecord>, zone: ZoneId): Habits {
            val recent = records.sortedByDescending { it.startedAt }.take(120)
            if (recent.size < NEEDED) return NONE.copy(sessions = recent.size)
            val times = recent.map { Instant.ofEpochMilli(it.startedAt).atZone(zone) }
            val parts = times.groupingBy { PartOfDay.of(it.hour) }.eachCount().maxBy { it.value }
            val days = times.groupingBy { it.dayOfWeek }.eachCount().maxBy { it.value }
            val measured = recent.filter { !it.byHand && it.averageLevel > 0 }
            val titled = recent.filter { it.title.isNotBlank() }
            val favourite = titled.groupingBy { it.title }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
            val rated = titled.filter { it.feeling > 0 }
            val good = measured.filter { it.feeling >= 4 }
            return Habits(
                sessions = recent.size,
                minutes = median(recent.map { (it.activeSeconds / 60f).roundToInt().coerceAtLeast(1) }),
                level = median(measured.map { it.averageLevel.roundToInt().coerceIn(1, Command.MODE_COUNT) }),
                partOfDay = parts.key.takeIf { parts.value * 2 >= recent.size },
                day = days.key.takeIf { days.value * 5 >= recent.size * 2 && recent.size >= 5 },
                favourite = favourite,
                feltBest = rated.takeIf { it.size >= NEEDED }
                    ?.groupBy { it.title }?.maxByOrNull { (_, r) -> r.map { it.feeling }.average() + r.size * 0.05 }?.key,
                goodLevel = median(good.map { it.averageLevel.roundToInt().coerceIn(1, Command.MODE_COUNT) }).takeIf { good.size >= NEEDED },
            )
        }

        private fun median(values: List<Int>): Int? = if (values.isEmpty()) null else values.sorted()[values.size / 2]
    }
}

/** What a model is told about the person, short enough for a small one. */
object AboutPerson {
    fun prompt(notes: List<MemoryNote>, habits: Habits): String? = Lang.english { build(notes, habits) }

    private fun build(notes: List<MemoryNote>, habits: Habits): String? {
        val likes = notes.filter { it.kind == MemoryKind.LIKE }.take(6).joinToString(", ") { it.text }
        val dislikes = notes.filter { it.kind == MemoryKind.DISLIKE }.take(6).joinToString(", ") { it.text }
        val about = notes.filter { it.kind == MemoryKind.ABOUT }.take(5).joinToString(". ") { it.text }
        val parts = listOfNotNull(
            likes.ifEmpty { null }?.let { "Likes: $it." },
            dislikes.ifEmpty { null }?.let { "Does not like: $it." },
            about.ifEmpty { null }?.let { "$it." },
            habits.sentences().ifEmpty { null }?.joinToString(". ", postfix = "."),
        )
        return parts.joinToString(" ").take(MAX).ifEmpty { null }
    }

    private const val MAX = 700
}
