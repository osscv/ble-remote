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
import kotlin.random.Random

class SessionTest {

    // --- STOP is final ---

    @Test
    fun gate_automaticSourcesCannotRestartAfterStop() {
        val gate = SessionGate()
        val tilt = gate.open()
        assertTrue(gate.mayContinue(tilt))
        gate.stopping()
        // The phone is still tilted, but its session is over: during the STOP packet and after it.
        assertFalse(gate.mayContinue(tilt))
        gate.closed()
        assertFalse(gate.mayContinue(tilt))
        // Another session does not let the old source back in.
        val scene = gate.open()
        assertFalse(gate.mayContinue(tilt))
        assertTrue(gate.mayContinue(scene))
    }

    @Test
    fun gate_newSessionReplacesTheOldAndSurvivesItsEnd() {
        val gate = SessionGate()
        val first = gate.open()
        gate.stopping()
        val second = gate.open() // started again while STOP was still being sent
        gate.closed() // the old STOP finishes
        assertTrue(gate.mayContinue(second))
        assertFalse(gate.mayContinue(first))
        assertFalse(gate.mayContinue(0))
        assertEquals(SessionGate.State.OPEN, gate.state)
    }

    @Test
    fun gate_aStartOnItsWayIsVoidAfterStop_butNotAfterTheOldOneEnds() {
        val gate = SessionGate()
        val first = gate.next
        assertEquals(first, gate.open())
        // The first one ends by itself in the moment the second is started.
        val second = gate.open()
        gate.ended(first)
        assertTrue(gate.mayContinue(second))
        // STOP, before that start has arrived anywhere.
        val before = gate.stops
        gate.stopping()
        assertFalse(gate.mayContinue(second))
        assertEquals(before + 1, gate.stops)
        gate.ended(second)
        gate.closed()
        assertEquals(SessionGate.State.IDLE, gate.state)
        assertEquals("ending by itself is not a STOP", before + 1, gate.stops)
        val third = gate.open()
        gate.ended(third)
        assertFalse(gate.mayContinue(third))
    }

    // --- Records ---

    @Test
    fun meter_measuresActiveTimeAveragesAndSteps() {
        val m = SessionMeter(startMs = 1_000, startedAtEpochMs = 77)
        m.title(1_000, "Waves")
        m.level(1_000, 3)
        m.level(61_000, 0) // paused for 30 s
        m.level(91_000, 6)
        m.title(100_000, "Pulses")
        val r = m.finish(121_000, EndReason.LIMIT, "id")!!
        assertEquals(120, r.totalSeconds)
        assertEquals(90, r.activeSeconds)
        assertEquals(4f, r.averageLevel, 0.01f)
        assertEquals(6, r.peakLevel)
        assertEquals("Waves", r.title)
        assertEquals(listOf(SeqStep(3, 60), SeqStep(0, 30), SeqStep(6, 30)), r.steps)
        assertNull(r.toProgram()!!.validate())
        // Too short to keep.
        assertNull(SessionMeter(0, 0).also { it.level(0, 5) }.finish(3_000, EndReason.STOPPED, "x"))
    }

    @Test
    fun meter_staysBoundedInBusySessions() {
        val m = SessionMeter(0, 0)
        m.title(0, "Live")
        val random = Random(4)
        var t = 0L
        repeat(20_000) {
            m.level(t, random.nextInt(0, 10))
            t += random.nextLong(200, 900)
        }
        val r = m.finish(t, EndReason.STOPPED, "x")!!
        assertTrue(r.steps.size <= ProgramSpec.MAX_STEPS)
        assertEquals((t / 1000).toDouble(), r.steps.sumOf { it.seconds }.toDouble(), 60.0)
        assertNotNull(r.toProgram())
    }

