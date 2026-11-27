package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

class ProgramTest {

    private fun send(mode: Int, seconds: Long?, progress: String? = null) =
        Step.Send(Command.mode(mode), seconds?.times(1000), progress)

    // --- Timer ---

    @Test
    fun timer_unlimited() {
        val steps = ProgramSpec.Timer(3).expand().toList()
        assertEquals(listOf(send(3, null)), steps)
    }

    @Test
    fun timer_runOnce() {
        val steps = ProgramSpec.Timer(2, runMinutes = 5).expand().toList()
        assertEquals(listOf(send(2, 300, "then stops")), steps)
    }

    @Test
    fun timer_repeatsRunAndPause() {
        val steps = ProgramSpec.Timer(1, runMinutes = 2, pauseMinutes = 3).expand().take(4).toList()
        assertEquals(
            listOf(
                send(1, 120, "cycle 1 · then pauses 3 min"),
                Step.Pause(180_000, "next: cycle 2"),
                send(1, 120, "cycle 2 · then pauses 3 min"),
                Step.Pause(180_000, "next: cycle 3"),
            ),
            steps,
        )
    }

    @Test
    fun timer_validation() {
        assertNull(ProgramSpec.Timer(0x15).validate())
        assertNotNull(ProgramSpec.Timer(0x00).validate())
        assertNotNull(ProgramSpec.Timer(0x40).validate())
        assertNotNull(ProgramSpec.Timer(1, runMinutes = 2000).validate())
    }

    // --- Custom ---

    private val chain = listOf(SeqStep(1, 120), SeqStep(3, 60), SeqStep(0, 10), SeqStep(6, 30))

    @Test
    fun custom_playsOnce() {
        val steps = ProgramSpec.Custom("A", chain).expand().toList()
        assertEquals(
            listOf(
                send(1, 120, "step 1 of 4"),
                send(3, 60, "step 2 of 4"),
                Step.Pause(10_000, "step 3 of 4"),
                send(6, 30, "step 4 of 4"),
            ),
            steps,
        )
    }

    @Test
    fun custom_repeatsCount() {
        val steps = ProgramSpec.Custom("A", chain.take(2), repeat = 2).expand().toList()
        assertEquals(4, steps.size)
        assertEquals("round 2 of 2 · step 1 of 2", steps[2].progress)
    }

    @Test
    fun custom_loopsForever() {
        val steps = ProgramSpec.Custom("A", chain.take(1), repeat = 0).expand().take(100).toList()
        assertEquals(100, steps.size)
        assertEquals("round 100 · step 1 of 1", steps.last().progress)
    }

    @Test
    fun custom_validation() {
        assertNull(ProgramSpec.Custom("A", chain).validate())
        assertNotNull(ProgramSpec.Custom(" ", chain).validate())
        assertNotNull(ProgramSpec.Custom("A", emptyList()).validate())
        assertNotNull(ProgramSpec.Custom("A", listOf(SeqStep(0, 10))).validate())
        assertNotNull(ProgramSpec.Custom("A", listOf(SeqStep(10, 10))).validate())
        assertNotNull(ProgramSpec.Custom("A", listOf(SeqStep(1, 0))).validate())
        assertNotNull(ProgramSpec.Custom("A", chain, repeat = 100).validate())
    }

    @Test
    fun custom_describe() {
        val names = ModeNames(mapOf(3 to "Pulse"))
        assertEquals(
            "Mode 1 2 min → Pulse 1 min → Pause 10 s → Mode 6 30 s · plays once (3:40 min)",
            ProgramSpec.Custom("A", chain).describe(names),
        )
    }

    // --- Ramp ---

    @Test
    fun ramp_upThenStop() {
        val steps = ProgramSpec.Ramp("R", 1, 3, stepSeconds = 10).expand().toList()
        assertEquals(listOf(send(1, 10, "step 1 of 3"), send(2, 10, "step 2 of 3"), send(3, 10, "step 3 of 3")), steps)
    }

    @Test
    fun ramp_downwards() {
        val modes = ProgramSpec.Ramp("R", 9, 7).modes()
        assertEquals(listOf(9, 8, 7), modes)
    }

    @Test
    fun ramp_upAndBackThenHold() {
        val spec = ProgramSpec.Ramp("R", 1, 3, stepSeconds = 5, andBack = true, ending = RampEnding.HOLD)
        val modes = spec.expand().map { (it as Step.Send).command.code }.toList()
        assertEquals(listOf(1, 2, 3, 2, 1, 1), modes)
        assertEquals(null, spec.expand().last().durationMs)
    }

