package com.osscv.bleremote.data

import android.content.Context
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.Chat
import com.osscv.bleremote.core.Chats
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.Habits
import com.osscv.bleremote.core.Memories
import com.osscv.bleremote.core.MemoryNote
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.Personas
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.Places
import com.osscv.bleremote.core.UsageLog
import com.osscv.bleremote.core.UserData
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * What belongs to the person: chats, what the AI remembers, AI usage, characters and
 * places, together with the records and programs in their own stores. Everything is kept
 * on this phone; [snapshot] and [apply] are for backup and sync. Main thread only.
 */
class UserStore private constructor(private val context: Context) {

    private val prefs = Prefs(context)
    val chats = FileStore(context, "chats.json", Chats::decode, Chats::encode)
    val memory = FileStore(context, "memory.json", Memories::decode, Memories::encode)
    val usage = FileStore(context, "usage.json", UsageLog::decode, UsageLog::encode)
    val personas = FileStore(context, "characters.json", Personas::decode, Personas::encode)
    val places = FileStore(context, "places.json", Places::decode, Places::encode)

    private val deleted = FileStore<Map<String, Long>>(
        context,
        "deleted.json",
        { text -> text?.let { runCatching { json.decodeFromString<Map<String, Long>>(it) }.getOrNull() }.orEmpty() },
        { json.encodeToString(it) },
    )

    // --- Chats ---

    fun chat(id: String?): Chat? = chats.value.firstOrNull { it.id == id }

    fun saveChat(chat: Chat) {
        chats.value = Chats.put(chats.value, chat)
    }

    fun deleteChat(id: String) {
        chats.value = chats.value.filterNot { it.id == id }
        forget(DataKind.CHATS, listOf(id))
    }

    // --- Memory ---

    /** Remembers something from what was said, if there is anything; returns it to say so. */
    fun learn(said: String): MemoryNote? {
        if (!prefs.memoryOn) return null
        val note = Memories.read(said, UUID.randomUUID().toString(), System.currentTimeMillis()) ?: return null
        saveNote(note)
        return note
    }

    fun saveNote(note: MemoryNote) {
        val before = memory.value
        memory.value = Memories.add(before.filterNot { it.id == note.id }, note)
        val left = memory.value.map { it.id }.toSet()
        forget(DataKind.MEMORY, before.map { it.id }.filter { it !in left })
    }

    fun deleteNote(id: String) {
        memory.value = memory.value.filterNot { it.id == id }
        forget(DataKind.MEMORY, listOf(id))
    }

    fun habits(): Habits = if (prefs.memoryOn) Habits.of(RecordStore.get(context).value, ZoneId.systemDefault()) else Habits.NONE

    // --- Characters ---

    fun persona(id: String?): Persona =
        personas.value.firstOrNull { it.id == id } ?: personas.value.firstOrNull { it.id == prefs.personaId } ?: personas.value.first()

    val persona: Persona get() = persona(prefs.personaId)

    fun savePersona(persona: Persona) {
        val new = persona.tidy().copy(changedAt = System.currentTimeMillis())
        personas.value = if (personas.value.any { it.id == new.id }) personas.value.map { if (it.id == new.id) new else it } else personas.value + new
    }

    /** A built-in one goes back to how it came. */
    fun deletePersona(id: String) {
        val original = Persona.BUILT_IN.firstOrNull { it.id == id }
        if (original != null) {
            savePersona(original)
        } else {
            personas.value = personas.value.filterNot { it.id == id }
            forget(DataKind.PERSONAS, listOf(id))
            if (prefs.personaId == id) prefs.personaId = Persona.BUILT_IN.first().id
        }
    }

    // --- Places ---

    val place: PlaceMode get() = places.value.firstOrNull { it.id == prefs.placeId } ?: PlaceMode.HOME

    fun savePlace(place: PlaceMode) {
        val new = place.tidy().copy(changedAt = System.currentTimeMillis())
        places.value = if (places.value.any { it.id == new.id }) places.value.map { if (it.id == new.id) new else it } else places.value + new
    }

    fun deletePlace(id: String) {
        places.value = places.value.filterNot { it.id == id }
        forget(DataKind.PLACES, listOf(id))
        if (prefs.placeId == id) prefs.placeId = PlaceMode.HOME.id
    }

    // --- Usage ---

    fun count(call: AiCall) {
        usage.value = usage.value.add(call, ZoneId.systemDefault(), prefs.installId)
    }

    // --- Everything together ---

    fun forget(kind: DataKind, ids: List<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        deleted.value = UserData.remember(deleted.value + ids.associate { UserData.prefix(kind) + it to now })
    }

    fun snapshot(): UserData = UserData(
        savedAt = System.currentTimeMillis(),
        records = RecordStore.get(context).value,
        chats = chats.value,
        memory = memory.value,
        usage = usage.value.days,
        programs = ProgramStore(context).all(),
        personas = personas.value,
        places = places.value,
        modeNames = (1..9).associateWith { prefs.modeName(it) }.filterValues { it.isNotEmpty() },
        modeNamesAt = prefs.modeNamesAt,
        deleted = deleted.value,
    )

    /** Makes the app's data exactly [data]. */
    fun apply(data: UserData) {
        RecordStore.get(context).replace(data.records)
        chats.value = data.chats.sortedByDescending { it.changedAt }.take(Chats.MAX)
        memory.value = data.memory.sortedByDescending { it.at }
        val days = data.usage.map { it.day }.toSet()
        val zone = ZoneId.systemDefault()
        // The list of single answers only exists on this phone; it follows the totals.
        usage.value = UsageLog(data.usage, usage.value.recent.filter { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toString() in days })
        ProgramStore(context).replace(data.programs)
        personas.value = Personas.decode(Personas.encode(data.personas))
        places.value = Places.decode(Places.encode(data.places))
        for (mode in 1..9) if (prefs.modeName(mode) != data.modeNames[mode].orEmpty()) prefs.setModeName(mode, data.modeNames[mode].orEmpty())
        prefs.modeNamesAt = data.modeNamesAt
        deleted.value = data.deleted
    }

    fun clear(kinds: Set<DataKind>, from: LocalDate?, to: LocalDate?) =
        apply(snapshot().clear(kinds, from, to, ZoneId.systemDefault(), System.currentTimeMillis()))

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @Volatile
        private var instance: UserStore? = null

        fun get(context: Context): UserStore =
            instance ?: synchronized(this) { instance ?: UserStore(context.applicationContext).also { instance = it } }
    }
}
