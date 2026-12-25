package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Why a session ended. */
@Serializable
enum class EndReason(val labelEn: String) {
    FINISHED("Finished"),
    STOPPED("Stopped"),
    LIMIT("Auto-stop"),
    SHAKE("Shake"),
    SCREEN_OFF("Screen off"),
    PREVENTED("Auto-prevent"),
    EMERGENCY("Emergency off");

    val label: String get() = tr(labelEn)
}

/** What a session was started with. */
@Serializable
enum class Origin(val labelEn: String) {
    OTHER("Other"),
    MODES("Modes"),
    PROGRAM("Scenes and programs"),
    LIVE("Live control"),
    AI("AI guide and assistant"),
    AUTOPILOT("Autopilot"),
    GAME("Games and wheel"),
    VIDEO("Video and music"),
    AUTOMATIC("Alarms and plans"),
    GUEST("Someone else");

    val label: String get() = tr(labelEn)
}

/** One finished session, kept only on this phone. */
@Serializable
data class SessionRecord(
    val id: String,
    /** Wall-clock start, epoch ms. */
    val startedAt: Long,
    /** From start to end, pauses included. */
    val totalSeconds: Int,
    /** Time with a mode playing. */
    val activeSeconds: Int,
    val title: String,
    /** Time-weighted average mode while playing. */
    val averageLevel: Float,
    val peakLevel: Int,
    val end: EndReason = EndReason.STOPPED,
    /** What was played, as steps (long sessions are shortened to the main changes). */
    val steps: List<SeqStep> = emptyList(),
    val tasksDone: Int = 0,
    val tasksGiven: Int = 0,
    /** What the person noted afterwards: 1 (bad) to 5 (great), 0 for nothing. */
    val feeling: Int = 0,
    val labels: List<String> = emptyList(),
    val note: String = "",
    /** Added by hand: a training without this app, so nothing was measured. */
    val byHand: Boolean = false,
    /** Where it was, if the person had set a place. */
    val place: String = "",
    /** Roughly where (about 100 m), only if the person switched that on. */
    val spot: GeoPoint? = null,
    /** The way walked meanwhile, as [Geo.encode] writes it, and its length. */
    val track: String = "",
    val meters: Int = 0,
    /** Seconds of it in motion. */
    val moving: Int = 0,
    /** What the map showed where it started ([PlaceKind.key]), and whether that was in a building. */
    val kind: String = "",
    val inside: Boolean? = null,
    /** What started it. */
    val origin: Origin = Origin.OTHER,
    /** Ids of the devices it played on (see [DeviceBook]). */
    val devices: List<String> = emptyList(),
    /** When the notes were last changed, epoch ms; 0 = never. */
    val changedAt: Long = 0,
) {
    /** Whether the person wrote anything about it yet. */
    val noted: Boolean get() = feeling > 0 || labels.isNotEmpty() || note.isNotEmpty()

    val located: Boolean get() = spot != null || track.isNotEmpty()

    fun withoutLocation() = if (located || kind.isNotEmpty() || inside != null) copy(spot = null, track = "", kind = "", inside = null) else this

    /** Where [other] was, with everything else as it is here. */
    fun locatedAs(other: SessionRecord) = copy(spot = other.spot, track = other.track, kind = other.kind, inside = other.inside)

    /** The session as a program that can be played again, or null if there is nothing to replay. */
    fun toProgram(): ProgramSpec.Custom? =
        ProgramSpec.Custom(title.ifBlank { tr("Session") }.take(ProgramSpec.MAX_NAME), steps, repeat = 1)
            .takeIf { it.validate() == null }

    companion object {
        /** A training that was not played by the app. Dated at noon, or now when that is earlier today. */
        fun byHand(id: String, day: LocalDate, zone: ZoneId, minutes: Int, title: String, feeling: Int, labels: List<String>, note: String, now: Long = System.currentTimeMillis()): SessionRecord {
            val seconds = minutes * 60
            val start = minOf(day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), now - seconds * 1000L)
            return SessionRecord(id, start, seconds, seconds, title.trim().take(ProgramSpec.MAX_NAME), 0f, 0, EndReason.FINISHED, feeling = feeling, labels = labels, note = note, byHand = true)
        }
    }
}

/** The words a session can be marked with. */
object TrainingLabels {
    const val MAX_LENGTH = 24
    private const val MAX_LABELS = 40

