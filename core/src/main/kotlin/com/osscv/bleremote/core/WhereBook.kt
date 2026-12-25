package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** What the person said a spot is. Counts for everything that happened there, before and after. */
@Serializable
data class SpotLabel(
    val id: String,
    val spot: GeoPoint,
    /** A [PlaceKind] key. */
    val kind: String,
    val name: String = "",
    /** The person's own word on indoors or out; null = as usual for this kind. */
    val inside: Boolean? = null,
    /** What the map had said ([PlaceKind] key), so that the app learns how far to trust it. */
    val guess: String = "",
    val changedAt: Long = 0,
) {
    val place: PlaceKind get() = PlaceKind.of(kind) ?: PlaceKind.OTHER

    fun tidy() = copy(kind = place.key, name = name.filterNot { it.isISOControl() }.trim().take(PlaceKinds.MAX_NAME), guess = PlaceKind.of(guess)?.key.orEmpty())
}

/** What the person said about a way they take: all that run along it carry the name. */
@Serializable
data class WayLabel(val id: String, val track: String, val name: String = "", /** A [Move] name. */ val move: String = "", /** How fast it was, in km/h, to learn from. */ val speed: Float = 0f, val changedAt: Long = 0) {
    val how: Move? get() = Move.entries.firstOrNull { it.name == move }

    fun tidy() = copy(name = name.filterNot { it.isISOControl() }.trim().take(PlaceKinds.MAX_NAME), move = how?.name.orEmpty(), speed = speed.coerceIn(0f, 500f))
}

/** Everything the person taught, and how it is kept. */
object WhereLabels {
    const val MAX = 300
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeSpots(list: List<SpotLabel>): String = json.encodeToString(list)
    fun decodeSpots(text: String?): List<SpotLabel> = text?.let { runCatching { json.decodeFromString<List<SpotLabel>>(it) }.getOrNull() }.orEmpty().let(::checkSpots)
    fun checkSpots(list: List<SpotLabel>) = list.filter { it.spot.valid }.map { it.tidy() }.distinctBy { it.id }.take(MAX)

    fun encodeWays(list: List<WayLabel>): String = json.encodeToString(list)
    fun decodeWays(text: String?): List<WayLabel> = text?.let { runCatching { json.decodeFromString<List<WayLabel>>(it) }.getOrNull() }.orEmpty().let(::checkWays)
    fun checkWays(list: List<WayLabel>) = list.filter { Geo.decode(it.track).size > 1 }.map { it.tidy() }.distinctBy { it.id }.take(MAX)
}

/** In a room, in the open, or on the way. */
enum class Setting(val labelEn: String) { INDOORS("Indoors"), OUTDOORS("Outdoors¦setting"), MOVING("On the way"), UNKNOWN("Not known"); val label: String get() = tr(labelEn) }

enum class Move(val labelEn: String) {
    WALK("Walk"), RUN("Run"), RIDE("Bike"), DRIVE("Car or train");

    val label: String get() = tr(labelEn)

    companion object {
        /** By speed, unless the person said what something as fast as this was. */
        fun of(kmh: Float, taught: List<WayLabel> = emptyList()): Move =
            taught.filter { it.how != null && it.speed > 0 }.minByOrNull { abs(it.speed - kmh) }?.takeIf { abs(it.speed - kmh) <= it.speed * 0.15f }?.how
                ?: if (kmh < 7f) WALK else if (kmh < 13f) RUN else if (kmh < 32f) RIDE else DRIVE
    }
}

/** Part of the day, four of them. */
enum class DayPart(val labelEn: String) {
    NIGHT("at night"), MORNING("in the morning"), AFTERNOON("in the afternoon"), EVENING("in the evening");

    val label: String get() = tr(labelEn)

    companion object {
        fun of(hour: Int) = if (hour < 6) NIGHT else if (hour < 12) MORNING else if (hour < 18) AFTERNOON else EVENING
    }
}

