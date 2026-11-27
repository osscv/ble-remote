package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelTest {

    @Test
    fun deviceIdParsing() {
        assertEquals("77628BA512", DeviceId.DEFAULT.hex)
        assertEquals(DeviceId.DEFAULT, DeviceId.parse("77628ba512"))
        assertEquals(DeviceId.DEFAULT, DeviceId.parse(" 77:62:8B:A5:12 "))
        assertEquals(DeviceId.DEFAULT, DeviceId.parse("77-62-8b-a5-12"))
        assertNull(DeviceId.parse(""))
        assertNull(DeviceId.parse(null))
        assertNull(DeviceId.parse("77628BA5"))
        assertNull(DeviceId.parse("77628BA51200"))
        assertNull(DeviceId.parse("77628BA51Z"))
    }

    @Test
    fun deviceIdBytesAreDefensiveCopies() {
        val id = DeviceId.parse("0102030405")!!
        id.bytes[0] = 9
        assertEquals("0102030405", id.hex)
    }

    @Test
    fun commandCodes() {
        assertEquals(0x00, Command.STOP_ALL.code)
        for (n in 1..9) assertEquals(n, Command.mode(n).code)
        assertEquals(0x30, Command.stop(Channel.CH1).code)
        assertEquals(0x39, Command.mode(9, Channel.CH1).code)
        assertEquals(0x40, Command.stop(Channel.CH2).code)
        assertEquals(0x41, Command.mode(1, Channel.CH2).code)
    }

    @Test
    fun commandLabels() {
        assertEquals("STOP", Command.STOP_ALL.label)
        assertEquals("Mode 3", Command.mode(3).label)
        assertEquals("Ch 1 Mode 2", Command(0x32).label)
        assertEquals("Ch 2 STOP", Command(0x40).label)
        assertEquals("Command 0x20", Command(0x20).label)
        assertTrue(Command(0x30).isStop)
        assertFalse(Command(0x05).isStop)
        assertEquals(5, Command(0x45).mode)
        assertEquals(Channel.CH2, Command(0x45).channel)
    }

    @Test(expected = IllegalArgumentException::class)
    fun modeOutOfRange() {
        Command.mode(10)
    }

    @Test(expected = IllegalArgumentException::class)
    fun commandOutOfRange() {
        Command(0x100)
    }

    @Test
    fun runPlanSemantics() {
        assertTrue(RunPlan(0, 0).isUnlimited)
        assertTrue(RunPlan(0, 5).isUnlimited)
        assertFalse(RunPlan(0, 5).repeats)
        assertFalse(RunPlan(10, 0).repeats)
        assertTrue(RunPlan(10, 5).repeats)
        assertEquals(600_000L, RunPlan(10, 5).runMillis)
        assertEquals(300_000L, RunPlan(10, 5).pauseMillis)
    }

    @Test
    fun runPlanParsing() {
        assertEquals(0, RunPlan.parseMinutes(""))
        assertEquals(0, RunPlan.parseMinutes(null))
        assertEquals(15, RunPlan.parseMinutes(" 15 "))
        assertEquals(RunPlan.MAX_MINUTES, RunPlan.parseMinutes("1440"))
        assertNull(RunPlan.parseMinutes("1441"))
        assertNull(RunPlan.parseMinutes("-1"))
        assertNull(RunPlan.parseMinutes("abc"))
    }

    @Test
    fun durations() {
        assertEquals("00:00", Durations.countdown(0))
        assertEquals("00:01", Durations.countdown(1))
        assertEquals("05:00", Durations.countdown(300_000))
        assertEquals("04:59", Durations.countdown(299_000))
        assertEquals("1:00:00", Durations.countdown(3_600_000))
        assertEquals("00:59", Durations.elapsed(59_999))
        assertEquals("00:00", Durations.countdown(-5_000))
    }

    @Test
    fun statusText() {
        val plan = RunPlan(5, 10)
        val active = SessionPhase.Active(Command.mode(3), plan, 2, startedAtMs = 0, endsAtMs = 300_000)
        assertEquals("Mode 3 active · 04:00 left · cycle 2", StatusFormatter.status(active, 60_000))

        val once = SessionPhase.Active(Command.mode(1), RunPlan(5, 0), 1, 0, 300_000)
        assertEquals("Mode 1 active · 05:00 left", StatusFormatter.status(once, 0))

        val unlimited = SessionPhase.Active(Command.mode(9), RunPlan.UNLIMITED, 1, 1_000, null)
        assertEquals("Mode 9 active · no time limit · 01:00", StatusFormatter.status(unlimited, 61_000))

        val paused = SessionPhase.Paused(Command.mode(3), plan, 1, resumesAtMs = 600_000)
        assertEquals("Paused · Mode 3 resumes in 10:00", StatusFormatter.status(paused, 0))

        assertEquals("Sending STOP · 3s", StatusFormatter.status(SessionPhase.Stopping(3_000), 0))
        assertEquals("Idle", StatusFormatter.status(SessionPhase.Idle, 0))
    }

    @Test
    fun planSummary() {
        assertEquals("Runs until you tap STOP.", StatusFormatter.planSummary(RunPlan(0, 3)))
        assertEquals("Runs 1 minute, then sends STOP and stays off.", StatusFormatter.planSummary(RunPlan(1, 0)))
        assertEquals(
            "Runs 5 minutes, pauses 10 minutes, repeats until STOP.",
            StatusFormatter.planSummary(RunPlan(5, 10)),
        )
    }
}