    @Test
    fun ramp_repeatUpAndBackDoesNotDoubleTheStartMode() {
        val spec = ProgramSpec.Ramp("R", 1, 3, andBack = true, ending = RampEnding.REPEAT)
        val modes = spec.expand().take(9).map { (it as Step.Send).command.code }.toList()
        assertEquals(listOf(1, 2, 3, 2, 1, 2, 3, 2, 1), modes)
    }

    // --- Random ---

    @Test
    fun random_staysWithinLimits() {
        val spec = ProgramSpec.RandomMix("X", modes = listOf(2, 5, 7), minSeconds = 5, maxSeconds = 20)
        val steps = spec.expand(Random(42)).take(500).map { it as Step.Send }.toList()
        var previous = -1
        for (s in steps) {
            assertTrue(s.command.code in listOf(2, 5, 7))
            assertTrue(s.durationMs!! in 5_000..20_000)
            assertTrue("mode repeated", s.command.code != previous)
            previous = s.command.code
        }
    }

    @Test
    fun random_singleModeAllowed() {
        val spec = ProgramSpec.RandomMix("X", modes = listOf(4), minSeconds = 1, maxSeconds = 2)
        assertTrue(spec.expand(Random(1)).take(10).all { (it as Step.Send).command.code == 4 })
    }

    @Test
    fun random_totalTimeIsExact() {
        val spec = ProgramSpec.RandomMix("X", minSeconds = 7, maxSeconds = 50, totalMinutes = 3)
        val total = spec.expand(Random(7)).sumOf { it.durationMs!! }
        assertEquals(180_000L, total)
    }

    @Test
    fun random_validation() {
        assertNull(ProgramSpec.RandomMix("X").validate())
        assertNotNull(ProgramSpec.RandomMix("X", modes = emptyList()).validate())
        assertNotNull(ProgramSpec.RandomMix("X", minSeconds = 30, maxSeconds = 10).validate())
        assertNotNull(ProgramSpec.RandomMix("X", minSeconds = 0).validate())
    }

    // --- Codec ---

    @Test
    fun codecRoundTrip() {
        val specs = listOf(
            ProgramSpec.Timer(3, 5, 10),
            ProgramSpec.Custom("Chain", chain, repeat = 0),
            ProgramSpec.Ramp("Ramp", 2, 8, 15, andBack = true, ending = RampEnding.REPEAT),
            ProgramSpec.RandomMix("Mix", listOf(1, 9), 3, 9, 20),
        )
        for (spec in specs) assertEquals(spec, ProgramCodec.decode(ProgramCodec.encode(spec)))

        val presets = specs.mapIndexed { i, s -> Preset("id$i", s) }
        assertEquals(presets, ProgramCodec.decodePresets(ProgramCodec.encodePresets(presets)))
    }

    @Test
    fun codecToleratesBadInput() {
        assertNull(ProgramCodec.decode(null))
        assertNull(ProgramCodec.decode("{not json"))
        assertNull(ProgramCodec.decode("""{"type":"unknown"}"""))
        assertEquals(emptyList<Preset>(), ProgramCodec.decodePresets("[{]"))
        assertTrue(ProgramCodec.encode(ProgramSpec.Timer(1)).contains("\"type\":\"timer\""))
    }

    // --- Targets and schedule ---

    @Test
    fun startTargetEncoding() {
        assertEquals(StartTarget.Mode(3), StartTarget.decode(StartTarget.Mode(3).encode()))
        assertEquals(StartTarget.Program("abc"), StartTarget.decode("preset:abc"))
        assertNull(StartTarget.decode("mode:10"))
        assertNull(StartTarget.decode("preset:"))
        assertNull(StartTarget.decode("junk"))
    }

    @Test
    fun scheduleNextTime() {
        val zone = ZoneId.of("Europe/Berlin")
        val now = ZonedDateTime.of(2026, 3, 10, 7, 30, 0, 0, zone)
        assertEquals(ZonedDateTime.of(2026, 3, 10, 8, 0, 0, 0, zone), ScheduleCalc.next(now, 8, 0))
        assertEquals(ZonedDateTime.of(2026, 3, 11, 7, 0, 0, 0, zone), ScheduleCalc.next(now, 7, 0))
        // Exactly now counts as passed.
        assertEquals(ZonedDateTime.of(2026, 3, 11, 7, 30, 0, 0, zone), ScheduleCalc.next(now, 7, 30))
    }

    @Test
    fun scheduleAcrossDstGap() {
        // 2026-03-29 02:30 does not exist in Berlin; the next valid instant is 03:30.
        val zone = ZoneId.of("Europe/Berlin")
        val now = ZonedDateTime.of(2026, 3, 29, 1, 0, 0, 0, zone)
        val next = ScheduleCalc.next(now, 2, 30)
        assertEquals(3, next.hour)
        assertTrue(next.isAfter(now))
    }