/** What a spot probably is, how sure that is (0 to 1) and why. */
data class Guess(val kind: PlaceKind, val name: String?, val sure: Float, val why: Why) {
    enum class Why {
        /** One of the person's own places, or their answer. */
        SAID,
        /** The map shows it there. */
        MAP,
        /** Going by when the person is there. */
        TIMES,
        /** From what the person corrected elsewhere. */
        LEARNED,
    }
}

/**
 * Works out what a spot is from three things: what the map shows there, at what times the person is
 * there, and what they said about other spots. Every answer moves both the times and the trust in the
 * map a little, so it fits the person better and better. All on the phone, and always explained.
 */
class PlaceLearner(private val labels: List<SpotLabel>, taught: List<Pair<PlaceKind, List<SessionRecord>>>, private val zone: ZoneId) {

    /** Sessions by kind and time of the week, from the spots the person named. */
    private val seen: Map<PlaceKind, FloatArray> = taught.groupBy({ it.first }, { it.second }).mapValues { (_, all) ->
        FloatArray(SLOTS).also { slots -> for (r in all.flatten().take(MOST_TAUGHT)) slots[slot(r)]++ }
    }

    /** How often the map said one thing and the person another. */
    private val answers: Map<PlaceKind, List<PlaceKind>> = labels.mapNotNull { l -> PlaceKind.of(l.guess)?.let { it to l.place } }.groupBy({ it.first }, { it.second })

    val taughtSpots: Int get() = labels.size

    private fun slot(r: SessionRecord): Int {
        val at = Instant.ofEpochMilli(r.startedAt).atZone(zone)
        val weekend = at.dayOfWeek == DayOfWeek.SATURDAY || at.dayOfWeek == DayOfWeek.SUNDAY
        return DayPart.of(at.hour).ordinal + if (weekend) 4 else 0
    }

    /** How likely the person is at a [kind] at each time of the week: what is usual, moved by what was seen. */
    private fun times(kind: PlaceKind): FloatArray {
        val usual = USUAL[kind] ?: FLAT
        val mine = seen[kind] ?: return usual
        val n = mine.sum()
        return FloatArray(SLOTS) { (USUAL_COUNTS * usual[it] + mine[it]) / (USUAL_COUNTS + n) }
    }

    /** How likely it is a [kind] when the map says [said]. */
    private fun trust(said: PlaceKind, kind: PlaceKind): Float {
        val usual = if (said == kind) 0.8f else 0.2f / (PlaceKind.entries.size - 1)
        val heard = answers[said] ?: return usual
        return (ANSWER_COUNTS * usual + heard.count { it == kind }) / (ANSWER_COUNTS + heard.size)
    }

