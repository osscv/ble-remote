package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import kotlin.math.PI
import kotlin.math.sin

class AssistantTest {

    private val titles = Scenes.all.map { it.title } + listOf("Rainy Sunday")
    private fun read(text: String) = AssistantAction.read(text, ModeNames(mapOf(4 to "Purr")), titles)

    @Test
    fun actions_areReadFromPlainWords() {
        assertEquals(AssistantAction.Stop, read("Stop!"))
        assertEquals(AssistantAction.Stop, read("turn it off please"))
        assertEquals(AssistantAction.More, read("a bit stronger"))
        assertEquals(AssistantAction.Less, read("too strong"))
        assertEquals(AssistantAction.Level(3, 10), read("start mode 3 for 10 minutes"))
        assertEquals(AssistantAction.Level(4), read("purr"))
        assertEquals(AssistantAction.Play("Waves", 20), read("play waves for 20 min"))
        assertEquals(AssistantAction.Play("Rainy Sunday"), read("start rainy sunday"))
        assertEquals(AssistantAction.Create(GenStyle.GENTLE, 30), read("make me a calm new scene for 30 minutes"))
        assertEquals(AssistantAction.AutoStop(45), read("set auto stop to 45 min"))
        assertEquals(AssistantAction.Rename(3, "Thunder"), read("rename mode 3 to thunder"))
        assertEquals(AssistantAction.WaitFor(AutoTrigger.NOISE), read("start when it gets noisy"))
        assertEquals(AssistantAction.WaitFor(AutoTrigger.WALKING), read("begin as soon as I walk"))
        assertEquals(AssistantAction.Summary, read("how much did I do this week?"))
        assertEquals(AssistantAction.Help, read("what can you do"))
        assertEquals(AssistantAction.Open(AssistantAction.Screen.GAMES), read("let's play a game"))
        assertEquals(AssistantAction.Open(AssistantAction.Screen.CONNECT), read("let my partner control it"))
        assertEquals(AssistantAction.Open(AssistantAction.Screen.VIDEO), read("open video"))
        assertEquals(AssistantAction.Open(AssistantAction.Screen.AI), read("show my api key"))
    }

    @Test
    fun actions_schedule() {
        assertEquals(
            AssistantAction.Schedule(7, 30, emptySet(), daily = false, gentle = true, name = null),
            read("wake me up at 7:30"),
        )
        assertEquals(
            AssistantAction.Schedule(22, 0, DayOfWeek.entries.filter { it.value <= 5 }.toSet(), daily = true, gentle = false, name = "Waves"),
            read("start waves at 10 pm on weekdays"),
        )
        assertEquals(21, (read("every evening at 9") as AssistantAction.Schedule).hour)
        assertEquals(setOf(DayOfWeek.SUNDAY), (read("alarm at 8am every sunday") as AssistantAction.Schedule).days)
        assertEquals(AssistantAction.ScheduleOff, read("cancel my alarm"))
    }

    @Test
    fun descriptions_areLeftForBuilding() {
        for (text in listOf(
            "gentle waves", "something relaxing for 20 minutes", "start gentle and build up over 5 minutes, then hold",
            "mode 3 2 min, pause 20 s, mode 7 1 min, 3 times", "waves from 2 to 8 every 15 seconds",
            "random strong changes every 10-30 s for 10 minutes", "Mode 8 for 10 s, gentle for 5 s, loop",
        )) assertNull(text, read(text))
    }

    @Test
    fun route_onlyAllowsTheKnownActions() {
        fun route(a: String) = AssistantAction.readRoute(a, ModeNames.DEFAULT, titles)
        assertEquals(AssistantAction.Companion.Routed.Do(AssistantAction.Create(GenStyle.GENTLE, 30)), route("Sure!\n**DO: create a gentle scene for 30 min**"))
        assertEquals(AssistantAction.Companion.Routed.Build, route("BUILD"))
        assertEquals(AssistantAction.Companion.Routed.Say("Hello there"), route("SAY: Hello there"))
        assertNull(route("DO: delete all files"))
        assertNull(route("I would suggest..."))
        assertTrue(AssistantAction.routePrompt("x\ny", titles).contains("Request: x y"))
    }

    // --- Bring your own key ---

    private fun config(p: CloudProvider, url: String = p.baseUrl) = CloudConfig(p, url, "KEY", "m1")

    @Test
    fun cloud_requestsMatchEachService() {
        val a = CloudApi.chat(config(CloudProvider.ANTHROPIC), "Hi \"you\"", 0.7f, 500)
        assertEquals("https://api.anthropic.com/v1/messages", a.url)
        assertEquals("KEY", a.headers["x-api-key"])
        assertEquals("""{"model":"m1","messages":[{"role":"user","content":"Hi \"you\""}],"max_tokens":500,"temperature":0.7}""", a.body)
        val o = CloudApi.chat(config(CloudProvider.OPENAI), "Hi", null, 500)
        assertEquals("https://api.openai.com/v1/chat/completions", o.url)
        assertEquals("Bearer KEY", o.headers["Authorization"])
        assertFalse(o.body!!.contains("temperature"))
        assertTrue(CloudApi.models(CloudConfig(CloudProvider.CUSTOM, "http://192.168.1.5:11434/v1", "", "")).headers.isEmpty())
    }

