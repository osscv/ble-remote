package com.osscv.bleremote.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.random.Random

/** Drawing waves, sharing, backup, sync and clearing. */
class DataTest {

    private val zone = ZoneOffset.UTC
    private fun at(day: String, hour: Int = 12) = LocalDate.parse(day).atTime(hour, 0).toEpochSecond(zone) * 1000

    // --- Drawn waves ---

    @Test
    fun aDrawnWaveBecomesAProgram() {
        val hill = DrawnWave.EMPTY.copy(seconds = 60).draw(0f, 1f, 0.5f, 8f).draw(0.5f, 8f, 1f, 1f)
        val p = hill.toProgram("My hill", 3)
        assertNull(p.validate())
        assertEquals(60, p.steps.sumOf { it.seconds })
        assertEquals(1, p.steps.first().mode)
        assertEquals(8, p.steps.maxOf { it.mode })
        assertEquals(3, p.repeat)
        // And back to a drawing that looks the same.
        val again = DrawnWave.from(p)
        assertTrue(hill.points.zip(again.points).all { (a, b) -> kotlin.math.abs(a - b) <= 1.1f })
        assertEquals(5, hill.capped(5).toProgram("x", 1).steps.maxOf { it.mode })
        assertTrue(DrawnWave.EMPTY.empty)
        assertFalse(hill.empty)
        // Drawing backwards works the same as forwards.
        assertEquals(DrawnWave.EMPTY.draw(0.2f, 3f, 0.6f, 7f).points.map { Math.round(it * 100) }, DrawnWave.EMPTY.draw(0.6f, 7f, 0.2f, 3f).points.map { Math.round(it * 100) })
    }

    @Test
    fun anyScribbleGivesAValidProgram() {
        val random = Random(4)
        for (seconds in DrawnWave.LENGTHS) repeat(30) {
            var w = DrawnWave.EMPTY.copy(seconds = seconds)
            repeat(40) { w = w.draw(random.nextFloat() * 1.4f - 0.2f, random.nextFloat() * 14 - 2, random.nextFloat() * 1.4f - 0.2f, random.nextFloat() * 14 - 2) }
            if (random.nextBoolean()) w = w.smooth()
            if (w.empty) return@repeat
            assertNull(w.toProgram("Scribble", random.nextInt(0, 5)).validate())
        }
        for ((name, shape) in DrawnWave.SHAPES) assertNull(name, shape.toProgram(name, 0).validate())
    }

    // --- Sharing ---

    @Test
    fun charactersAndChatsCanBeShared() {
        val persona = Persona("p", "Captain", Manner.PLAYFUL, "Talks like a pirate", 6)
        val chat = Chat("c", "Evening", 1, 2, persona = "p", lines = listOf(ChatLine(true, "hello"), ChatLine(false, "Ahoy")), program = "{broken")
        val bundle = ShareBundle(personas = listOf(persona, persona.copy(id = "q", maxLevel = 99, builtIn = true)), chats = listOf(chat))
        for (text in listOf(ShareCodec.toCode(bundle), ShareCodec.toFile(bundle), "look: " + ShareCodec.toCode(bundle) + " nice?")) {
            val read = ShareCodec.read(text)!!.bundle
            assertEquals(persona, read.personas[0])
            assertEquals(9, read.personas[1].maxLevel)
            assertFalse(read.personas[1].builtIn)
            assertEquals("Ahoy", read.chats[0].lines[1].text)
            assertNull(read.chats[0].program)
        }
        assertNull(ShareCodec.read(ShareCodec.toFile(ShareBundle())))
    }

    // --- Backup, sync, clearing ---

    private fun record(id: String, day: String, feeling: Int = 0, changedAt: Long = 0) = SessionRecord(id, at(day), 600, 600, "Calm Tide", 3f, 4, feeling = feeling, changedAt = changedAt)
    private fun note(id: String, day: String, text: String = "waves $id") = MemoryNote(id, MemoryKind.LIKE, text, at(day))
    private fun chat(id: String, day: String, text: String = "hi") = Chat(id, "t", at(day), at(day), lines = listOf(ChatLine(true, text)))
    private fun usage(day: String, device: String, calls: Int) = UsageDay(day, "Small", AiPlace.PHONE, ModelJob.TALK, calls, 10, 5, 100, device = device, changedAt = at(day))

    private val phone = UserData(
        records = listOf(record("a", "2026-03-01"), record("b", "2026-03-15"), record("c", "2026-04-02")),
        chats = listOf(chat("x", "2026-03-15")),
        memory = listOf(note("m", "2026-02-01")),
        usage = listOf(usage("2026-03-15", "phone", 4)),
        programs = listOf(Preset("p", ProgramSpec.Custom("Mine", listOf(SeqStep(3, 60))), 5)),
        modeNames = mapOf(1 to "Soft"), modeNamesAt = 10,
    )

