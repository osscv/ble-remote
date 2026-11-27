package com.example.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveShapeTest {

    private fun curve(t: Timeline, width: Float = 300f, plateau: Float = 40f): Pair<List<WaveShape.Point>, FloatArray> {
        val p = WaveShape.points(t, width, plateau)
        return p to WaveShape.tangents(p)
    }

    private fun sample(points: List<WaveShape.Point>, m: FloatArray, width: Float) =
        (0..600).map { WaveShape.levelAt(points, m, width * it / 600) }

    @Test
    fun neverOvershoots_forEveryScene() {
        for (scene in Scenes.all) {
            for (width in listOf(120f, 300f, 600f)) {
                val (p, m) = curve(scene.spec.timeline(), width)
                for (i in 1 until p.size) assertTrue("${scene.id} x increases", p[i].x > p[i - 1].x)
                val min = p.minOf { it.level }
                val max = p.maxOf { it.level }
                for (v in sample(p, m, width)) {
                    assertTrue("${scene.id} $v below $min", v >= min - 0.001f)
                    assertTrue("${scene.id} $v above $max", v <= max + 0.001f)
                }
            }
        }
    }

    @Test
    fun shortStepsBecomeOneSmoothWave() {
        // 12 steps across 300 px are 25 px each: one centre point per step.
        val waves = Scenes.byId("waves")!!.spec.timeline()
        val (p, _) = curve(waves)
        assertEquals(1 + waves.segments.size + 1, p.size)
    }

    @Test
    fun rampsAreSmoothEvenWhenWide() {
        // 9 equal steps on a wide view: each is wide but only a ninth of the program.
        val buildUp = Scenes.byId("build_up")!!.spec.timeline()
        val (p, _) = curve(buildUp, width = 2000f)
        assertEquals(1 + buildUp.segments.size + 1, p.size)
    }

    @Test
    fun longStepsKeepPlateaus() {
        val t = Timeline(listOf(TimelineSegment(3, 100), TimelineSegment(7, 100)), Timeline.Ending.STOPS)
        val (p, m) = curve(t)
        // start, two per plateau, end at zero
        assertEquals(6, p.size)
        assertEquals(3f, WaveShape.levelAt(p, m, 75f), 0.001f)
        assertEquals(7f, WaveShape.levelAt(p, m, 225f), 0.001f)
        assertEquals(0f, p.last().level)
    }

    @Test
    fun endings() {
        val segs = listOf(TimelineSegment(2, 60), TimelineSegment(8, 60))
        assertEquals(0f, curve(Timeline(segs, Timeline.Ending.STOPS)).first.last().level)
        assertEquals(8f, curve(Timeline(segs, Timeline.Ending.LOOPS)).first.last().level)
        assertEquals(8f, curve(Timeline(segs, Timeline.Ending.HOLDS)).first.last().level)
    }

    @Test
    fun pausesDipToTheBaseline() {
        val t = Timeline(
            listOf(TimelineSegment(6, 100), TimelineSegment(0, 100), TimelineSegment(6, 100)),
            Timeline.Ending.HOLDS,
        )
        val (p, m) = curve(t)
        assertEquals(0f, WaveShape.levelAt(p, m, 150f), 0.001f)
    }

    @Test
    fun emptyTimelines() {
        assertTrue(WaveShape.points(Timeline(emptyList(), Timeline.Ending.STOPS), 100f, 40f).isEmpty())
        assertEquals(0, WaveShape.tangents(emptyList()).size)
    }

    @Test
    fun smoothingKeepsTheTrueRange() {
        val (p, _) = curve(Scenes.byId("pyramid")!!.spec.timeline(), width = 600f)
        assertEquals(9f, p.maxOf { it.level }, 0.001f)
        assertEquals(0f, p.minOf { it.level }, 0.001f) // stops at the end
    }

    @Test
    fun repeatedLoopsKeepTheirLongHolds() {
        val seq = Timeline(
            listOf(TimelineSegment(1, 120), TimelineSegment(3, 60), TimelineSegment(0, 20), TimelineSegment(6, 30)),
            Timeline.Ending.LOOPS,
        )
        val preview = seq.preview()
        val p = WaveShape.points(preview, 1000f, 40f, cycleSeconds = seq.totalSeconds)
        // The 2-minute step stays a plateau in every repeat: two points at level 1 per cycle.
        val cycles = preview.segments.size / seq.segments.size
        assertTrue(p.count { it.level == 1f } >= cycles * 2)
    }

    @Test
    fun pulsesAndPausesStayExact() {
        val t = Scenes.byId("tease")!!.spec.timeline()
        val (p, _) = curve(t, width = 600f)
        val levels = t.segments.map { it.mode.toFloat() }.toSet()
        // Every point is a real level: nothing was blurred.
        for (point in p) assertTrue("${point.level}", point.level in levels)
    }

    @Test
    fun loopsArePreviewedAsATrain() {
        val waves = Scenes.byId("waves")!!.spec.timeline()
        assertEquals(waves.segments.size * 2, waves.preview().segments.size)
        val pulses = Scenes.byId("pulses")!!.spec.timeline()
        assertEquals(12, pulses.preview().segments.size) // 2 steps × 6 cycles
        val once = Scenes.byId("short")!!.spec.timeline()
        assertEquals(once, once.preview())
        val random = Scenes.byId("surprise")!!.spec.timeline()
        assertEquals(random, random.preview())
    }
}