    /** What was typed as a label, or null when nothing usable is left. */
    fun clean(text: String): String? =
        text.filterNot { it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim().ifEmpty { null }

    /** [known] followed by what is new in [more]; upper and lower case count as the same. */
    fun merge(known: List<String>, more: List<String>): List<String> =
        (known + more).distinctBy { it.lowercase() }.take(MAX_LABELS)

    /** How often each label was used, most used first. */
    fun counts(records: List<SessionRecord>): List<Pair<String, Int>> = records
        .flatMap { it.labels }
        .groupBy { it.lowercase() }
        .map { (_, same) -> same.first() to same.size }
        .sortedByDescending { it.second }
}

/** Measures a running session. Levels are 0 (paused) to 9; times are monotonic ms. */
class SessionMeter(private val startMs: Long, private val startedAtEpochMs: Long) {
    private val changes = mutableListOf<Pair<Long, Int>>()
    private val titles = linkedMapOf<String, Long>()
    private var titleSince = startMs
    private var title: String? = null

    fun level(nowMs: Long, level: Int) {
        if (changes.lastOrNull()?.second == level) return
        changes += nowMs to level.coerceIn(0, Command.MODE_COUNT)
        // Keep memory bounded in very long, busy sessions: fold the shortest old change.
        if (changes.size > MAX_CHANGES) {
            val i = (1 until changes.size - 1).minBy { changes[it + 1].first - changes[it].first }
            changes.removeAt(i)
        }
    }

    /** What is playing now; the record is named after what played longest. */
    fun title(nowMs: Long, name: String) {
        title?.let { titles[it] = (titles[it] ?: 0L) + (nowMs - titleSince) }
        title = name
        titleSince = nowMs
    }

    /** The finished record, or null when it was too short to be worth keeping. */
    fun finish(nowMs: Long, end: EndReason, id: String, tasksDone: Int = 0, tasksGiven: Int = 0): SessionRecord? {
        title?.let { titles[it] = (titles[it] ?: 0L) + (nowMs - titleSince) }
        var active = 0L
        var weighted = 0.0
        for ((i, change) in changes.withIndex()) {
            val until = changes.getOrNull(i + 1)?.first ?: nowMs
            val ms = (until - change.first).coerceAtLeast(0)
            if (change.second > 0) {
                active += ms
                weighted += ms.toDouble() * change.second
            }
        }
        if (active < MIN_ACTIVE_MS) return null
        return SessionRecord(
            id = id,
            startedAt = startedAtEpochMs,
            totalSeconds = ((nowMs - startMs) / 1000).toInt(),
            activeSeconds = (active / 1000).toInt(),
            title = titles.maxByOrNull { it.value }?.key.orEmpty().take(ProgramSpec.MAX_NAME),
            averageLevel = (weighted / active).toFloat(),
            peakLevel = changes.maxOf { it.second },
            end = end,
            steps = condense(changes, nowMs),
            tasksDone = tasksDone,
            tasksGiven = tasksGiven,
        )
    }

    companion object {
        const val MIN_ACTIVE_MS = 5_000L
        private const val MAX_CHANGES = 2_000

        /** At most [ProgramSpec.MAX_STEPS] steps over the whole session: the shortest are folded into their neighbour. */
        internal fun condense(changes: List<Pair<Long, Int>>, endMs: Long): List<SeqStep> {
            val parts = changes.mapIndexed { i, c -> c.second to ((changes.getOrNull(i + 1)?.first ?: endMs) - c.first) }
                .filter { it.second > 0 }
                .toMutableList()
            while (parts.firstOrNull()?.first == 0) parts.removeAt(0)
            while (parts.lastOrNull()?.first == 0) parts.removeAt(parts.size - 1)
            fun mergeEqual() {
                var i = 1
                while (i < parts.size) {
                    if (parts[i].first == parts[i - 1].first) {
                        parts[i - 1] = parts[i - 1].first to parts[i - 1].second + parts[i].second
                        parts.removeAt(i)
                    } else {
                        i++
                    }
                }
            }
            mergeEqual()
            while (parts.size > 1 && (parts.size > ProgramSpec.MAX_STEPS || parts.any { it.second < 500 })) {
                val i = parts.indices.minBy { parts[it].second }
                val into = if (i == 0) 1 else i - 1
                parts[into] = parts[into].first to parts[into].second + parts[i].second
                parts.removeAt(i)
                mergeEqual()
            }
            return parts.map { (level, ms) -> SeqStep(level, (ms / 1000.0).roundToInt().coerceIn(1, ProgramSpec.MAX_STEP_SECONDS)) }
        }
    }
}

object RecordCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val list = ListSerializer(SessionRecord.serializer())

