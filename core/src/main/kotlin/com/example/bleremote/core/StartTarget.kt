package com.example.bleremote.core

import java.time.ZonedDateTime

/** What a one-tap control (tile, widget, scheduled start) starts. */
sealed interface StartTarget {

    /** A mode with the main screen's timer settings. */
    data class Mode(val mode: Int) : StartTarget

    /** A saved program. */
    data class Program(val presetId: String) : StartTarget

    fun encode(): String = when (this) {
        is Mode -> "mode:$mode"
        is Program -> "preset:$presetId"
    }

    companion object {
        val DEFAULT: StartTarget = Mode(1)

        fun decode(text: String?): StartTarget? {
            if (text == null) return null
            val (kind, value) = text.split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            return when (kind) {
                "mode" -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let(::Mode)
                "preset" -> value.takeIf { it.isNotBlank() }?.let(::Program)
                else -> null
            }
        }
    }
}

object ScheduleCalc {
    /** The next time strictly after [now] at [hour]:[minute] local time. */
    fun next(now: ZonedDateTime, hour: Int, minute: Int): ZonedDateTime {
        require(hour in 0..23 && minute in 0..59) { "invalid time" }
        val today = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        return if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
    }
}
