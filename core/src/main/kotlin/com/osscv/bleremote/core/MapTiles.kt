package com.osscv.bleremote.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** One square picture of the street map: zoom level, column and row. */
data class MapTile(val z: Int, val x: Int, val y: Int) {
    /** The square that covers this one, one level farther out. */
    val parent: MapTile? get() = if (z == 0) null else MapTile(z - 1, x / 2, y / 2)
}

/** Where a tile goes on the screen. */
data class PlacedTile(val tile: MapTile, val left: Float, val top: Float, val size: Float)

/** The projection all common street maps use. The world is 0..1 from west to east and from north to south. */
object Mercator {
    private const val MOST = 85.0511

    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double): Double = Math.toRadians(lat.coerceIn(-MOST, MOST)).let { (1 - ln(tan(it) + 1 / cos(it)) / PI) / 2 }
    fun point(x: Double, y: Double) = GeoPoint(Math.toDegrees(atan(sinh(PI * (1 - 2 * y)))), (x - floor(x)) * 360 - 180)
}

/** What part of the world a map of [width] x [height] pixels shows, and what is where on it. */
class MapCamera(val width: Float, val height: Float, private val density: Float) {
    private var cx = 0.5
    private var cy = 0.5

    /** As usual: the world is 256 dp wide at 0, and twice as wide with every step. */
    var zoom = 2.0
        private set

    private val world get() = TILE * density * 2.0.pow(zoom)
    val center: GeoPoint get() = Mercator.point(cx, cy)

    /** Shows all [points] with some space around them, but not closer than a few streets. [covered] pixels on the right hold something else. */
    fun fit(points: List<GeoPoint>, padding: Float = 0f, covered: Float = 0f, closest: Double = 15.0) {
        if (points.isEmpty()) return
        // Around the first point, so places on both sides of the date line stay next to each other.
        val origin = Mercator.x(points[0].lon)
        val xs = points.map { near(Mercator.x(it.lon), origin) }
        val ys = points.map { Mercator.y(it.lat) }
        cx = (xs.min() + xs.max()) / 2
        cy = (ys.min() + ys.max()) / 2
        val w = max(xs.max() - xs.min(), 1e-9)
        val h = max(ys.max() - ys.min(), 1e-9)
        val room = 1f * density
        val scale = minOf((width - covered - 2 * padding).coerceAtLeast(room) / w, (height - 2 * padding).coerceAtLeast(room) / h)
        zoom = log2(scale / (TILE * density)).coerceIn(FARTHEST, closest)
        cx += covered / 2 / world
        keep()
    }

    fun look(at: GeoPoint, zoom: Double) {
        cx = Mercator.x(at.lon)
        cy = Mercator.y(at.lat)
        this.zoom = zoom.coerceIn(FARTHEST, CLOSEST)
        keep()
    }

    fun place(p: GeoPoint): Pair<Float, Float> = left(Mercator.x(p.lon)) to top(Mercator.y(p.lat))

    /** Where [x] and [y] of the world are on the screen; for long ways, whose points are only worked out once. */
    fun left(x: Double) = (width / 2 + (near(x, cx) - cx) * world).toFloat()
    fun top(y: Double) = (height / 2 + (y - cy) * world).toFloat()

    /** So many pixels are [metres] at [at]. */
    fun pixels(metres: Double, at: GeoPoint = center) = (metres * world / (EQUATOR * cos(Math.toRadians(at.lat)))).toFloat()

    fun at(x: Float, y: Float): GeoPoint = Mercator.point(cx + (x - width / 2) / world, (cy + (y - height / 2) / world).coerceIn(0.0, 1.0))

    fun pan(dx: Float, dy: Float) {
        cx -= dx / world
        cy -= dy / world
        keep()
    }

    /** What is at [x], [y] stays there. */
    fun zoomBy(factor: Float, x: Float = width / 2, y: Float = height / 2) {
        val before = world
        zoom = (zoom + log2(factor.toDouble())).coerceIn(FARTHEST, CLOSEST)
        val change = 1 / before - 1 / world
        cx += (x - width / 2) * change
        cy += (y - height / 2) * change
        keep()
    }

    private fun keep() {
        cx -= floor(cx)
        // Never beyond the poles, where there is nothing.
        val half = (height / 2 / world).coerceAtMost(0.5)
        cy = cy.coerceIn(half, 1 - half)
    }

    /**
     * The tiles that cover the screen right now, those in the middle first. Their pictures are
     * 256 pixels wide, so a sharp screen uses a somewhat closer level: crisp, but still readable.
     */
    fun tiles(): List<PlacedTile> {
        val z = (zoom + log2(density.toDouble()) * SHARPER).roundToInt().coerceIn(0, MapSource.CLOSEST)
        val count = 1 shl z
        val size = world / count
        val left = width / 2 - cx * world
        val top = height / 2 - cy * world
        val columns = floor(-left / size).toInt()..floor((width - 1 - left) / size).toInt()
        val rows = floor(-top / size).toInt().coerceAtLeast(0)..floor((height - 1 - top) / size).toInt().coerceAtMost(count - 1)
        return rows.flatMap { y -> columns.map { x -> PlacedTile(MapTile(z, Math.floorMod(x, count), y), (left + x * size).toFloat(), (top + y * size).toFloat(), size.toFloat()) } }
            .sortedBy { t -> (t.left + t.size / 2 - width / 2).let { it * it } + (t.top + t.size / 2 - height / 2).let { it * it } }
    }

    /** A round length for the scale bar that is at most [most] wide: metres to pixels. */
    fun bar(most: Float): Pair<Int, Float> {
        val metres = STEPS.lastOrNull { pixels(it.toDouble()) <= most } ?: STEPS.first()
        return metres to pixels(metres.toDouble())
    }

