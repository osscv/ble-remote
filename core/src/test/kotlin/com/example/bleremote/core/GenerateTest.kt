package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GenerateTest {

    private fun totalMs(spec: ProgramSpec, cap: Int = 100_000): Long =
        spec.expand(Random(1)).take(cap).sumOf { it.durationMs ?: error("open-ended step in $spec") }

    // --- Program length ---

    @Test
    fun limited_repeatsALoopUntilTimeIsUp() {
        val pulse = ProgramSpec.Custom("Pulse", listOf(SeqStep(8, 10), SeqStep(0, 5)), repeat = 0)
        val spec = ProgramSpec.Limited(pulse, 20 * 60)
        assertNull(spec.validate())
        assertEquals(20 * 60_000L, totalMs(spec))
        val steps = spec.expand(Random(1)).toList()
        assertEquals(160, steps.size) // 80 rounds of 15 s
        assertEquals("Pulse", spec.title)
    }

    @Test
    fun limited_cutsTheLastStepAndFillsOpenEnds() {
        val once = ProgramSpec.Custom("Once", listOf(SeqStep(3, 40)), repeat = 1)
        val cut = ProgramSpec.Limited(once, 100)
        assertEquals(listOf(40_000L, 40_000L, 20_000L), cut.expand(Random(1)).map { it.durationMs }.toList())
        assertEquals("round 2 · step 1 of 1", cut.expand(Random(1)).drop(1).first().progress)

        val hold = ProgramSpec.Ramp("Up", 1, 3, stepSeconds = 10, ending = RampEnding.HOLD)
        val filled = ProgramSpec.Limited(hold, 60).expand(Random(1)).toList()
        assertEquals(listOf(10_000L, 10_000L, 10_000L, 30_000L), filled.map { it.durationMs })
    }

    @Test
    fun limited_validatesAndRoundTrips() {
        val inner = ProgramSpec.RandomMix("Mix", listOf(2, 5, 8), 5, 20, totalMinutes = 0)
        val spec = ProgramSpec.Limited(inner, 600, "Mix · 10 min")
        assertEquals(spec, ProgramCodec.decode(ProgramCodec.encode(spec)))
        assertEquals("This program cannot have a length", ProgramSpec.Limited(ProgramSpec.Live(3), 60).validate())
        assertEquals("This program cannot have a length", ProgramSpec.Limited(spec, 60).validate())
        assertEquals("Length must be 1 s to 24 h", ProgramSpec.Limited(inner, 0).validate())
        assertTrue(spec.describe().endsWith("plays for 10 min"))
        assertEquals(600_000L, totalMs(spec))
    }

    @Test
    fun limited_previewIsExactOrOnePassRepeating() {
        val waves = Scenes.byId("waves")!!.spec
        val short = ProgramSpec.Limited(waves, 4 * 60).timeline()
        assertEquals(Timeline.Ending.STOPS, short.ending)
        assertEquals(240, short.totalSeconds)
        val long = ProgramSpec.Limited(Scenes.byId("pulses")!!.spec, 60 * 60).timeline()
        assertEquals(Timeline.Ending.LOOPS, long.ending)
    }

    @Test
    fun fit_stretchesOneShotProgramsKeepingTheirShape() {
        val spec = ProgramSpec.Custom("Shape", listOf(SeqStep(2, 30), SeqStep(6, 60), SeqStep(0, 10), SeqStep(9, 20)))
        val fitted = ProgramLength.fit(spec, 20 * 60) as ProgramSpec.Custom
        assertEquals(spec.steps.map { it.mode }, fitted.steps.map { it.mode })
        assertEquals(1200, fitted.roundSeconds)
        assertEquals(1, fitted.repeat)
        assertEquals(600, fitted.steps[1].seconds) // the longest step stays half
        // Squeezing works too.
        val squeezed = ProgramLength.fit(spec, 60) as ProgramSpec.Custom
        assertEquals(60, squeezed.roundSeconds)
        // Too many steps for the time: cut instead.
        assertTrue(ProgramLength.fit(spec, 3) is ProgramSpec.Limited)
    }

    @Test
    fun fit_givesEveryKindTheExactLength() {
        val specs = Scenes.all.map { it.spec } + listOf(
            ProgramSpec.Timer(Command.mode(4).code, runMinutes = 0),
            ProgramSpec.Ramp("R", 1, 9, 30, andBack = true, ending = RampEnding.STOP),
        )
        for (spec in specs) {
            for (seconds in listOf(90, 5 * 60, 17 * 60 + 3, 60 * 60)) {
                val fitted = ProgramLength.fit(spec, seconds)
                assertNull("${spec.name} $seconds", fitted.validate())
                assertEquals("${spec.name} $seconds", seconds, ProgramLength.seconds(fitted))
                assertEquals("${spec.name} $seconds", seconds * 1000L, totalMs(fitted))
                assertEquals(spec.name, fitted.name)
            }
        }
        // Fitting again replaces the old length instead of nesting.
        val twice = ProgramLength.fit(ProgramLength.fit(Scenes.byId("pulses")!!.spec, 600), 120)
        assertTrue(twice is ProgramSpec.Limited && twice.program !is ProgramSpec.Limited)
        assertEquals(120, ProgramLength.seconds(twice))
    }

    @Test
    fun lengths() {
        assertNull(ProgramLength.seconds(ProgramSpec.Live(3)))
        assertNull(ProgramLength.seconds(ProgramSpec.Custom("x", listOf(SeqStep(1, 5)), repeat = 0)))
        assertEquals(30, ProgramLength.seconds(ProgramSpec.Custom("x", listOf(SeqStep(1, 5)), repeat = 6)))
        assertEquals(10 * 60, ProgramLength.seconds(ProgramSpec.Timer(1, runMinutes = 10)))
        assertEquals("Waves · 20 min", ProgramLength.nameWith("Waves", 1200))
        assertEquals(ProgramSpec.MAX_NAME, ProgramLength.nameWith("x".repeat(60), 1200).length)
        assertEquals("20 min", SceneInfo.lengthLabel(ProgramSpec.Limited(Scenes.all.first().spec, 1200)))
    }

    // --- Scene generator ---

    @Test
    fun generator_hitsTheExactLengthWithValidScenes() {
        for (style in GenStyle.entries) {
            for (minutes in listOf(1, 3, 10, 25, 60, 180)) {
                for (variety in listOf(0f, 0.5f, 1f)) {
                    for (seed in 0L until 6L) {
                        val spec = SceneGenerator.generate(style, minutes, variety, seed)
                        val where = "$style $minutes min v=$variety seed=$seed"
                        assertNull(where, spec.validate())
                        assertEquals(where, minutes * 60, spec.roundSeconds)
                        assertEquals(where, 1, spec.repeat)
                        assertTrue(where, spec.steps.size <= ProgramSpec.MAX_STEPS)
                        assertTrue(where, spec.steps.filter { it.isPause }.all { it.seconds >= 3 })
                        assertTrue(where, !spec.steps.first().isPause)
                        for (i in 1 until spec.steps.size) assertNotEquals(where, spec.steps[i - 1].mode, spec.steps[i].mode)
                    }
                }
            }
        }
    }

    @Test
    fun generator_isRepeatableButVaries() {
        val a = SceneGenerator.generate(GenStyle.RHYTHM, 10, 0.6f, 42)
        assertEquals(a, SceneGenerator.generate(GenStyle.RHYTHM, 10, 0.6f, 42))
        val distinct = (0L until 10L).map { SceneGenerator.generate(GenStyle.RHYTHM, 10, 0.6f, it).steps }.toSet()
        assertTrue(distinct.size >= 9)
    }

    @Test
    fun generator_moreVarietyMeansMoreChange() {
        fun movement(v: Float) = (0L until 30L).sumOf { seed ->
            val steps = SceneGenerator.generate(GenStyle.GENTLE, 15, v, seed).steps
            steps.zipWithNext { a, b -> kotlin.math.abs(a.mode - b.mode) }.sum() + steps.size
        }
        assertTrue(movement(1f) > movement(0f) * 1.3)
    }

    @Test
    fun generator_stylesKeepTheirCharacter() {
        repeat(10) { seed ->
            val gentle = SceneGenerator.generate(GenStyle.GENTLE, 10, 1f, seed.toLong())
            assertTrue(gentle.steps.all { it.mode <= 5 })
            val intense = SceneGenerator.generate(GenStyle.INTENSE, 10, 0.3f, seed.toLong())
            assertTrue(SceneInfo.averageMode(intense) >= 6.0)
            val build = SceneGenerator.generate(GenStyle.BUILD, 10, 0.5f, seed.toLong())
            assertEquals(9, build.steps.last().mode)
            assertTrue(build.steps.first().mode <= 4)
        }
        assertTrue(SceneGenerator.generate(GenStyle.RHYTHM, 7, 0f, 3).name.endsWith(" · 7 min"))
        val shape = ProgramSpec.Custom("s", listOf(SeqStep(2, 10), SeqStep(0, 5), SeqStep(9, 10)))
        assertEquals("3 changes · 1 pause · Mode 2–9", SceneInfo.shape(shape))
    }

    // --- On-device AI scenes ---

    @Test
    fun aiScene_isParsedNamedAndFitted() {
        val answer = """
            Sure!
            SEQUENCE: mode 2 40 s, mode 5 20 s, pause 5 s, mode 7 30 s, mode 4 25 s ; repeat 1
            NAME: "Night Drive"
        """.trimIndent()
        val spec = AssistantPrompt.parseScene(answer, 12, "Fallback")
        assertNotNull(spec)
        spec!!
        assertEquals("Night Drive · 12 min", spec.name)
        assertEquals(720, spec.roundSeconds)
        assertEquals(listOf(2, 5, 0, 7, 4), spec.steps.map { it.mode })
        assertNull(AssistantPrompt.parseScene("I cannot help with that.", 10, "x"))
        assertNull(AssistantPrompt.parseScene("SEQUENCE: mode 3 10 s ; repeat 1", 10, "x")) // too plain
        val unnamed = AssistantPrompt.parseScene("SEQUENCE: mode 1 5 s, mode 9 5 s, mode 4 5 s, mode 6 5 s", 5, "Tide · 5 min")
        assertEquals("Tide · 5 min", unnamed?.name)
        val prompt = AssistantPrompt.scene(GenStyle.SURPRISE, 15, 0.9f, "storm, harbour")
        assertTrue(prompt.contains("15 minutes") && prompt.contains("storm, harbour") && prompt.contains("bold"))
    }

    // --- Live wave ---

    @Test
    fun liveWave_buildsPastNowAndNext() {
        val wave = LiveWave(
            history = listOf(WaveEvent(1_000, 3), WaveEvent(11_000, 0), WaveEvent(16_000, 7)),
            currentEndsAtMs = 26_000,
            upcoming = listOf(WaveStep(5, 10_000), WaveStep(2, null)),
            endsAfterUpcoming = false,
        )
        val (start, t) = wave.timeline(openEndMs = 60_000)!!
        assertEquals(1_000L, start)
        assertEquals(listOf(3, 0, 7, 5, 2), t.segments.map { it.mode })
        assertEquals(listOf(100, 50, 100, 100, 240), t.segments.map { it.seconds })
        assertNull(LiveWave(emptyList(), null, emptyList()).timeline(10))

        // An open-ended current step runs to the edge; a finished program drops to zero.
        val open = LiveWave(listOf(WaveEvent(0, 4)), null, emptyList()).timeline(5_000)!!.second
        assertEquals(listOf(TimelineSegment(4, 50)), open.segments)
        val ending = LiveWave(listOf(WaveEvent(0, 4)), 2_000, listOf(WaveStep(6, 1_000)), endsAfterUpcoming = true)
        assertEquals(listOf(4, 6, 0), ending.timeline(10_000)!!.second.segments.map { it.mode })

        // Many uneven steps still line up with real time.
        val events = (0 until 200).map { WaveEvent(it * 1_234L, 1 + it % 9) }
        val long = LiveWave(events, 200 * 1_234L, emptyList()).timeline(300_000)!!.second
        assertEquals((200 * 1_234L / LiveWave.UNIT_MS).toDouble(), long.totalSeconds.toDouble(), 1.0)
    }

    @Test
    fun liveWave_windowFitsTheStepLength() {
        val quick = LiveWave(listOf(WaveEvent(0, 3)), 10_000, List(9) { WaveStep(4, 10_000) })
        assertEquals(120_000L, quick.windowMs())
        val slow = LiveWave(listOf(WaveEvent(0, 3)), 600_000, List(3) { WaveStep(4, 600_000) })
        assertEquals(LiveWave.MAX_WINDOW_MS, slow.windowMs())
        assertEquals(LiveWave.DEFAULT_WINDOW_MS, LiveWave(listOf(WaveEvent(0, 3)), null, emptyList()).windowMs())
        val live = LiveWave((0 until 20).map { WaveEvent(it * 300L, it % 9) }, null, emptyList())
        assertEquals(LiveWave.MIN_WINDOW_MS, live.windowMs())
    }

    @Test
    fun stepCursor_peeksWithoutLosingSteps() {
        val spec = ProgramSpec.Custom("c", (1..9).map { SeqStep(it, 10) }, repeat = 1)
        val cursor = StepCursor(spec.expand(Random(1)))
        assertEquals(1, LiveWave.levelOf(cursor.next()!!))
        assertEquals(listOf(2, 3), cursor.peek(10, 15_000).map(LiveWave::levelOf)) // 20 s covers 15 s
        assertEquals(listOf(2, 3, 4), cursor.peek(3, 1_000_000).map(LiveWave::levelOf))
        assertTrue(!cursor.isFinished)
        val rest = generateSequence { cursor.next() }.map(LiveWave::levelOf).toList()
        assertEquals((2..9).toList(), rest)
        assertTrue(cursor.isFinished)
    }

    @Test
    fun nowPlaying_countsDownTheWholeProgram() {
        val state = SessionState(
            phase = SessionPhase.Active(Command.mode(4), startedAtMs = 50_000, endsAtMs = 60_000, title = "Waves"),
            programStartedAtMs = 0,
            programEndsAtMs = 600_000,
        )
        val np = NowPlaying.from(state, 300_000)
        assertEquals("05:00", np.clock)
        assertEquals(0.5f, np.progress!!, 0.001f)
        val paused = NowPlaying.from(
            state.copy(phase = SessionPhase.Paused(305_000, "Waves", "step 2 of 5", startedAtMs = 300_000)),
            300_000,
        )
        assertEquals("05:00", paused.clock)
        assertEquals("Paused, back in 00:05 · step 2 of 5", paused.detail)
    }
}