    /**
     * What it is, if that can be said, and all kinds with the likely ones first, to ask with.
     * [around] is what the map shows there, null when nobody asked it. [main] says that it is the spot used
     * most; [homeKnown] and [workKnown] that those are somewhere else, so this is hardly another one.
     */
    fun guess(records: List<SessionRecord>, around: Around?, main: Boolean, homeKnown: Boolean, workKnown: Boolean): Pair<Guess?, List<PlaceKind>> {
        val odds = odds(records, around)
        val nothing = (1 - odds.values.sum()).coerceAtLeast(0f)
        val slots = records.take(MOST_COUNTED * 4).map(::slot)
        val often = records.size >= OFTEN
        // How often they were in a building, or outdoors, when a session started. A park that was seen from
        // inside a building has that weighed in already, so only "nothing special" counts there.
        fun share(from: List<SessionRecord>, inside: Boolean) = from.mapNotNull { it.inside }.let { all -> if (all.isEmpty()) 0.0 else all.count { it == inside }.toDouble() / all.size }
        val within = share(records.filter { it.kind.isEmpty() }, inside = true)
        val outside = share(records, inside = false)
        val scores = CANDIDATES.associateWith { k ->
            val before = when (k) {
                PlaceKind.HOME -> if (homeKnown || !often) 0.02 else if (main) (records.size / 8.0).coerceIn(1.0, 3.0) else 0.15
                PlaceKind.WORK -> if (workKnown || !often) 0.1 else 0.6
                PlaceKind.FRIENDS -> 0.02 + 0.22 * labels.count { it.place == PlaceKind.FRIENDS }.coerceAtMost(4)
                else -> 1.0
            }
            // Where the map shows nothing, people live or work.
            val plain = when (k) { PlaceKind.HOME -> 0.6; PlaceKind.WORK -> 0.25; PlaceKind.FRIENDS -> 0.2; else -> 0.01 }
            val map = odds.entries.sumOf { (said, p) -> p.toDouble() * trust(said, k) } + nothing * plain
            val profile = times(k)
            val time = if (slots.isEmpty()) 0.0 else min(slots.size, MOST_COUNTED) * slots.sumOf { ln(profile[it] / FLAT[it] + 0.02) } / slots.size
            val fits = when (k.indoors) { true -> 1 - 0.6 * outside; false -> 1 - 0.85 * within; null -> 1.0 }
            ln(before) + ln(fits) + ln(map + 0.002) + time * if (k == PlaceKind.HOME || k == PlaceKind.WORK) 1.0 else 0.6
        }
        val top = scores.values.max()
        val all = scores.values.sumOf { exp(it - top) }
        val (kind, score) = scores.maxByOrNull { it.value }!!
        val sure = (exp(score - top) / all).toFloat()
        val options = scores.entries.sortedByDescending { it.value }.map { it.key }
        val shown = odds[kind] ?: 0f
        val taught = odds.keys.any { said -> said != kind && answers[said].orEmpty().contains(kind) }
        // Without the map, a habit or an answer there is nothing to go by.
        if (sure < LEAST || shown < 0.2f && !often && !taught) return null to options
        val why = if (shown >= 0.3f) Guess.Why.MAP else if (taught || seen.containsKey(kind)) Guess.Why.LEARNED else Guess.Why.TIMES
        return Guess(kind, around?.names?.get(kind), sure, why) to options
    }

    /** What was looked up where the person really was counts more than a look at the rounded spot. */
    private fun odds(records: List<SessionRecord>, around: Around?): Map<PlaceKind, Float> {
        // "Nothing special here" is an answer too: a spot next to a park is not the park.
        val looked = records.count { it.inside != null || it.kind.isNotEmpty() }
        if (looked == 0) return around?.odds.orEmpty()
        val counted = records.mapNotNull { PlaceKind.of(it.kind) }.groupingBy { it }.eachCount().mapValues { it.value * 0.85f / looked }
        val now = around?.odds ?: return counted
        return (counted.keys + now.keys).associateWith { 0.75f * (counted[it] ?: 0f) + 0.25f * (now[it] ?: 0f) }
    }

