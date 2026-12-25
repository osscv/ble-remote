package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One place a level can go to. A device with two parts has two of them. */
@Serializable
enum class Point(val labelEn: String) {
    FIRST_A("Device 1"),
    FIRST_B("Device 1, second part"),
    SECOND_A("Device 2"),
    SECOND_B("Device 2, second part"),
    PHONE("This phone");

    val label: String get() = tr(labelEn)
}

/** What a point makes of the level that plays. None of them goes above that level's own highest. */
@Serializable
enum class PointRule(val labelEn: String, val aboutEn: String) {
    SAME("Same", "Plays what is played"),
    SOFTER("Softer", "A little weaker than the others"),
    OPPOSITE("Opposite", "Strong when the others are soft"),
    ECHO("Echo", "The same, three seconds later"),
    TURNS("Turns", "Takes turns with the others set to Turns"),
    OWN("Fixed", "Always this level while something plays"),
    OFF("Off", "Stays silent");

    val label: String get() = tr(labelEn)
    val about: String get() = tr(aboutEn)
}

@Serializable
data class PointSetting(
    val rule: PointRule = PointRule.SAME,
    /** Used by [PointRule.OWN]. */
    val own: Int = 3,
    /** This point never goes higher, whatever plays. */
    val max: Int = Command.MODE_COUNT,
    /** The person's own name for it, or empty. */
    val name: String = "",
) {
    fun safe() = copy(own = own.coerceIn(1, Command.MODE_COUNT), max = max.coerceIn(1, Command.MODE_COUNT), name = name.trim().take(MAX_NAME))

    companion object {
        const val MAX_NAME = 24
    }
}

/** A point and what it is doing, for showing. */
data class PointLevel(val name: String, val level: Int)

object Points {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(settings: Map<Point, PointSetting>): String = json.encodeToString(settings.mapKeys { it.key.name })

    /** Whatever cannot be read is left out, so a damaged setting never stops anything from playing. */
    fun decode(text: String?): Map<Point, PointSetting> {
        val raw = runCatching { json.decodeFromString<Map<String, PointSetting>>(text ?: return emptyMap()) }.getOrNull() ?: return emptyMap()
        return raw.mapNotNull { (k, v) -> Point.entries.firstOrNull { it.name == k }?.let { it to v.safe() } }.toMap()
    }

    fun name(point: Point, settings: Map<Point, PointSetting>): String = settings[point]?.name?.takeIf { it.isNotBlank() } ?: point.label

    /**
     * What to broadcast so that channel 1 plays [a] and channel 2 plays [b]. Equal levels
     * need one command; different ones are sent in turn, because a broadcast holds one.
     */
    fun commands(a: Int, b: Int): List<Command> = when {
        a == b && a == 0 -> listOf(Command.STOP_ALL)
        a == b -> listOf(Command.mode(a))
        else -> listOf(channel(Channel.CH1, a), channel(Channel.CH2, b))
    }

    private fun channel(channel: Channel, level: Int) = if (level == 0) Command.stop(channel) else Command.mode(level, channel)
}

/**
 * Works out the level of every point from the one that plays. A pause is a pause
 * everywhere, at once, and nothing goes above [max] or the point's own limit.
 */
class PointMixer(private val points: List<Point>, settings: Map<Point, PointSetting>, private val max: Int = Command.MODE_COUNT) {
    private class Moment(val atMs: Long, val level: Int)

    private val settings = points.associateWith { settings[it] ?: PointSetting() }
    private val past = ArrayDeque<Moment>()
    private var direct: List<Int>? = null
    private val turns = points.filter { this.settings.getValue(it).rule == PointRule.TURNS }

    /** Says what plays from [nowMs] on. [direct] sets the points one by one instead, in the order of the points. */
    fun set(level: Int, nowMs: Long, direct: List<Int>? = null) {
        this.direct = direct
        if (level == 0) past.clear()
        if (past.lastOrNull()?.level != level) past.addLast(Moment(nowMs, level))
        while (past.size > 1 && past[1].atMs < nowMs - MEMORY_MS) past.removeFirst()
    }

    fun at(nowMs: Long): Map<Point, Int> {
        val level = past.lastOrNull()?.level ?: 0
        return points.withIndex().associate { (i, p) ->
            val s = settings.getValue(p)
            val wanted = direct?.let { it.getOrNull(i) ?: 0 } ?: if (level == 0) 0 else follow(p, s, level, nowMs)
            p to wanted.coerceIn(0, minOf(max, s.max))
        }
    }

    private fun follow(point: Point, s: PointSetting, level: Int, nowMs: Long): Int = when (s.rule) {
        PointRule.SAME -> level
        PointRule.SOFTER -> ((level * 3 + 2) / 5).coerceAtLeast(1)
        PointRule.OPPOSITE -> past.maxOf { it.level } + 1 - level
        PointRule.ECHO -> past.lastOrNull { it.atMs <= nowMs - ECHO_MS }?.level ?: 0
        PointRule.TURNS -> if (turns.size < 2 || turns[turn(nowMs)] == point) level else 0
        PointRule.OWN -> s.own
        PointRule.OFF -> 0
    }

    private fun turn(nowMs: Long) = ((nowMs / TURN_MS) % turns.size).toInt()

    /** When a level changes although nothing new was played, or null. */
    fun nextChangeMs(nowMs: Long): Long? {
        if (direct != null || (past.lastOrNull()?.level ?: 0) == 0) return null
        val rules = settings.values.map { it.rule }
        return listOfNotNull(
            past.firstOrNull { it.atMs + ECHO_MS > nowMs }?.let { it.atMs + ECHO_MS }.takeIf { PointRule.ECHO in rules },
            ((nowMs / TURN_MS + 1) * TURN_MS).takeIf { turns.size >= 2 },
            // The peak that "opposite" is measured against is forgotten after a while.
            past.getOrNull(1)?.let { it.atMs + MEMORY_MS + 1 }?.takeIf { PointRule.OPPOSITE in rules && it > nowMs },
        ).minOrNull()
    }

    companion object {
        const val ECHO_MS = 3_000L
        const val TURN_MS = 4_000L
        private const val MEMORY_MS = 60_000L
    }
}
