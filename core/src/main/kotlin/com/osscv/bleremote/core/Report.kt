package com.osscv.bleremote.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

enum class Span(val labelEn: String) {
    WEEK("Week"), MONTH("Month"), YEAR("Year"), ALL("All");

    val label: String get() = tr(labelEn)

    /** The first and last day of the one that [day] is in. */
    fun around(day: LocalDate): Pair<LocalDate, LocalDate> = when (this) {
        WEEK -> day.with(DayOfWeek.MONDAY).let { it to it.plusDays(6) }
        MONTH -> YearMonth.from(day).let { it.atDay(1) to it.atEndOfMonth() }
        YEAR -> LocalDate.of(day.year, 1, 1) to LocalDate.of(day.year, 12, 31)
        ALL -> LocalDate.MIN to LocalDate.MAX
    }

    /** The same span [by] earlier or later. */
    fun move(day: LocalDate, by: Long): LocalDate = when (this) {
        WEEK -> day.plusWeeks(by)
        MONTH -> day.plusMonths(by)
        YEAR -> day.plusYears(by)
        ALL -> day
    }

    fun title(day: LocalDate): String = when (this) {
        WEEK -> around(day).let { (a, b) -> "${date(a)} – ${date(b)}" }
        MONTH -> if (Lang.chinese) "${day.year} 年 ${day.monthValue} 月" else "${day.month.getDisplayName(TextStyle.FULL, Locale.US)} ${day.year}"
        YEAR -> if (Lang.chinese) "${day.year} 年" else "${day.year}"
        ALL -> tr("Everything so far")
    }

    private fun date(d: LocalDate) = if (Lang.chinese) "${d.monthValue} 月 ${d.dayOfMonth} 日" else "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.US)}"
}

/** One bar of a chart. */
data class Bar(val label: String, val value: Float)

