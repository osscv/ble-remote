package com.osscv.bleremote.core

import java.time.DayOfWeek
import java.time.ZonedDateTime

/** What a one-tap control (tile, widget, scheduled start) starts. */
sealed interface StartTarget {

    /** A mode with the main screen's timer settings. */
    data class Mode(val mode: Int) : StartTarget

    /** A saved program. */
    data class Program(val presetId: String) : StartTarget

    /** A ready-made scene. */
    data class Scene(val sceneId: String) : StartTarget

    fun encode(): String = when (this) {
        is Mode -> "mode:$mode"
        is Scene -> "scene:$sceneId"
        is Program -> "preset:$presetId"
    }

    companion object {
        val DEFAULT: StartTarget = Mode(1)

        fun decode(text: String?): StartTarget? {
            if (text == null) return null
            val (kind, value) = text.split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            return when (kind) {
                "mode" -> value.toIntOrNull()?.takeIf { it in 1..Command.MODE_COUNT }?.let(::Mode)
                "scene" -> value.takeIf { Scenes.byId(it) != null }?.let(::Scene)
                "preset" -> value.takeIf { it.isNotBlank() }?.let(::Program)
                else -> null
            }
        }
    }
}

object ScheduleCalc {
    /**
     * The next time strictly after [now] at [hour]:[minute] local time, on one of [days]
     * (empty means any day).
     */
    fun next(now: ZonedDateTime, hour: Int, minute: Int, days: Set<DayOfWeek> = emptySet()): ZonedDateTime {
        require(hour in 0..23 && minute in 0..59) { "invalid time" }
        return (0L..7L)
            .map { now.toLocalDate().plusDays(it).atTime(hour, minute).atZone(now.zone) }
            .first { it.isAfter(now) && (days.isEmpty() || it.dayOfWeek in days) }
    }

    /** Days as a compact text ("1,2,5", Monday = 1) for storage. */
    fun encodeDays(days: Set<DayOfWeek>): String = days.map { it.value }.sorted().joinToString(",")

    fun decodeDays(text: String?): Set<DayOfWeek> =
        text.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 }?.let(DayOfWeek::of) }.toSet()
}
