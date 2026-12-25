package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
data class GeoPoint(val lat: Double, val lon: Double) {
    /** Less exact on purpose: 3 decimals are about 100 m, 4 about 10 m. */
    fun rounded(decimals: Int): GeoPoint = 10.0.pow(decimals).let { GeoPoint(round(lat * it) / it, round(lon * it) / it) }

    val valid: Boolean get() = lat in -90.0..90.0 && lon in -180.0..180.0
}

/** The little geography the map needs, worked out on the phone. */
object Geo {
    private const val EARTH = 6_371_000.0

    /** Metres between two points. */
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
        return 2 * EARTH * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Metres east and north of [origin]; good enough within a city. */
    fun flat(p: GeoPoint, origin: GeoPoint): Pair<Double, Double> =
        Math.toRadians(p.lon - origin.lon) * cos(Math.toRadians(origin.lat)) * EARTH to Math.toRadians(p.lat - origin.lat) * EARTH

    /** Leaves out points that change the line by less than [metres]. */
    fun simplify(track: List<GeoPoint>, metres: Double = 8.0): List<GeoPoint> {
        if (track.size < 3) return track
        val xy = track.map { flat(it, track.first()) }
        val keep = BooleanArray(track.size)
        keep[0] = true
        keep[track.lastIndex] = true
        val todo = ArrayDeque(listOf(0 to track.lastIndex))
        while (todo.isNotEmpty()) {
            val (a, b) = todo.removeLast()
            val far = (a + 1 until b).maxByOrNull { off(xy[it], xy[a], xy[b]) } ?: continue
            if (off(xy[far], xy[a], xy[b]) > metres) {
                keep[far] = true
                todo += a to far
                todo += far to b
            }
        }
        return track.filterIndexed { i, _ -> keep[i] }
    }

    private fun off(p: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else (((p.first - a.first) * dx + (p.second - a.second) * dy) / len).coerceIn(0.0, 1.0)
        return hypot(p.first - a.first - t * dx, p.second - a.second - t * dy)
    }

    /** A short text for a track: differences in ten-thousandths of a degree. */
    fun encode(track: List<GeoPoint>): String {
        var lat = 0
        var lon = 0
        return track.joinToString(";") { p ->
            val a = (p.lat * 10_000).roundToInt()
            val b = (p.lon * 10_000).roundToInt()
            "${a - lat},${b - lon}".also { lat = a; lon = b }
        }
    }

    fun decode(text: String): List<GeoPoint> {
        if (text.isBlank()) return emptyList()
        var lat = 0
        var lon = 0
        return text.split(';').mapNotNull { part ->
            val (a, b) = part.split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return emptyList()
            lat += a
            lon += b
            GeoPoint(lat / 10_000.0, lon / 10_000.0).takeIf { it.valid }
        }
    }

    fun metres(value: Int): String = if (value < 1_000) "$value m" else String.format(java.util.Locale.ROOT, "%.1f km", value / 1_000.0)
}

/** Adds up a walk from location fixes, ignoring bad ones and the jitter of standing still. */
class WalkMeter {
    private val points = mutableListOf<GeoPoint>()
    private var lastMs = 0L
    private var total = 0.0
    private var movingMs = 0L

    val metres: Int get() = total.roundToInt()

    /** How long the person was on the move, without the stops. */
    val seconds: Int get() = (movingMs / 1_000).toInt()
    val first: GeoPoint? get() = points.firstOrNull()
    val track: List<GeoPoint> get() = points.toList()

    fun feed(p: GeoPoint, accuracy: Float, nowMs: Long) {
        if (accuracy > 40 || !p.valid) return
        val last = points.lastOrNull()
        if (last == null) {
            points += p
            lastMs = nowMs
            return
        }
        val d = Geo.distance(last, p)
        if (d < max(10.0, accuracy.toDouble())) return
        // Faster than 40 m/s is a wrong fix, not a walk.
        if (d / ((nowMs - lastMs).coerceAtLeast(1) / 1_000.0) > 40) return
        total += d
        // A longer gap was a stop; only as long as the stretch takes at a walk counts.
        movingMs += minOf(nowMs - lastMs, (d / SLOWEST * 1_000).toLong())
        points += p
        lastMs = nowMs
        if (points.size > 2_000) Geo.simplify(points, 15.0).let { points.clear(); points += it }
    }

    private companion object {
        /** Metres in a second, at a stroll. */
        const val SLOWEST = 0.8
    }
}

/** Sessions that happened around the same spot. */
data class Spot(val name: String?, val center: GeoPoint, val sessions: Int, val minutes: Float, val feeling: Float?, val meters: Int) {

    /** The sessions of one spot, and the person's own place or label it belongs to. */
    class Group(val center: GeoPoint, val place: PlaceMode?, val label: SpotLabel?, val records: MutableList<SessionRecord> = mutableListOf()) {
        fun spot(): Spot = of(label?.name?.ifBlank { null } ?: place?.name, center, records)
    }

    companion object {
        /** Spots are kept to about 100 m, so two sessions at the same place can be this far apart. */
        const val SAME = 150.0

        /** By what the person said first, then by their own places; the rest is grouped by nearness. */
        fun group(records: List<SessionRecord>, places: List<PlaceMode>, labels: List<SpotLabel> = emptyList()): List<Group> {
            val groups = mutableListOf<Group>()
            // Spots are rounded, so many sessions share exactly one.
            val found = HashMap<GeoPoint, Group>()
            for (r in records) {
                val p = r.spot ?: continue
                found[p]?.let { it.records += r } ?: run { found[p] = find(p, groups, places, labels).also { it.records += r } }
            }
            return groups
        }

        private fun find(p: GeoPoint, groups: MutableList<Group>, places: List<PlaceMode>, labels: List<SpotLabel>): Group {
            val label = labels.map { it to Geo.distance(it.spot, p) }.filter { it.second <= SAME }.minByOrNull { it.second }?.first
            val place = if (label == null) Places.at(places, p) else null
            return when {
                label != null -> groups.firstOrNull { it.label == label } ?: Group(label.spot, null, label).also { groups += it }
                place != null -> groups.firstOrNull { it.place == place } ?: Group(place.spot!!, place, null).also { groups += it }
                else -> groups.filter { it.label == null && it.place == null }.minByOrNull { Geo.distance(it.center, p) }?.takeIf { Geo.distance(it.center, p) <= SAME } ?: Group(p, null, null).also { groups += it }
            }
        }

        fun of(name: String?, center: GeoPoint, records: List<SessionRecord>): Spot {
            val rated = records.filter { it.feeling > 0 }
            return Spot(name, center, records.size, records.sumOf { it.activeSeconds } / 60f, rated.takeIf { it.isNotEmpty() }?.map { it.feeling }?.average()?.toFloat(), records.sumOf { it.meters })
        }

        fun of(records: List<SessionRecord>, places: List<PlaceMode>): List<Spot> = group(records, places).map { it.spot() }.sortedByDescending { it.sessions }
    }
}
