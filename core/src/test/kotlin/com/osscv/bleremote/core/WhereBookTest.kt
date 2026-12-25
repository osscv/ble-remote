package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.sin

class WhereBookTest {
    private val zone = ZoneId.of("UTC")

    // --- A small piece of map, written the way map servers write it ---

    private class Out {
        val bytes = ByteArrayOutputStream()
        fun number(v: Long): Out = apply {
            var n = v
            while (n >= 128 || n < 0) { bytes.write(((n and 127) or 128).toInt()); n = n ushr 7 }
            bytes.write(n.toInt())
        }
        fun field(id: Int, v: Long) = number((id shl 3).toLong()).number(v)
        fun field(id: Int, v: ByteArray) = apply { number((id shl 3 or 2).toLong()); number(v.size.toLong()); bytes.write(v) }
        fun done(): ByteArray = bytes.toByteArray()
    }

    private class Thing(val type: Int, val tags: Map<String, String>, val rings: List<List<Pair<Int, Int>>>)

    private fun layer(name: String, things: List<Thing>): ByteArray {
        val keys = things.flatMap { it.tags.keys }.distinct()
        val values = things.flatMap { it.tags.values }.distinct()
        val out = Out().field(15, 2L).field(1, name.toByteArray())
        for (t in things) {
            val tags = Out().also { o -> t.tags.forEach { (k, v) -> o.number(keys.indexOf(k).toLong()).number(values.indexOf(v).toLong()) } }.done()
            val shape = Out()
            var x = 0
            var y = 0
            fun step(v: Int) = shape.number(((v shl 1) xor (v shr 31)).toLong())
            for (ring in t.rings) ring.forEachIndexed { i, (a, b) ->
                if (i == 0) shape.number(1L shl 3 or 1) else if (i == 1) shape.number((ring.size - 1L) shl 3 or 2)
                step(a - x); step(b - y); x = a; y = b
                if (i == ring.lastIndex && t.type == 3) shape.number(1L shl 3 or 7)
            }
            out.field(2, Out().field(2, tags).field(3, t.type.toLong()).field(4, shape.done()).done())
        }
        keys.forEach { out.field(3, it.toByteArray()) }
        values.forEach { out.field(4, Out().field(1, it.toByteArray()).done()) }
        return out.field(5, 4096L).done()
    }

    private val middle = GeoPoint(52.5, 13.4)
    private val tile = PlaceMap.tile(middle)

    /** Units of the piece of map for metres east and south of [middle]. */
    private fun at(east: Double, south: Double): Pair<Int, Int> {
        val count = 1 shl PlaceMap.LEVEL
        val metre = 4096 * count / (40_075_016.686 * cos(Math.toRadians(middle.lat)))
        return ((Mercator.x(middle.lon) * count - tile.x) * 4096 + east * metre).toInt() to ((Mercator.y(middle.lat) * count - tile.y) * 4096 + south * metre).toInt()
    }
    private fun point(east: Double, south: Double, vararg tags: Pair<String, String>) = Thing(1, mapOf(*tags), listOf(listOf(at(east, south))))
    private fun square(east: Double, south: Double, half: Double, vararg tags: Pair<String, String>) =
        Thing(3, mapOf(*tags), listOf(listOf(at(east - half, south - half), at(east + half, south - half), at(east + half, south + half), at(east - half, south + half))))
    private fun metres(east: Double, south: Double) = GeoPoint(middle.lat - south / 111_195, middle.lon + east / (111_195 * cos(Math.toRadians(middle.lat))))

    private val town = Out()
        .field(3, layer("streets", listOf(point(0.0, 0.0, "kind" to "footway"))))
        .field(3, layer("pois", listOf(
            point(0.0, 0.0, "amenity" to "cafe", "name" to "Blue Cup"),
            point(3.0, 2.0, "amenity" to "bench"),
            point(400.0, 0.0, "shop" to "mall", "name" to "Town Mall"),
            point(380.0, 10.0, "shop" to "clothes"), point(410.0, 10.0, "shop" to "shoes"), point(390.0, -20.0, "shop" to "gift"), point(420.0, 25.0, "shop" to "optician"),
        )))
        .field(3, layer("land", listOf(square(-500.0, 0.0, 150.0, "kind" to "park"), square(0.0, 0.0, 700.0, "kind" to "residential"))))
        .field(3, layer("buildings", listOf(square(0.0, 0.0, 12.0), square(400.0, 0.0, 70.0), square(0.0, 300.0, 10.0))))
        .done()

    private val map = PlaceMap.read(tile, town)

