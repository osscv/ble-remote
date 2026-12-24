package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class CoachTest {
    private val t0 = 1_000_000L

    private fun started(tasks: String?, level: String = "start:gentle", senses: Set<Sense> = setOf(Sense.CAMERA, Sense.MOTION)): GuideSession {
        val g = GuideSession(random = Random(1))
        g.senses = senses
        g.begin()
        val next = g.answer(AskOption("x", "len:20"), t0)
        if (senses.isEmpty()) assertEquals("start", next.ask?.id) else {
            assertEquals("tasks", next.ask?.id)
            assertEquals("start", g.answer(AskOption("x", tasks!!), t0).ask?.id)
        }
        g.answer(AskOption("x", level), t0)
        return g
    }

    @Test
    fun tasks_areGivenOnlyWhenChosen() {
        val with = started("tasks:on")
        val turn = with.checkIn(t0 + 30_000)
        assertNotNull(turn.task)
        assertTrue(turn.say!!.startsWith("Here's a task"))
        assertNull(turn.plan)
        assertEquals("how", started("tasks:off").checkIn(t0 + 30_000).ask?.id)
        assertEquals("how", started(null, senses = emptySet()).checkIn(t0 + 30_000).ask?.id)
    }

    @Test
    fun tasks_raiseTheLevelOnlyWithTheRewardAndNeverForAMiss() {
        val plain = started("tasks:on")
        plain.checkIn(t0 + 30_000)
        assertNull(plain.taskFinished(true, t0 + 50_000).plan)
        assertEquals(1, plain.tasksDone)

        val reward = started("tasks:up")
        reward.checkIn(t0 + 30_000)
        assertEquals(3, reward.taskFinished(true, t0 + 50_000).plan?.level)

        val missed = started("tasks:up")
        missed.checkIn(t0 + 30_000)
        assertNull(missed.taskFinished(false, t0 + 90_000).plan)
        assertEquals(0, missed.tasksDone)
        assertEquals(1, missed.tasksGiven)
        // Skipping and pausing drop the task.
        val skip = started("tasks:up")
        skip.checkIn(t0 + 30_000)
        skip.act(GuideAction.SkipTask, "Skip", t0 + 31_000)
        assertNull(skip.task)
    }

    @Test
    fun tasks_neverDelayTheEnd() {
        val g = started("tasks:up")
        val turn = g.checkIn(t0 + 30_000)
        assertEquals(t0 + 20 * 60_000L, turn.checkInAtMs)
        val end = g.checkIn(t0 + 20 * 60_000L)
        assertEquals("end", end.ask?.id)
        assertNull(g.task)
        assertTrue(g.checkIn(t0 + 21 * 60_000L).stop)
    }

    @Test
    fun tracker_countsHeldTimeAndForgivesSlips() {
        val tracker = TaskTracker(CoachTask(TaskKind.STILL, 10), 0)
        var t = 0L
        fun feed(movement: Float, seconds: Int) = repeat(seconds * 5) { t += 200; tracker.feed(Glimpse(movement = movement), t) }
        feed(0.05f, 6)
        feed(0.6f, 1) // a slip
        assertTrue(tracker.onTrack)
        assertEquals(TaskTracker.State.RUNNING, tracker.state)
        feed(0.05f, 5)
        assertEquals(TaskTracker.State.DONE, tracker.state)

        val never = TaskTracker(CoachTask(TaskKind.STILL, 10), 0)
        for (ms in 0L..40_000L step 200) never.feed(Glimpse(movement = 0.9f), ms)
        assertEquals(TaskTracker.State.MISSED, never.state)
        // Without a reading nothing counts either way.
        assertNull(TaskKind.LOOK.met(Glimpse(movement = 0.1f)))
    }

    @Test
    fun task_pickMatchesTheSenses() {
        val random = Random(3)
        repeat(50) {
            assertEquals(Sense.VOICE, CoachTask.pick(setOf(Sense.VOICE), null, it, random)!!.kind.needs)
            assertFalse(CoachTask.pick(Sense.entries.toSet(), TaskKind.STILL, 0, random)!!.kind == TaskKind.STILL)
        }
        assertNull(CoachTask.pick(emptySet(), null, 0, random))
    }

    private fun gesture(yaw: (Double) -> Float, pitch: (Double) -> Float): HeadGestures.Gesture? {
        val h = HeadGestures()
        val random = Random(5)
        for (ms in 0L..2_000L step 66) {
            val s = ms / 1000.0
            h.feed(yaw(s) + random.nextFloat() * 0.02f, pitch(s) + 0.6f + random.nextFloat() * 0.02f, ms)?.let { return it }
        }
        return null
    }

    @Test
    fun head_nodsAndShakes() {
        val still = { _: Double -> 0f }
        assertEquals(HeadGestures.Gesture.SHAKE, gesture({ (0.25 * sin(2 * PI * 1.6 * it)).toFloat() }, still))
        assertEquals(HeadGestures.Gesture.NOD, gesture(still, { (0.18 * sin(2 * PI * 1.6 * it)).toFloat() }))
        assertNull(gesture(still, still))
        // Looking to the side once is not a "no".
        assertNull(gesture({ if (it > 0.7) 0.5f else 0f }, still))
    }

    @Test
    fun yesNo_answersTheQuestionOnScreen() {
        val g = started(null, senses = emptySet())
        assertEquals("keep", g.yesNo(true)?.code)
        assertEquals("less", g.yesNo(false)?.code)
        g.checkIn(t0 + 30_000)
        assertEquals("less", g.yesNo(false)?.code)
        g.act(GuideAction.Pause, null, t0)
        assertEquals("resume", g.yesNo(true)?.code)
        assertNull(g.yesNo(false)) // stays paused
    }

    // --- What the model may do ---

    private fun reply(level: Int, ask: String = "Like this?") = GuidePrompt.Reply(level, null, null, "ok", ask, listOf("Yes", "Lovely"))

    @Test
    fun model_neverRaisesTheLevelUnasked() {
        val g = started(null, "start:medium", emptySet()) // level 5
        // Unclear answers such as "Lovely" used to let it go up.
        assertNull(g.applyReply(reply(7), g.read(AskOption("Lovely")), checkIn = false, nowMs = t0).plan)
        assertNull(g.applyReply(reply(7), g.read(AskOption("Yes")), checkIn = false, nowMs = t0).plan)
        // "Yes" to an offer of more is asking for more.
        g.applyReply(reply(5, "Shall I go a little stronger?"), GuideAction.Keep, checkIn = false, nowMs = t0)
        assertEquals(GuideAction.More(1), g.read(AskOption("Yes")))
        // A surprise goes up by one at most.
        assertEquals(6, g.applyReply(reply(9), GuideAction.Surprise, checkIn = false, nowMs = t0).plan?.level)
    }

    @Test
    fun model_continuesNoHigherThanBeforeThePause() {
        val g = started(null, "start:gentle", emptySet()) // level 2
        g.act(GuideAction.Pause, "Pause", t0)
        assertEquals(2, g.applyReply(reply(9), GuideAction.Resume(), checkIn = false, nowMs = t0).plan?.level)
    }

    @Test
    fun prompt_mentionsWhatIsNoticed() {
        val g = started("tasks:on")
        g.checkIn(t0 + 30_000)
        val prompt = GuidePrompt.build(g.snapshot(t0 + 31_000, Glimpse(face = true, movement = 0.02f, smile = 0.8f)), "x")
        assertTrue(prompt, prompt.contains("the person is in view, still, smiling"))
        assertTrue(prompt.contains("They are doing a task"))
    }
}
