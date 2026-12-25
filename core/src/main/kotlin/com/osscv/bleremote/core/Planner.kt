package com.osscv.bleremote.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** A free stretch of time that is long enough. */
data class FreeSlot(val start: ZonedDateTime, val end: ZonedDateTime) {
    val minutes: Int get() = ((end.toEpochSecond() - start.toEpochSecond()) / 60).toInt()
}

/** Finds time between what is already in the calendar. */
object Planner {
    /** Leaves some air around events. */
    private const val AIR_MINUTES = 15L
    private const val APART_SECONDS = 90 * 60

    fun free(busy: List<BusyTime>, day: LocalDate, zone: ZoneId, needed: Int, now: ZonedDateTime, from: Int = 7, to: Int = 23): List<FreeSlot> {
        val open = maxOf(day.atTime(from, 0).atZone(zone), if (now.toLocalDate() == day) roundUp(now) else day.atStartOfDay(zone))
        val close = day.atTime(to, 0).atZone(zone)
        val taken = busy.filter { it.busy && !it.declined && !it.allDay }.map {
            Instant.ofEpochMilli(it.startMs).atZone(zone).minusMinutes(AIR_MINUTES) to Instant.ofEpochMilli(it.endMs).atZone(zone).plusMinutes(AIR_MINUTES)
        }.sortedBy { it.first }
        val out = mutableListOf<FreeSlot>()
        var cursor = open
        for ((a, b) in taken) {
            if (a > cursor) out += FreeSlot(cursor, minOf(a, close))
            if (b > cursor) cursor = b
        }
        if (cursor < close) out += FreeSlot(cursor, close)
        return out.filter { it.minutes >= needed }
    }

    private fun roundUp(t: ZonedDateTime): ZonedDateTime = t.withSecond(0).withNano(0).plusMinutes((5L - t.minute % 5) % 5 + if (t.minute % 5 == 0 && t.second > 0) 5 else 0)

    /** Good times on [day], the ones that match the person's habit first. */
    fun suggest(busy: List<BusyTime>, day: LocalDate, zone: ZoneId, habits: Habits, now: ZonedDateTime, needed: Int = habits.minutes ?: 20): List<ZonedDateTime> {
        val liked = when (habits.partOfDay) {
            Habits.PartOfDay.MORNING -> 8
            Habits.PartOfDay.MIDDAY -> 12
            Habits.PartOfDay.AFTERNOON -> 16
            Habits.PartOfDay.NIGHT -> 22
            Habits.PartOfDay.EVENING, null -> 20
        }
        val wish = day.atTime(liked, 0).atZone(zone)
        return free(busy, day, zone, needed, now).flatMap { s ->
            val last = s.end.minusMinutes(needed.toLong())
            generateSequence(s.start) { it.plusMinutes(30) }.takeWhile { it <= last }.toList() + listOf(wish).filter { it >= s.start && it <= last }
        }.distinct().sortedBy { kotlin.math.abs(it.toEpochSecond() - wish.toEpochSecond()) }
            // Real choices, not three times the same half hour.
            .fold(emptyList<ZonedDateTime>()) { chosen, t -> if (chosen.size < 3 && chosen.all { kotlin.math.abs(it.toEpochSecond() - t.toEpochSecond()) >= APART_SECONDS }) chosen + t else chosen }
            .sorted()
    }

    /** Minutes until the next event starts, within the next hours. */
    fun untilNext(busy: List<BusyTime>, nowMs: Long, within: Int = 180): Int? =
        busy.filter { it.busy && !it.declined && !it.allDay && it.startMs > nowMs }.minOfOrNull { ((it.startMs - nowMs) / 60_000).toInt() }?.takeIf { it <= within }
}

/** An idea for right now, with the reason for it. */
data class Suggestion(val title: String, val why: String, val target: StartTarget, val minutes: Int)

/** What the app knows about this moment. */
data class Moment(
    val now: ZonedDateTime,
    val records: List<SessionRecord>,
    val habits: Habits,
    val place: PlaceMode,
    val minutesFree: Int? = null,
    val mood: Mood? = null,
    val battery: Int? = null,
)