    private companion object {
        const val SLOTS = 8
        const val OFTEN = 4
        const val LEAST = 0.45f
        const val MOST_COUNTED = 8
        const val MOST_TAUGHT = 400
        const val USUAL_COUNTS = 12f
        const val ANSWER_COUNTS = 3f
        val CANDIDATES = PlaceKind.entries - PlaceKind.OTHER

        /** Hours each part of the day has in a week, as a share: five weekdays, two days of weekend. */
        val FLAT = FloatArray(SLOTS) { if (it < 4) 5 / 28f else 2 / 28f }

        private fun week(vararg weekdays: Float, weekend: List<Float>): FloatArray {
            val all = FloatArray(SLOTS) { i -> if (i < 4) weekdays[i] * FLAT[i] else weekend[i - 4] * FLAT[i] }
            return all.sum().let { s -> FloatArray(SLOTS) { all[it] / s } }
        }

        /** What is usual: night, morning, afternoon, evening; first on weekdays, then on a weekend. */
        val USUAL = mapOf(
            PlaceKind.HOME to week(2.2f, 0.8f, 0.5f, 1.6f, weekend = listOf(2.2f, 1.2f, 0.8f, 1.4f)),
            PlaceKind.WORK to week(0.15f, 2.4f, 2.4f, 0.4f, weekend = listOf(0.1f, 0.4f, 0.4f, 0.2f)),
            PlaceKind.SCHOOL to week(0.1f, 2.4f, 2.2f, 0.5f, weekend = listOf(0.1f, 0.3f, 0.3f, 0.2f)),
            PlaceKind.HOTEL to week(2f, 0.8f, 0.4f, 1.6f, weekend = listOf(2f, 0.8f, 0.4f, 1.6f)),
            PlaceKind.RESTAURANT to week(0.3f, 0.5f, 1.3f, 2f, weekend = listOf(0.4f, 0.6f, 1.4f, 2.2f)),
            PlaceKind.CAFE to week(0.1f, 1.6f, 1.7f, 0.7f, weekend = listOf(0.1f, 1.8f, 1.9f, 0.7f)),
            PlaceKind.BAR to week(1.4f, 0.1f, 0.4f, 2.2f, weekend = listOf(2.6f, 0.1f, 0.6f, 2.6f)),
            PlaceKind.MALL to week(0.1f, 0.9f, 1.9f, 1.3f, weekend = listOf(0.1f, 1.4f, 2.6f, 1f)),
            PlaceKind.SHOP to week(0.1f, 1.1f, 1.8f, 1.2f, weekend = listOf(0.1f, 1.6f, 2f, 0.8f)),
            PlaceKind.PARK to week(0.1f, 1.1f, 1.7f, 1.2f, weekend = listOf(0.1f, 1.6f, 2.2f, 1.1f)),
            PlaceKind.NATURE to week(0.2f, 1f, 1.5f, 0.9f, weekend = listOf(0.2f, 1.9f, 2.4f, 1f)),
        )
    }
}

/** A way the person takes, once or many times, in either direction. */
data class Way(
    /** Set once the person named or corrected it. */
    val label: WayLabel?,
    val records: List<SessionRecord>,
    val track: List<GeoPoint>,
    val from: SpotInfo?,
    val to: SpotInfo?,
    /** Ends about where it starts. */
    val round: Boolean,
    val move: Move,
    /** While moving, in km/h. */
    val speed: Float,
) {
    val metres: Int get() = records.map { it.meters }.sorted()[records.size / 2]
    val times: Int get() = records.size

    companion object {
        private const val POINTS = 24
        private const val NEAR = 70.0
        private const val LENGTHS = 1.4

        /** Evenly spread along the way, so that two ways can be compared point by point. */
        fun spread(track: List<GeoPoint>, count: Int = POINTS): List<GeoPoint> {
            if (track.size < 2) return track
            val lengths = track.zipWithNext { a, b -> Geo.distance(a, b) }
            val step = lengths.sum() / (count - 1)
            if (step <= 0) return listOf(track.first())
            val out = mutableListOf(track.first())
            var i = 0
            var before = 0.0
            for (n in 1 until count - 1) {
                while (i < lengths.lastIndex && before + lengths[i] < n * step) before += lengths[i++]
                val t = ((n * step - before) / lengths[i].coerceAtLeast(1e-6)).coerceIn(0.0, 1.0)
                val (a, b) = track[i] to track[i + 1]
                out += GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            }
            return out + track.last()
        }

        fun length(track: List<GeoPoint>) = track.zipWithNext { a, b -> Geo.distance(a, b) }.sum()

        /** Whether two ways run along each other, whichever way round. Both as [spread] gives them. */
        fun same(a: List<GeoPoint>, b: List<GeoPoint>): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            val origin = a.first()
            val (x, y) = a.map { Geo.flat(it, origin) } to b.map { Geo.flat(it, origin) }
            fun off(p: List<Pair<Double, Double>>, q: List<Pair<Double, Double>>) = p.map { (u, v) -> q.minOf { (s, t) -> Math.hypot(u - s, v - t) } }
            val there = off(x, y)
            val back = off(y, x)
            return there.average() <= NEAR && back.average() <= NEAR && there.max() <= NEAR * 4 && back.max() <= NEAR * 4
        }

        fun alike(one: Double, other: Double) = max(one, other) <= min(one, other) * LENGTHS + 60
    }
}

