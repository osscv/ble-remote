package com.osscv.bleremote.core

import java.text.Normalizer
import java.util.Locale

/** Finds functions, settings and programs by everyday words, also when they are mistyped. */
object Lookup {

    /** [words]: other words people may use for it. [path]: where it is. */
    data class Entry(val title: String, val path: String = "", val words: String = "")

    /** The best matches of [entries] for [query], as positions in the list, best first. */
    fun find(entries: List<Entry>, query: String, most: Int = 20): List<Int> {
        val found = search(entries, query, most)
        if (!Hears.isChinese(query)) return found
        // The other words people may use are in English, so what was asked is tried that way too.
        val english = Hears.english(query).split(' ').filterNot(Hears::isChinese).joinToString(" ")
        return (found + if (english.isBlank()) emptyList() else search(entries, english, most)).distinct().take(most)
    }

    private fun search(entries: List<Entry>, query: String, most: Int): List<Int> {
        val all = tokens(query)
        val asked = all.filter { it !in FILLERS }.ifEmpty { all }
        if (asked.isEmpty()) return emptyList()
        val scores = entries.map { e -> score(Fields(tokens(e.title), tokens(e.words), tokens(e.path)), asked) }
        // Every word should fit. If no entry has them all, the ones with most of them are better than nothing.
        val full = scores.any { it.missing == 0 }
        // Mistypings are only guessed at when nothing fits as it was typed: "wave" does not mean "save".
        val exact = scores.any { it.missing == 0 && !it.guessed }
        return entries.indices
            .filter { if (full) scores[it].missing == 0 && !(exact && scores[it].guessed) else scores[it].missing <= asked.size / 2 && scores[it].points > 0 }
            .sortedWith(compareBy<Int> { scores[it].missing }.thenByDescending { scores[it].points }.thenBy { entries[it].title.length })
            .take(most)
    }

    private class Fields(val title: List<String>, val words: List<String>, val path: List<String>)

    private class Score(val points: Int, val missing: Int, val guessed: Boolean)

    private fun score(f: Fields, asked: List<String>): Score {
        var points = 0
        var missing = 0
        var guessed = false
        for (word in asked) {
            val fits = listOf(best(word, f.title) * 3, best(word, f.words) * 2, best(word, f.path))
            val best = fits.max()
            if (best == 0) missing++ else points += best
            if (best > 0 && best(word, f.title + f.words + f.path) == GUESS) guessed = true
        }
        // "auto stop" is meant for "Auto-stop", not for something that only mentions both words.
        if (missing == 0 && f.title.joinToString("").startsWith(asked.joinToString(""))) points += 200
        return Score(points, missing, guessed)
    }

    private fun best(asked: String, words: List<String>): Int = words.maxOfOrNull { fit(asked, it) } ?: 0

    private fun fit(asked: String, word: String): Int = when {
        word == asked -> 100
        word.startsWith(asked) -> 80
        // "colours" for "colour", "stopping" for "stop".
        word.length >= 4 && asked.startsWith(word) -> 70
        asked.length >= 3 && asked in word -> 45
        // Chinese is written without spaces, so a "word" can be a whole sentence.
        Hears.isChinese(asked) -> when {
            asked in word -> 60
            asked.length < 3 -> 0
            else -> asked.windowed(2).let { pairs -> if (pairs.count { it in word } * 2 >= pairs.size) GUESS else 0 }
        }
        else -> {
            val allowed = if (asked.length >= 8) 2 else if (asked.length >= 4) 1 else 0
            // Compared with as much of the word as was typed, so a typo is forgiven before the word is complete.
            if (allowed > 0 && (distance(asked, word) <= allowed || word.length > asked.length && distance(asked, word.take(asked.length)) <= allowed)) GUESS else 0
        }
    }

    /** Letters left out, added, exchanged or swapped with their neighbour. */
    internal fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    internal fun tokens(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)
            .replace("wi-fi", "wifi").replace("'", "").replace("’", "")
            .split(BREAKS).filter { it.isNotEmpty() }

    private const val GUESS = 35
    private val MARKS = Regex("\\p{Mn}+")
    private val BREAKS = Regex("[^\\p{L}\\p{N}]+")
    private val FILLERS = setOf("a", "an", "the", "to", "of", "in", "on", "is", "it", "i", "my", "me", "do", "does", "how", "what", "where", "can", "want", "find", "show", "open", "set", "please", "and", "or", "for", "with")
}