/** Predicts what fits now from the records, the time, the place and the calendar. No model needed. */
object Suggestions {
    fun now(m: Moment, most: Int = 3): List<Suggestion> {
        val hour = m.now.hour
        val today = m.now.toLocalDate()
        val zone = m.now.zone
        val usual = m.habits.minutes ?: 15
        val room = listOfNotNull(m.minutesFree?.minus(5), m.place.stopAfterMinutes.takeIf { it > 0 }, m.battery?.takeIf { it < 20 }?.let { 10 }).minOrNull()
        val minutes = (room?.let { minOf(it, usual) } ?: usual).coerceAtLeast(3)
        val late = hour >= 22 || hour < 5
        val recent = m.records.filter { it.startedAt > m.now.minusDays(1).toInstant().toEpochMilli() }
        val tooStrong = recent.any { r -> r.labels.any { it.contains("strong", true) } }
        val doneToday = m.records.count { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() == today }
        val out = mutableListOf<Suggestion>()
        fun add(sceneId: String, why: String) {
            val s = Scenes.byId(sceneId) ?: return
            if (s.strength > allowed(m.place.maxLevel)) return
            if (out.none { it.title == s.title }) out += Suggestion(s.title, why, StartTarget.Scene(s.id), minutes)
        }
        fun pick(category: SceneCategory, why: String) {
            val options = Scenes.all.filter { it.category == category && it.strength <= allowed(m.place.maxLevel) }
            if (options.isEmpty()) return
            // A different one every day, the same one all day.
            add(options[Math.floorMod(today.dayOfYear + category.ordinal, options.size)].id, why)
        }
        when {
            m.minutesFree != null && m.minutesFree < 40 -> pick(SceneCategory.GENTLE, tr("Short enough: your next event starts in {0} min", m.minutesFree))
            tooStrong -> pick(SceneCategory.GENTLE, tr("The last one was too strong for you"))
            m.mood == Mood.TIRED || m.mood == Mood.STRESSED -> pick(SceneCategory.GENTLE, tr("You seemed {0}", m.mood.label))
            m.mood == Mood.BORED -> pick(SceneCategory.RHYTHM, tr("Something with more going on"))
        }
        val sameTime = m.records.filter { r -> r.title.isNotBlank() && kotlin.math.abs(Instant.ofEpochMilli(r.startedAt).atZone(zone).hour - hour) <= 2 }
        val loved = sameTime.groupBy { it.title }.filter { it.value.size >= 2 }.maxByOrNull { (_, r) -> r.size + r.sumOf { (it.feeling - 3).coerceAtLeast(0) } }
        loved?.key?.let { title -> Scenes.all.firstOrNull { it.title == title }?.let { add(it.id, tr("You often play it around this time")) } }
        if (late) pick(SceneCategory.GENTLE, tr("It is late; this one is calm"))
        if (doneToday == 0 && m.habits.partOfDay == Habits.PartOfDay.of(hour) && !late) pick(SceneCategory.BUILD, tr("Your usual time"))
        val played = m.records.map { it.title }.toSet()
        Scenes.all.filter { it.title !in played && it.strength <= allowed(m.place.maxLevel) }.takeIf { it.isNotEmpty() }?.let { new ->
            add(new[Math.floorMod(today.dayOfYear, new.size)].id, tr("You have not tried this one yet"))
            for (i in 1 until minOf(most, new.size)) if (out.size < most) add(new[Math.floorMod(today.dayOfYear + i, new.size)].id, tr("Also new to you"))
        }
        // Everything tried: something that suits the time of day.
        if (out.size < most) when {
            late || hour < 11 -> pick(SceneCategory.GENTLE, tr("An easy one"))
            hour < 18 -> pick(SceneCategory.RHYTHM, tr("For a break in the day"))
            else -> pick(SceneCategory.BUILD, tr("For the evening"))
        }
        return out.take(most)
    }

    /** Scenes are rated 1 to 3; which ones fit under a highest level. */
    private fun allowed(maxLevel: Int) = if (maxLevel >= 7) 3 else if (maxLevel >= 4) 2 else 1
}
