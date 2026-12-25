package com.osscv.bleremote.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/** What sort of place a spot is. [indoors] is what is usual there; null when it can be either. */
enum class PlaceKind(val labelEn: String, val indoors: Boolean?) {
    HOME("Home", true),
    FRIENDS("At a friend's", true),
    WORK("Work", true),
    HOTEL("Hotel", true),
    MALL("Mall", true),
    SHOP("Shop", true),
    RESTAURANT("Restaurant", true),
    CAFE("Café", true),
    BAR("Bar or club", true),
    CULTURE("Cinema or culture", true),
    SPORT("Sport", null),
    SCHOOL("School or university", true),
    HEALTH("Doctor or hospital", true),
    STATION("Station or airport", null),
    PARK("Park", false),
    NATURE("Nature", false),
    OTHER("Somewhere else", null),
    ;

    val label: String get() = tr(labelEn)

    /** How it is saved. */
    val key get() = name.lowercase()

    companion object {
        fun of(key: String?): PlaceKind? = entries.firstOrNull { it.key == key }

        /** What OpenStreetMap's tags mean here; null for benches, bins and everything else nobody goes to. */
        fun of(tags: Map<String, String>): PlaceKind? {
            tags["shop"]?.let { return if (it == "mall" || it == "department_store") MALL else if (it == "vacant") null else SHOP }
            when (tags["amenity"]) {
                "restaurant", "fast_food", "food_court", "biergarten" -> return RESTAURANT
                "cafe", "ice_cream" -> return CAFE
                "bar", "pub", "nightclub", "casino", "hookah_lounge" -> return BAR
                "cinema", "theatre", "arts_centre", "library", "place_of_worship", "community_centre", "events_venue", "conference_centre", "exhibition_centre", "planetarium", "concert_hall", "music_venue", "social_centre" -> return CULTURE
                "school", "college", "university", "kindergarten", "language_school", "music_school", "driving_school", "research_institute" -> return SCHOOL
                "hospital", "clinic", "doctors", "dentist", "pharmacy", "veterinary" -> return HEALTH
                "bus_station", "ferry_terminal" -> return STATION
                "marketplace" -> return SHOP
                "coworking_space", "townhall", "courthouse" -> return WORK
            }
            when (tags["leisure"]) {
                "park", "garden", "playground", "dog_park" -> return PARK
                "nature_reserve", "beach_resort", "bird_hide" -> return NATURE
                "sports_centre", "fitness_centre", "stadium", "pitch", "swimming_pool", "water_park", "ice_rink", "bowling_alley", "track", "golf_course", "sauna", "dance", "horse_riding", "fitness_station" -> return SPORT
                "amusement_arcade", "adult_gaming_centre", "escape_game" -> return CULTURE
            }
            when (tags["tourism"]) {
                "hotel", "hostel", "motel", "guest_house", "apartment", "chalet", "camp_site", "caravan_site", "alpine_hut" -> return HOTEL
                "museum", "gallery", "theme_park", "zoo", "aquarium" -> return CULTURE
                "viewpoint", "picnic_site" -> return NATURE
            }
            if (tags.containsKey("office")) return WORK
            return null
        }

        /** Whole areas, as the "sites" and "land" of the map name them. */
        fun ofArea(kind: String?): PlaceKind? = when (kind) {
            "school", "university", "college", "kindergarten" -> SCHOOL
            "hospital" -> HEALTH
            "sports_centre", "sports_center", "stadium", "golf_course", "pitch", "swimming_pool" -> SPORT
            "park", "garden", "village_green", "recreation_ground", "playground", "miniature_golf" -> PARK
            "forest", "wood", "heath", "scrub", "grassland", "meadow", "beach", "sand", "wetland", "bog", "marsh", "swamp", "string_bog", "wet_meadow", "farmland", "vineyard", "orchard", "bare_rock", "scree", "shingle" -> NATURE
            else -> null
        }

        fun ofStop(kind: String?): PlaceKind? = if (kind in setOf("station", "halt", "aerodrome", "bus_station", "ferry_terminal")) STATION else null
    }
}

/**
 * What the map knows about one point: how likely each sort of place is (together at most 1; the
 * rest is "nothing special here"), what the closest of each is called, and whether the point is in a building.
 */
data class Around(val odds: Map<PlaceKind, Float>, val names: Map<PlaceKind, String> = emptyMap(), val inside: Boolean? = null) {

    /** The one that stands out, if any does. */
    val best: PlaceKind? get() = odds.maxByOrNull { it.value }?.takeIf { it.value >= CLEAR }?.key

    companion object {
        val NOTHING = Around(emptyMap())
        const val CLEAR = 0.45f
    }
}

/** One loaded piece of map data (about 2 km wide), asked on the phone what is around a point. */
class PlaceMap private constructor(private val tile: MapTile, private val data: VectorTile) {

    private class Hit(val kind: PlaceKind, val name: String?, val x: Int, val y: Int)

