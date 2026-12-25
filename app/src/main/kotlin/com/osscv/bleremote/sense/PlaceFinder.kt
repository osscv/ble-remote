package com.osscv.bleremote.sense

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import com.osscv.bleremote.core.Around
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.MapTile
import com.osscv.bleremote.core.PlaceMap
import com.osscv.bleremote.core.TileCache
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.ui.StreetTiles
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Finds out what sort of place a spot is. The map data of the area around it, about 2 km wide, is loaded
 * and kept for a while; which point in it is looked at stays on this phone. Call it on the main thread;
 * answers come there too, the work is done on another one.
 */
class PlaceFinder private constructor(private val context: Context) {
    private val prefs = Prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor { Thread(it, "places").apply { isDaemon = true } }

    /** Used on the worker thread only. */
    private val maps = LruCache<String, PlaceMap>(4)
    private val failed = mutableMapOf<String, Long>()

    private val known = mutableMapOf<GeoPoint, Around>()
    private val asked = mutableSetOf<GeoPoint>()
    private var source = ""

    /** The person can switch it off on its own, or together with the street map. */
    val on: Boolean get() = prefs.streets && prefs.placeKinds

    /** What was found out about [spot] since the app started. */
    fun known(spot: GeoPoint): Around? = if (on) known[spot] else null

    /** For the exact position [p] of a session. Null when it cannot be found out. */
    fun look(p: GeoPoint, then: (Around?) -> Unit) {
        if (!on) return then(null)
        val from = prefs.placeServer
        pool.execute {
            val found = map(from, PlaceMap.tile(p))?.around(p, exact = true)
            main.post { then(found) }
        }
    }

    /** For rounded [spots], the most used first. [then] runs when there is something new to show. */
    fun lookAll(spots: List<GeoPoint>, then: () -> Unit) {
        if (!on) return
        val from = prefs.placeServer
        if (from != source) {
            source = from
            known.clear()
            asked.clear()
        }
        val new = spots.filter { it !in known && it !in asked }.groupBy(PlaceMap::tile).entries.take(MOST_AREAS)
        if (new.isEmpty()) return
        asked += new.flatMap { it.value }
        pool.execute {
            val found = mutableMapOf<GeoPoint, Around>()
            val missed = mutableListOf<GeoPoint>()
            for ((tile, points) in new) map(from, tile)?.let { m -> points.associateWithTo(found) { m.around(it, exact = false) } } ?: run { missed += points }
            main.post {
                asked -= missed.toSet()
                if (from != source) return@post
                known += found
                if (found.isNotEmpty()) then()
            }
        }
    }

    /** When the person deletes their locations, nothing of them stays in memory either. */
    fun forget() {
        main.post {
            known.clear()
            asked.clear()
        }
        pool.execute { maps.evictAll() }
    }

    private fun map(source: String, tile: MapTile): PlaceMap? {
        val key = "$source $tile"
        maps[key]?.let { return it }
        val cache = TileCache(
            UserStore.mapFolder(context), source, StreetTiles.agent(context),
            accept = "application/vnd.mapbox-vector-tile, */*", largest = 8_000_000, atLeast = 2 * TileCache.WEEK,
        )
        var bytes = cache.kept(tile)
        if ((bytes == null || !cache.isFresh(tile)) && (failed[key] ?: 0) <= SystemClock.elapsedRealtime()) {
            try {
                cache.load(tile)?.let { bytes = it }
            } catch (_: IOException) {
                failed[key] = SystemClock.elapsedRealtime() + RETRY_MS
            }
        }
        return bytes?.let { runCatching { PlaceMap.read(tile, it) }.getOrNull() }?.also { maps.put(key, it) }
    }

    companion object {
        /** So many areas for one look at the map; the rest follows the next time. */
        private const val MOST_AREAS = 12
        private const val RETRY_MS = 300_000L

        // Holds the application context only.
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: PlaceFinder? = null

        fun get(context: Context): PlaceFinder = instance ?: synchronized(this) { instance ?: PlaceFinder(context.applicationContext).also { instance = it } }
    }
}