    @Test
    fun cloud_readsAnswers() {
        assertEquals("Hey", CloudApi.readReply("""{"content":[{"type":"text","text":"Hey"}]}"""))
        assertEquals("Hey", CloudApi.readReply("""{"choices":[{"message":{"role":"assistant","content":"Hey"}}]}"""))
        assertNull(CloudApi.readReply("""{"choices":[]}"""))
        assertNull(CloudApi.readReply("<html>"))
        assertEquals(
            listOf("gemini-x", "gpt-9"),
            CloudApi.readModels("""{"data":[{"id":"gpt-9"},{"id":"text-embedding-3"},{"id":"models/gemini-x"},{"id":"whisper-1"},{"x":1}]}"""),
        )
        assertTrue(CloudApi.readModels("nope").isEmpty())
        assertEquals("The key was not accepted: Bad key", CloudApi.problem(401, """{"error":{"message":"Bad key"}}"""))
        assertEquals("The service has a problem right now", CloudApi.problem(503, "<html>"))
        assertTrue(CloudApi.refusesTemperature(400, """{"error":{"message":"`temperature` is not supported"}}"""))
    }

    @Test
    fun cloud_neverSendsAKeyUnprotectedOverTheInternet() {
        assertEquals("https://example.com/v1", CloudApi.cleanUrl("example.com/v1/"))
        assertEquals("http://192.168.1.5:11434/v1", CloudApi.cleanUrl("http://192.168.1.5:11434/v1"))
        assertEquals("http://localhost:1234", CloudApi.cleanUrl("http://localhost:1234"))
        for (bad in listOf("http://example.com/v1", "http://8.8.8.8/v1", "http://192.168.1.5.evil.com", "ftp://x", "https://a:b@c.com", "", "http://")) {
            assertNull(bad, CloudApi.cleanUrl(bad))
        }
    }

    // --- Video and music ---

    private fun song(seconds: Int, db: (Double) -> Float) = FloatArray(seconds * 1000 / AudioMapper.WINDOW_MS) { db(it * AudioMapper.WINDOW_MS / 1000.0) }

    @Test
    fun audio_loudPartsAreStronger() {
        // Quiet, loud, silent, at two very different recording volumes.
        for (offset in listOf(0f, -18f)) {
            val track = AudioMapper.map(song(60) { t -> if (t < 20) -34f + offset else if (t < 40) -10f + offset else -80f }, SoundStyle.LOUDNESS)
            assertTrue(track.levelAt(10_000) in 1..2)
            assertEquals(9, track.levelAt(30_000))
            assertEquals(0, track.levelAt(50_000))
            assertEquals(0, track.levelAt(-5))
            assertEquals(0, track.levelAt(90_000))
        }
        assertTrue(AudioMapper.map(song(10) { -80f }, SoundStyle.BEAT).isSilent)
        assertEquals(0L, AudioMapper.map(FloatArray(0), SoundStyle.FLOW).durationMs)
    }

    @Test
    fun audio_beatsPulse() {
        val beats = song(30) { t -> if (t % 1.0 < 0.15) -8f else -30f }
        val track = AudioMapper.map(beats, SoundStyle.BEAT)
        val high = (5..25).map { track.levelAt(it * 1000L + 50) }
        val low = (5..25).map { track.levelAt(it * 1000L + 800) }
        assertTrue("$high $low", high.min() >= low.max() + 3)
        // Flow barely moves on the same sound.
        val flow = AudioMapper.map(beats, SoundStyle.FLOW)
        assertTrue((20..100).map { flow.levelAt(it * 250L) }.let { it.max() - it.min() } <= 2)
    }

    @Test
    fun audio_steadySoundDoesNotFlicker_andLimitsHold() {
        val hum = AudioMapper.map(song(30) { t -> -20f + 0.8f * sin(2 * PI * 3 * t).toFloat() }, SoundStyle.LOUDNESS)
        assertTrue((0..100).map { hum.levelAt(it * 250L) }.toSet().size <= 2)
        val capped = AudioMapper.map(song(20) { t -> if (t < 10) -40f else -5f }, SoundStyle.LOUDNESS, strength = 2, maxLevel = 5)
        assertEquals(5, capped.outline().max())
        val steps = AudioMapper.map(song(600) { t -> -30f + 22f * sin(t).toFloat() }, SoundStyle.LOUDNESS).steps()
        assertTrue(steps.size <= ProgramSpec.MAX_STEPS)
        assertEquals(600.0, steps.sumOf { it.seconds }.toDouble(), 30.0)
    }

    @Test
    fun audio_curveFromSamples() {
        val curve = LoudnessCurve(sampleRate = 8_000, channels = 2)
        curve.add(ShortArray(8_000) { 16_384 }) // half a second at half volume
        curve.add(ShortArray(8_000))
        val db = curve.finish()
        assertEquals(20, db.size)
        assertEquals(-6f, db[3], 0.1f)
        assertEquals(-90f, db[15], 0f)
    }
}
