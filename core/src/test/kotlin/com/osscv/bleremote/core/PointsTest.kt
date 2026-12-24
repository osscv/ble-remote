package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointsTest {
    private val two = listOf(Point.FIRST_A, Point.FIRST_B)

    private fun mixer(rule: PointRule, max: Int = 9, own: Int = 3, limit: Int = 9) =
        PointMixer(two, mapOf(Point.FIRST_B to PointSetting(rule, own = own, max = limit)), max)

    private fun PointMixer.b(now: Long) = at(now).getValue(Point.FIRST_B)

    @Test
    fun `every rule gives what it says`() {
        fun after(rule: PointRule, now: Long = 10_000): Int = mixer(rule).run {
            set(2, 0)
            set(7, 5_000)
            assertEquals(7, at(now).getValue(Point.FIRST_A))
            b(now)
        }
        assertEquals(7, after(PointRule.SAME))
        assertEquals(4, after(PointRule.SOFTER))
        assertEquals(1, after(PointRule.OPPOSITE))
        assertEquals(2, after(PointRule.ECHO, 7_999))
        assertEquals(7, after(PointRule.ECHO, 8_000))
        assertEquals(3, after(PointRule.OWN))
        assertEquals(0, after(PointRule.OFF))
        assertEquals("alone, turns have nobody to wait for", 7, after(PointRule.TURNS))
    }

    @Test
    fun `turns never play together and both get their turn`() {
        val m = PointMixer(two, two.associateWith { PointSetting(PointRule.TURNS) })
        m.set(5, 0)
        var now = 0L
        val seen = mutableSetOf<List<Int>>()
        repeat(6) {
            val levels = m.at(now).values.toList()
            assertEquals(5, levels.sum())
            seen += levels
            now = m.nextChangeMs(now)!!
        }
        assertEquals(setOf(listOf(5, 0), listOf(0, 5)), seen)
    }

    @Test
    fun `a pause silences every point at once, whatever its rule`() {
        for (rule in PointRule.entries) {
            val m = mixer(rule)
            m.set(8, 0)
            m.set(0, 60_000)
            assertEquals(rule.name, listOf(0, 0), m.at(60_000).values.toList())
            assertEquals(rule.name, listOf(0, 0), m.at(63_000).values.toList())
            assertNull(rule.name, m.nextChangeMs(60_000))
        }
    }

    @Test
    fun `nothing goes above the place, the point's own limit or what is being played`() {
        for (rule in PointRule.entries) for (level in 0..9) for (max in 1..9) for (limit in listOf(1, 4, 9)) {
            val m = mixer(rule, max = max, own = 9, limit = limit)
            m.set(2, 0)
            m.set(level, 1_000)
            for (now in listOf(1_000L, 4_000L, 9_000L)) {
                assertTrue(m.at(now).values.all { it in 0..max })
                assertTrue(m.b(now) <= limit)
                if (rule != PointRule.OWN) assertTrue("$rule $level", m.b(now) <= maxOf(level, 2))
            }
        }
    }

    @Test
    fun `opposite forgets an old peak, so it cannot stay strong after things calmed down`() {
        val m = mixer(PointRule.OPPOSITE)
        m.set(9, 0)
        m.set(2, 1_000)
        assertEquals(8, m.b(2_000))
        m.set(2, 70_000)
        assertEquals(1, m.b(70_000))
    }

    @Test
    fun `points can be set one by one`() {
        val m = mixer(PointRule.OFF, max = 6)
        m.set(9, 0, direct = listOf(2, 9))
        assertEquals(listOf(2, 6), m.at(0).values.toList())
        assertNull(m.nextChangeMs(0))
        m.set(4, 10)
        assertEquals("the rule counts again", listOf(4, 0), m.at(10).values.toList())
    }

    @Test
    fun `one broadcast for equal levels, two in turn for different ones`() {
        assertEquals(listOf(Command(0x05)), Points.commands(5, 5))
        assertEquals(listOf(Command(0x00)), Points.commands(0, 0))
        assertEquals(listOf(Command(0x33), Command(0x47)), Points.commands(3, 7))
        assertEquals(listOf(Command(0x30), Command(0x41)), Points.commands(0, 1))
    }

    @Test
    fun `settings survive saving, and rubbish is ignored`() {
        val s = mapOf(Point.FIRST_B to PointSetting(PointRule.ECHO, own = 4, max = 6, name = "Left"))
        assertEquals(s, Points.decode(Points.encode(s)))
        assertEquals("Left", Points.name(Point.FIRST_B, s))
        assertEquals("Device 1", Points.name(Point.FIRST_A, s))
        assertTrue(Points.decode("nonsense").isEmpty())
        assertTrue(Points.decode(null).isEmpty())
        assertEquals(9, Points.decode("""{"FIRST_A":{"max":99},"OLD":{}}""").getValue(Point.FIRST_A).max)
    }

    @Test
    fun `live levels per point are checked, capped and survive the way to the service`() {
        val live = ProgramSpec.Live(Command.mode(9).code, points = listOf(9, 2))
        assertNull(live.validate())
        assertEquals(live, ProgramCodec.decode(ProgramCodec.encode(live)))
        val capped = live.capped(4) as ProgramSpec.Live
        assertEquals(listOf(4, 2), capped.points)
        assertEquals(4, Command(capped.command).mode)
        assertTrue(ProgramSpec.Live(5, points = listOf(12)).validate() != null)
        assertTrue(ProgramSpec.Live(5, points = List(9) { 1 }).validate() != null)
    }

    // --- Devices with two parts ---

    private fun List<LinkedPacket>.text() = joinToString("") { String(it.bytes, Charsets.US_ASCII) }

    @Test
    fun `a second part is set and stopped for the models that have one`() {
        val driver = LinkedDrivers.find("LVS-X1", listOf("6e400001-b5a3-f393-e0a9-e50e24dcca9e"))!!
        assertTrue(listOf("A", "B", "C", "P").all(driver::hasSecond))
        assertFalse(driver.hasSecond("S") || driver.hasSecond(null))
        assertEquals("Vibrate1:20;Vibrate2:2;", driver.play(9, 1, "P").text())
        assertEquals("Vibrate:0;Rotate:11;", driver.play(0, 5, "A").text())
        assertEquals("Vibrate:20;Air:Level:5;", driver.play(9, 9, "B").text())
        assertEquals("Vibrate:20;", driver.play(9, 9, "S").text())
        assertEquals("Vibrate:0;Rotate:0;", driver.stopPackets("C").text())
        assertEquals("Vibrate:0;Vibrate2:0;", driver.stopPackets("P").text())
        assertEquals("Vibrate:0;", driver.stopPackets("S").text())
    }
}