    // --- Timelines ---

    @Test
    fun timelines() {
        val custom = ProgramSpec.Custom("A", chain, repeat = 3).timeline()
        assertEquals(listOf(1, 3, 0, 6), custom.segments.map { it.mode })
        assertEquals(220, custom.totalSeconds)
        assertEquals(Timeline.Ending.LOOPS, custom.ending)

        val ramp = ProgramSpec.Ramp("R", 1, 3, 20, andBack = true, ending = RampEnding.HOLD).timeline()
        assertEquals(listOf(1, 2, 3, 2, 1), ramp.segments.map { it.mode })
        assertEquals(Timeline.Ending.HOLDS, ramp.ending)

        val random = ProgramSpec.RandomMix("X", listOf(2, 7), 30, 90, totalMinutes = 5).timeline()
        assertTrue(random.example)
        assertEquals(300, random.totalSeconds)
        assertTrue(random.segments.all { it.mode in listOf(2, 7) })
        assertEquals(600, ProgramSpec.RandomMix("X").timeline().totalSeconds)

        assertEquals(Timeline.Ending.HOLDS, ProgramSpec.Timer(4).timeline().ending)
        val timer = ProgramSpec.Timer(4, 10, 5).timeline()
        assertEquals(listOf(TimelineSegment(4, 600), TimelineSegment(0, 300)), timer.segments)
        assertEquals(5, ProgramSpec.Timer(0x15).timeline().segments.single().mode)
    }

    // --- Now playing ---

    @Test
    fun nowPlaying_idleShowsNoticeOrHint() {
        val idle = NowPlaying.from(SessionState(), 0)
        assertEquals(NowPlaying.Kind.IDLE, idle.kind)
        assertEquals("Tap a mode or program to start.", idle.detail)
        assertNull(idle.clock)
        val notice = NowPlaying.from(SessionState(notice = "Stopped automatically"), 0)
        assertEquals("Stopped automatically", notice.detail)
    }

    @Test
    fun nowPlaying_timedModeWithLimit() {
        val names = ModeNames(mapOf(3 to "Pulse"))
        val state = SessionState(
            phase = SessionPhase.Active(Command.mode(3), 0, 600_000, progress = "then stops"),
            limitAtMs = 3_600_000,
        )
        val np = NowPlaying.from(state, 150_000, names)
        assertEquals("Pulse", np.title)
        assertEquals("07:30", np.clock)
        assertEquals("left", np.clockLabel)
        assertEquals("then stops", np.detail)
        assertEquals(0.25f, np.progress!!, 0.001f)
        assertEquals("Auto-stop in 57:30", np.limit)
        assertEquals(3, np.command!!.code)
    }

    @Test
    fun nowPlaying_programAndUnlimited() {
        val program = NowPlaying.from(
            SessionState(SessionPhase.Active(Command.mode(2), 0, 30_000, title = "Wave", progress = "step 2 of 5")),
            0,
        )
        assertEquals("Wave", program.title)
        assertEquals("Mode 2 · step 2 of 5", program.detail)

        val unlimited = NowPlaying.from(SessionState(SessionPhase.Active(Command.mode(9), 0, null)), 65_000)
        assertEquals("01:05", unlimited.clock)
        assertEquals("running", unlimited.clockLabel)
        assertEquals("No time limit", unlimited.detail)
        assertNull(unlimited.progress)
    }

    @Test
    fun nowPlaying_pausedAndStopping() {
        val paused = NowPlaying.from(
            SessionState(SessionPhase.Paused(60_000, progress = "next: cycle 2", startedAtMs = 0)),
            30_000,
        )
        assertEquals(NowPlaying.Kind.PAUSED, paused.kind)
        assertEquals("Paused", paused.title)
        assertEquals("00:30", paused.clock)
        assertEquals("next: cycle 2", paused.detail)
        assertEquals(0.5f, paused.progress!!, 0.001f)

        val stopping = NowPlaying.from(SessionState(SessionPhase.Stopping(3_000, 0), limitAtMs = 99), 1_000)
        assertEquals(NowPlaying.Kind.STOPPING, stopping.kind)
        assertEquals("00:02", stopping.clock)
        assertNull(stopping.limit)
    }

    @Test
    fun timerSummary() {
        assertEquals("No limit", StatusFormatter.timerSummary(RunPlan(0, 5)))
        assertEquals("10 min, then stop", StatusFormatter.timerSummary(RunPlan(10, 0)))
        assertEquals("10 min on, 5 min off", StatusFormatter.timerSummary(RunPlan(10, 5)))
    }
}