    @Test
    fun stats_weekStreakAndTotals() {
        val zone = ZoneId.of("Asia/Kuala_Lumpur")
        val today = LocalDate.of(2026, 12, 24) // a Thursday
        fun at(day: LocalDate, minutes: Int) = SessionRecord(
            id = "$day$minutes", startedAt = day.atTime(23, 30).atZone(zone).toInstant().toEpochMilli(),
            totalSeconds = minutes * 60, activeSeconds = minutes * 60, title = "x", averageLevel = 4f, peakLevel = 6,
        )
        val records = listOf(
            at(today.minusDays(1), 10), at(today.minusDays(2), 20), at(today.minusDays(3), 5),
            at(today.minusDays(5), 40),
        )
        val s = RecordStats.of(records, today, zone)
        assertEquals(listOf(5f, 20f, 10f, 0f, 0f, 0f, 0f), s.week)
        assertEquals(3, s.weekSessions)
        assertEquals(3, s.streakDays) // still alive: today is not over
        assertEquals(40f, s.longestMinutes, 0f)
        assertEquals(DayOfWeek.THURSDAY, s.today)
        assertEquals(3, s.weekDays)
        val tasks = RecordStats.of(listOf(at(today, 5).copy(tasksDone = 2, tasksGiven = 3), at(today.minusDays(9), 5).copy(tasksDone = 1, tasksGiven = 1)), today, zone)
        assertEquals(listOf(1, 2, 3, 3), listOf(tasks.weekDays, tasks.weekTasksDone, tasks.weekTasksGiven, tasks.tasksDone))
        assertEquals(mapOf(today to 12f), RecordStats.perDay(listOf(at(today, 5), at(today, 7)), zone))
        assertEquals(records, RecordCodec.decode(RecordCodec.encode(records)))
        assertTrue(RecordCodec.decode("not json").isEmpty())
        val csv = RecordCodec.csv(listOf(records[0].copy(title = "=1+1, \"a\"")), zone)
        assertTrue(csv, csv.contains("2026-12-23 23:30,10.0,10.0,\"'=1+1, \"\"a\"\"\",4.0,6,Stopped"))
    }

    @Test
    fun trainingLog_notesLabelsAndEntriesByHand() {
        val zone = ZoneId.of("Asia/Kuala_Lumpur")
        val day = LocalDate.of(2026, 12, 20)
        val now = LocalDate.of(2026, 12, 24).atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        val a = SessionRecord.byHand("a", day, zone, 25, " Walk ", 4, listOf("Finished", "Mine"), "Line one\n=two", now)
        assertEquals(mapOf(day to 25f), RecordStats.perDay(listOf(a), zone))
        assertEquals("Walk", a.title)
        assertTrue(a.noted && a.toProgram() == null)
        // Added in the morning for the same day: never in the future.
        val early = LocalDate.of(2026, 12, 24).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(early - 10 * 60_000L, SessionRecord.byHand("b", LocalDate.of(2026, 12, 24), zone, 10, "", 0, emptyList(), "", early).startedAt)

        val b = a.copy(id = "b", labels = listOf("mine"), feeling = 0, note = "=1+1")
        assertEquals(listOf("Mine" to 2, "Finished" to 1), TrainingLabels.counts(listOf(a, b)))
        assertEquals(listOf("Finished", "Mine"), TrainingLabels.merge(listOf("Finished"), listOf("finished", "Mine")))
        assertEquals("My word", TrainingLabels.clean("  My \n  word "))
        assertEquals(null, TrainingLabels.clean(" \n "))
        assertEquals(listOf(a, b), RecordCodec.decode(RecordCodec.encode(listOf(a, b))))
        val rows = RecordCodec.csv(listOf(a, b), zone).trim().lines()
        assertEquals(3, rows.size)
        assertTrue(rows[1], rows[1].endsWith(",4,\"Finished; Mine\",\"Line one =two\",Other,\"\",0"))
        assertTrue(rows[2], rows[2].endsWith(",,\"mine\",\"'=1+1\",Other,\"\",0"))
        // Entries from before there were notes still open.
        assertEquals(0, RecordCodec.decode("""[{"id":"x","startedAt":1,"totalSeconds":9,"activeSeconds":9,"title":"t","averageLevel":1.0,"peakLevel":2}]""")[0].feeling)
    }

    // --- Sharing ---

    @Test
    fun share_roundTripsAsFileAndCode() {
        val bundle = ShareBundle(
            programs = Scenes.all.map { it.spec } + ProgramSpec.Limited(Scenes.all.first().spec, 600),
            modeNames = mapOf(1 to "Soft", 9 to "Max"),
            settings = SharedSettings(runMinutes = 10),
        )
        for (text in listOf(ShareCodec.toFile(bundle), "Try this! ${ShareCodec.toCode(bundle)} :)")) {
            val back = ShareCodec.read(text)!!
            assertEquals(bundle, back.bundle)
            assertEquals(0, back.skipped)
        }
        assertTrue(ShareCodec.toFile(bundle).contains("\"format\": \"ble-remote\""))
        assertTrue(ShareCodec.toCode(ShareBundle(programs = listOf(Scenes.all.first().spec))).length < 400)
    }

