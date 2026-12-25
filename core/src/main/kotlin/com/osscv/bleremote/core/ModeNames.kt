package com.osscv.bleremote.core

import java.util.Locale

/** User-chosen names for Mode 1..9. Blank names fall back to "Mode n". */
class ModeNames(names: Map<Int, String> = emptyMap()) {

    private val names: Map<Int, String> = names
        .mapValues { it.value.trim().take(MAX_LENGTH) }
        .filter { it.key in 1..Command.MODE_COUNT && it.value.isNotEmpty() }

    fun mode(number: Int): String = names[number] ?: tr("Mode {0}", number)

    /** Whether the person gave this mode a name. */
    fun own(number: Int): Boolean = number in names

    /**
     * [text] in lower case with the person's own names replaced by "mode 3", so "Pulse for a
     * minute" is understood, and Chinese turned into the words the parsers know.
     */
    fun toModes(text: String): String {
        var s = " " + text.lowercase(Locale.ROOT) + " "
        // The longest first, so "Pulse plus" is not taken for "Pulse".
        for ((n, name) in names.entries.sortedByDescending { it.value.length }) {
            val own = Regex.escape(name.lowercase(Locale.ROOT))
            // Chinese has no spaces between words.
            s = s.replace(Regex(if (Hears.isChinese(name)) own else "(?<![\\p{L}])$own(?![\\p{L}])"), " mode $n ")
        }
        return " " + Hears.english(s).lowercase(Locale.ROOT) + " "
    }

    /** Label for any command; modes use their custom names, other codes their default label. */
    fun label(command: Command): String {
        val channel = command.channel
        val mode = command.mode
        return if (channel != null && mode != null && mode in 1..Command.MODE_COUNT) {
            channel.prefix + mode(mode)
        } else {
            command.label
        }
    }

    companion object {
        const val MAX_LENGTH = 20
        val DEFAULT = ModeNames()
    }
}