    @Test
    fun `the map tells a cafe from a mall, a park and a house`() {
        val cafe = map.around(metres(4.0, 3.0), exact = true)
        assertEquals(PlaceKind.CAFE, cafe.best)
        assertEquals("Blue Cup", cafe.names[PlaceKind.CAFE])
        assertEquals(true, cafe.inside)
        val mall = map.around(metres(370.0, 30.0), exact = true)
        assertEquals("the shops belong to it", PlaceKind.MALL, mall.best)
        assertEquals(true, mall.inside)
        val park = map.around(metres(-450.0, 60.0), exact = true)
        assertEquals(PlaceKind.PARK, park.best)
        assertEquals(false, park.inside)
        val house = map.around(metres(0.0, 300.0), exact = true)
        assertNull("nothing special there", house.best)
        assertEquals(true, house.inside)
        assertNull("next to a wall nobody can tell", map.around(metres(0.0, 315.0), exact = true).inside)
        assertNull("a rounded spot says nothing about buildings", map.around(metres(4.0, 3.0), exact = false).inside)
        assertTrue(listOf(cafe, mall, park, house).all { it.odds.values.sum() <= 1f })
    }

    @Test
    fun `broken map data is refused, whatever is wrong with it`() {
        for (cut in 1 until town.size step 7) runCatching { PlaceMap.read(tile, town.copyOf(cut)).around(middle, true) }.onFailure { assertTrue("$it", it is IOException) }
        val random = java.util.Random(4)
        repeat(300) {
            val bad = town.copyOf().also { b -> repeat(6) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() } }
            runCatching { PlaceMap.read(tile, bad).around(middle, true) }.onFailure { e -> assertTrue("$e", e is IOException) }
        }
        assertEquals(Around.NOTHING, PlaceMap.read(tile, ByteArray(0)).around(middle, true))
    }

    // --- Learning ---

    private var ids = 0
    private fun session(spot: GeoPoint?, day: Int, hour: Int, kind: String = "", inside: Boolean? = null, feeling: Int = 0, level: Float = 3f, title: String = "Slow tide", place: String = "", minutes: Int = 10) =
        SessionRecord("r${ids++}", LocalDateTime.of(LocalDate.of(2026, 3, 2).plusDays(day.toLong()), java.time.LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli(), minutes * 60, minutes * 60, title, level, 5,
            feeling = feeling, spot = spot?.rounded(3), kind = kind, inside = inside, place = place)

    private fun book(records: List<SessionRecord>, labels: List<SpotLabel> = emptyList(), ways: List<WayLabel> = emptyList(), places: List<PlaceMode> = PlaceMode.BUILT_IN) =
        WhereBook(records, places, labels, ways, { if (PlaceMap.tile(it) == tile) map.around(it, exact = false) else null }, zone)

    /** Weekdays in the first weeks of March 2026; the 2nd is a Monday. */
    private val house = metres(0.0, 900.0)
    private val desk = metres(-1000.0, 500.0)

    @Test
    fun `home and work are found by the times alone`() {
        val b = book((0..9).map { session(house, it, listOf(23, 0, 21, 6)[it % 4]) } + (0..4).map { session(desk, it, 10 + it) })
        val (home, work) = b.spots
        assertEquals(PlaceKind.HOME, home.kind)
        assertEquals(Guess.Why.TIMES, home.guess!!.why)
        assertEquals(PlaceKind.WORK, work.kind)
        assertNull("once is no habit", book(listOf(session(house, 0, 23))).spots.single().kind)
        // Where home is already known, another spot is not home again.
        val known = book((0..5).map { session(house, it, 23) }, places = listOf(PlaceMode.HOME.copy(spot = desk)))
        assertTrue(known.spots.single().kind != PlaceKind.HOME)
    }

    @Test
    fun `a cafe is a cafe because the map says so, and the answer settles it`() {
        val visits = (0..2).map { session(middle, it, 10, kind = "cafe") }
        val b = book(visits)
        assertEquals(PlaceKind.CAFE, b.spots.single().kind)
        assertEquals(Guess.Why.MAP, b.spots.single().guess!!.why)
        assertEquals("Blue Cup", b.spots.single().guess!!.name)
        val said = book(visits, listOf(SpotLabel("a", middle, "work", "The studio", guess = "cafe")))
        assertEquals(PlaceKind.WORK, said.spots.single().kind)
        assertEquals("The studio", said.spots.single().name)
        assertEquals(1f, said.spots.single().guess!!.sure)
        assertTrue(said.questions.isEmpty())
    }

    @Test
    fun `a park next door does not turn a home into a park`() {
        val near = Around(mapOf(PlaceKind.PARK to 0.4f, PlaceKind.SHOP to 0.35f))
        val evenings = (0 until 14).map { session(middle, it, 21).copy(inside = true) }
        val book = WhereBook(evenings, emptyList(), emptyList(), emptyList(), { near }, zone)
        assertEquals(PlaceKind.HOME, book.spots.single().kind)
        // Outdoors and in the afternoon the same surroundings mean something else.
        val walks = (0 until 5).map { session(middle, it, 15, kind = "park").copy(inside = false) }
        assertEquals(PlaceKind.PARK, WhereBook(walks, emptyList(), emptyList(), emptyList(), { near }, zone).spots.single().kind)
    }

    @Test
    fun `corrections change what is guessed elsewhere`() {
        val other = GeoPoint(48.1, 11.5)
        val visits = (0..2).map { session(other, it, 15, kind = "cafe") }
        val before = book(visits).spots.single()
        assertEquals(PlaceKind.CAFE, before.kind)
        // Four times the map said café and it was a friend's flat above one.
        val labels = (0..3).map { SpotLabel("l$it", metres(0.0, -2000.0 - it * 500), "friends", guess = "cafe") }
        val taught = labels.mapIndexed { i, l -> session(l.spot, i, 15) }
        val after = book(visits + taught, labels).spots.first { it.label == null }
        assertEquals(PlaceKind.FRIENDS, after.kind)
        assertEquals(Guess.Why.LEARNED, after.guess!!.why)
        assertTrue("and it is still a question", after.open)
    }

    @Test
    fun `sessions close by belong together, a label takes them all`() {
        val b = book(listOf(session(metres(0.0, 0.0), 0, 9), session(metres(60.0, 40.0), 1, 9), session(metres(900.0, 0.0), 2, 9)))
        assertEquals(listOf(2, 1), b.spots.map { it.spot.sessions })
        val l = book(b.records, listOf(SpotLabel("x", metres(30.0, 20.0), "cafe", "Corner")))
        assertEquals("Corner", l.spots.first().name)
        assertEquals(2, l.spots.first().records.size)
    }

    // --- Indoors, outdoors, on the way ---

    private fun walk(from: GeoPoint, day: Int, metres: Int = 1200, minutes: Int = 16, bend: Double = 0.0, back: Boolean = false, moving: Int = 0): SessionRecord {
        val track = (0..20).map { i -> GeoPoint(from.lat + i * metres / 20.0 / 111_195, from.lon + sin(i / 4.0) * 0.0006 + bend) }.let { if (back) it.reversed() else it }
        return session(from, day, 17, minutes = minutes).copy(track = Geo.encode(track), meters = metres, moving = moving)
    }

    @Test
    fun `where it was follows from walking, the answer, the map and the chosen place`() {
        val label = SpotLabel("t", metres(900.0, 0.0), "cafe", inside = false)
        val records = listOf(
            session(middle, 0, 9, kind = "cafe", inside = true), session(metres(-450.0, 60.0), 0, 14, kind = "park", inside = true), walk(metres(0.0, 2500.0), 1),
            session(null, 2, 9, place = "Outdoors"), session(null, 2, 10, place = "Travelling"), session(null, 2, 11, place = "Home"), session(null, 3, 9), session(metres(900.0, 0.0), 4, 9),
        )
        val b = book(records, listOf(label))
        assertEquals(
            listOf(Setting.INDOORS, Setting.OUTDOORS, Setting.MOVING, Setting.OUTDOORS, Setting.MOVING, Setting.INDOORS, Setting.UNKNOWN, Setting.OUTDOORS),
            records.map { b.of(it).setting },
        )
        assertEquals(PlaceKind.HOME, b.of(records[5]).kind)
    }

    // --- Ways ---

    @Test
    fun `the same way is found again in both directions, others are not mixed in`() {
        val a = metres(0.0, 3000.0)
        val b = book(listOf(walk(a, 0), walk(a, 1, bend = 0.0003), walk(a, 2, back = true), walk(a, 3, bend = 0.006), walk(a, 4, metres = 3000, minutes = 40), session(a, 5, 9)))
        assertEquals(listOf(3, 1, 1), b.ways.map { it.times })
        assertFalse(b.ways[0].round)
        assertEquals(Move.WALK, b.ways[0].move)
        val named = book(b.records, ways = listOf(WayLabel("w", b.records[1].track, "To the river", "RUN", 4.5f)))
        assertEquals("To the river", named.ways[0].label!!.name)
        assertEquals("a new one along it carries the name", 3, named.ways[0].times)
        assertEquals("what the person said counts for others as fast", Move.RUN, named.ways[1].move)
    }

    @Test
    fun `rounds, runs and rides are told apart`() {
        val c = metres(0.0, 3000.0)
        val loop = (0..30).map { GeoPoint(c.lat + sin(it / 30.0 * 6.28) * 0.004, c.lon + cos(it / 30.0 * 6.28) * 0.006) }
        val length = Way.length(loop).toInt()
        val r = session(c, 0, 8, minutes = 60).copy(track = Geo.encode(loop), meters = length, moving = (length / 2.8).toInt())
        val w = book(listOf(r)).ways.single()
        assertTrue(w.round)
        assertEquals("the pause does not make it a walk", Move.RUN, w.move)
        assertEquals(listOf(Move.WALK, Move.RUN, Move.RIDE, Move.DRIVE), listOf(4.8f, 10f, 19f, 60f).map { Move.of(it) })
    }

    @Test
    fun `ways are compared point by point`() {
        val line = listOf(GeoPoint(52.5, 13.4), GeoPoint(52.501, 13.4), GeoPoint(52.51, 13.4))
        val even = Way.spread(line)
        assertEquals(24, even.size)
        val steps = even.zipWithNext { a, b -> Geo.distance(a, b) }
        assertTrue("$steps", steps.max() - steps.min() < 1)
        assertTrue(Way.same(even, even.reversed()))
        assertEquals(1, Way.spread(listOf(line[0], line[0])).size)
        assertFalse(Way.same(emptyList(), even))
    }

    // --- Numbers ---

    @Test
    fun `the statistics add up and say where it felt best`() {
        val cafe = (0..3).map { session(middle, it, 10, kind = "cafe", inside = true, feeling = 3, level = 2f) }
        val park = (0..3).map { session(metres(-450.0, 60.0), it, 15, kind = "park", feeling = 5, level = 5f, title = "Climb", minutes = 20) }
        val b = book(cafe + park + walk(metres(0.0, 3000.0), 9))
        val s = b.stats()
        assertEquals(40f + 80f + 16f, s.settings.sumOf { it.second.toDouble() }.toFloat(), 0.01f)
        assertEquals(80f / 136f, s.share(Setting.OUTDOORS), 0.001f)
        assertEquals(PlaceKind.PARK, s.kinds.first().kind)
        assertEquals("Climb", s.kinds.first().title)
        assertEquals(DayPart.AFTERNOON, s.kinds.first().part)
        assertEquals(PlaceKind.PARK, s.feltBest!!.kind)
        assertEquals(PlaceKind.PARK, s.strongest!!.kind)
        assertEquals(PlaceKind.CAFE, s.gentlest!!.kind)
        assertEquals(3f, s.inside!!, 0f)
        assertEquals(5f, s.outside!!, 0f)
        assertEquals(1200, s.moves.single().metres)
        assertEquals(s.settings.sumOf { it.second.toDouble() }, s.parts.sumOf { p -> p.second.sum().toDouble() }, 0.01)
        val none = book(emptyList()).stats()
        assertFalse(none.known)
        assertEquals(0f, none.share(Setting.INDOORS), 0f)
    }

    @Test
    fun `labels are kept, checked, synced only on request and forgotten`() {
        val l = SpotLabel("a", middle, "cafe", "  Corner\n", guess = "nonsense", changedAt = 5)
        val w = WayLabel("w", Geo.encode(listOf(middle, metres(0.0, 500.0))), "River", "RUN", 9f, 5)
        assertEquals("Corner", WhereLabels.decodeSpots(WhereLabels.encodeSpots(listOf(l))).single().name)
        assertEquals(listOf(w), WhereLabels.decodeWays(WhereLabels.encodeWays(listOf(w))))
        assertTrue(WhereLabels.decodeWays("[{\"id\":\"x\",\"track\":\"junk\"}]").isEmpty() && WhereLabels.decodeSpots("junk").isEmpty())
        assertEquals("a kind from a newer version", PlaceKind.OTHER, l.copy(kind = "moonbase").place)
        val r = session(middle, 0, 9, kind = "cafe", inside = true)
        val data = UserData(records = listOf(r), spotLabels = listOf(l), wayLabels = listOf(w))
        val usual = data.only(DataKind.usual)
        assertTrue(usual.spotLabels.isEmpty() && usual.wayLabels.isEmpty() && usual.records.single().let { it.kind.isEmpty() && it.inside == null && it.spot == null })
        val both = UserData.synced(data, UserData(records = listOf(r.copy(note = "x", changedAt = 99).withoutLocation())))
        assertEquals(1, both.spotLabels.size)
        assertEquals("cafe", both.records.single().kind)
        val gone = data.clear(setOf(DataKind.LOCATIONS), null, null, zone, 100)
        assertTrue(gone.spotLabels.isEmpty() && gone.wayLabels.isEmpty() && gone.records.single().kind.isEmpty())
        assertTrue("they do not come back", UserData.merge(gone, data).spotLabels.isEmpty())
        assertNotNull(UserData.restore(gone, data, 200).spotLabels.singleOrNull())
    }

    @Test
    fun `time in motion leaves out the stops`() {
        val m = WalkMeter()
        m.feed(middle, 5f, 0)
        m.feed(metres(0.0, 40.0), 5f, 30_000)
        m.feed(metres(0.0, 80.0), 5f, 630_000)
        assertTrue("${m.seconds}", m.seconds in 79..80)
    }
}
