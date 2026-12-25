package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlayTest {

    @Test
    fun voice_builtInWords() {
        val v = VoiceCommands(names = ModeNames(mapOf(3 to "Purr")))
        assertEquals(VoiceAction.Stop, v.read("please stop it"))
        assertEquals(VoiceAction.Stop, v.read("more more no STOP!")) // STOP wins
        assertEquals(VoiceAction.More, v.read("a bit stronger"))
        assertEquals(VoiceAction.Less, v.read("softer please"))
        assertEquals(VoiceAction.Level(5), v.read("mode five"))
        assertEquals(VoiceAction.Level(7), v.read("Seven."))
        assertEquals(VoiceAction.Level(3), v.read("purr"))
        assertEquals(VoiceAction.Pause, v.read("wait"))
        assertEquals(VoiceAction.Resume, v.read("go on"))
        assertEquals(VoiceAction.Scene("waves"), v.read("play waves"))
        assertNull(v.read("the weather is nice"))
        assertNull(v.read(""))
        assertNull(v.read("someone called at 7 today")) // a number inside other talk is not a command
    }

    @Test
    fun voice_ownKeywords() {
        val keywords = listOf(
            VoiceKeyword("Sunshine", VoiceAction.Play(StartTarget.Program("abc")).encode()),
            VoiceKeyword("up up", VoiceAction.Level(9).encode()),
            VoiceKeyword("broken", "level:44"),
        )
        val v = VoiceCommands(keywords)
        assertEquals(VoiceAction.Play(StartTarget.Program("abc")), v.read("hey sunshine"))
        assertEquals(VoiceAction.Level(9), v.read("up up"))
        assertEquals(VoiceAction.More, v.read("up"))
        assertNull(v.read("broken"))
        assertEquals(VoiceAction.Stop, v.read("sunshine stop"))
        assertEquals(keywords, VoiceCommands.decode(VoiceCommands.encode(keywords)))
        assertNotNull(VoiceCommands.problem("do not stop", keywords))
        assertNotNull(VoiceCommands.problem(" SUNSHINE ", keywords))
        assertNotNull(VoiceCommands.problem("!!", keywords))
        assertNull(VoiceCommands.problem("tiger", keywords))
    }

    @Test
    fun reaction_scoresAndRejectsEarlyTaps() {
        val g = ReactionGame(Random(1))
        val go = g.arm(0)
        assertTrue(go in 1_500..5_000)
        assertNull(g.tap(go - 200))
        assertEquals(1, g.early)
        assertNull(g.tap(go)) // not armed any more
        repeat(ReactionGame.ROUNDS) { assertEquals(280, g.tap(g.arm(0) + 280)) }
        assertTrue(g.done)
        assertEquals(85, g.score)
    }

    @Test
    fun rhythm_rewardsKeepingTheBeat() {
        fun play(error: (Int) -> Long): Int {
            val g = RhythmGame(600, 1_000)
            for (i in 0 until RhythmGame.LEAD_BEATS + RhythmGame.SOLO_BEATS) g.tap(1_000 + i * 600L + error(i))
            return g.score
        }
        assertEquals(100, play { 0 })
        assertTrue(play { if (it % 2 == 0) 60 else -60 } in 75..85)
        assertEquals(0, RhythmGame(600, 0).score) // never tapped
        // Hammering the screen does not help: one tap per beat counts.
        val g = RhythmGame(600, 0)
        for (t in 0L..g.endMs step 50) g.tap(t)
        assertTrue("${g.score}", g.score < 40)
    }

    @Test
    fun steady_climbsAndEndsAfterThreeWobbles() {
        val g = SteadyGame(0)
        for (t in 0L..30_000L step 50) assertFalse(g.feed(0.03f, t))
        assertEquals(5, g.level)
        var t = 30_000L
        repeat(3) { t += 2_000; assertTrue(g.feed(0.8f, t)); assertFalse(g.feed(0.8f, t + 100)) }
        assertTrue(g.over)
        val m = MovementMeter()
        repeat(200) { m.feed(0f, 0.1f, 9.8f) }
        assertTrue(m.movement < 0.02f)
        assertTrue(m.feed(4f, 0f, 9.8f) > 0.5f)
    }

    @Test
    fun phoneBuzz_getsStronger() {
        for (l in 1..8) {
            assertTrue(PhoneBuzz.amplitude(l + 1) > PhoneBuzz.amplitude(l))
            val (on, off) = PhoneBuzz.pattern(l)
            val (on2, off2) = PhoneBuzz.pattern(l + 1)
            assertTrue(on2.toDouble() / (on2 + off2) > on.toDouble() / (on + off))
        }
        assertEquals(255, PhoneBuzz.amplitude(9))
        assertEquals(0, PhoneBuzz.amplitude(0))
    }

    @Test
    fun capped_limitsEveryProgram() {
        val specs = Scenes.all.map { it.spec } + ProgramSpec.Timer(0x37, 5) + ProgramSpec.Live(9) + ProgramSpec.Limited(Scenes.all.last().spec, 60)
        for (spec in specs) for (max in listOf(1, 4, 9)) {
            val c = spec.capped(max)
            assertNull("${spec.name} $max", c.validate())
            for (step in c.expand(Random(1)).take(60)) if (step is Step.Send) assertTrue(step.command.mode!! <= max)
        }
        assertEquals(Channel.CH1, Command((ProgramSpec.Timer(0x37).capped(4) as ProgramSpec.Timer).command).channel)
    }

    @Test
    fun drawing_loopsAndSaves() {
        val d = DrawnLoop()
        assertTrue(d.isEmpty)
        for (ms in 0L..4_000L step 100) d.add(ms, (ms / 500).toInt())
        assertFalse(d.isEmpty)
        assertEquals(0, d.levelAt(0))
        assertEquals(3, d.levelAt(1_600))
        assertEquals(d.levelAt(1_600), d.levelAt(1_600 + 4_000 * 7))
        val p = d.toProgram("Mine")!!
        assertEquals(0, p.repeat)
        assertEquals(4.0, p.roundSeconds.toDouble(), 2.0)
        d.add(DrawnLoop.MAX_MS + 1, 9) // too long: ignored
        assertEquals(4_000L, d.durationMs)
        d.clear()
        assertNull(d.toProgram("x"))
    }

    // --- Connectable devices ---

    private fun hex(p: List<LinkedPacket>) = p.joinToString(" | ") { x -> x.bytes.joinToString(" ") { "%02x".format(it) } }

    private fun driver(id: String) = LinkedDrivers.all.first { it.id == id }

    @Test
    fun linked_everyDriverStartsRisesAndStops() {
        assertEquals(LinkedDrivers.all.size, LinkedDrivers.all.map { it.id }.toSet().size)
        for (d in LinkedDrivers.all) {
            val levels = (1..9).map { hex(d.play(it)) }
            val stop = hex(d.stopPackets())
            assertTrue(d.id, stop.isNotEmpty() && stop !in levels)
            assertEquals(d.id, stop, hex(d.play(0)))
            // Never a step back, and the top differs from the bottom.
            assertTrue(d.id, levels.first() != levels.last())
            assertEquals(d.id, levels.distinct().size, levels.zipWithNext().count { it.first != it.second } + 1)
            assertEquals(d.id, hex(d.play(9)), hex(d.play(99)))
        }
    }

    @Test
    fun linked_documentedBytes() {
        assertEquals("66 3a 00 06 00 06 01 02 00 02 04 63 18", hex(driver("B2").play(9)))
        assertEquals("fd 8b db ad 95 3c 30 00 9d", hex(driver("C2").stopPackets()))
        assertEquals("0f 03 00 ff 00 03 00 00", hex(driver("C3").play(9)))
        assertEquals("b2 00", hex(driver("B5").play(1)))
        assertEquals("b2 02", hex(driver("B5").play(9)))
        assertEquals("80 03", hex(driver("B5").stopPackets()))
        assertEquals("01 | 00 00 00 64", hex(driver("C8").play(9)))
        assertEquals("00 00 00 00 | 07", hex(driver("C8").stopPackets()))
        assertEquals("c5 55 32 aa", hex(driver("A6").play(9)))
    }

    @Test
    fun linked_findsTheRightDriver() {
        val fff0 = "0000fff0-0000-1000-8000-00805f9b34fb"
        val t = LinkedDrivers.find("LVS-A011", listOf(fff0))!!
        assertEquals("Vibrate:11;", String(t.play(5).single().bytes))
        assertEquals("Vibrate:20;", String(t.play(9).single().bytes))
        assertEquals("Vibrate:0;", String(t.stopPackets().single().bytes))
        assertEquals("0000fff2-0000-1000-8000-00805f9b34fb", t.play(1).single().characteristic)
        assertEquals("0000fff1-0000-1000-8000-00805f9b34fb", t.notify)
        val third = LinkedDrivers.find(null, listOf("5A300001-0024-4BD4-BBD5-A6920E4C5653"))!!
        assertEquals("5a300002-0024-4bd4-bbd5-a6920e4c5653", third.play(1).single().characteristic)
        // A common service alone says nothing; a stranger is refused.
        assertNull(LinkedDrivers.find("Headphones", listOf(fff0, "0000180f-0000-1000-8000-00805f9b34fb")))
        assertNull(LinkedDrivers.find(null, emptyList()))
        assertEquals("C8", LinkedDrivers.find(null, listOf("51361500-c5e7-47c7-8a6e-47ebc99d80e8"))!!.id)
        assertEquals("C4", LinkedDrivers.find("PTVEA2601", listOf("f000aa64-0451-4000-b000-000000000000"))!!.id)
        assertTrue(LinkedDrivers.knows("lvs-Gateway") && !LinkedDrivers.knows("Phone") && !LinkedDrivers.knows(null))
        assertEquals(LinkedDrivers.hash("Some Name"), LinkedDrivers.hash(" some name "))
    }

    @Test
    fun linked_readsRepliesInPieces() {
        val r = LinkedReplies()
        assertTrue(r.feed("8").isEmpty())
        assertEquals(listOf(LinkedReplies.Reply.Battery(85), LinkedReplies.Reply.Ok), r.feed("5;OK;C:1"))
        assertEquals(listOf(LinkedReplies.Reply.Identity("C", "11")), r.feed("1:0082059AD3BD;"))
        assertEquals(listOf(LinkedReplies.Reply.Battery(40)), r.feed("s40;"))
        assertTrue(r.feed("999;nonsense:;").isEmpty())
        assertTrue(r.feed("x".repeat(5_000)).isEmpty())
        assertEquals(listOf(LinkedReplies.Reply.Error), r.feed("ERR;"))
    }

    // --- Alarms ---

    @Test
    fun alarms_severalAtOnce() {
        val zone = java.time.ZoneId.of("Asia/Kuala_Lumpur")
        val now = java.time.ZonedDateTime.of(2026, 12, 24, 8, 0, 0, 0, zone) // Thursday
        val weekday = Alarm(1, 7, 0, days = setOf(1, 2, 3, 4, 5), repeats = true)
        val tonight = Alarm(2, 22, 30)
        val off = Alarm(3, 8, 30, enabled = false)
        val sunday = Alarm(4, 9, 0, days = setOf(7), repeats = true, target = "scene:waves", minutes = 20)
        val all = listOf(weekday, tonight, off, sunday)
        assertEquals(2, Alarms.next(all, now)!!.first.id)
        assertEquals(1, Alarms.next(listOf(weekday, sunday), now)!!.first.id)
        assertEquals(java.time.LocalDate.of(2026, 12, 25), weekday.next(now).toLocalDate())
        assertNull(Alarms.next(listOf(off), now))

        // A full list: only a plan whose day is over makes room.
        val full = (1..Alarms.MAX).map { weekday.copy(id = it) }
        assertFalse(Alarms.hasRoom(full, now))
        assertNull(Alarms.with(full, weekday.copy(id = 999), now))
        assertEquals("changing one always works", Alarms.MAX, Alarms.with(full, full[3].copy(hour = 5), now)!!.size)
        val over = full.drop(1) + weekday.copy(id = 500, repeats = false, date = "2020-01-01")
        assertTrue(Alarms.hasRoom(over, now))
        assertEquals(999, Alarms.with(over, weekday.copy(id = 999), now)!!.last().id)
        assertTrue(Alarms.with(over, weekday.copy(id = 999), now)!!.none { it.id == 500 })
        assertEquals(all, Alarms.decode(Alarms.encode(all)))
        assertEquals(5, Alarms.newId(all))
        assertTrue(Alarms.decode("""[{"id":1,"hour":99,"minute":0}]""").isEmpty())
    }

    @Test
    fun alarms_playWhatWasChosen() {
        val mode = ProgramSpec.Timer(5, runMinutes = 15, pauseMinutes = 5)
        assertEquals(20 * 60, ProgramLength.seconds(Alarm(1, 7, 0, minutes = 20).program(mode, "Wake")))
        assertEquals(mode, Alarm(1, 7, 0).program(mode, "Wake"))
        assertEquals(25 * 60, ProgramLength.seconds(Alarm(1, 7, 0, minutes = 20, gentle = true).program(mode, "Wake")))
        assertEquals(1200, ProgramLength.seconds(Alarm(1, 7, 0, minutes = 20).program(Scenes.byId("waves")!!.spec, "Wake")))
    }

    @Test
    fun qrCode_readsBackAsTheSameAddress() {
        val url = "http://192.168.178.123:8787"
        val code = QrCode.encode(url)!!
        val matrix = com.google.zxing.common.BitMatrix(code[0].size, code.size)
        for (y in code.indices) for (x in code[y].indices) if (code[y][x]) matrix.set(x, y)
        // Leave out a quiet zone, if there is one: the decoder wants the bare code.
        val box = matrix.enclosingRectangle
        val bare = com.google.zxing.common.BitMatrix(box[2], box[3])
        for (y in 0 until box[3]) for (x in 0 until box[2]) if (matrix.get(box[0] + x, box[1] + y)) bare.set(x, y)
        assertEquals(url, com.google.zxing.qrcode.decoder.Decoder().decode(bare).text)
    }
}
