package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionTest {

    // --- Scenes ---

    @Test
    fun scenesAreValidAndUnique() {
        assertTrue(Scenes.all.size >= 15)
        assertEquals(Scenes.all.size, Scenes.all.map { it.id }.toSet().size)
        for (scene in Scenes.all) assertNull(scene.title, scene.spec.validate())
        assertEquals("Waves", Scenes.byId("waves")!!.title)
        for (category in SceneCategory.entries) assertTrue(category.label, Scenes.inCategory(category).isNotEmpty())
        assertEquals(Scenes.all.size, Scenes.inCategory(null).size)
    }

    @Test
    fun sceneInfo() {
        val gentle = Scenes.byId("drift")!!
        val strong = Scenes.byId("peak")!!
        assertEquals(1, gentle.strength)
        assertEquals(3, strong.strength)
        assertEquals("Strong", SceneInfo.strengthLabel(strong.spec))
        assertEquals("Loops", SceneInfo.lengthLabel(Scenes.byId("waves")!!.spec))
        assertEquals("5 min", SceneInfo.lengthLabel(Scenes.byId("intervals")!!.spec))
        assertEquals("4:30 min, then holds", SceneInfo.lengthLabel(Scenes.byId("build_up")!!.spec))
        assertEquals("Until STOP", SceneInfo.lengthLabel(Scenes.byId("surprise")!!.spec))
        assertEquals("3 min", SceneInfo.lengthLabel(Scenes.byId("short")!!.spec))
    }

    @Test
    fun sceneTuning() {
        val seq = ProgramSpec.Custom("A", listOf(SeqStep(8, 30), SeqStep(0, 10), SeqStep(2, 1)), repeat = 2)
        assertEquals(seq, SceneTuning.tune(seq, Strength.ORIGINAL, Pace.ORIGINAL))
        val stronger = SceneTuning.tune(seq, Strength.STRONGER, Pace.SHORTER) as ProgramSpec.Custom
        assertEquals("A (stronger, shorter)", stronger.name)
        assertEquals(listOf(SeqStep(9, 15), SeqStep(0, 5), SeqStep(4, 1)), stronger.steps)
        assertEquals(2, stronger.repeat)

        val ramp = SceneTuning.tune(ProgramSpec.Ramp("R", 1, 5, 30), Strength.SOFTER, Pace.LONGER) as ProgramSpec.Ramp
        assertEquals(1, ramp.fromMode)
        assertEquals(3, ramp.toMode)
        assertEquals(60, ramp.stepSeconds)

        val mix = SceneTuning.tune(ProgramSpec.RandomMix("M", listOf(7, 8, 9), 5, 20, 3), Strength.STRONGER, Pace.LONGER)
            as ProgramSpec.RandomMix
        assertEquals(listOf(9), mix.modes)
        assertEquals(10, mix.minSeconds)
        assertEquals(40, mix.maxSeconds)
        assertEquals(6, mix.totalMinutes)

        for (scene in Scenes.all) for (s in Strength.entries) for (p in Pace.entries) {
            assertNull("${scene.id} $s $p", SceneTuning.tune(scene.spec, s, p).validate())
        }
    }

    // --- Live program ---

    @Test
    fun liveProgram() {
        assertEquals(listOf(Step.Send(Command(3), null)), ProgramSpec.Live(3).expand().toList())
        assertEquals(listOf(Step.Pause(null, "paused")), ProgramSpec.Live(0).expand().toList())
        assertNull(ProgramSpec.Live(0).validate())
        assertNotNull(ProgramSpec.Live(0x40).validate())
        assertEquals(ProgramSpec.Live(5), ProgramCodec.decode(ProgramCodec.encode(ProgramSpec.Live(5))))
    }

    @Test
    fun openEndedPauseShowsNoClock() {
        val np = NowPlaying.from(SessionState(SessionPhase.Paused(null, title = "Live", progress = "paused")), 0)
        assertEquals("Live", np.title)
        assertNull(np.clock)
        assertNull(np.progress)
        assertEquals("Live · Paused · paused", StatusFormatter.status(SessionPhase.Paused(null, "Live", "paused"), 0))
    }

    // --- Live levels ---

    @Test
    fun tiltLevels() {
        assertEquals(0, LiveLevels.fromTilt(5f, -1))
        assertEquals(1, LiveLevels.fromTilt(16f, -1))
        assertEquals(9, LiveLevels.fromTilt(80f, -1))
        val mid = LiveLevels.fromTilt(45f, -1)
        assertEquals(5, mid)
        // Small wobbles keep the current level.
        assertEquals(5, LiveLevels.fromTilt(48f, 5))
        assertEquals(6, LiveLevels.fromTilt(55f, 5))
    }

    @Test
    fun tiltAngleFromGravity() {
        assertEquals(0f, LiveLevels.tiltAngle(0f, 0f, 9.81f), 0.5f)
        assertEquals(90f, LiveLevels.tiltAngle(0f, 9.81f, 0f), 0.5f)
        assertEquals(45f, LiveLevels.tiltAngle(0f, 6.94f, 6.94f), 0.5f)
        assertEquals(0f, LiveLevels.tiltAngle(0f, 0f, -9.81f), 0.5f) // face down counts as flat
    }

    @Test
    fun soundLevels() {
        assertEquals(0, LiveLevels.fromSound(-80f, 0.5f, -1))
        assertEquals(9, LiveLevels.fromSound(-5f, 0.5f, -1))
        // More sensitive: the same quiet sound gives a higher level.
        assertTrue(LiveLevels.fromSound(-50f, 1f, -1) > LiveLevels.fromSound(-50f, 0f, -1))
        assertEquals(-90f, LiveLevels.rmsDb(ShortArray(100)), 0.01f)
        assertEquals(0f, LiveLevels.rmsDb(ShortArray(100) { Short.MAX_VALUE }), 0.1f)
    }

    @Test
    fun stabilizerWaitsForSteadyLevel() {
        val s = LevelStabilizer(300)
        assertEquals(4, s.feed(4, 0) ?: s.feed(4, 300))
        assertNull(s.feed(5, 400))
        assertNull(s.feed(4, 500)) // back to the current level before 300 ms
        assertNull(s.feed(6, 600))
        assertEquals(6, s.feed(6, 900))
        assertEquals(6, s.current)
    }

    @Test
    fun recorderBuildsSteps() {
        val r = LiveRecorder()
        r.start(0, 0)
        r.record(1_000, 3)
        r.record(3_000, 3)
        r.record(3_200, 7) // too short, folded into the step before
        r.record(3_500, 5)
        r.record(6_000, 0)
        r.record(8_000, 4)
        val steps = r.stop(9_000)
        assertEquals(listOf(SeqStep(3, 3), SeqStep(5, 3), SeqStep(0, 2), SeqStep(4, 1)), steps)
        assertFalse(r.isRecording)
        assertTrue(LiveRecorder.toSteps(listOf(0L to 0), 5_000).isEmpty())
    }

    @Test
    fun shakeNeedsTwoStrongJolts() {
        val d = ShakeDetector()
        assertFalse(d.feed(0f, 0f, 9.81f, 0)) // resting
        assertFalse(d.feed(30f, 0f, 9.81f, 100)) // one jolt
        assertTrue(d.feed(0f, 30f, 9.81f, 300)) // second jolt in time
        assertFalse(d.feed(30f, 0f, 9.81f, 500)) // cooldown
        assertFalse(d.feed(30f, 0f, 9.81f, 5_000))
        assertFalse(d.feed(30f, 0f, 9.81f, 6_000)) // too far apart
    }

    // --- Describing programs ---

    private fun parse(text: String, names: ModeNames = ModeNames.DEFAULT) = ProgramText.parse(text, names, "T")

    @Test
    fun describe_sequence() {
        assertEquals(
            ProgramSpec.Custom("T", listOf(SeqStep(3, 120), SeqStep(0, 20), SeqStep(6, 60)), repeat = 3),
            parse("Mode 3 for 2 minutes, pause 20 seconds, mode 6 for 1 min, repeat 3 times"),
        )
        assertEquals(
            ProgramSpec.Custom("T", listOf(SeqStep(1, 120), SeqStep(3, 60)), repeat = 0),
            parse("1 2m -> 3 1m, loop"),
        )
    }

    @Test
    fun describe_sequenceWithWordsAndNames() {
        val names = ModeNames(mapOf(4 to "Pulse"))
        assertEquals(
            ProgramSpec.Custom("T", listOf(SeqStep(2, 300), SeqStep(4, 60), SeqStep(9, 30)), repeat = 2),
            parse("gentle for five minutes then pulse for a minute then max for 30 s, twice", names),
        )
    }

    @Test
    fun describe_ramp() {
        assertEquals(
            ProgramSpec.Ramp("T", 1, 9, 30, ending = RampEnding.HOLD),
            parse("ramp 1 to 9, 30 s each, then hold"),
        )
        assertEquals(
            ProgramSpec.Ramp("T", 1, 9, 34, ending = RampEnding.HOLD),
            parse("start gentle and build up over 5 minutes, then hold it"),
        )
        assertEquals(
            ProgramSpec.Ramp("T", 2, 8, 15, andBack = true, ending = RampEnding.REPEAT),
            parse("waves from 2 to 8 every 15 seconds"),
        )
        val down = parse("cool down slowly") as ProgramSpec.Ramp
        assertTrue(down.fromMode > down.toMode)
    }

    @Test
    fun describe_random() {
        assertEquals(
            ProgramSpec.RandomMix("T", listOf(2, 4, 6), 10, 30, 10),
            parse("random 2, 4 and 6 every 10-30 s for 10 minutes"),
        )
        assertEquals(
            ProgramSpec.RandomMix("T", listOf(6, 7, 8, 9), 60, 120, 0),
            parse("surprise me with strong changes every 1 to 2 min until stop"),
        )
    }

    @Test
    fun describe_rejectsNonsense() {
        assertNull(parse(""))
        assertNull(parse("hello there"))
        assertNull(parse("pause for 5 minutes"))
        assertEquals("Start gentle build up", ProgramText.titleFrom("start gentle build up over 5 minutes"))
    }

    @Test
    fun assistantAnswers() {
        val prompt = AssistantPrompt.build("something calm", ModeNames(mapOf(2 to "Low")))
        assertTrue(prompt.contains("\"Low\" is mode 2"))
        assertTrue(prompt.trimEnd().endsWith("Request: something calm"))

        val ramp = AssistantPrompt.parseAnswer("Sure!\nRAMP: from 2 to 7, 20 s per step, up, then stop\n", name = "Calm")
        assertEquals(ProgramSpec.Ramp("Calm", 2, 7, 20), ramp)

        val seq = AssistantPrompt.parseAnswer("**SEQUENCE: mode 8 10 s, mode 2 5 s ; repeat forever**", name = "B")
        assertEquals(ProgramSpec.Custom("B", listOf(SeqStep(8, 10), SeqStep(2, 5)), repeat = 0), seq)

        val random = AssistantPrompt.parseAnswer("RANDOM: modes 5 6 7, every 10-40 s, for 10 min", name = "R")
        assertEquals(ProgramSpec.RandomMix("R", listOf(5, 6, 7), 10, 40, 10), random)

        val json = AssistantPrompt.parseAnswer(
            """Here: {"type":"ramp","name":"x","fromMode":3,"toMode":6,"stepSeconds":10}""",
            name = "J",
        )
        assertEquals(ProgramSpec.Ramp("J", 3, 6, 10), json)
        assertNull(AssistantPrompt.parseAnswer("I cannot help with that.", name = "N"))
    }
}
