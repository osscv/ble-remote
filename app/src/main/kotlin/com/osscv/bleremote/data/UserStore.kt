package com.osscv.bleremote.data

import android.content.Context
import com.osscv.bleremote.core.AiCall
import com.osscv.bleremote.core.Chat
import com.osscv.bleremote.core.Chats
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.DeviceBook
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Favourites
import com.osscv.bleremote.core.Habits
import com.osscv.bleremote.core.KnownDevice
import com.osscv.bleremote.core.Memories
import com.osscv.bleremote.core.MemoryNote
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.Personas
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.Places
import com.osscv.bleremote.core.Rule
import com.osscv.bleremote.core.RuleBook
import com.osscv.bleremote.core.Skill
import com.osscv.bleremote.core.SkillShelf
import com.osscv.bleremote.core.SpotLabel
import com.osscv.bleremote.core.TileCache
import com.osscv.bleremote.core.UsageLog
import com.osscv.bleremote.core.UserData
import com.osscv.bleremote.core.WayLabel
import com.osscv.bleremote.core.WhereLabels
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.sense.PlaceFinder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json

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

    val skills = FileStore(context, "skills.json", SkillShelf::decode, SkillShelf::encode)
    val rules = FileStore(context, "rules.json", SkillShelf::decodeRules, SkillShelf::encodeRules)
    val devices = FileStore(context, "devices.json", DeviceBook::decode, DeviceBook::encode)

    /** What the person said about spots and ways. */
    val spotLabels = FileStore(context, "spots.json", WhereLabels::decodeSpots, WhereLabels::encodeSpots)
    val wayLabels = FileStore(context, "ways.json", WhereLabels::decodeWays, WhereLabels::encodeWays)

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

    // --- What spots and ways are ---

    fun saveLabel(label: SpotLabel) {
        spotLabels.value = WhereLabels.checkSpots(listOf(label.copy(changedAt = System.currentTimeMillis())) + spotLabels.value.filterNot { it.id == label.id })
    }

    fun saveLabel(label: WayLabel) {
        wayLabels.value = WhereLabels.checkWays(listOf(label.copy(changedAt = System.currentTimeMillis())) + wayLabels.value.filterNot { it.id == label.id })
    }

    fun deleteLabel(id: String) {
        spotLabels.value = spotLabels.value.filterNot { it.id == id }
        wayLabels.value = wayLabels.value.filterNot { it.id == id }
        forget(DataKind.LOCATIONS, listOf(id))
    }

    // --- Skills and rules ---

    fun saveSkill(skill: Skill) {
        val new = skill.tidy().copy(changedAt = System.currentTimeMillis())
        skills.value = if (skills.value.any { it.id == new.id }) skills.value.map { if (it.id == new.id) new else it } else skills.value + new
    }

    /** A built-in one goes back to how it came. */
    fun deleteSkill(id: String) {
        val original = Skill.BUILT_IN.firstOrNull { it.id == id }
        if (original != null) return saveSkill(original)
        skills.value = skills.value.filterNot { it.id == id }
        forget(DataKind.SKILLS, listOf(id))
    }

    fun saveRule(rule: Rule) {
        val new = rule.copy(text = rule.text.trim().take(Rule.MAX_TEXT), changedAt = System.currentTimeMillis())
        rules.value = (listOf(new) + rules.value.filterNot { it.id == new.id }).take(Rule.MAX)
    }

    fun deleteRule(id: String) {
        rules.value = rules.value.filterNot { it.id == id }
        forget(DataKind.SKILLS, listOf(id))
    }

    fun rulesFor(chatId: String?, personaId: String?): List<Rule> = RuleBook.applying(rules.value, chatId, personaId)

    // --- Devices ---

    /** Notes that a device was used; one that is new gets an entry the person can rename. */
    fun sawDevice(id: String, name: String, kind: DeviceKind, sent: String? = null) {
        val next = DeviceBook.seen(devices.value, id, name, kind, System.currentTimeMillis(), sent)
        if (next != devices.value) devices.value = next
    }

    fun saveDevice(device: KnownDevice) {
        val new = device.copy(name = device.name.trim().take(KnownDevice.MAX_NAME).ifEmpty { tr("Device") }, changedAt = System.currentTimeMillis())
        devices.value = if (devices.value.any { it.id == new.id }) devices.value.map { if (it.id == new.id) new else it } else devices.value + new
    }

    fun deleteDevice(id: String) {
        devices.value = devices.value.filterNot { it.id == id }
        forget(DataKind.DEVICES, listOf(id))
    }

    fun deviceName(id: String): String? = DeviceBook.name(devices.value, id)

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
        favourites = Favourites.encode(prefs.favourites),
        favouritesAt = prefs.favouritesAt,
        skills = skills.value.filter { !it.builtIn || it.changedAt > 0 },
        rules = rules.value,
        devices = devices.value,
        spotLabels = spotLabels.value,
        wayLabels = wayLabels.value,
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
        prefs.favourites = Favourites.decode(data.favourites)
        prefs.favouritesAt = data.favouritesAt
        skills.value = SkillShelf.decode(SkillShelf.encode(data.skills))
        rules.value = data.rules.take(Rule.MAX)
        devices.value = data.devices
        spotLabels.value = data.spotLabels
        wayLabels.value = data.wayLabels
        deleted.value = data.deleted
    }

    fun clear(kinds: Set<DataKind>, from: LocalDate?, to: LocalDate?) {
        // Kept map pictures would still tell which area was looked at.
        if (DataKind.LOCATIONS in kinds) {
            PlaceFinder.get(context).forget()
            thread { TileCache.forget(mapFolder(context)) }
        }
        apply(snapshot().clear(kinds, from, to, ZoneId.systemDefault(), System.currentTimeMillis()))
    }

    companion object {
        /** Android may empty this folder whenever it needs the space. */
        fun mapFolder(context: Context) = File(context.cacheDir, "map")

        private val json = Json { ignoreUnknownKeys = true }

        @Volatile
        private var instance: UserStore? = null

        /** After the language changed. */
        fun translate() {
            instance?.run { listOf(personas, places, skills).forEach { it.translate() } }
        }

        fun get(context: Context): UserStore =
            instance ?: synchronized(this) { instance ?: UserStore(context.applicationContext).also { instance = it } }
    }
}
