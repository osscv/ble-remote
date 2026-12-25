package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the person is, with what fits there. Picked by the person, or by its [spot] if they gave it one. */
@Serializable
data class PlaceMode(
    val id: String,
    val name: String,
    /** Nothing the app plays goes above this level while the place is on. */
    val maxLevel: Int = Command.MODE_COUNT,
    /** Every session ends after this many minutes; 0 = as set in Settings. */
    val stopAfterMinutes: Int = 0,
    /** Others may be around: the app does not speak, buzz or ask for sounds. */
    val quiet: Boolean = false,
    val builtIn: Boolean = false,
    val changedAt: Long = 0,
    /** Where it is, if the person set that. */
    val spot: GeoPoint? = null,
    /** How far around [spot] still counts, in metres. */
    val radius: Int = 200,
) {
    /** Minutes until a session ends, with the general setting [usual]: the shorter one counts. 0 = no limit. */
    fun limit(usual: Int): Int = listOf(usual, stopAfterMinutes).filter { it > 0 }.minOrNull() ?: 0

    fun tidy() = copy(
        name = name.filterNot { it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { tr("Place") },
        maxLevel = maxLevel.coerceIn(1, Command.MODE_COUNT),
        stopAfterMinutes = stopAfterMinutes.coerceIn(0, RunPlan.MAX_MINUTES),
        radius = radius.coerceIn(50, 5_000),
    )

    companion object {
        const val MAX_NAME = 20
        val HOME = PlaceMode("home", "Home", builtIn = true)
        val BUILT_IN = listOf(
            HOME,
            PlaceMode("work", "Work", maxLevel = 3, stopAfterMinutes = 15, quiet = true, builtIn = true),
            PlaceMode("notalone", "Not alone", maxLevel = 5, quiet = true, builtIn = true),
            PlaceMode("outdoors", "Outdoors", maxLevel = 4, stopAfterMinutes = 30, quiet = true, builtIn = true),
            PlaceMode("travel", "Travelling", maxLevel = 3, stopAfterMinutes = 30, quiet = true, builtIn = true),
        )
    }
}

object Places {
    /** The place the person is at, going by where they set them; the closest one counts. */
    fun at(places: List<PlaceMode>, here: GeoPoint): PlaceMode? = places
        .mapNotNull { p -> p.spot?.let { p to Geo.distance(it, here) } }
        .filter { (p, d) -> d <= p.radius }
        .minByOrNull { it.second }?.first

    private const val MAX = 20
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(places: List<PlaceMode>): String = json.encodeToString(places)

    /** The saved places; built-in ones keep the person's changes and never go missing. */
    fun decode(text: String?): List<PlaceMode> {
        val saved = text?.let { runCatching { json.decodeFromString<List<PlaceMode>>(it) }.getOrNull() }.orEmpty().map { it.tidy() }
        val builtIn = PlaceMode.BUILT_IN.map { b -> (saved.firstOrNull { it.id == b.id }?.copy(builtIn = true) ?: b).let { it.copy(name = Lang.local(it.name)) } }
        return (builtIn + saved.filter { s -> builtIn.none { it.id == s.id } }.map { it.copy(builtIn = false) }).distinctBy { it.id }.take(MAX)
    }
}
