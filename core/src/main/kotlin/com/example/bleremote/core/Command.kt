package com.example.bleremote.core

/** Which outputs a command addresses. The stop code is [base]; modes are base + 1..9. */
enum class Channel(val base: Int, val prefix: String) {
    ALL(0x00, ""),
    CH1(0x30, "Ch 1 "),
    CH2(0x40, "Ch 2 "),
}

/** A one-byte command code. */
@JvmInline
value class Command(val code: Int) {

    init {
        require(code in 0..0xFF) { "command must fit in one byte, was $code" }
    }

    val channel: Channel? get() = Channel.entries.firstOrNull { code - it.base in 0..MODE_COUNT }

    /** 1..9 for a mode, 0 for a stop command, null for codes outside the known table. */
    val mode: Int? get() = channel?.let { code - it.base }

    val isStop: Boolean get() = mode == 0

    val label: String
        get() {
            val ch = channel ?: return "Command 0x%02X".format(code)
            return if (code == ch.base) "${ch.prefix}STOP" else "${ch.prefix}Mode ${code - ch.base}"
        }

    override fun toString(): String = label

    companion object {
        const val MODE_COUNT = 9

        /** 0x00: stop everything. Always used by the app's STOP sequence. */
        val STOP_ALL = Command(0x00)

        fun stop(channel: Channel = Channel.ALL) = Command(channel.base)

        fun mode(number: Int, channel: Channel = Channel.ALL): Command {
            require(number in 1..MODE_COUNT) { "mode must be 1..$MODE_COUNT, was $number" }
            return Command(channel.base + number)
        }
    }
}
