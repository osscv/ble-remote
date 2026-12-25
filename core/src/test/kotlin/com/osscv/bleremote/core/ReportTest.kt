package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ReportTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val home = GeoPoint(52.5200, 13.4050)

    private fun at(day: String, hour: Int = 20, minute: Int = 0) = LocalDate.parse(day).atTime(hour, minute).atZone(zone)
    private fun ms(day: String, hour: Int = 20) = at(day, hour).toInstant().toEpochMilli()

    private fun record(day: String, minutes: Int = 20, hour: Int = 20, title: String = "Warm-up", feeling: Int = 0, level: Int = 3, change: (SessionRecord) -> SessionRecord = { it }) =
        change(SessionRecord("$day-$hour-$title", ms(day, hour), minutes * 60, minutes * 60, title, level.toFloat(), level, steps = listOf(SeqStep(level, minutes * 60)), feeling = feeling))

    // --- Geography ---

    @Test
    fun `distances are right within a percent`() {
        // Berlin to Paris is about 878 km.
        assertEquals(878_000.0, Geo.distance(home, GeoPoint(48.8566, 2.3522)), 9_000.0)
        assertEquals(111.2, Geo.distance(home, GeoPoint(52.5210, 13.4050)), 1.0)
        assertEquals(0.0, Geo.distance(home, home), 0.0)
    }

    @Test
    fun `a walk is measured without the jitter of standing still or wrong fixes`() {
        val w = WalkMeter()
        var t = 0L
        repeat(60) { w.feed(GeoPoint(home.lat + (it % 3) * 0.00003, home.lon), 12f, t); t += 1_000 }
        assertEquals(0, w.metres)
        repeat(100) { w.feed(GeoPoint(home.lat + it * 0.0002, home.lon), 8f, t); t += 15_000 }
        assertEquals(2_200, w.metres.let { it / 100 * 100 })
        val before = w.metres
        w.feed(GeoPoint(home.lat + 1, home.lon), 8f, t + 1_000)
        w.feed(GeoPoint(home.lat, home.lon), 400f, t + 2_000)
        assertEquals("a jump of 100 km and a bad fix do not count", before, w.metres)
    }

    @Test
    fun `tracks are shortened, saved and read back within ten metres`() {
        val straight = List(50) { GeoPoint(home.lat + it * 0.0002, home.lon) }
        assertEquals(2, Geo.simplify(straight).size)
        val corner = straight + List(50) { GeoPoint(straight.last().lat, home.lon + it * 0.0003) }
        val short = Geo.simplify(corner)
        assertEquals(3, short.size)
        val back = Geo.decode(Geo.encode(corner))
        assertEquals(corner.size, back.size)
        corner.zip(back).forEach { (a, b) -> assertTrue(Geo.distance(a, b) < 10) }
        assertTrue(Geo.decode("broken;1").isEmpty() && Geo.decode("").isEmpty())
    }

    @Test
    fun `spots are grouped, named after the person's places, and the place is recognised`() {
        val places = PlaceMode.BUILT_IN.map { if (it.id == "work") it.copy(spot = home, radius = 300) else it }
        val far = GeoPoint(52.6, 13.5)
        val rs = listOf(
            record("2026-05-01") { it.copy(spot = GeoPoint(52.521, 13.405), feeling = 4) },
            record("2026-05-02") { it.copy(spot = home, feeling = 2) },
            record("2026-05-03") { it.copy(spot = far, meters = 900) },
            record("2026-05-04") { it.copy(spot = GeoPoint(52.601, 13.5)) },
            record("2026-05-05"),
        )
        val spots = Spot.of(rs, places)
        assertEquals(listOf("Work", null), spots.map { it.name })
        assertEquals(listOf(2, 2), spots.map { it.sessions })
        assertEquals(3f, spots[0].feeling!!, 0f)
        assertEquals(900, spots[1].meters)
        assertEquals("work", Places.at(places, home)?.id)
        assertNull(Places.at(places, far))
    }

    @Test
    fun `the map keeps proportions and everything stays inside`() {
        val points = listOf(home, GeoPoint(52.53, 13.405), GeoPoint(52.52, 13.43))
        val m = MapFrame(points, 400f, 200f, 20f)
        points.map(m::place).forEach { (x, y) -> assertTrue(x in 19f..381f && y in 19f..181f) }
        assertTrue("north is up", m.place(points[1]).second < m.place(points[0]).second)
        assertTrue("east is right", m.place(points[2]).first > m.place(points[0]).first)
        val (metres, px) = m.bar(100f)
        assertTrue(metres >= 50 && px <= 100f)
        assertEquals("one spot sits in the middle", 200f to 100f, MapFrame(listOf(home), 400f, 200f, 20f).place(home))
    }

    // --- Reports ---

    private val year = listOf(
        record("2025-12-31", 30),
        record("2026-01-05", 10, title = "Waves", feeling = 5),
        record("2026-01-06", 20, title = "Waves", feeling = 4),
        record("2026-01-07", 30, title = "Climb", level = 7),
        record("2026-03-01", 40, hour = 2) { it.copy(tasksGiven = 4, tasksDone = 3, origin = Origin.AI, place = "Home", devices = listOf("bt:1", "phone")) },
        record("2026-12-31", 5, hour = 23),
    )

    @Test
    fun `a year adds up, by month, weekday, level and feeling`() {
        val r = Report.of(year, Span.YEAR, LocalDate.parse("2026-06-01"), zone)
        assertEquals(5, r.sessions)
        assertEquals(105f, r.minutes, 0.01f)
        assertEquals(2.5f, r.change!!, 0.01f)
        assertEquals(12, r.bars.size)
        assertEquals(listOf(60f, 0f, 40f), r.bars.take(3).map { it.value })
        assertEquals(5f, r.bars.last().value, 0f)
        assertEquals(105f, r.bars.map { it.value }.sum(), 0.01f)
        assertEquals(5, r.heat.sumOf { it.sum() })
        assertEquals("Sunday, 0 to 3 o'clock", 1, r.heat[6][0])
        assertEquals(75f, r.levels[2], 0.01f)
        assertEquals(30f, r.levels[6], 0.01f)
        assertEquals(listOf(0, 0, 0, 1, 1), r.feelings)
        assertEquals(4.5f, r.averageFeeling!!, 0f)
        assertEquals("Waves", r.favourite)
        assertEquals("Waves", r.feltBest)
        assertEquals(3, r.bestStreak)
        assertEquals(4.14f, r.averageLevel!!, 0.01f)
        assertEquals(listOf("bt:1" to 40f, "phone" to 40f), r.devices)
        assertEquals(LocalDate.parse("2026-03-01") to 40f, r.fullestDay)
    }

    @Test
    fun `weeks and months have the right days and an empty one is no problem`() {
        val week = Report.of(year, Span.WEEK, LocalDate.parse("2026-01-08"), zone)
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), week.bars.map { it.label })
        assertEquals(listOf(10f, 20f, 30f, 0f), week.bars.take(4).map { it.value })
        assertEquals("5 Jan – 11 Jan", Span.WEEK.title(LocalDate.parse("2026-01-08")))
        assertEquals(28, Report.of(year, Span.MONTH, LocalDate.parse("2026-02-10"), zone).bars.size)
        val none = Report.of(emptyList(), Span.ALL, LocalDate.parse("2026-02-10"), zone)
        assertEquals(0, none.sessions)
        assertTrue(none.bars.isEmpty() && none.change == null && none.averageFeeling == null && none.fullestDay == null)
        assertEquals(2, Report.of(year, Span.ALL, LocalDate.parse("2026-02-10"), zone).bars.size)
    }

    // --- Report card ---

    private fun card(days: Int, minutes: Int, feeling: Int = 4, titles: Int = 6, manner: Manner = Manner.COACH): ReportCard {
        val rs = (1..days).map { d -> record("2026-04-%02d".format(d), minutes, title = "T${d % titles}", feeling = feeling, hour = if (d % 2 == 0) 20 else 15) { it.copy(origin = Origin.entries[d % 4]) } }
        val today = LocalDate.parse("2026-04-30")
        return ReportCard.of(Report.of(rs, Span.MONTH, today, zone), Persona("x", "X", manner), today)!!
    }

    private fun ReportCard.mark(subject: String) = grades.first { it.subject == subject }.mark

    @Test
    fun `the report card does not reward too much`() {
        val healthy = card(13, 20)
        val nonstop = card(30, 200)
        assertEquals("A+", healthy.mark("Balance"))
        assertEquals("D", nonstop.mark("Balance"))
        assertTrue(nonstop.remark.contains("rest", true))
        assertFalse(nonstop.badges.any { "in a row" in it })
        val points = { c: ReportCard -> c.grades.sumOf { listOf("E", "D", "C", "B", "A", "A+").indexOf(it.mark) } }
        assertTrue(points(healthy) > points(nonstop))
    }

    @Test
    fun `noting how it felt counts, and every manner has its own words`() {
        assertEquals("A+", card(10, 20, feeling = 4).mark("Knowing yourself"))
        assertEquals("D", card(10, 20, feeling = 0).mark("Knowing yourself"))
        assertEquals(4, Manner.entries.map { card(10, 20, manner = it).remark }.toSet().size)
        assertNull("too little to judge", ReportCard.of(Report.of(year.take(2), Span.ALL, LocalDate.parse("2026-01-10"), zone), Persona.BUILT_IN[0], LocalDate.parse("2026-01-10")))
    }

    // --- Planner ---

    private fun busy(day: String, from: Int, to: Int, change: (BusyTime) -> BusyTime = { it }) = change(BusyTime(ms(day, from), ms(day, to), false, true, false))

    @Test
    fun `free time is what is left between events, with some air`() {
        val day = LocalDate.parse("2026-05-04")
        val events = listOf(busy("2026-05-04", 9, 12), busy("2026-05-04", 11, 13), busy("2026-05-04", 18, 19), busy("2026-05-04", 7, 23) { it.copy(busy = false) })
        val free = Planner.free(events, day, zone, 30, at("2026-05-03"))
        assertEquals(listOf("07:00-08:45", "13:15-17:45", "19:15-23:00"), free.map { "${it.start.toLocalTime()}-${it.end.toLocalTime()}" })
        assertEquals("only what is still ahead today", "20:05", Planner.free(events, day, zone, 30, at("2026-05-04", 20, 2)).single().start.toLocalTime().toString())
        assertTrue(Planner.free(events, day, zone, 30, at("2026-05-04", 22, 45)).isEmpty())
    }

    @Test
    fun `suggested times fit the habit and never touch an event`() {
        val day = LocalDate.parse("2026-05-04")
        val events = listOf(busy("2026-05-04", 19, 21))
        val habits = Habits.NONE.copy(sessions = 9, minutes = 30, partOfDay = Habits.PartOfDay.EVENING)
        val times = Planner.suggest(events, day, zone, habits, at("2026-05-03"))
        assertTrue("${times.size}", times.size in 1..3)
        for ((a, b) in times.zipWithNext()) assertTrue("real choices, not the same half hour", b.toEpochSecond() - a.toEpochSecond() >= 90 * 60)
        for (t in times) assertTrue(t.plusMinutes(30) <= at("2026-05-04", 18, 45) || t >= at("2026-05-04", 21, 15))
        assertTrue(times.any { it.hour >= 21 || it.hour >= 17 })
        assertEquals("20:00", Planner.suggest(emptyList(), day, zone, habits, at("2026-05-03")).minByOrNull { kotlin.math.abs(it.hour - 20) * 60 + it.minute }!!.toLocalTime().toString())
        assertEquals(60, Planner.untilNext(events, ms("2026-05-04", 18)))
        assertNull(Planner.untilNext(events, ms("2026-05-04", 10)))
    }

    @Test
    fun `a dated plan goes off once on its day`() {
        val plan = Alarm(3, 20, 30, date = "2026-05-04", remind = true)
        assertTrue(plan.isValid())
        assertFalse(plan.copy(date = "2026-13-99").isValid())
        assertEquals(at("2026-05-04", 20, 30), plan.next(at("2026-05-01")))
        assertFalse(plan.isOver(at("2026-05-04", 20)))
        assertTrue(plan.isOver(at("2026-05-04", 21)))
        assertNull(Alarms.next(listOf(plan), at("2026-05-05")))
        assertEquals(plan, Alarms.decode(Alarms.encode(listOf(plan))).single())
    }

    // --- Suggestions ---

    private fun moment(now: ZonedDateTime, records: List<SessionRecord> = emptyList(), place: PlaceMode = PlaceMode.HOME, free: Int? = null, mood: Mood? = null) =
        Moment(now, records, Habits.of(records, zone), place, free, mood)

    @Test
    fun `suggestions have a reason, fit the place and the time that is left`() {
        val all = Suggestions.now(moment(at("2026-05-04", 21)))
        assertTrue(all.isNotEmpty() && all.all { it.why.isNotBlank() && it.minutes >= 3 })
        for (h in listOf(8, 14, 20)) Suggestions.now(moment(at("2026-05-04", h))).let { few ->
            assertEquals("three different ideas also without any records", 3, few.map { it.title }.toSet().size)
        }
        val tight = Suggestions.now(moment(at("2026-05-04", 15), free = 20))
        assertTrue(tight.first().why.contains("20 min") && tight.all { it.minutes <= 15 })
        val quiet = PlaceMode.BUILT_IN.first { it.id == "travel" }
        for (h in 0..23) for (s in Suggestions.now(moment(at("2026-05-04", h), place = quiet))) {
            assertTrue((s.target as StartTarget.Scene).let { Scenes.byId(it.sceneId)!!.strength } == 1)
        }
        assertTrue(Suggestions.now(moment(at("2026-05-04", 23))).any { "late" in it.why })
        assertTrue(Suggestions.now(moment(at("2026-05-04", 14), mood = Mood.STRESSED)).first().why.contains("tense"))
    }

    @Test
    fun `what is often played at this time comes up again`() {
        val scene = Scenes.all.first { it.strength == 1 }
        val rs = (1..4).map { record("2026-05-0$it", title = scene.title, hour = 20) }
        val s = Suggestions.now(moment(at("2026-05-08", 20), rs))
        assertTrue(s.any { it.title == scene.title && "around this time" in it.why })
        assertEquals(s.size, s.map { it.title }.toSet().size)
    }

    // --- Devices and searching ---

    @Test
    fun `devices keep the person's name and show when they were used`() {
        var book = DeviceBook.seen(emptyList(), "bt:1", "LVS-X", DeviceKind.LINKED, 5, sent = "LVS-X")
        book = book.map { it.copy(name = "Blue one") }
        assertEquals(book, DeviceBook.seen(book, "bt:1", "LVS-X", DeviceKind.LINKED, 9))
        assertEquals(book, DeviceBook.decode(DeviceBook.encode(book)))
        assertEquals("Blue one", DeviceBook.name(book, "bt:1"))
        assertEquals("1", book.single().address)
        val u = DeviceBook.use(year, "bt:1")
        assertEquals(1, u.sessions)
        assertEquals(ms("2026-03-01", 2), u.lastAt)
        assertEquals(0, DeviceBook.use(year, "bt:9").sessions)
        val id = DeviceId.parse("1A2B3C4D5E") ?: DeviceId.parse("1A2B3C")
        if (id != null) assertNotNull(KnownDevice(KnownDevice.broadcast(id), "x", DeviceKind.BROADCAST).broadcastId)
    }

    @Test
    fun `sessions can be found in every way`() {
        val book = listOf(KnownDevice("bt:1", "Blue one", DeviceKind.LINKED))
        fun count(f: RecordFilter) = f.find(year, zone, book).size
        assertEquals(6, count(RecordFilter()))
        assertEquals(1, count(RecordFilter(device = "bt:1")))
        assertEquals(1, count(RecordFilter(text = "blue home")))
        assertEquals(2, count(RecordFilter(text = "WAVES")))
        assertEquals(0, count(RecordFilter(text = "waves home")))
        assertEquals(1, count(RecordFilter(level = 7)))
        assertEquals(1, count(RecordFilter(feeling = 5)))
        assertEquals(1, count(RecordFilter(weekday = DayOfWeek.SUNDAY, block = 0)))
        assertEquals(1, count(RecordFilter(origin = Origin.AI)))
        assertEquals(3, count(RecordFilter(from = LocalDate.parse("2026-01-05"), to = LocalDate.parse("2026-01-07"))))
        assertEquals("Climb", RecordFilter(from = LocalDate.parse("2026-01-01"), to = LocalDate.parse("2026-02-01")).find(year, zone).first().title)
        val here = record("2026-05-01") { it.copy(spot = home) }
        assertEquals(1, RecordFilter(near = GeoPoint(52.521, 13.405)).find(year + here, zone).size)
        assertTrue(RecordFilter().isEmpty && !RecordFilter(level = 1).isEmpty)
    }

    @Test
    fun `old records without the new fields are still read`() {
        val old = """[{"id":"a","startedAt":1,"totalSeconds":60,"activeSeconds":60,"title":"x","averageLevel":2.0,"peakLevel":2}]"""
        val r = RecordCodec.decode(old).single()
        assertEquals(Origin.OTHER, r.origin)
        assertTrue(r.spot == null && r.devices.isEmpty() && r.track.isEmpty())
        val full = year[4].copy(spot = home, track = Geo.encode(listOf(home)), meters = 5)
        assertEquals(full, RecordCodec.decode(RecordCodec.encode(listOf(full))).single())
    }

    @Test
    fun `locations stay at home unless they are asked for, and syncing without them loses nothing`() {
        val r = year[4].copy(spot = home, track = Geo.encode(listOf(home)))
        val here = UserData(records = listOf(r), places = listOf(PlaceMode("work", "Work", spot = home)), devices = listOf(KnownDevice("bt:1", "Blue one", DeviceKind.LINKED)), skills = listOf(Skill("s", "S", "d", "i")), rules = listOf(Rule("r", "never above 4")))
        val out = here.only(DataKind.usual)
        assertTrue(out.records.single().let { !it.located && it.place == "Home" } && out.places.single().spot == null)
        assertEquals(1, out.devices.size + out.skills.size + out.rules.size - 2)
        assertEquals(here, here.only(DataKind.entries.toSet()))
        assertEquals(r, UserData.merge(here, out).records.single())
        assertEquals(r, UserData.merge(out, here).records.single())
        val cleared = here.clear(setOf(DataKind.LOCATIONS), null, null, zone, r.startedAt + 5)
        assertEquals(1, cleared.records.size)
        assertEquals(0, cleared.count(DataKind.LOCATIONS))
        assertEquals("cleared places do not come back", 0, UserData.merge(cleared, here).count(DataKind.LOCATIONS))
        assertEquals(0, here.clear(DataKind.entries.toSet(), null, null, zone, r.startedAt + 5).let { d -> DataKind.entries.sumOf { d.count(it) } })
        assertEquals(here, (DataFile.read(DataFile.write(here, "pw"), "pw") as DataFile.Opened.Data).data)
    }

    @Test
    fun `syncing takes over changes and never a location`() {
        val r = year[4].copy(spot = home, track = Geo.encode(listOf(home)))
        val work = PlaceMode("work", "Work", spot = home, changedAt = 10)
        val here = UserData(records = listOf(r), places = listOf(work))
        // The other phone changed both later, and its file still has locations from an older version.
        val away = GeoPoint(1.0, 2.0)
        val other = year[5].copy(spot = away)
        val file = UserData(records = listOf(r.copy(note = "later", spot = away, changedAt = r.startedAt + 9), other), places = listOf(work.copy(name = "Office", spot = null, changedAt = 20), PlaceMode("gym", "Gym", spot = away)))
        val both = UserData.synced(here, file)
        assertEquals("later", both.records.first { it.id == r.id }.note)
        assertEquals(home, both.records.first { it.id == r.id }.spot)
        assertEquals(r.track, both.records.first { it.id == r.id }.track)
        assertTrue(both.records.first { it.id == other.id }.spot == null)
        assertEquals(work.copy(name = "Office", changedAt = 20), both.places.first { it.id == "work" })
        assertTrue(both.places.first { it.id == "gym" }.spot == null)
        // Forgetting them here stays forgotten; importing a file without them keeps them.
        assertEquals(0, UserData.synced(UserData.synced(here.clear(setOf(DataKind.LOCATIONS), null, null, zone, 30), file), file).count(DataKind.LOCATIONS))
        assertEquals(home, UserData.merge(here, here.only(DataKind.usual)).places.single().spot)
        assertEquals(home, UserData.merge(here.only(DataKind.usual), here).places.single().spot)
    }
}
