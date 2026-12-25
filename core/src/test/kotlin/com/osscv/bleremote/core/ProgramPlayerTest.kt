package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProgramPlayerTest {

    private val steps = ProgramSpec.Custom("Steps", listOf(SeqStep(2, 10), SeqStep(0, 5), SeqStep(5, 20)))
    private val timer = ProgramSpec.Timer(Command.mode(3).code, runMinutes = 15)

    private fun player(program: ProgramSpec, highest: Int = 9, start: Long = 1_000) = ProgramPlayer(program, highest, start, Random(1))

    private fun PlayNow.level() = (this as PlayNow.Send).command.mode

    /** Plays to the end (or [until]) like the service does and returns (start, level) of everything it did. */
    private fun ProgramPlayer.play(from: Long, until: Long = Long.MAX_VALUE): Pair<List<Pair<Long, Int>>, Long> {
        val done = mutableListOf<Pair<Long, Int>>()
        var t = from
        while (true) {
            val what = next(t)
            when (what) {
                PlayNow.Done -> return done to t
                PlayNow.Held -> error("held")
                is PlayNow.Rest -> done += t to 0
                is PlayNow.Send -> done += t to what.command.mode!!
            }
            val end = what.endsAtMs ?: return done to t
            if (end >= until) return done to until
            check(end > t) { "time stands still" }
            t = end
        }
    }

    @Test
    fun `without a change it plays the program as it is`() {
        val (levels, end) = player(steps).play(1_000)
        assertEquals(listOf(1_000L to 2, 11_000L to 0, 16_000L to 5), levels)
        assertEquals(36_000L, end)
        assertEquals(36_000L, player(steps).endsAtMs)
        assertNull(player(steps.copy(repeat = 0)).endsAtMs)
    }

    @Test
    fun `softer and stronger move the whole program and keep its pauses`() {
        val p = player(steps)
        assertEquals(2, p.next(1_000).level())
        p.stronger()
        p.stronger()
        val now = p.next(4_000)
        assertEquals(4, now.level())
        assertEquals("the step ends when it would have", 11_000L, now.endsAtMs)
        assertEquals(2, p.tuned(4_000).shift)
        assertTrue(p.next(11_000) is PlayNow.Rest)
        assertEquals(7, p.next(16_000).level())
    }

    @Test
    fun `it never goes above the highest level or below the first, and every press is felt`() {
        val p = player(timer, highest = 5)
        p.next(1_000)
        repeat(6) { p.stronger() }
        assertEquals(5, p.next(2_000).level())
        assertFalse(p.tuned(2_000).canStrengthen)
        p.softer()
        assertEquals("one press down is one level down", 4, p.next(3_000).level())
        repeat(9) { p.softer() }
        assertEquals(1, p.next(4_000).level())
        assertFalse(p.tuned(4_000).canSoften)
        p.stronger()
        assertEquals(2, p.next(5_000).level())
    }

    @Test
    fun `a change counts in a pause of the program too`() {
        val p = player(steps)
        p.next(1_000)
        p.next(11_000)
        p.softer()
        assertTrue(p.next(12_000) is PlayNow.Rest)
        assertEquals(4, p.next(16_000).level())
    }

    @Test
    fun `channel commands keep their channel`() {
        val p = player(ProgramSpec.Timer(Command.mode(3, Channel.CH2).code, 1))
        p.next(1_000)
        p.stronger()
        assertEquals(Command.mode(4, Channel.CH2), (p.next(2_000) as PlayNow.Send).command)
    }

    @Test
    fun `paused, the program waits and goes on where it was`() {
        val p = player(steps)
        p.next(1_000)
        p.pause(5_000)
        assertEquals(PlayNow.Held, p.next(5_000))
        assertNull(p.endsAtMs)
        assertEquals(31_000L, p.tuned(5_000).leftMs)
        assertEquals("time stands still", 31_000L, p.tuned(500_000).leftMs)
        p.pause(9_000)
        p.resume(65_000)
        val now = p.next(65_000)
        assertEquals(2, now.level())
        assertEquals(71_000L, now.endsAtMs)
        assertEquals(96_000L, p.endsAtMs)
        assertEquals(96_000L, p.play(65_000).second)
    }

    @Test
    fun `while paused nothing but going on changes the level`() {
        val p = player(timer)
        p.next(1_000)
        p.pause(2_000)
        p.stronger()
        assertFalse(p.tuned(2_000).canStrengthen || p.tuned(2_000).canSoften)
        p.resume(3_000)
        assertEquals(3, p.next(3_000).level())
    }

    @Test
    fun `more time lets a mode go on, and a program start again`() {
        val t = player(timer)
        t.next(1_000)
        t.longer(5 * 60_000L, 61_000)
        assertEquals(1_000L + 20 * 60_000L, t.endsAtMs)
        val (levels, end) = t.play(61_000)
        assertTrue(levels.all { it.second == 3 })
        assertEquals(1_000L + 20 * 60_000L, end)

        val p = player(steps)
        p.next(1_000)
        p.longer(12_000, 2_000)
        val (all, over) = p.play(2_000)
        assertEquals(listOf(2_000L to 2, 11_000L to 0, 16_000L to 5, 36_000L to 2, 46_000L to 0), all)
        assertEquals("cut short in the middle of a step", 48_000L, over)
    }

    @Test
    fun `a program without an end can get one`() {
        val p = player(steps.copy(repeat = 0))
        p.next(1_000)
        p.longer(60_000, 1_000)
        assertEquals(61_000L, p.endsAtMs)
        assertEquals(61_000L, p.play(1_000).second)
        val forever = player(ProgramSpec.Timer(Command.mode(3).code))
        assertNull(forever.next(1_000).endsAtMs)
        forever.endIn(30_000, 5_000)
        assertEquals(35_000L, forever.next(5_000).endsAtMs)
        assertEquals(PlayNow.Done, forever.next(35_000))
    }

    @Test
    fun `the chosen end waits as well while paused`() {
        val p = player(timer)
        p.next(1_000)
        p.endIn(60_000, 1_000)
        p.pause(11_000)
        assertEquals(50_000L, p.tuned(90_000).leftMs)
        p.longer(10_000, 90_000)
        assertEquals(60_000L, p.tuned(90_000).leftMs)
        p.resume(100_000)
        assertEquals(160_000L, p.endsAtMs)
        assertEquals(160_000L, p.play(100_000).second)
    }

    @Test
    fun `winding down takes one level after the other and then ends`() {
        val p = player(timer)
        p.next(1_000)
        p.stronger()
        assertEquals(4, p.next(2_000).level())
        p.windDown(10_000)
        assertTrue(p.tuned(10_000).windingDown)
        assertEquals(70_000L, p.endsAtMs)
        val (levels, end) = p.play(10_000)
        assertEquals(listOf(4, 3, 2, 1), levels.map { it.second })
        assertEquals(70_000L, end)
        assertEquals(PlayNow.Done, p.next(end))
    }

    @Test
    fun `nothing makes it stronger or longer once it winds down`() {
        val p = player(timer)
        p.next(1_000)
        p.windDown(10_000)
        p.stronger()
        p.longer(60_000, 11_000)
        p.windDown(12_000)
        assertFalse(p.tuned(12_000).canStrengthen || p.tuned(12_000).canSoften)
        assertEquals(listOf(3, 2, 1), p.play(10_000).first.map { it.second })
        assertEquals(70_000L, p.endsAtMs)
    }

    @Test
    fun `winding down can be paused, and from a pause it just ends`() {
        val p = player(timer)
        p.next(1_000)
        p.windDown(10_000)
        p.next(10_000)
        p.pause(15_000)
        p.resume(25_000)
        assertEquals(80_000L, p.play(25_000).second)

        val q = player(timer)
        q.next(1_000)
        q.pause(5_000)
        q.windDown(6_000)
        assertEquals(PlayNow.Done, q.next(6_000))
        val rest = player(steps)
        rest.next(1_000)
        rest.next(11_000)
        rest.windDown(12_000)
        assertEquals(PlayNow.Done, rest.next(12_000))
    }

    @Test
    fun `the wave shows what comes, with the change and the chosen end`() {
        val p = player(steps)
        p.next(1_000)
        p.stronger()
        assertEquals(listOf(WaveStep(0, 5_000), WaveStep(6, 20_000)) to true, p.upcoming(20, 60_000))
        p.endIn(20_000, 1_000)
        assertEquals("until it is cut off", listOf(WaveStep(0, 5_000), WaveStep(6, 5_000)) to true, p.upcoming(20, 60_000))
        p.endIn(100_000, 1_000)
        assertFalse("it starts again, so that is not its end", p.upcoming(20, 60_000).second)
        val hold = player(ProgramSpec.Timer(Command.mode(3).code))
        hold.next(1_000)
        assertEquals(emptyList<WaveStep>() to false, hold.upcoming(20, 60_000))
    }

    @Test
    fun `whatever is pressed, it stays in range and always comes to an end`() {
        val random = Random(7)
        repeat(300) { round ->
            val spec = listOf(steps, steps.copy(repeat = 3), timer, Scenes.all[round % Scenes.all.size].spec).random(random)
            val highest = random.nextInt(1, 10)
            val p = ProgramPlayer(spec.capped(highest), highest, 0, Random(round))
            var t = 0L
            var pressed = 0
            while (true) {
                val what = p.next(t)
                if (what == PlayNow.Done) break
                if (what is PlayNow.Send) assertTrue(what.command.mode in 1..highest)
                if (pressed == 40) p.endIn(60_000, t)
                if (pressed++ < 40) {
                    t += random.nextLong(1, 20_000)
                    when (random.nextInt(6)) {
                        0 -> p.softer()
                        1 -> p.stronger()
                        2 -> if (p.paused) p.resume(t) else p.pause(t)
                        3 -> p.longer(60_000, t)
                        4 -> p.upcoming(80, 600_000)
                        5 -> if (random.nextInt(10) == 0) p.windDown(t)
                    }
                } else {
                    p.resume(t)
                    t = p.next(t).endsAtMs ?: if (p.next(t) == PlayNow.Done) break else error("no end")
                }
            }
        }
    }
}