/** A spot with what is known about it. */
data class SpotInfo(val spot: Spot, val guess: Guess?, val label: SpotLabel?, val records: List<SessionRecord>, /** The likely kinds first. */ val options: List<PlaceKind> = emptyList()) {
    val center: GeoPoint get() = spot.center
    /** The person's own name for it, or what it is called on the map if that is fairly sure. */
    val name: String? get() = spot.name ?: guess?.name?.takeIf { guess.sure >= 0.7f }
    val kind: PlaceKind? get() = guess?.kind

    /** Only what happened in [chosen] sessions; what it is stays the same. Null if nothing did. */
    fun only(chosen: (SessionRecord) -> Boolean): SpotInfo? {
        val mine = records.filter(chosen)
        return if (mine.size == records.size) this else if (mine.isEmpty()) null else copy(records = mine, spot = Spot.of(spot.name, center, mine))
    }

    /** Worth asking about: used more than once, and not sure yet. */
    val open: Boolean get() = guess?.why != Guess.Why.SAID && records.size >= 2 && (guess?.sure ?: 0f) < 0.9f
}

/** Which kind of place and what setting one session had. */
data class Where(val kind: PlaceKind?, val setting: Setting, val spot: SpotInfo?)

/** All sessions, sorted by where they were: labels for spots and ways, and the statistics. Any thread. */
class WhereBook(
    val records: List<SessionRecord>,
    places: List<PlaceMode>,
    spotLabels: List<SpotLabel> = emptyList(),
    private val wayLabels: List<WayLabel> = emptyList(),
    /** What the map shows at a spot, if it was asked. */
    look: (GeoPoint) -> Around? = { null },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    val spots: List<SpotInfo>
    val learner: PlaceLearner
    private val at: Map<String, SpotInfo>

    init {
        val groups = Spot.group(records, places, spotLabels)
        fun own(g: Spot.Group): PlaceKind? = g.label?.place ?: g.place?.let(::kind)
        learner = PlaceLearner(spotLabels, groups.mapNotNull { g -> own(g)?.let { it to g.records } }, zone)
        val home = groups.any { own(it) == PlaceKind.HOME } || places.any { it.id == "home" && it.spot != null }
        val work = groups.any { own(it) == PlaceKind.WORK } || places.any { it.id == "work" && it.spot != null }
        val main = groups.filter { own(it) == null }.maxByOrNull { it.records.size }
        spots = groups.map { g ->
            val said = own(g)
            val (guess, options) = if (said != null) Guess(said, null, 1f, Guess.Why.SAID) to emptyList() else learner.guess(g.records, look(g.center), g === main, home, work)
            SpotInfo(g.spot(), guess, g.label, g.records, options)
        }.sortedByDescending { it.spot.sessions }
        at = spots.flatMap { s -> s.records.map { it.id to s } }.toMap()
    }

    private val byName = places.associateBy { it.name }

    /** What the person's own place is, where its name or id says so. */
    private fun kind(p: PlaceMode): PlaceKind? = when (p.id) {
        "home" -> PlaceKind.HOME
        "work" -> PlaceKind.WORK
        else -> PlaceKind.entries.firstOrNull { it != PlaceKind.OTHER && it.label.equals(p.name, true) }
    }

    fun of(r: SessionRecord): Where {
        val spot = at[r.id]
        // Without a location there is still the place the person had chosen.
        val mode = byName[r.place]
        val kind = spot?.kind ?: if (spot == null) mode?.let(::kind) else null
        val setting = when {
            r.meters >= MOVED && r.meters / r.totalSeconds.coerceAtLeast(1).toFloat() > 0.35f -> Setting.MOVING
            spot?.label?.inside != null -> if (spot.label.inside) Setting.INDOORS else Setting.OUTDOORS
            kind?.indoors == false -> Setting.OUTDOORS
            r.inside != null -> if (r.inside) Setting.INDOORS else Setting.OUTDOORS
            kind?.indoors == true -> Setting.INDOORS
            mode?.id == "outdoors" -> Setting.OUTDOORS
            mode?.id == "travel" -> Setting.MOVING
            else -> Setting.UNKNOWN
        }
        return Where(kind, setting, spot)
    }

    /** The ways taken, those taken most often first. */
    val ways: List<Way> by lazy {
        class Trail(val label: WayLabel?, val track: List<GeoPoint>, val shape: List<GeoPoint>, val length: Double, val records: MutableList<SessionRecord> = mutableListOf())
        fun trail(track: List<GeoPoint>, label: WayLabel?) = Trail(label, track, Way.spread(track), Way.length(track))
        val known = wayLabels.map { trail(Geo.decode(it.track), it) }.toMutableList()
        for (r in records) {
            if (r.meters < MOVED) continue
            val new = trail(Geo.decode(r.track).takeIf { it.size > 1 } ?: continue, null)
            val group = known.firstOrNull { k -> Way.alike(k.length, new.length) && Geo.distance(k.shape[k.shape.size / 2], new.shape[new.shape.size / 2]) < k.length + 500 && Way.same(k.shape, new.shape) } ?: new.also { known += it }
            group.records += r
        }
        known.filter { it.records.isNotEmpty() }.map { t ->
            val (a, b) = t.track.first() to t.track.last()
            val speed = t.records.map(::speed).sorted()[t.records.size / 2]
            Way(
                t.label, t.records, t.track, near(a), near(b),
                round = Geo.distance(a, b) <= max(120.0, t.length * 0.15), move = t.label?.how ?: Move.of(speed, wayLabels), speed = speed,
            )
        }.sortedWith(compareByDescending<Way> { it.times }.thenByDescending { w -> w.records.maxOf { it.startedAt } })
    }

    private fun near(p: GeoPoint): SpotInfo? = spots.filter { it.name != null || it.kind != null }.map { it to Geo.distance(it.center, p) }.filter { it.second <= 250 }.minByOrNull { it.second }?.first

    /** Those that [chosen] sessions belong to. */
    fun spots(chosen: (SessionRecord) -> Boolean): List<SpotInfo> = spots.mapNotNull { it.only(chosen) }.sortedByDescending { it.records.size }

    fun ways(chosen: (SessionRecord) -> Boolean): List<Way> =
        ways.mapNotNull { w -> w.records.filter(chosen).takeIf { it.isNotEmpty() }?.let { w.copy(records = it) } }.sortedByDescending { it.times }

    fun way(r: SessionRecord): Way? = if (r.meters < MOVED) null else ways.firstOrNull { w -> w.records.any { it.id == r.id } }

    /** What to ask about, most used first. */
    val questions: List<SpotInfo> get() = spots.filter { it.open }

    /** In numbers, for the [chosen] sessions. What a place is comes from all of them. */
    fun stats(chosen: (SessionRecord) -> Boolean = { true }): WhereStats = WhereStats.of(this, zone, chosen)

    companion object {
        const val MOVED = 100

        /** While moving where that is known; standing still would make a run look like a walk. */
        fun speed(r: SessionRecord): Float = r.meters * 3.6f / (if (r.moving >= 30) r.moving else r.totalSeconds).coerceAtLeast(1)
    }
}

