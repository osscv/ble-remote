package com.osscv.bleremote.core

import java.util.Locale

/**
 * Picks one of the answers on screen from what was said: by its words ("the gentle one"),
 * by its place ("the second one", "number three", "the last"), or, when the answers are a
 * yes and a no, by any yes or no. Returns null when it is not clear which one was meant.
 */
object SpokenChoice {

    fun pick(heard: String, options: List<AskOption>): AskOption? {
        if (options.isEmpty()) return null
        fun bare(text: String) = text.filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
        val exact = bare(heard)
        if (exact.isNotEmpty()) options.firstOrNull { bare(it.label) == exact }?.let { return it }
        val said = words(heard)
        if (said.isEmpty()) return null
        val labels = options.map { words(it.label) }

        // The whole answer, word for word.
        labels.indexOf(said).takeIf { it >= 0 }?.let { return options[it] }
        place(said, options.size)?.let { return options[it] }
        // "I'd like twenty minutes please": the answer is inside what was said. The longest wins,
        // so "keep going" is not taken for "keep".
        labels.withIndex()
            .filter { (_, label) -> label.isNotEmpty() && contains(said, label) }
            .maxByOrNull { it.value.size }
            ?.let { return options[it.index] }
        yesNo(said)?.let { yes ->
            val matching = labels.indices.filter { i -> yesNo(labels[i].take(1)) == yes }
            if (matching.size == 1) return options[matching.first()]
        }
        // "the gentle one": some of the telling words, and only one answer has them.
        val telling = said.filter { it !in FILLER }
        if (telling.isEmpty() || said.size > if (Hears.isChinese(heard)) 14 else MAX_WORDS) return null
        val scores = labels.map { label -> telling.count { word -> label.any { same(it, word) } } }
        val best = scores.max()
        if (best == 0 || best * 2 < telling.size) return null
        return scores.indices.singleOrNull { scores[it] == best }?.let { options[it] }
    }

    /** The answers numbered, for reading aloud: "One: gentle. Two: medium. …" */
    fun readOut(options: List<AskOption>): String = if (Lang.chinese) {
        options.take(NUMBERS.size).withIndex().joinToString("") { (i, o) -> "${"一二三四五六"[i]}：${o.label.trimEnd('。')}。" }
    } else {
        options.take(NUMBERS.size).withIndex().joinToString(" ") { (i, o) ->
            "${NUMBERS[i].replaceFirstChar { it.titlecase(Locale.ROOT) }}: ${o.label.trimEnd('.')}."
        }
    }

    /** An answer meant by its place in the list, counted from 0. */
    private fun place(said: List<String>, count: Int): Int? {
        val rest = said.filter { it !in PLACE_FILLER }
        if (rest.size != 1) return null
        val word = rest.first()
        if (word == "last") return count - 1
        val ordinal = ORDINALS.indexOf(word)
        if (ordinal in 0 until count) return ordinal
        // A bare number could be a level or a time; it only counts next to "number", "option" or "answer".
        if (said.none { it in PLACE_WORDS }) return null
        val number = (word.toIntOrNull() ?: (NUMBERS.indexOf(word) + 1)) - 1
        return number.takeIf { it in 0 until count }
    }

    private fun yesNo(said: List<String>): Boolean? {
        val first = said.firstOrNull { it !in FILLER } ?: return null
        return when (first) {
            in YES -> true
            in NO -> false
            else -> null
        }
    }

    private fun contains(said: List<String>, label: List<String>) =
        (0..said.size - label.size).any { at -> label.indices.all { same(said[at + it], label[it]) } }

    /** "gentler" fits "gentle", "minutes" fits "min". */
    private fun same(a: String, b: String): Boolean {
        if (a == b || a in SOFT && b in SOFT) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 3 && short.none(Char::isDigit) && long.startsWith(short) && long.length - short.length <= 4
    }

    private fun words(text: String): List<String> = Hears.english(text).lowercase(Locale.ROOT)
        .replace("'", "").replace("’", "")
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotEmpty() }
        .map { word -> SPOKEN_NUMBERS[word] ?: word }

    private val SOFT = setOf("soft", "softer", "softly", "gentle", "gentler", "gently")
    private const val MAX_WORDS = 8
    private val NUMBERS = listOf("one", "two", "three", "four", "five", "six")
    private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth")
    private val PLACE_WORDS = setOf("number", "option", "answer", "choice")
    private val PLACE_FILLER = PLACE_WORDS + setOf("the", "one", "1", "please", "i", "take", "choose", "pick", "want", "ill", "id", "like")
    private val FILLER = setOf(
        "the", "a", "an", "one", "1", "please", "i", "ill", "id", "im", "like", "want", "take", "it", "is", "maybe", "think",
        "um", "uh", "well", "so", "my", "me", "that", "with", "to", "and", "of",
    )
    private val YES = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "definitely", "absolutely")
    private val NO = setOf("no", "nope", "nah", "never", "not")

    /** Speech services write small numbers as words, answers have digits. */
    private val SPOKEN_NUMBERS = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
        "nine" to "9", "ten" to "10", "fifteen" to "15", "twenty" to "20", "thirty" to "30", "forty" to "40", "sixty" to "60",
    )
}
