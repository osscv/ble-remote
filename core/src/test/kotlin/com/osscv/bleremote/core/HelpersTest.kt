package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class HelpersTest {

    // --- Own computer ---

    @Test
    fun `computer addresses are completed and stay in the own network`() {
        val o = ComputerServer.OLLAMA
        assertEquals("http://192.168.1.20:11434/v1", o.address("192.168.1.20"))
        assertEquals("http://my-pc:11434/v1", o.address(" my-pc "))
        assertEquals("http://my-pc.local:1234/v1", ComputerServer.LM_STUDIO.address("my-pc.local"))
        assertEquals("http://10.0.0.5:9000/v1", o.address("10.0.0.5:9000"))
        assertEquals("http://10.0.0.5:9000/v1", o.address("http://10.0.0.5:9000/v1/"))
        assertNull("plain http over the internet", o.address("example.com"))
        assertNull(o.address(""))
        assertNull(o.address("my pc"))
        assertNull(o.address("8.8.8.8"))
    }

    @Test
    fun `token counts are read from both kinds of answer`() {
        assertEquals(12 to 34, CloudApi.readUsage("""{"choices":[],"usage":{"prompt_tokens":12,"completion_tokens":34}}"""))
        assertEquals(5 to 6, CloudApi.readUsage("""{"content":[],"usage":{"input_tokens":5,"output_tokens":6}}"""))
        assertNull(CloudApi.readUsage("""{"choices":[]}"""))
        assertNull(CloudApi.readUsage("not json"))
    }

    // --- Models ---

    @Test
    fun `thinking aloud never reaches the app`() {
        assertEquals("7", ModelText.answer("<think>maybe 5? no</think>7"))
        assertEquals("7", ModelText.answer("maybe 5? no</think>\n7<|im_end|>"))
        assertEquals("", ModelText.answer("<think>and on and on"))
        assertEquals("plain", ModelText.answer("plain"))
    }

    @Test
    fun `each job gets its model, and the person's choice wins`() {
        val installed = ModelCatalog.all.map { InstalledModel(it.id, it.title, it.fileName, it.sizeBytes, it.thinks) }
        for (job in ModelJob.entries) {
            val best = ModelShelf.pick(job, installed, null)
            assertNotNull(best)
            val chosen = installed.first { it != best }
            assertEquals(chosen, ModelShelf.pick(job, installed, chosen.id))
            assertEquals("gone, so back to automatic", best, ModelShelf.pick(job, installed, "deleted"))
        }
        assertNull(ModelShelf.pick(ModelJob.TALK, emptyList(), null))
        val own = InstalledModel("own-1", "mine", "own-1.task", 5)
        assertEquals(own, ModelShelf.pick(ModelJob.CREATE, listOf(own), null))
        assertEquals(installed, ModelShelf.decode(ModelShelf.encode(installed)))
        assertTrue(ModelShelf.decode("broken").isEmpty())
    }

    @Test
    fun `the catalogue is complete and consistent`() {
        assertEquals(ModelCatalog.all.size, ModelCatalog.all.map { it.id }.toSet().size)
        for (m in ModelCatalog.all) {
            assertTrue(m.id, m.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(m.id, m.url.startsWith("https://huggingface.co/") && m.sizeBytes > 100_000_000)
            assertTrue(m.id, m.description.length in 30..240)
            assertTrue(m.id, m.bestAt.isNotEmpty() && m.origin.isNotBlank())
        }
        assertTrue(ModelCatalog.forPhone(false).none { it.format.only64Bit })
        assertTrue(ModelCatalog.forPhone(false).isNotEmpty())
    }

    // --- Talking ---

    private val nova = Persona.BUILT_IN.first()

    @Test
    fun `a chat prompt has who, what is known and what was said, and stays short for small models`() {
        val lines = List(40) { ChatLine(it % 2 == 0, "line $it ".repeat(20)) }
        val long = ChatPrompt.build(nova, "Likes slow waves", "3 sessions", lines, "hello")
        assertTrue(long.contains(nova.name) && long.contains("Likes slow waves") && long.contains("3 sessions"))
        assertTrue(long.trimEnd().endsWith("${nova.name}:"))
        assertTrue(long.contains("line 39") && !long.contains("line 5 "))
        assertTrue(ChatPrompt.build(nova, "x".repeat(5000), "y".repeat(5000), lines, "z".repeat(5000), short = true).length < 3_200)
    }

    @Test
    fun `only the character's own words are kept`() {
        assertEquals("Hi there!", ChatPrompt.clean("${nova.name}: Hi there!\nPerson: hello\n${nova.name}: again", nova))
        assertEquals("Soft and slow", ChatPrompt.clean("\"**Soft** and slow\"", nova))
        assertNull(ChatPrompt.clean("Person: I am you", nova))
        assertNull(ChatPrompt.clean("  ", nova))
    }

    // --- Leading on by itself ---

    private fun guided(max: Int): GuideSession {
        val g = GuideSession(style = GuideStyle(nova.copy(maxLevel = max)))
        g.begin()
        g.act(GuideAction.Level(3), "3", 1_000)
        return g
    }

    @Test
    fun `a model leading on never rises fast, never passes the limit and stops rising when nobody is there`() {
        val g = guided(max = 5)
        var now = 10_000L
        var last = g.plan!!.level
        repeat(200) {
            now += 20_000
            if (now < 400_000) g.sign(now)
            val turn = g.applyReply(GuidePrompt.Reply(say = "more", level = 9, pattern = null, speed = null, ask = null, options = emptyList()), null, checkIn = true, nowMs = now)
            val level = turn.plan?.level ?: last
            assertTrue("one step at a time", level <= last + 1)
            assertTrue(level <= 5)
            if (now > 400_000 + 240_000) assertTrue("nobody there: no rise", level <= last)
            last = level
        }
    }

    @Test
    fun `asking for more than agreed is left to the rules`() {
        val g = guided(max = 4)
        assertFalse(g.beyondLimit(GuideAction.More(1)))
        assertTrue(g.beyondLimit(GuideAction.Level(8)))
        assertFalse(g.beyondLimit(GuideAction.Less(1)))
        g.act(GuideAction.Level(4), null, 2_000)
        assertTrue(g.beyondLimit(GuideAction.More(1)))
    }

    // --- Places ---

    @Test
    fun `the shorter time limit counts`() {
        val out = PlaceMode("x", "x", stopAfterMinutes = 30)
        assertEquals(30, out.limit(0))
        assertEquals(15, out.limit(15))
        assertEquals(30, out.limit(60))
        assertEquals(0, PlaceMode.HOME.limit(0))
    }

    @Test
    fun `every kind of program stays valid and below a place's level`() {
        val all = listOf(
            ProgramSpec.Custom("c", listOf(SeqStep(9, 5), SeqStep(0, 2), SeqStep(3, 1)), 2),
            ProgramSpec.Ramp("r", 1, 9, 60, andBack = true),
            ProgramSpec.Ramp("r2", 8, 9, 60, ending = RampEnding.HOLD),
        )
        for (spec in all) for (max in 1..9) {
            val low = spec.capped(max)
            assertNull("$spec at $max: ${low.validate()}", low.validate())
            for (step in low.expand(kotlin.random.Random(1)).take(200)) assertTrue(LiveWave.levelOf(step) <= max)
        }
    }

    // --- Backups ---

    @Test
    fun `a backup brings deleted things back for good, on every device`() {
        val note = MemoryNote("m1", MemoryKind.LIKE, "slow waves", at = 1_000)
        val backup = UserData(memory = listOf(note), modeNames = mapOf(1 to "Soft"), modeNamesAt = 10)
        val cleared = backup.clear(DataKind.entries.toSet(), null, null, ZoneOffset.UTC, 5_000)
        assertTrue(cleared.memory.isEmpty() && cleared.modeNames.isEmpty())
        val otherDevice = UserData.merge(cleared, UserData())
        val back = UserData.restore(cleared, backup, 9_000)
        assertEquals(listOf("slow waves"), back.memory.map { it.text })
        assertEquals("Soft", back.modeNames[1])
        val synced = UserData.merge(back, otherDevice)
        assertEquals("sync does not delete it again", listOf("slow waves"), synced.memory.map { it.text })
        assertEquals("Soft", synced.modeNames[1])
        // What was not deleted keeps its date.
        assertEquals(1_000L, UserData.restore(UserData(), backup, 9_000).memory.single().at)
    }

    @Test
    fun `clearing a day only takes that day`() {
        val day = 86_400_000L
        val data = UserData(
            memory = (0L..4L).map { MemoryNote("m$it", MemoryKind.LIKE, "note $it", it * day + 5) },
            personas = Persona.BUILT_IN,
        )
        val left = data.clear(DataKind.entries.toSet(), LocalDate.ofEpochDay(2), LocalDate.ofEpochDay(2), ZoneOffset.UTC, 9)
        assertEquals(listOf("m0", "m1", "m3", "m4"), left.memory.map { it.id })
        assertEquals("no date, so they stay", Persona.BUILT_IN, left.personas)
    }
}
