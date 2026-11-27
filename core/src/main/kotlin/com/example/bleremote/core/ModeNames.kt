package com.example.bleremote.core

/** User-chosen names for Mode 1..9. Blank names fall back to "Mode n". */
class ModeNames(names: Map<Int, String> = emptyMap()) {

    private val names: Map<Int, String> = names
        .mapValues { it.value.trim().take(MAX_LENGTH) }
        .filter { it.key in 1..Command.MODE_COUNT && it.value.isNotEmpty() }

    fun mode(number: Int): String = names[number] ?: "Mode $number"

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
