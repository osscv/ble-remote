package com.osscv.bleremote.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import com.osscv.bleremote.core.MapTile
import com.osscv.bleremote.core.TileCache
import com.osscv.bleremote.data.UserStore
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The street pictures for a map that is on the screen. Only those in view are ever asked for,
 * a few at a time, and [close] ends it. Main thread, except where noted.
 */
class StreetTiles(context: Context, val source: String) {
    private val cache = TileCache(UserStore.mapFolder(context), source, agent(context))
    private val memory = object : LruCache<MapTile, Bitmap>(24_000_000) {
        override fun sizeOf(key: MapTile, value: Bitmap) = value.byteCount
    }
    private var pool: ExecutorService = Executors.newFixedThreadPool(THREADS) { Thread(it, "map").apply { isDaemon = true } }
    private val lock = Any()
    private val waiting = ArrayDeque<MapTile>()
    private val busy = mutableSetOf<MapTile>()
    private val again = mutableMapOf<MapTile, Long>()
    private var workers = 0
    private var closed = false

    /** Called on a worker thread when a picture arrived or could not be had. */
    @Volatile
    var onChange: () -> Unit = {}

    /** The last picture asked for could not be loaded. */
    @Volatile
    var trouble = false
        private set

    init {
        pool.execute { runCatching { cache.tidy() } }
    }

    operator fun get(tile: MapTile): Bitmap? = memory[tile]

    /** [tiles] are in view now, the most important first. What was waiting before and is out of view is dropped. */
    fun want(tiles: List<MapTile>) = synchronized(lock) {
        if (closed) return@synchronized
        val now = SystemClock.elapsedRealtime()
        waiting.clear()
        tiles.filterTo(waiting) { memory[it] == null && it !in busy && (again[it] ?: 0) <= now }
        while (workers < minOf(THREADS, waiting.size)) {
            workers++
            pool.execute(::work)
        }
    }

    private fun work() {
        while (true) {
            val tile = synchronized(lock) {
                val next = if (closed) null else waiting.removeFirstOrNull()
                if (next == null) workers-- else busy += next
                next
            } ?: return
            val ok = load(tile)
            synchronized(lock) {
                busy -= tile
                if (ok) again -= tile else again[tile] = SystemClock.elapsedRealtime() + RETRY_MS
            }
            trouble = !ok
            if (!closed) onChange()
        }
    }

    private fun load(tile: MapTile): Boolean {
        cache.kept(tile)?.let { show(tile, it) }
        if (memory[tile] != null && cache.isFresh(tile)) return true
        return try {
            val new = cache.load(tile)
            new == null || show(tile, new)
        } catch (_: IOException) {
            // An older picture is better than none.
            memory[tile] != null
        }
    }

    private fun show(tile: MapTile, bytes: ByteArray): Boolean {
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        memory.put(tile, picture)
        return true
    }

    fun close() {
        synchronized(lock) {
            closed = true
            waiting.clear()
        }
        onChange = {}
        pool.shutdownNow()
    }

    companion object {
        /** Names the app to map servers, as they ask for, and nothing about the person. */
        fun agent(context: Context) = "BLE-Remote/${version(context)} (Android)"

        private fun version(context: Context) = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "1"

        const val RETRY_MS = 20_000L
        private const val THREADS = 4
    }
}