    @Test
    fun share_dropsWhatIsInvalid() {
        val bad = """{"format":"ble-remote","version":1,"modeNames":{"3":"  Pulse that is far too long to fit  ","12":"no"},
            "programs":[{"type":"custom","name":"ok","steps":[{"mode":2,"seconds":5}]},
                        {"type":"custom","name":"bad","steps":[{"mode":12,"seconds":5}]},
                        {"type":"live","command":3}],
            "settings":{"runMinutes":-5,"maxSessionMinutes":999999},"deviceId":"zz"}"""
        val r = ShareCodec.read(bad)!!
        assertEquals(listOf("ok"), r.bundle.programs.map { it.name })
        assertEquals(2, r.skipped)
        assertEquals(setOf(3), r.bundle.modeNames.keys)
        assertTrue(r.bundle.modeNames[3]!!.length <= ModeNames.MAX_LENGTH)
        assertEquals(0, r.bundle.settings!!.runMinutes)
        assertEquals(RunPlan.MAX_MINUTES, r.bundle.settings!!.maxSessionMinutes)
        assertNull(r.bundle.deviceId)
        for (junk in listOf("", "hello", "{}", "BLR1.AAAA", """{"format":"other","programs":[]}""", "x".repeat(2_000_000))) {
            assertNull(junk.take(20), ShareCodec.read(junk))
        }
        // Nested far too deeply: refused, not crashed.
        val deep = """{"type":"limited","seconds":9,"program":""".repeat(20_000) + "{}" + "}".repeat(20_000)
        assertNull(ShareCodec.read(deep))
    }