    private fun near(x: Double, origin: Double) = x - (x - origin).roundToInt()

    companion object {
        const val FARTHEST = 1.0
        const val CLOSEST = 19.0
        private const val TILE = 256.0
        private const val SHARPER = 0.4
        private const val EQUATOR = 40_075_016.686
        private val STEPS = listOf(10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000, 100_000, 200_000, 500_000, 1_000_000, 2_000_000, 5_000_000)
    }
}

/** Where the street pictures come from: OpenStreetMap, or a server the person runs or chose. */
object MapSource {
    const val OPEN_STREET_MAP = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    const val COPYRIGHT = "https://www.openstreetmap.org/copyright"
    const val REPORT = "https://www.openstreetmap.org/fixthemap"

    /** The closest level OpenStreetMap draws. */
    const val CLOSEST = 19

    /** An address with places for the level, column and row; encrypted unless it is in the own network. Null if it cannot be one. */
    fun parse(typed: String): String? {
        val text = typed.trim()
        if (listOf("{z}", "{x}", "{y}").any { it !in text } || text.length > 500 || text.any { it.isWhitespace() }) return null
        val url = runCatching { URL(address(text, MapTile(1, 0, 0))) }.getOrNull() ?: return null
        if (url.host.isNullOrBlank() || url.userInfo != null) return null
        return text.takeIf { url.protocol == "https" || url.protocol == "http" && CloudApi.isLocal(url.host) }
    }

    fun address(source: String, t: MapTile) = source.replace("{z}", "${t.z}").replace("{x}", "${t.x}").replace("{y}", "${t.y}")

    /** The name to show for [source]. */
    fun name(source: String) = if (source == OPEN_STREET_MAP || source == PlaceKinds.OPEN_STREET_MAP) "OpenStreetMap" else runCatching { URL(address(source, MapTile(1, 0, 0))).host }.getOrDefault(source)
}

/**
 * Loads street pictures and keeps them, the way OpenStreetMap asks for: every picture is kept as long as
 * its server says and after that only asked for again with "has it changed?". Nothing is ever loaded
 * in advance. Works on any thread; one picture at a time per call.
 */
class TileCache(
    private val folder: File,
    private val source: String,
    /** Names the app to the server. Must not name the person. */
    private val agent: String,
    private val most: Long = 60_000_000,
    /** What comes from there, and how large one piece may be. */
    private val accept: String = "image/*",
    private val largest: Int = 2_000_000,
    /** Kept at least so long, whatever the server says; OpenStreetMap asks for a week where it says little. */
    private val atLeast: Long = HOUR,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val own = File(folder, MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).take(6).joinToString("") { "%02x".format(it) })

    private fun file(t: MapTile) = File(own, "${t.z}-${t.x}-${t.y}")

    /** What is kept of [t], also when it is due for a new look. */
    fun kept(t: MapTile): ByteArray? = file(t).takeIf { it.isFile }?.let { f -> runCatching { f.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } }

    fun isFresh(t: MapTile) = file(t).let { it.isFile && it.lastModified() > now() }

    /** Asks the server. Null if [t] has not changed since; what was kept stays valid then. */
    @Throws(IOException::class)
    fun load(t: MapTile): ByteArray? {
        val file = file(t)
        val tag = File(own, file.name + TAG)
        val connection = URL(MapSource.address(source, t)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", agent)
            connection.setRequestProperty("Accept", accept)
            if (file.isFile && tag.isFile) connection.setRequestProperty("If-None-Match", tag.readText())
            val code = connection.responseCode
            val until = now() + lasts(connection)
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && file.isFile) {
                file.setLastModified(until)
                return null
            }
            if (code != HttpURLConnection.HTTP_OK) throw IOException(tr("The map server answered {0}", code))
            val bytes = connection.inputStream.use(::picture)
            own.mkdirs()
            // Written aside first, so a picture is never half there.
            val aside = File(own, file.name + ".${Thread.currentThread().id}")
            aside.writeBytes(bytes)
            if (!aside.renameTo(file)) { file.delete(); if (!aside.renameTo(file)) aside.delete() }
            file.setLastModified(until)
            connection.getHeaderField("ETag")?.let { tag.writeText(it) } ?: tag.delete()
            return bytes
        } finally {
            connection.disconnect()
        }
    }

    private fun picture(from: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val part = ByteArray(16_384)
        while (true) {
            val n = from.read(part)
            if (n < 0) break
            out.write(part, 0, n)
            if (out.size() > largest) break
        }
        if (out.size() == 0 || out.size() > largest) throw IOException(tr("Not a piece of map"))
        return out.toByteArray()
    }

    private fun lasts(c: HttpURLConnection): Long {
        val said = c.getHeaderField("Cache-Control")?.let { AGE.find(it)?.groupValues?.get(1)?.toLongOrNull() }?.times(1000)
        return (said ?: WEEK).coerceIn(atLeast, 365 * 24 * HOUR)
    }

    /** Makes room: those that ran out first go first. */
    fun tidy() {
        val files = folder.walk().filter { it.isFile }.toList()
        var size = files.sumOf { it.length() }
        for (f in files.filter { !it.name.endsWith(TAG) }.sortedBy { it.lastModified() }) {
            if (size <= most) return
            size -= f.length()
            f.delete()
            File(f.parentFile, f.name + TAG).delete()
        }
    }

    companion object {
        private const val TAG = ".tag"
        private const val HOUR = 3_600_000L
        const val WEEK = 7 * 24 * HOUR
        private val AGE = Regex("""max-age=(\d+)""")

        /** The kept pictures show where someone looked, so they go together with the locations. */
        fun forget(folder: File) = folder.deleteRecursively()
    }
}
