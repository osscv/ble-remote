package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GuideTest {

    // --- Describe it: asking what is missing ---

    private fun ask(text: String, vararg answers: Pair<String, String>): Pair<List<String>, Clarifier.Facts> {
        var facts = Clarifier.factsFrom(text)
        val asked = mutableListOf<String>()
        val queue = answers.toMap()
        while (true) {
            val q = Clarifier.next(facts, asked.toSet()) ?: break
            asked += q.id
            facts = Clarifier.answer(facts, q.id, queue[q.id] ?: Clarifier.SKIP)
        }
        return asked to facts
    }

    @Test
    fun detailedDescriptionsNeedNoQuestions() {
        for (text in listOf(
            "mode 3 2 min, pause 20 s, mode 7 1 min, 3 times",
            "ramp 1 to 9, 30 s each, then hold",
            "start gentle and build up over 5 minutes, then hold",
            "waves 2 to 8 every 15 s",
            "random 2 4 6 every 10-30 s for 10 min",
            "SEQUENCE: mode 2 10 s, mode 5 10 s",
        )) {
            assertTrue(text, Clarifier.isDetailed(text))
        }
        for (text in listOf("something relaxing", "gentle waves", "surprise me", "20 minutes of something strong", "make it nice")) {
            assertFalse(text, Clarifier.isDetailed(text))
        }
    }

    @Test
    fun vagueDescriptionsAskWhatIsMissing() {
        assertEquals(listOf("length", "strength", "shape"), ask("make it nice").first)
        // Waves move, so the pace is asked too.
        assertEquals(listOf("length", "strength", "shape", "pace"), ask("make it nice", "shape" to "shape:waves").first)
        assertEquals(listOf("length", "pace"), ask("gentle waves").first)
        // Length and strength are in the text.
        assertEquals(listOf("shape"), ask("20 minutes of something strong").first)
        // "Build up" implies the shape.
        assertEquals(listOf("length"), ask("build up slowly").first)
        val facts = Clarifier.factsFrom("half an hour of calm waves between 2 and 5")
        assertEquals(1800, facts.lengthSeconds)
        assertEquals(2..5, facts.modes)
        assertEquals(Clarifier.Shape.WAVES, facts.shape)
        assertEquals(0, Clarifier.factsFrom("strong pulses until I stop").lengthSeconds)
    }

    @Test
    fun answersBuildTheRightProgramAtTheRightLength() {
        val (_, waves) = ask("something", "length" to "len:20", "strength" to "str:gentle", "shape" to "shape:waves", "pace" to "pace:slow")
        val spec = Clarifier.build(waves, "Something")
        assertNull(spec.validate())
        assertEquals(1200, ProgramLength.seconds(spec))
        val ramp = (spec as ProgramSpec.Limited).program as ProgramSpec.Ramp
        assertEquals(1, ramp.fromMode)
        assertEquals(3, ramp.toMode)
        assertEquals(30, ramp.stepSeconds)

        val (_, endless) = ask("strong pulses", "length" to "len:0", "pace" to "pace:fast")
        val pulses = Clarifier.build(endless, "Strong pulses") as ProgramSpec.Custom
        assertEquals(0, pulses.repeat)
        assertEquals(listOf(9, 7), pulses.steps.map { it.mode })
        assertNull(ProgramLength.seconds(pulses))

        // Everything skipped: medium, steady, 15 minutes.
        val (_, nothing) = ask("anything")
        val plain = Clarifier.build(nothing, "Anything") as ProgramSpec.Custom
        assertEquals(listOf(SeqStep(5, 900)), plain.steps)

        // Every combination is valid and has the chosen length.
        for (str in Clarifier.Strength.entries) for (shape in Clarifier.Shape.entries) for (pace in Clarifier.Pace.entries) {
            for (len in listOf(0, 300, 1800)) {
                val f = Clarifier.Facts(lengthSeconds = len, strength = str, shape = shape, pace = pace)
                val built = Clarifier.build(f, "x")
                assertNull("$f", built.validate())
                assertEquals("$f", if (len == 0) null else len, ProgramLength.seconds(built))
            }
        }
    }

    @Test
    fun typedAnswersAreReadAndKeptForTheAi() {
        var f = Clarifier.Facts()
        f = Clarifier.answer(f, "length", null, "about 45 minutes please")
        assertEquals(2700, f.lengthSeconds)
        f = Clarifier.answer(f, "strength", null, "somewhere between 3 and 6")
        assertEquals(3..6, f.modes)
        f = Clarifier.answer(f, "shape", null, "like a heartbeat")
        assertNull(f.shape) // not understood by the rules…
        assertTrue(Clarifier.details(f).contains("like a heartbeat")) // …but passed on
        assertEquals("lasts 45 min, modes 3 to 6, also: about 45 minutes please; somewhere between 3 and 6; like a heartbeat", Clarifier.details(f))
    }

    // --- The guide ---

    private val t0 = 1_000_000L

    private fun started(level: String = "start:gentle", minutes: Int = 20): GuideSession {
        val g = GuideSession(random = Random(1))
        val first = g.begin()
        assertEquals("length", first.ask?.id)
        assertNull(first.plan)
        val second = g.answer(AskOption("x", "len:$minutes"), t0)
        assertEquals("start", second.ask?.id)
        assertNull(g.plan)
        val third = g.answer(AskOption("x", level), t0)
        assertNotNull(third.plan)
        return g
    }

    @Test
    fun guide_asksLengthAndStartBeforePlaying() {
        val g = started()
        assertEquals(GuidePlan(2), g.plan)
        assertEquals(t0, g.startedAtMs)
        assertEquals(20 * 60_000L, g.lengthMs)
        assertEquals(ProgramSpec.Live(Command.mode(2).code, GuidePlan.NAME), g.plan!!.program())
    }

    @Test
    fun guide_answersChangeWhatPlays() {
        val g = started("start:medium")
        assertEquals(6, g.act(GuideAction.More(), "More", t0).plan?.level)
        assertEquals(4, g.act(GuideAction.Less(2), "Much less", t0).plan?.level)
        val keep = g.act(GuideAction.Keep, "Just right", t0)
        assertNull(keep.plan)
        val waves = g.act(GuideAction.Pattern(GuidePattern.WAVES), "Waves", t0)
        assertEquals(GuidePlan(4, GuidePattern.WAVES), waves.plan)
        val ramp = waves.plan!!.program() as ProgramSpec.Ramp
        assertEquals(2 to 6, ramp.fromMode to ramp.toMode)
        assertEquals(GuideSpeed.FAST, g.act(GuideAction.Faster, "Faster", t0).plan?.speed)
        // Pause and resume where it was.
        val paused = g.act(GuideAction.Pause, "Pause", t0)
        assertTrue(paused.plan!!.paused)
        assertEquals("paused", paused.ask?.id)
        assertNull(paused.checkInAtMs)
        assertEquals(4, g.act(GuideAction.Resume(), "Continue", t0).plan?.level)
        assertTrue(g.act(GuideAction.Stop, "Stop", t0).stop)
    }

    @Test
    fun guide_staysWithinLimits() {
        val g = started("start:strong")
        g.act(GuideAction.More(2), null, t0)
        assertEquals(9, g.plan!!.level)
        assertNull(g.act(GuideAction.More(), null, t0).plan) // already the strongest
        g.act(GuideAction.Level(1), null, t0)
        val gentlest = g.act(GuideAction.Less(), null, t0)
        assertNull(gentlest.plan)
        assertEquals("gentlest", gentlest.ask?.id)
        // A surprise never jumps up by more than one level.
        repeat(30) {
            val before = g.plan!!.level
            val s = g.act(GuideAction.Surprise, null, t0).plan!!
            assertTrue(s.level <= before + 1)
        }
    }

    @Test
    fun guide_checksInWithoutRaisingAndWrapsUpOnTime() {
        val g = started(minutes = 10)
        val level = g.plan!!.level
        var now = t0
        // Unanswered check-ins never change what plays.
        repeat(5) {
            now += 30_000
            val t = g.checkIn(now)
            assertNull(t.plan)
            assertFalse(t.stop)
        }
        assertEquals(level, g.plan!!.level)
        // Time is up: it eases off and asks; no answer ends it.
        val end = g.checkIn(t0 + 10 * 60_000L)
        assertEquals("end", end.ask?.id)
        assertTrue(end.plan!!.level <= level)
        assertTrue(g.checkIn(t0 + 10 * 60_000L + 30_000).stop)
    }

    @Test
    fun guide_extendsWhenAsked() {
        val g = started(minutes = 10)
        g.checkIn(t0 + 10 * 60_000L)
        val more = g.answer(AskOption("5 more min", "extend:5"), t0 + 10 * 60_000L)
        assertFalse(more.stop)
        assertEquals(GuidePlan(2), g.plan) // back to where it was
        assertFalse(g.checkIn(t0 + 12 * 60_000L).stop)
        assertEquals("end", g.checkIn(t0 + 15 * 60_000L).ask?.id)
    }

    @Test
    fun guide_readsTypedAnswers() {
        fun read(text: String, ask: String? = null) = GuideAction.fromText(text, ask)
        assertEquals(GuideAction.Stop, read("ok that's enough"))
        assertEquals(GuideAction.Pause, read("wait a sec"))
        assertEquals(GuideAction.Less(1), read("too strong!"))
        assertEquals(GuideAction.Less(1), read("back off a little"))
        assertEquals(GuideAction.More(2), read("much more"))
        assertEquals(GuideAction.More(1), read("a bit stronger please"))
        assertEquals(GuideAction.Level(7), read("go to level 7"))
        assertEquals(GuideAction.Pattern(GuidePattern.WAVES), read("can you do waves"))
        assertEquals(GuideAction.Slower, read("slower"))
        assertEquals(GuideAction.Surprise, read("up to you"))
        assertEquals(GuideAction.Keep, read("perfect"))
        assertNull(read("yes"))
        assertNull(read("hmm"))
        assertEquals(GuideAction.Length(45), read("45 minutes", "length"))
        assertEquals(GuideAction.Length(0), read("as long as I want", "length"))
        assertEquals(GuideAction.Start(2), read("start soft", "start"))
        assertEquals(GuideAction.Extend(5), read("yes please", "end"))
        val g = started()
        val unclear = g.answerText("hmm", t0)
        assertNull(unclear.plan)
        assertTrue(unclear.say!!.startsWith("Sorry"))
    }

    // --- The model running the guide ---

    @Test
    fun prompt_hasStateAndConversation() {
        val g = started(minutes = 20)
        g.act(GuideAction.More(), "More", t0)
        val prompt = GuidePrompt.build(g.snapshot(t0 + 6 * 60_000L), "The person answered: \"faster please\"")
        assertTrue(prompt.contains("level 3, steady, medium speed, 6 min of 20 min played"))
        assertTrue(prompt.contains("Person: More"))
        assertTrue(prompt.contains("faster please"))
        assertTrue(prompt.contains("OPTIONS:"))
    }

    @Test
    fun reply_isParsedAndCleaned() {
        val reply = GuidePrompt.parse(
            """
            **LEVEL:** 6
            PATTERN: Waves
            SPEED: fast
            SAY: "Turning it up a touch with waves."
            ASK: How does that feel?
            OPTIONS: More | Just right | Less | Pause | Something else
            """.trimIndent(),
        )!!
        assertEquals(6, reply.level)
        assertEquals(GuidePattern.WAVES, reply.pattern)
        assertEquals(GuideSpeed.FAST, reply.speed)
        assertEquals("Turning it up a touch with waves.", reply.say)
        assertEquals(listOf("More", "Just right", "Less", "Pause"), reply.options)
        assertNull(GuidePrompt.parse("I'm sorry, I can't help with that."))
    }

    @Test
    fun reply_isLimitedForSafety() {
        val g = started("start:medium") // level 5
        fun reply(level: Int) = GuidePrompt.Reply(level, null, null, "ok", "Like this?", listOf("Yes", "No"))
        // Asked for more: at most two up.
        assertEquals(7, g.applyReply(reply(9), GuideAction.More(), checkIn = false, nowMs = t0).plan?.level)
        // "Just right" never goes up.
        assertNull(g.applyReply(reply(9), GuideAction.Keep, checkIn = false, nowMs = t0).plan)
        // A named level is followed.
        assertEquals(2, g.applyReply(reply(9), GuideAction.Level(2), checkIn = false, nowMs = t0).plan?.level)
        // Check-ins change nothing.
        val t = g.applyReply(reply(8), null, checkIn = true, nowMs = t0)
        assertNull(t.plan)
        assertEquals("ai", t.ask?.id)
        assertEquals(listOf("Yes", "No"), t.ask?.options?.map { it.label })
        // Pausing is always allowed.
        assertTrue(g.applyReply(reply(0), GuideAction.Keep, checkIn = false, nowMs = t0).plan!!.paused)
    }
}