    fun encode(records: List<SessionRecord>): String = json.encodeToString(list, records)

    fun decode(text: String?): List<SessionRecord> =
        if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(list, text) }.getOrDefault(emptyList()).map(::localized)

    /** What the app itself wrote follows its language; words of the person stay. */
    private fun localized(r: SessionRecord) = r.copy(title = Lang.local(r.title), place = Lang.local(r.place), labels = r.labels.map(Lang::local))

    /** For a spreadsheet: one row per session. */
    fun csv(records: List<SessionRecord>, zone: ZoneId): String = buildString {
        appendLine("start,total_minutes,active_minutes,title,average_mode,highest_mode,ended_by,tasks_done,tasks_given,feeling,labels,note,started_with,place,distance_m")
        val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
        for (r in records) {
            appendLine(
                listOf(
                    format.format(Instant.ofEpochMilli(r.startedAt).atZone(zone)),
                    String.format(Locale.ROOT, "%.1f", r.totalSeconds / 60.0),
                    String.format(Locale.ROOT, "%.1f", r.activeSeconds / 60.0),
                    quoted(r.title),
                    String.format(Locale.ROOT, "%.1f", r.averageLevel),
                    r.peakLevel.toString(),
                    r.end.label,
                    r.tasksDone.toString(),
                    r.tasksGiven.toString(),
                    r.feeling.takeIf { it > 0 }?.toString().orEmpty(),
                    quoted(r.labels.joinToString("; ")),
                    quoted(r.note),
                    r.origin.label,
                    quoted(r.place),
                    r.meters.toString(),
                ).joinToString(","),
            )
        }
    }

    /** On one line, in quotes, and never starting with a character a spreadsheet would run as a formula. */
    private fun quoted(text: String): String {
        val line = text.replace(Regex("[\\r\\n\\t]+"), " ").replace("\"", "\"\"")
        return if (line.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "\"'$line\"" else "\"$line\""
    }
}

/** Totals for the Activity screen. */
data class RecordStats(
    /** Active minutes for each day of the current week, Monday first. */
    val week: List<Float>,
    val today: DayOfWeek,
    val weekMinutes: Float,
    val weekSessions: Int,
    /** Days in a row with a session, up to today (or yesterday if today has none yet). */
    val streakDays: Int,
    val totalSessions: Int,
    val totalMinutes: Float,
    val longestMinutes: Float,
    val tasksDone: Int,
    /** Days of this week with a session. */
    val weekDays: Int,
    val weekTasksDone: Int,
    val weekTasksGiven: Int,
) {
    companion object {
        /** Active minutes for every day with a session. */
        fun perDay(records: List<SessionRecord>, zone: ZoneId): Map<LocalDate, Float> = records
            .groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }
            .mapValues { (_, day) -> day.sumOf { it.activeSeconds } / 60f }

        fun of(records: List<SessionRecord>, today: LocalDate, zone: ZoneId): RecordStats {
            fun day(r: SessionRecord) = Instant.ofEpochMilli(r.startedAt).atZone(zone).toLocalDate()
            val monday = today.with(DayOfWeek.MONDAY)
            val byDay = records.groupBy(::day)
            val thisWeek = (0L..6L).flatMap { byDay[monday.plusDays(it)].orEmpty() }
            val week = (0L..6L).map { d -> byDay[monday.plusDays(d)].orEmpty().sumOf { it.activeSeconds } / 60f }
            var streak = 0
            var cursor = if (byDay.containsKey(today)) today else today.minusDays(1)
            while (byDay.containsKey(cursor)) {
                streak++
                cursor = cursor.minusDays(1)
            }
            return RecordStats(
                week = week,
                today = today.dayOfWeek,
                weekMinutes = week.sum(),
                weekSessions = thisWeek.size,
                streakDays = streak,
                totalSessions = records.size,
                totalMinutes = records.sumOf { it.activeSeconds } / 60f,
                longestMinutes = (records.maxOfOrNull { it.activeSeconds } ?: 0) / 60f,
                tasksDone = records.sumOf { it.tasksDone },
                weekDays = (0L..6L).count { byDay.containsKey(monday.plusDays(it)) },
                weekTasksDone = thisWeek.sumOf { it.tasksDone },
                weekTasksGiven = thisWeek.sumOf { it.tasksGiven },
            )
        }
    }
}