/** Everything a week, a month or a year of records says. */
data class Report(
    val span: Span,
    val day: LocalDate,
    val sessions: Int,
    val minutes: Float,
    /** Compared with the span before; null when there was nothing. */
    val change: Float?,
    val activeDays: Int,
    val bestStreak: Int,
    val longest: Float,
    val averageLevel: Float?,
    val peak: Int,
    /** Minutes by day (week, month) or by month (year, all). */
    val bars: List<Bar>,
    /** Sessions by weekday (Monday first) and by three-hour block of the day. */
    val heat: List<List<Int>>,
    /** Minutes at each level, 1 to 9. */
    val levels: List<Float>,
    /** How often each feeling from 1 to 5 was noted. */
    val feelings: List<Int>,
    val favourite: String?,
    val feltBest: String?,
    val titles: Int,
    val origins: List<Pair<Origin, Int>>,
    val labels: List<Pair<String, Int>>,
    val tasksDone: Int,
    val tasksGiven: Int,
    val meters: Int,
    val finishedOwnWay: Int,
    /** Most active minutes on a single day. */
    val fullestDay: Pair<LocalDate, Float>?,
    /** Minutes per place and per device id, most first. */
    val places: List<Pair<String, Float>> = emptyList(),
    val devices: List<Pair<String, Float>> = emptyList(),
) {
    val averageFeeling: Float? get() = feelings.sum().takeIf { it > 0 }?.let { n -> feelings.withIndex().sumOf { (i, c) -> (i + 1) * c } / n.toFloat() }

    companion object {
        fun of(records: List<SessionRecord>, span: Span, day: LocalDate, zone: ZoneId): Report {
            fun date(r: SessionRecord) = Instant.ofEpochMilli(r.startedAt).atZone(zone).toLocalDate()
            val (from, to) = span.around(day)
            val mine = records.filter { date(it) in from..to }
            val perDay = mine.groupBy(::date).mapValues { (_, r) -> r.sumOf { it.activeSeconds } / 60f }
            val before = if (span == Span.ALL) emptyList() else span.around(span.move(day, -1)).let { (a, b) -> records.filter { date(it) in a..b } }
            val beforeMinutes = before.sumOf { it.activeSeconds } / 60f
            val minutes = perDay.values.sum()
            val bars = when (span) {
                Span.WEEK -> (0L..6L).map { from.plusDays(it) }.map { Bar(it.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale), perDay[it] ?: 0f) }
                Span.MONTH -> (0L until YearMonth.from(day).lengthOfMonth()).map { from.plusDays(it) }.map { Bar(it.dayOfMonth.toString(), perDay[it] ?: 0f) }
                Span.YEAR -> (1..12).map { YearMonth.of(day.year, it) }.map { m -> Bar(m.month.getDisplayName(TextStyle.SHORT, Lang.locale), perDay.filterKeys { YearMonth.from(it) == m }.values.sum()) }
                Span.ALL -> perDay.keys.minOrNull()?.let { first ->
                    val last = perDay.keys.max()
                    if (first.year == last.year) generateSequence(YearMonth.from(first)) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(last) }
                        .map { m -> Bar(m.month.getDisplayName(TextStyle.SHORT, Lang.locale), perDay.filterKeys { YearMonth.from(it) == m }.values.sum()) }.toList()
                    else (first.year..last.year).map { y -> Bar("$y", perDay.filterKeys { it.year == y }.values.sum()) }
                }.orEmpty()
            }
            val heat = List(7) { MutableList(8) { 0 } }
            for (r in mine) Instant.ofEpochMilli(r.startedAt).atZone(zone).let { heat[it.dayOfWeek.value - 1][it.hour / 3]++ }
            val levels = FloatArray(Command.MODE_COUNT)
            for (r in mine) for (s in r.steps) if (s.mode in 1..Command.MODE_COUNT) levels[s.mode - 1] += s.seconds / 60f
            val measured = mine.filter { !it.byHand && it.averageLevel > 0 }
            val titled = mine.filter { it.title.isNotBlank() }.groupBy { it.title }
            val rated = mine.filter { it.feeling > 0 }
            return Report(
                span, day, mine.size, minutes,
                change = if (beforeMinutes > 0) (minutes - beforeMinutes) / beforeMinutes else null,
                activeDays = perDay.size,
                bestStreak = streak(perDay.keys),
                longest = (mine.maxOfOrNull { it.activeSeconds } ?: 0) / 60f,
                averageLevel = measured.sumOf { it.activeSeconds }.takeIf { it > 0 }?.let { all -> (measured.sumOf { it.averageLevel.toDouble() * it.activeSeconds } / all).toFloat() },
                peak = mine.maxOfOrNull { it.peakLevel } ?: 0,
                bars = bars, heat = heat, levels = levels.toList(),
                feelings = (1..5).map { f -> rated.count { it.feeling == f } },
                favourite = titled.maxByOrNull { it.value.size }?.takeIf { it.value.size >= 2 }?.key,
                feltBest = rated.filter { it.title.isNotBlank() }.groupBy { it.title }.maxByOrNull { (_, r) -> r.map { it.feeling }.average() + r.size * 0.05 }?.key,
                titles = titled.size,
                origins = mine.groupingBy { it.origin }.eachCount().toList().sortedByDescending { it.second },
                labels = TrainingLabels.counts(mine).take(8),
                tasksDone = mine.sumOf { it.tasksDone }, tasksGiven = mine.sumOf { it.tasksGiven },
                meters = mine.sumOf { it.meters },
                finishedOwnWay = mine.count { it.end == EndReason.FINISHED },
                fullestDay = perDay.maxByOrNull { it.value }?.let { it.key to it.value },
                places = mine.filter { it.place.isNotBlank() }.groupBy { it.place }.minutes(),
                devices = mine.flatMap { r -> r.devices.map { it to r } }.groupBy({ it.first }, { it.second }).minutes(),
            )
        }

        private fun Map<String, List<SessionRecord>>.minutes() = map { (k, r) -> k to r.sumOf { it.activeSeconds } / 60f }.sortedByDescending { it.second }

        private fun streak(days: Set<LocalDate>): Int {
            var best = 0
            for (d in days) if (d.minusDays(1) !in days) {
                var n = 1
                while (d.plusDays(n.toLong()) in days) n++
                best = maxOf(best, n)
            }
            return best
        }
    }
}

/** One line of the report card. */
data class Grade(val subject: String, val mark: String, val remark: String)

/**
 * A playful school report. More is not better here: rest days, noticing how it felt and
 * trying different things count, and doing it all day long costs marks.
 */
