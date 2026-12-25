package com.osscv.bleremote.core

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTilesTest {
    private val home = GeoPoint(52.52, 13.405)
    private val points = listOf(home, GeoPoint(52.53, 13.405), GeoPoint(52.52, 13.43))
    private fun camera() = MapCamera(400f, 200f, 1f)

    @Test
    fun `everything fits in, north is up and east is right`() {
        val m = camera().apply { fit(points, 20f, closest = 19.0) }
        points.map(m::place).forEach { (x, y) -> assertTrue("$x $y", x in 19f..381f && y in 19f..181f) }
        assertTrue(m.place(points[1]).second < m.place(points[0]).second)
        assertTrue(m.place(points[2]).first > m.place(points[0]).first)
        val (metres, px) = m.bar(100f)
        assertTrue(metres >= 10 && px <= 100f)
    }

    @Test
    fun `one spot sits in the middle and is not blown up`() {
        val m = camera().apply { fit(listOf(home), 20f) }
        assertEquals(200f, m.place(home).first, 0.01f)
        assertEquals(100f, m.place(home).second, 0.01f)
        assertEquals(15.0, m.zoom, 0.0)
    }

    @Test
    fun `nothing hides under what covers the right side`() {
        val m = camera().apply { fit(points, 20f, covered = 60f, closest = 19.0) }
        points.map(m::place).forEach { (x, y) -> assertTrue("$x $y", x in 19f..321f && y in 19f..181f) }
        m.fit(listOf(home), 20f, covered = 60f)
        assertEquals("in the middle of what is free", 170f, m.place(home).first, 0.01f)
    }

    @Test
    fun `the scale bar is as long as it says`() {
        val m = camera().apply { look(home, 14.0) }
        val (metres, px) = m.bar(120f)
        assertEquals(metres.toDouble(), Geo.distance(m.at(100f, 100f), m.at(100f + px, 100f)), metres * 0.01)
    }

    @Test
    fun `a place on the screen and back`() {
        val m = camera().apply { look(home, 13.0) }
        val p = m.at(37f, 181f)
        val (x, y) = m.place(p)
        assertEquals(37f, x, 0.05f)
        assertEquals(181f, y, 0.05f)
    }

    @Test
    fun `zooming keeps what is under the fingers`() {
        val m = camera().apply { look(home, 12.0) }
        val before = m.at(300f, 50f)
        m.zoomBy(3f, 300f, 50f)
        assertEquals(300f, m.place(before).first, 0.1f)
        assertEquals(50f, m.place(before).second, 0.1f)
        repeat(20) { m.zoomBy(4f) }
        assertEquals(MapCamera.CLOSEST, m.zoom, 0.0)
        repeat(40) { m.zoomBy(0.25f) }
        assertEquals(MapCamera.FARTHEST, m.zoom, 0.0)
    }

    @Test
    fun `moving follows the finger and stops at the poles`() {
        val m = camera().apply { look(home, 12.0) }
        m.pan(30f, -10f)
        assertEquals(230f, m.place(home).first, 0.1f)
        assertEquals(90f, m.place(home).second, 0.1f)
        repeat(100) { m.pan(0f, 100_000f) }
        assertTrue(m.at(200f, 0f).lat <= 85.06)
    }

    @Test
    fun `both sides of the date line stay together`() {
        val m = camera()
        val fiji = GeoPoint(-17.7, 178.0)
        val samoa = GeoPoint(-13.8, -172.0)
        m.fit(listOf(fiji, samoa), 20f)
        assertTrue(m.place(samoa).first > m.place(fiji).first)
        assertTrue(m.place(samoa).first - m.place(fiji).first <= 361f)
        assertEquals(-172.0, m.at(m.place(samoa).first, 100f).lon, 0.01)
    }

    @Test
    fun `tiles are the known ones, cover the screen and leave no gaps`() {
        // 52.52, 13.405 at level 12 is column 2200, row 1343 by the published formula.
        val m = camera().apply { look(home, 12.4) }
        val tiles = m.tiles()
        assertTrue(tiles.any { it.tile == MapTile(12, 2200, 1343) })
        assertTrue(tiles.minOf { it.left } <= 0f && tiles.minOf { it.top } <= 0f)
        assertTrue(tiles.maxOf { it.left + it.size } >= 400f && tiles.maxOf { it.top + it.size } >= 200f)
        assertTrue("only what is seen: ${tiles.size}", tiles.size <= 6)
        val row = tiles.filter { it.tile.y == 1343 }.sortedBy { it.left }
        row.zipWithNext { a, b -> assertEquals(a.left + a.size, b.left, 0.01f) }
        assertEquals(MapTile(11, 1100, 671), MapTile(12, 2200, 1343).parent)
        assertNull(MapTile(0, 0, 0).parent)
    }

    @Test
    fun `a sharp screen gets a closer level but few pictures`() {
        val m = MapCamera(1000f, 900f, 2.75f).apply { look(home, 14.0) }
        assertEquals(15, m.tiles().first().tile.z)
        assertTrue(m.tiles().size <= 16)
        m.look(home, 19.0)
        assertEquals("there is nothing closer", 19, m.tiles().first().tile.z)
        m.look(home, 1.0)
        assertTrue(m.tiles().all { it.tile.x in 0 until (1 shl it.tile.z) && it.tile.y in 0 until (1 shl it.tile.z) })
    }

    @Test
    fun `own map servers`() {
        assertEquals(MapSource.OPEN_STREET_MAP, MapSource.parse(" ${MapSource.OPEN_STREET_MAP} "))
        assertNotNull(MapSource.parse("http://192.168.1.20:8080/tile/{z}/{x}/{y}.png"))
        assertNull("not encrypted", MapSource.parse("http://tiles.example.org/{z}/{x}/{y}.png"))
        assertNull(MapSource.parse("https://tiles.example.org/map.png"))
        assertNull(MapSource.parse("file:///{z}/{x}/{y}"))
        assertNull(MapSource.parse("https://me:secret@tiles.example.org/{z}/{x}/{y}.png"))
        assertEquals("tiles.example.org", MapSource.name("https://tiles.example.org/{z}/{x}/{y}.png"))
        assertEquals("OpenStreetMap", MapSource.name(MapSource.OPEN_STREET_MAP))
    }

    // --- Loading and keeping ---

    private val folder = Files.createTempDirectory("tiles").toFile()
    private val asked = mutableListOf<Map<String, String?>>()
    private var answer = 200
    private var age: String? = "max-age=7200, stale-while-revalidate=604800"
    private val picture = ByteArray(500) { it.toByte() }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            asked += mapOf("path" to x.requestURI.path, "agent" to x.requestHeaders.getFirst("User-Agent"), "match" to x.requestHeaders.getFirst("If-None-Match"), "cache" to x.requestHeaders.getFirst("Cache-Control"), "referer" to x.requestHeaders.getFirst("Referer"))
            age?.let { x.responseHeaders.add("Cache-Control", it) }
            x.responseHeaders.add("ETag", "\"v1\"")
            val code = if (answer == 200 && x.requestHeaders.getFirst("If-None-Match") == "\"v1\"") 304 else answer
            x.sendResponseHeaders(code, if (code == 200) picture.size.toLong() else -1)
            if (code == 200) x.responseBody.write(picture)
            x.close()
        }
        start()
    }
    private var time = System.currentTimeMillis()
    private fun cache(most: Long = 60_000_000) = TileCache(folder, "http://127.0.0.1:${server.address.port}/{z}/{x}/{y}.png", "Test/1.0", most) { time }
    private val tile = MapTile(12, 2200, 1343)

    @After
    fun close() {
        server.stop(0)
        folder.deleteRecursively()
    }

    @Test
    fun `kept as long as the server says, then only asked whether it changed`() {
        val c = cache()
        assertNull(c.kept(tile))
        assertArrayEquals(picture, c.load(tile))
        assertEquals("/12/2200/1343.png", asked[0]["path"])
        assertEquals("Test/1.0", asked[0]["agent"])
        assertNull("caches on the way must not be skipped", asked[0]["cache"]?.takeIf { "no-cache" in it })
        assertNull(asked[0]["referer"])
        assertArrayEquals(picture, c.kept(tile))
        assertTrue(c.isFresh(tile))
        time += 7_300_000
        assertFalse(c.isFresh(tile))
        assertArrayEquals("still shown meanwhile", picture, c.kept(tile))
        assertNull("not changed", c.load(tile))
        assertEquals("\"v1\"", asked[1]["match"])
        assertTrue(c.isFresh(tile))
    }

    @Test
    fun `without a word from the server a week`() {
        age = null
        val c = cache()
        c.load(tile)
        time += 6 * 24 * 3_600_000L
        assertTrue(c.isFresh(tile))
        time += 2 * 24 * 3_600_000L
        assertFalse(c.isFresh(tile))
    }

    @Test
    fun `a refusal keeps nothing`() {
        answer = 429
        val c = cache()
        assertThrows(IOException::class.java) { c.load(tile) }
        assertNull(c.kept(tile))
    }

    @Test
    fun `it makes room and can be forgotten`() {
        val c = cache(most = 1_200)
        for (x in 0..3) { c.load(MapTile(5, x, 1)); time += 10_000 }
        c.tidy()
        assertNull(c.kept(MapTile(5, 0, 1)))
        assertNotNull(c.kept(MapTile(5, 3, 1)))
        TileCache.forget(folder)
        assertNull(c.kept(MapTile(5, 3, 1)))
    }
}