    private val points: List<Hit> = listOf("pois", "public_transport").flatMap { layer ->
        data.layers[layer]?.things.orEmpty().mapNotNull { t ->
            val kind = (if (layer == "pois") PlaceKind.of(t.tags) else PlaceKind.ofStop(t.tags["kind"])) ?: return@mapNotNull null
            val at = t.parts.firstOrNull()?.takeIf { it.size >= 2 } ?: return@mapNotNull null
            Hit(kind, t.tags["name"], at[0], at[1])
        }
    }

    /** [exact] is false for a spot that was rounded to about 100 m, so what is a bit farther away counts too. */
    fun around(p: GeoPoint, exact: Boolean): Around {
        val extent = data.layers.values.firstOrNull()?.extent ?: return Around.NOTHING
        val count = 1 shl tile.z
        val x = (Mercator.x(p.lon) * count - tile.x) * extent
        val y = (Mercator.y(p.lat) * count - tile.y) * extent
        val metre = extent * count / (EQUATOR * cos(p.lat * PI / 180))

        val weight = mutableMapOf<PlaceKind, Double>()
        val names = mutableMapOf<PlaceKind, Pair<Double, String>>()
        fun add(kind: PlaceKind, w: Double, name: String? = null) {
            if (w < 0.02) return
            weight.merge(kind, w, Double::plus)
            if (!name.isNullOrBlank() && w > (names[kind]?.first ?: 0.0)) names[kind] = w to name.take(PlaceKinds.MAX_NAME)
        }

        val buildings = data.layers["buildings"]?.things.orEmpty()
        val built = buildings.any { it.holds(x, y) }
        // On the edge of a building nobody can tell, a position is not that exact.
        val inside = when {
            !exact || buildings.isEmpty() -> null
            built -> true
            buildings.minOf { it.distance(x, y) } > EDGE * metre -> false
            else -> null
        }

        val shops = points.count { it.kind == PlaceKind.SHOP && Math.hypot(it.x - x, it.y - y) < 80 * metre }
        for (h in points) {
            val d = Math.hypot(h.x - x, h.y - y) / metre
            // Large places are only a point in the middle here, so they reach farther.
            val reach = when (h.kind) {
                PlaceKind.MALL -> if (shops >= 4 || built) 90.0 else 45.0
                PlaceKind.STATION, PlaceKind.HOTEL, PlaceKind.CULTURE -> 45.0
                PlaceKind.PARK, PlaceKind.NATURE, PlaceKind.SPORT, PlaceKind.SCHOOL -> 40.0
                PlaceKind.WORK -> 18.0
                else -> 22.0
            } * if (exact) 1.0 else 1.7
            if (d > reach * 3) continue
            val much = when (h.kind) { PlaceKind.MALL -> 2.2; PlaceKind.WORK -> 0.35; PlaceKind.PARK -> 0.5; else -> 1.0 }
            add(h.kind, much * exp(-(d / reach) * (d / reach)), h.name)
        }
        for ((layer, much) in listOf("sites" to 1.2, "land" to 0.9)) for (t in data.layers[layer]?.things.orEmpty()) {
            val kind = PlaceKind.ofArea(t.tags["kind"]) ?: continue
            // A building in a park is hardly the park.
            val w = if (inside == true && kind.indoors == false) much * 0.25 else much
            if (t.holds(x, y)) add(kind, w, t.tags["name"])
        }
        // The shops in a mall are the mall.
        val single = weight[PlaceKind.SHOP]
        if (shops >= 4 && single != null && weight.containsKey(PlaceKind.MALL) && built) {
            weight.merge(PlaceKind.MALL, single * 0.8, Double::plus)
            weight[PlaceKind.SHOP] = single * 0.2
        }
        val all = weight.values.sum() + NOTHING
        // Many small things close by say less than one, so none of them is certain.
        return Around(weight.mapValues { (it.value / all).toFloat() }, names.mapValues { it.value.second }, inside)
    }

    companion object {
        /** The closest level the data comes in: about 2 km in Europe. */
        const val LEVEL = 14
        private const val EQUATOR = 40_075_016.686
        private const val EDGE = 15.0

        /** Counts as "nothing special", so that a single thing far away is never a sure answer. */
        private const val NOTHING = 0.35
        private val LAYERS = setOf("pois", "public_transport", "sites", "land", "buildings")

        fun tile(p: GeoPoint): MapTile {
            val count = 1 shl LEVEL
            return MapTile(LEVEL, (Mercator.x(p.lon) * count).toInt().coerceIn(0, count - 1), (Mercator.y(p.lat) * count).toInt().coerceIn(0, count - 1))
        }

        fun read(tile: MapTile, bytes: ByteArray) = PlaceMap(tile, VectorTile.read(bytes, LAYERS))
    }
}

/** Limits and the server for map data. */
object PlaceKinds {
    const val MAX_NAME = 40

    /** OpenStreetMap's own data tiles. Any server with the same layers ("Shortbread") works. */
    const val OPEN_STREET_MAP = "https://vector.openstreetmap.org/shortbread_v1/{z}/{x}/{y}.mvt"
}