data class ReportCard(val title: String, val grades: List<Grade>, val remark: String, val badges: List<String>) {
    companion object {
        const val NEEDED = 3

        fun of(r: Report, who: Persona, today: LocalDate): ReportCard? {
            if (r.sessions < NEEDED) return null
            val (from, to) = r.span.around(r.day)
            val days = if (r.span == Span.ALL) 90 else (minOf(to, today).toEpochDay() - from.toEpochDay() + 1).toInt().coerceAtLeast(1)
            val share = r.activeDays / days.toFloat()
            val perDay = r.minutes / r.activeDays
            val noted = r.feelings.sum() / r.sessions.toFloat()
            val variety = r.titles + r.origins.size
            val balance = when {
                perDay > 120 || (share > 0.95f && days > 6 && perDay > 45) -> 1
                perDay > 75 -> 2
                share > 0.9f && days > 6 -> 3
                else -> 5
            }
            fun line(subject: String, points: Int, good: String, fair: String, low: String) = Grade(subject, MARKS[points.coerceIn(0, 5)], if (points >= 4) good else if (points >= 2) fair else low)
            val grades = listOf(
                line(tr("Showing up"), if (share > 0.4f) 5 else if (share > 0.2f) 4 else if (share > 0.1f) 3 else 2, tr("A familiar face around here."), tr("Drops by when it suits. Fair enough."), tr("We barely know you.")),
                line(tr("Curiosity"), if (variety >= 9) 5 else if (variety >= 6) 4 else if (variety >= 4) 3 else 2, tr("Tries everything on the menu."), tr("Has favourites and sticks to them."), tr("Same thing again?")),
                line(tr("Knowing yourself"), if (noted >= 0.7f) 5 else if (noted >= 0.4f) 4 else if (noted > 0.1f) 3 else 1, tr("Always tells how it felt."), tr("Sometimes tells how it felt."), tr("Never says how it was. We are curious!")),
                line(tr("Balance"), balance, tr("Knows when to stop."), tr("A little less would be fine too."), tr("Please also go outside.")),
                line(tr("Homework"), if (r.tasksGiven == 0) 3 else (r.tasksDone * 5f / r.tasksGiven).roundToInt(), tr("Every task done, no excuses."), if (r.tasksGiven == 0) tr("No tasks were given.") else tr("Does some of it."), tr("The dog ate it, apparently.")),
            )
            val points = grades.sumOf { g -> MARKS.indexOf(g.mark) }
            val blocks = (0..7).map { b -> r.heat.sumOf { it[b] } }
            val badges = listOfNotNull(
                tr("Night owl").takeIf { (blocks[0] + blocks[7]) * 2 >= r.sessions },
                tr("Early bird").takeIf { (blocks[1] + blocks[2]) * 2 >= r.sessions },
                tr("Weekend type").takeIf { (r.heat[5].sum() + r.heat[6].sum()) * 3 >= r.sessions * 2 },
                tr("Explorer").takeIf { variety >= 9 },
                tr("Zen master").takeIf { r.averageLevel?.let { it <= 3 } == true },
                tr("Wanderer").takeIf { r.meters >= 5_000 },
                tr("{0} days in a row", r.bestStreak).takeIf { r.bestStreak >= 3 && balance >= 3 },
                tr("Taskmaster").takeIf { r.tasksDone >= 10 },
            )
            return ReportCard(
                title = TITLES[(points / 4).coerceIn(0, TITLES.lastIndex)],
                grades = grades,
                remark = remark(who.manner, points >= 17, balance < 3),
                badges = badges.take(4),
            )
        }

        private val MARKS = listOf("E", "D", "C", "B", "A", "A+")
        private val TITLES get() = listOf(tr("New in class"), tr("Quiet talent"), tr("Good company"), tr("Steady hand¦title"), tr("Star pupil"), tr("Head of the class"), tr("Legend"))

        private fun remark(m: Manner, good: Boolean, tooMuch: Boolean) = when (m) {
            Manner.WARM -> if (tooMuch) tr("I enjoy every minute with you. Take a rest day too, for me?") else if (good) tr("I'm proud of you. You listen to yourself, and it shows.") else tr("Every start is a good one. I'm glad you're here.")
            Manner.PLAYFUL -> if (tooMuch) tr("Even I need a nap after all of this. Your turn!") else if (good) tr("Top of the class! No gum under the table, please.") else tr("Talks a lot, does little. I like you anyway.")
            Manner.CALM -> if (tooMuch) tr("Rest is part of it. Let some days be quiet.") else if (good) tr("Calm, curious and kind to yourself. Keep that.") else tr("No hurry. It will come.")
            Manner.COACH -> if (tooMuch) tr("Recovery is training too. Two rest days next week.") else if (good) tr("Strong work. Same again, and keep noting how it felt.") else tr("The basics are there. Pick one day and show up.")
        }
    }
}
