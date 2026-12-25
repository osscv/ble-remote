package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime

/** One alarm: when it goes off, what it plays, how it starts and for how long. */
@Serializable
data class Alarm(
    /** Stays the same for the alarm's whole life; also used to tell system alarms apart. */
    val id: Int,
    val hour: Int,
    val minute: Int,
    /** ISO days (Monday = 1); empty with [repeats] means every day. */
    val days: Set<Int> = emptySet(),
    /** False: once, at the next time. */
    val repeats: Boolean = false,
    val enabled: Boolean = true,
    val label: String = "",
    /** A [StartTarget] in text form. */
    val target: String = StartTarget.DEFAULT.encode(),
    /** How long it plays in minutes; 0 = as the target is designed. */
    val minutes: Int = 0,
    /** Starts at Mode 1 and rises over five minutes (plain modes only). */
    val gentle: Boolean = false,
    /** Also vibrates the phone, so it wakes without a device. */
    val phoneToo: Boolean = false,
    /** A plan for one day (ISO date) instead of the next time the clock shows this. */
    val date: String? = null,
    /** Only reminds the person, with a button to start. */
    val remind: Boolean = false,
) {
    val day: LocalDate? get() = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    val weekdays: Set<DayOfWeek> get() = days.filter { it in 1..7 }.map { DayOfWeek.of(it) }.toSet()

    /** A plan whose day has passed never goes off again. */
    fun isOver(now: ZonedDateTime) = date != null && day?.atTime(hour, minute)?.atZone(now.zone)?.isAfter(now) != true

    fun next(now: ZonedDateTime): ZonedDateTime = day?.atTime(hour, minute)?.atZone(now.zone) ?: ScheduleCalc.next(now, hour, minute, if (repeats) weekdays else emptySet())

    /** What to play, given the target as resolved now. */
    fun program(resolved: ProgramSpec, name: String): ProgramSpec {
        if (resolved is ProgramSpec.Timer) {
            val timed = if (minutes > 0) resolved.copy(runMinutes = minutes, pauseMinutes = 0) else resolved
            return if (gentle) ProgramLength.warmUp(timed, name) else timed
        }
        return if (minutes > 0) ProgramLength.fit(resolved, minutes * 60) else resolved
    }

    fun isValid() = hour in 0..23 && minute in 0..59 && minutes in 0..RunPlan.MAX_MINUTES && (date == null || day != null) && StartTarget.decode(target) != null
}

object Alarms {
    const val MAX = 40
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val list = ListSerializer(Alarm.serializer())

    fun encode(alarms: List<Alarm>): String = json.encodeToString(list, alarms)

    fun decode(text: String?): List<Alarm> =
        if (text.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString(list, text) }.getOrDefault(emptyList()).filter { it.isValid() }.distinctBy { it.id }

    /**
     * [list] with [alarm] added or replaced; null when there is no room. Plans whose day is
     * over make room, the oldest first.
     */
    fun with(list: List<Alarm>, alarm: Alarm, now: ZonedDateTime): List<Alarm>? {
        if (list.any { it.id == alarm.id }) return list.map { if (it.id == alarm.id) alarm else it }
        if (list.size < MAX) return list + alarm
        val oldest = list.filter { it.isOver(now) }.minByOrNull { it.date + "%02d%02d".format(it.hour, it.minute) } ?: return null
        return list - oldest + alarm
    }

    fun hasRoom(list: List<Alarm>, now: ZonedDateTime): Boolean = list.size < MAX || list.any { it.isOver(now) }

    fun newId(existing: List<Alarm>): Int = (existing.maxOfOrNull { it.id } ?: 0) + 1

    /** The alarm that goes off first, with its time; null when none is on. */
    fun next(alarms: List<Alarm>, now: ZonedDateTime): Pair<Alarm, ZonedDateTime>? =
        alarms.filter { it.enabled && !it.isOver(now) }.map { it to it.next(now) }.minByOrNull { it.second }
}