    @Test
    fun share_refusesDataThatUnpacksToSomethingHuge() {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(out).use { z -> repeat(300) { z.write(ByteArray(100_000)) } }
        assertNull(ShareCodec.read("BLR1." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())))
    }

    // --- Refining ---

    @Test
    fun refine_readsTweaksButNotNewRequests() {
        assertEquals(listOf(Refinement.Stronger), Refinement.read("a bit stronger please"))
        assertEquals(listOf(Refinement.Softer, Refinement.Length(1200)), Refinement.read("softer and 20 minutes"))
        assertEquals(listOf(Refinement.Length(1800)), Refinement.read("make it 30 min"))
        assertEquals(listOf(Refinement.Slower, Refinement.Longer), Refinement.read("slower and longer"))
        assertEquals(listOf(Refinement.Softer), Refinement.read("too strong"))
        assertTrue(Refinement.read("start gentle and build up over 5 minutes, then hold it there").isEmpty())
        assertTrue(Refinement.read("mode 3 for 2 min").isEmpty())
        assertTrue(Refinement.read("gentle waves").isEmpty())
        assertTrue(Refinement.read("hello").isEmpty())
    }

    @Test
    fun refine_appliesAndKeepsNameAndLength() {
        val spec = SceneGenerator.generate(GenStyle.GENTLE, 10, 0.4f, 3)
        val stronger = Refinement.apply(spec, listOf(Refinement.Stronger))
        assertTrue(SceneInfo.averageMode(stronger) > SceneInfo.averageMode(spec) + 1)
        assertEquals(spec.name, stronger.name)
        for (change in listOf(Refinement.Stronger, Refinement.Softer, Refinement.Faster, Refinement.Slower)) {
            val r = Refinement.apply(spec, listOf(change))
            assertNull(r.validate())
            assertEquals("$change", 600, ProgramLength.seconds(r))
        }
        assertEquals(1200, ProgramLength.seconds(Refinement.apply(spec, listOf(Refinement.Length(1200)))))
        assertEquals(900, ProgramLength.seconds(Refinement.apply(spec, listOf(Refinement.Longer))))
        // Works on every built-in scene without breaking it.
        for (scene in Scenes.all) for (c in listOf(Refinement.Faster, Refinement.Slower, Refinement.Longer, Refinement.Shorter)) {
            assertNull("${scene.id} $c", Refinement.apply(Refinement.apply(scene.spec, listOf(c)), listOf(c)).validate())
        }
    }

    // --- Automatic starts ---

    @Test
    fun holdTrigger_ignoresShortBlips() {
        val t = HoldTrigger(onHoldMs = 1_000, offHoldMs = 5_000)
        assertNull(t.feed(true, 0))
        assertNull(t.feed(false, 500)) // a clap is not enough
        assertNull(t.feed(true, 600))
        assertEquals(HoldTrigger.Change.ON, t.feed(true, 1_700))
        assertNull(t.feed(false, 2_000))
        assertNull(t.feed(true, 4_000)) // a short silence keeps it on
        assertNull(t.feed(false, 4_100))
        assertEquals(HoldTrigger.Change.OFF, t.feed(false, 9_200))
    }

    private fun walk(meter: CadenceMeter, stepsPerMinute: Int, seconds: Int, from: Long = 0): Long {
        val random = Random(7)
        var t = from
        while (t < from + seconds * 1000L) {
            val phase = (t - from) / (60_000.0 / stepsPerMinute) * 2 * Math.PI
            val g = 9.81 + 2.6 * Math.sin(phase) + random.nextDouble(-0.3, 0.3)
            meter.feed(0.5f, 1f, kotlin.math.sqrt(g * g - 1.25).toFloat(), t)
            t += 20
        }
        return t
    }

    @Test
    fun cadence_countsWalkingAndRunning() {
        for (pace in listOf(80, 110, 160)) {
            val m = CadenceMeter()
            val end = walk(m, pace, 12)
            assertEquals("$pace", pace.toDouble(), m.stepsPerMinute(end).toDouble(), pace * 0.08)
        }
        assertTrue(CadenceMeter.level(80) < CadenceMeter.level(110) && CadenceMeter.level(110) < CadenceMeter.level(160))
        assertEquals(0, CadenceMeter.level(30))
        assertEquals(9, CadenceMeter.level(200))
    }

    @Test
    fun cadence_ignoresStandingStillAndFidgeting() {
        val still = CadenceMeter()
        for (t in 0L..12_000L step 20) still.feed(0f, 0.2f, 9.8f, t)
        assertEquals(0, still.stepsPerMinute(12_000))
        val fidget = CadenceMeter()
        val random = Random(2)
        var next = 0L
        for (t in 0L..12_000L step 20) {
            val jolt = t >= next
            if (jolt) next = t + random.nextLong(200, 2_600)
            fidget.feed(0f, 0f, if (jolt) 14f else 9.8f, t)
        }
        assertEquals(0, fidget.stepsPerMinute(12_000))
        // Stopping is noticed soon.
        val m = CadenceMeter()
        val end = walk(m, 110, 10)
        assertEquals(0, m.stepsPerMinute(end + 2_500))
    }

    @Test
    fun warmUp_risesSlowlyThenHolds() {
        val p = ProgramLength.warmUp(ProgramSpec.Timer(Command.mode(6).code, runMinutes = 10), "Wake-up")
        assertNull(p.validate())
        assertEquals(900, ProgramLength.seconds(p))
        val steps = p.expand(Random(1)).toList()
        assertEquals(listOf(1, 2, 3, 4, 5, 6), steps.take(6).map { (it as Step.Send).command.mode })
        assertEquals(900_000L, steps.sumOf { it.durationMs!! })
        assertEquals(StartTarget.Scene("waves"), StartTarget.decode(StartTarget.Scene("waves").encode()))
        assertNull(StartTarget.decode("scene:nope"))
    }

    @Test
    fun schedule_picksTheNextChosenDay() {
        val zone = ZoneId.of("Asia/Kuala_Lumpur")
        val now = ZonedDateTime.of(2026, 12, 24, 8, 0, 0, 0, zone) // Thursday
        assertEquals(LocalDate.of(2026, 12, 25), ScheduleCalc.next(now, 7, 0).toLocalDate())
        assertEquals(LocalDate.of(2026, 12, 24), ScheduleCalc.next(now, 9, 0).toLocalDate())
        val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        assertEquals(DayOfWeek.SATURDAY, ScheduleCalc.next(now, 7, 0, weekend).dayOfWeek)
        assertEquals(LocalDate.of(2026, 12, 31), ScheduleCalc.next(now, 7, 0, setOf(DayOfWeek.THURSDAY)).toLocalDate())
        assertEquals(weekend, ScheduleCalc.decodeDays(ScheduleCalc.encodeDays(weekend)))
        assertTrue(ScheduleCalc.decodeDays("9,x,").isEmpty())
    }
}