/** Sessions with something in common, in numbers. */
data class PlaceStat(val kind: PlaceKind, val records: List<SessionRecord>, val zone: ZoneId) {
    val sessions: Int get() = records.size
    val minutes: Float = records.sumOf { it.activeSeconds } / 60f
    val feeling: Float? = records.filter { it.feeling > 0 }.takeIf { it.isNotEmpty() }?.map { it.feeling }?.average()?.toFloat()
    val rated: Int = records.count { it.feeling > 0 }

    /** Weighted by how long each played. */
    val level: Float? = records.filter { !it.byHand && it.averageLevel > 0 }.let { m -> m.sumOf { it.activeSeconds }.takeIf { it > 0 }?.let { all -> (m.sumOf { it.averageLevel.toDouble() * it.activeSeconds } / all).toFloat() } }

    /** What plays there most. */
    val title: String? = records.filter { it.title.isNotBlank() }.groupingBy { it.title }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key

    /** When, if most of it falls into one part of the day. */
    val part: DayPart? = records.groupingBy { DayPart.of(Instant.ofEpochMilli(it.startedAt).atZone(zone).hour) }.eachCount().maxByOrNull { it.value }?.takeIf { it.value * 2 >= records.size && records.size >= 2 }?.key
}

data class MoveStat(val move: Move, val ways: Int, val metres: Int, val minutes: Float, val speed: Float)