    @Test
    fun filesOpenWithAndWithoutAPassword() {
        assertEquals(DataFile.Opened.Data(phone), DataFile.read(DataFile.write(phone)))
        val locked = DataFile.write(phone, "correct horse")
        assertTrue(DataFile.locked(locked))
        assertFalse(String(locked, Charsets.ISO_8859_1).contains("Calm"))
        assertEquals(DataFile.Opened.Data(phone), DataFile.read(locked, "correct horse"))
        assertEquals(DataFile.Opened.WrongPassword, DataFile.read(locked, "wrong"))
        assertEquals(DataFile.Opened.NeedsPassword, DataFile.read(locked))
        // A changed byte is noticed.
        assertEquals(DataFile.Opened.WrongPassword, DataFile.read(locked.copyOf().also { it[locked.size - 20] = (it[locked.size - 20] + 1).toByte() }, "correct horse"))
        assertEquals(DataFile.Opened.NotOurs, DataFile.read("{}".toByteArray()).let { if (it is DataFile.Opened.Data) DataFile.Opened.NotOurs else it })
        assertEquals(DataFile.Opened.NotOurs, DataFile.read("hello".toByteArray()))
        assertEquals(DataFile.Opened.NotOurs, DataFile.read(ByteArray(0)))
    }

    @Test
    fun twoDevicesEndUpWithTheSame() {
        val tablet = UserData(
            records = listOf(record("b", "2026-03-15", feeling = 5, changedAt = at("2026-03-16")), record("d", "2026-05-01")),
            usage = listOf(usage("2026-03-15", "tablet", 2)),
            modeNames = mapOf(1 to "Gentle"), modeNamesAt = 20,
        )
        val one = UserData.merge(phone, tablet)
        assertEquals(one, UserData.merge(tablet, phone))
        assertEquals(one, UserData.merge(one, tablet))
        assertEquals(one, UserData.merge(one, one))
        assertEquals(listOf("d", "c", "b", "a"), one.records.map { it.id })
        assertEquals(5, one.records.first { it.id == "b" }.feeling)
        assertEquals("Gentle", one.modeNames[1])
        // Both counted on the same day: nothing is lost and nothing counted twice.
        assertEquals(6, one.usage.sumOf { it.calls })
        assertEquals(1, one.programs.size)
    }

    @Test
    fun deletedThingsStayDeletedAfterSyncing() {
        val now = at("2026-06-01")
        val cleared = phone.clear(setOf(DataKind.RECORDS), LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-31"), zone, now)
        assertEquals(listOf("c"), cleared.records.map { it.id })
        assertEquals(1, cleared.chats.size)
        val synced = UserData.merge(cleared, phone)
        assertEquals(listOf("c"), synced.records.map { it.id })
        // Something changed after the deletion on another device is kept.
        val later = phone.copy(chats = listOf(chat("x", "2026-07-01", "still talking")))
        val gone = phone.clear(setOf(DataKind.CHATS), null, null, zone, now)
        assertEquals(1, UserData.merge(gone, later).chats.size)
    }

    @Test
    fun clearsADayAMonthOrEverything() {
        fun clear(kinds: Set<DataKind>, from: String?, to: String?) = phone.clear(kinds, from?.let(LocalDate::parse), to?.let(LocalDate::parse), zone, at("2026-06-01"))
        val day = clear(DataKind.entries.toSet(), "2026-03-15", "2026-03-15")
        assertEquals(listOf("a", "c"), day.records.map { it.id })
        assertEquals(0, day.chats.size + day.usage.size)
        assertEquals(1, day.memory.size)
        // Things without a date are only cleared with "everything".
        assertEquals(1, day.programs.size)
        assertEquals(1, day.modeNames.size)
        val all = clear(DataKind.entries.toSet(), null, null)
        for (kind in DataKind.entries) assertEquals(kind.name, 0, all.count(kind))
        assertEquals(0, UserData.merge(all, phone).records.size)
        val some = clear(setOf(DataKind.MEMORY), null, null)
        assertEquals(0, some.memory.size)
        assertEquals(3, some.records.size)
    }

    @Test
    fun randomSyncsAlwaysAgree() {
        val random = Random(9)
        fun some(device: Int) = UserData(
            records = (1..random.nextInt(8)).map { record("r${random.nextInt(10)}", "2026-0${random.nextInt(1, 9)}-11", random.nextInt(6), random.nextLong(at("2026-01-01"), at("2026-09-01"))) }.distinctBy { it.id },
            memory = (1..random.nextInt(8)).map { note("n${random.nextInt(10)}", "2026-0${random.nextInt(1, 9)}-1${random.nextInt(9)}", "t$device") }.distinctBy { it.id },
            deleted = (1..random.nextInt(5)).associate { "records:r${random.nextInt(10)}" to at("2026-0${random.nextInt(1, 9)}-20") },
        )
        repeat(300) {
            val a = some(1); val b = some(2); val c = some(3)
            assertEquals(UserData.merge(a, b), UserData.merge(b, a))
            assertEquals(UserData.merge(UserData.merge(a, b), c), UserData.merge(a, UserData.merge(b, c)))
        }
    }
}