/** Where, how and what, in numbers. */
data class WhereStats(
    /** Minutes in each setting, in a fixed order; those never seen are left out. */
    val settings: List<Pair<Setting, Float>>,
    /** Minutes by setting (indoors, outdoors, on the way) for each part of the day. */
    val parts: List<Pair<DayPart, List<Float>>>,
    val kinds: List<PlaceStat>,
    val moves: List<MoveStat>,
    val spots: Int,
    val feltBest: PlaceStat?,
    val strongest: PlaceStat?,
    val gentlest: PlaceStat?,
    /** Indoors against outdoors, for those with a feeling noted. */
    val inside: Float?,
    val outside: Float?,
) {
    /** Share of what is known. */
    fun share(setting: Setting): Float {
        val known = settings.filter { it.first != Setting.UNKNOWN }.sumOf { it.second.toDouble() }.toFloat()
        return if (known <= 0) 0f else (settings.firstOrNull { it.first == setting }?.second ?: 0f) / known
    }

    val known: Boolean get() = settings.any { it.first != Setting.UNKNOWN }

    companion object {
        /** So many sessions with a feeling before anything is said about it. */
        private const val ENOUGH = 3

        fun of(book: WhereBook, zone: ZoneId, chosen: (SessionRecord) -> Boolean): WhereStats {
            val where = book.records.filter(chosen).map { it to book.of(it) }
            fun minutes(list: List<SessionRecord>) = list.sumOf { it.activeSeconds } / 60f
            val settings = Setting.entries.map { s -> s to minutes(where.filter { it.second.setting == s }.map { it.first }) }.filter { it.second > 0 }
            val kinds = where.mapNotNull { (r, w) -> w.kind?.let { it to r } }.groupBy({ it.first }, { it.second }).map { (k, r) -> PlaceStat(k, r, zone) }.sortedByDescending { it.minutes }
            val byPart = where.groupBy { (r, _) -> DayPart.of(Instant.ofEpochMilli(r.startedAt).atZone(zone).hour) }
            val measured = kinds.filter { it.sessions >= ENOUGH && it.level != null }
            fun felt(s: Setting) = where.filter { it.second.setting == s && it.first.feeling > 0 }.map { it.first.feeling }.takeIf { it.size >= ENOUGH }?.average()?.toFloat()
            return WhereStats(
                settings = settings,
                parts = DayPart.entries.map { p -> p to Setting.entries.take(3).map { s -> minutes(byPart[p].orEmpty().filter { it.second.setting == s }.map { it.first }) } },
                kinds = kinds,
                moves = book.ways(chosen).groupBy { it.move }.map { (m, w) ->
                    val all = w.flatMap { it.records }
                    MoveStat(m, all.size, all.sumOf { it.meters }, minutes(all), all.map(WhereBook::speed).sorted()[all.size / 2])
                }.sortedBy { it.move.ordinal },
                spots = book.spots(chosen).size,
                feltBest = kinds.filter { it.rated >= ENOUGH }.takeIf { it.size >= 2 }?.maxByOrNull { it.feeling!! },
                strongest = measured.takeIf { it.size >= 2 }?.maxByOrNull { it.level!! },
                gentlest = measured.takeIf { it.size >= 2 }?.minByOrNull { it.level!! },
                inside = felt(Setting.INDOORS), outside = felt(Setting.OUTDOORS),
            )
        }
    }
}
