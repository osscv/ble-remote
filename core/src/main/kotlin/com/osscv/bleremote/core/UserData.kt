package com.osscv.bleremote.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What can be exported, synced and cleared on its own. */
enum class DataKind(val labelEn: String, val dated: Boolean) {
    RECORDS("Training records", true),
    CHATS("Chats", true),
    MEMORY("What the AI remembers", true),
    USAGE("AI usage", true),
    PROGRAMS("Programs and waves", false),
    PERSONAS("Characters", false),
    PLACES("Places", false),
    NAMES("Mode names", false),
    SKILLS("Skills and rules for the AI", false),
    DEVICES("My devices", false),

    /** The spots and ways inside the records; the records themselves stay. */
    LOCATIONS("Where it was", true),
    ;

    val label: String get() = tr(labelEn)

    companion object {
        /** What leaves the phone unless the person asks for more. */
        val usual: Set<DataKind> = entries.toSet() - LOCATIONS
    }
}

/**
 * Everything personal in the app, for a backup or to bring several of one person's devices
 * to the same state. Never holds keys for AI services, the app lock or the device's secret.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class UserData(
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = 1,
    val savedAt: Long = 0,
    val records: List<SessionRecord> = emptyList(),
    val chats: List<Chat> = emptyList(),
    val memory: List<MemoryNote> = emptyList(),
    val usage: List<UsageDay> = emptyList(),
    val programs: List<Preset> = emptyList(),
    val personas: List<Persona> = emptyList(),
    val places: List<PlaceMode> = emptyList(),
    val modeNames: Map<Int, String> = emptyMap(),
    val modeNamesAt: Long = 0,
    /** What is on Home to play with one tap ([Favourites]); goes with the programs. */
    val favourites: List<String> = emptyList(),
    val favouritesAt: Long = 0,
    val skills: List<Skill> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val devices: List<KnownDevice> = emptyList(),
    /** What the person said about spots and ways; goes with the locations. */
    val spotLabels: List<SpotLabel> = emptyList(),
    val wayLabels: List<WayLabel> = emptyList(),
    /** Deleted things and when, so they do not come back from another device. */
    val deleted: Map<String, Long> = emptyMap(),
) {
    fun count(kind: DataKind): Int = when (kind) {
        DataKind.RECORDS -> records.size
        DataKind.CHATS -> chats.size
        DataKind.MEMORY -> memory.size
        DataKind.USAGE -> usage.sumOf { it.calls }
        DataKind.PROGRAMS -> programs.size
        DataKind.PERSONAS -> personas.count { !it.builtIn || it.changedAt > 0 }
        DataKind.PLACES -> places.count { !it.builtIn || it.changedAt > 0 }
        DataKind.NAMES -> modeNames.size
        DataKind.SKILLS -> skills.count { !it.builtIn || it.changedAt > 0 } + rules.size
        DataKind.DEVICES -> devices.size
        DataKind.LOCATIONS -> records.count { it.located } + places.count { it.spot != null } + spotLabels.size + wayLabels.size
    }

    fun only(kinds: Set<DataKind>): UserData = UserData(
        savedAt = savedAt,
        records = if (DataKind.RECORDS in kinds) records.map { if (DataKind.LOCATIONS in kinds) it else it.withoutLocation() } else emptyList(),
        chats = if (DataKind.CHATS in kinds) chats else emptyList(),
        memory = if (DataKind.MEMORY in kinds) memory else emptyList(),
        usage = if (DataKind.USAGE in kinds) usage else emptyList(),
        programs = if (DataKind.PROGRAMS in kinds) programs else emptyList(),
        personas = if (DataKind.PERSONAS in kinds) personas else emptyList(),
        places = if (DataKind.PLACES in kinds) places.map { if (DataKind.LOCATIONS in kinds) it else it.copy(spot = null) } else emptyList(),
        modeNames = if (DataKind.NAMES in kinds) modeNames else emptyMap(),
        modeNamesAt = if (DataKind.NAMES in kinds) modeNamesAt else 0,
        favourites = if (DataKind.PROGRAMS in kinds) favourites else emptyList(),
        favouritesAt = if (DataKind.PROGRAMS in kinds) favouritesAt else 0,
        skills = if (DataKind.SKILLS in kinds) skills else emptyList(),
        rules = if (DataKind.SKILLS in kinds) rules else emptyList(),
        devices = if (DataKind.DEVICES in kinds) devices else emptyList(),
        spotLabels = if (DataKind.LOCATIONS in kinds) spotLabels else emptyList(),
        wayLabels = if (DataKind.LOCATIONS in kinds) wayLabels else emptyList(),
        deleted = deleted.filterKeys { key -> kinds.any { key.startsWith(prefix(it)) } },
    )

    /**
     * Without the chosen kinds, for the days [from] to [to] (both included; null = open).
     * Things without a date only go when no days are given. A chat counts for the day it
     * was last used.
     */
    fun clear(kinds: Set<DataKind>, from: LocalDate?, to: LocalDate?, zone: ZoneId, now: Long): UserData {
        val gone = mutableMapOf<String, Long>()
        fun hit(day: LocalDate) = (from == null || day >= from) && (to == null || day <= to)
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val all = from == null && to == null
        fun <T> List<T>.keep(kind: DataKind, id: (T) -> String, matches: (T) -> Boolean): List<T> =
            if (kind !in kinds) this else filterNot { item -> matches(item).also { if (it) gone[prefix(kind) + id(item)] = now } }
        val next = copy(
            records = records.keep(DataKind.RECORDS, { it.id }) { hit(day(it.startedAt)) }
                .map { if (DataKind.LOCATIONS in kinds && it.located && hit(day(it.startedAt))) it.withoutLocation().copy(changedAt = now) else it },
            chats = chats.keep(DataKind.CHATS, { it.id }) { hit(day(it.changedAt)) },
            memory = memory.keep(DataKind.MEMORY, { it.id }) { hit(day(it.at)) },
            usage = usage.keep(DataKind.USAGE, { it.key }) { hit(LocalDate.parse(it.day)) },
            programs = programs.keep(DataKind.PROGRAMS, { it.id }) { all },
            personas = personas.keep(DataKind.PERSONAS, { it.id }) { all },
            places = places.keep(DataKind.PLACES, { it.id }) { all }
                .map { if (DataKind.LOCATIONS in kinds && all && it.spot != null) it.copy(spot = null, changedAt = now) else it },
            skills = skills.keep(DataKind.SKILLS, { it.id }) { all },
            rules = rules.keep(DataKind.SKILLS, { it.id }) { all },
            devices = devices.keep(DataKind.DEVICES, { it.id }) { all },
            spotLabels = spotLabels.keep(DataKind.LOCATIONS, { it.id }) { all },
            wayLabels = wayLabels.keep(DataKind.LOCATIONS, { it.id }) { all },
            modeNames = if (DataKind.NAMES in kinds && all) emptyMap() else modeNames,
            modeNamesAt = if (DataKind.NAMES in kinds && all) now else modeNamesAt,
            favourites = if (DataKind.PROGRAMS in kinds && all) favourites.filterNot { it.startsWith("preset:") } else favourites,
            favouritesAt = if (DataKind.PROGRAMS in kinds && all) now else favouritesAt,
        )
        return next.copy(deleted = remember(deleted + gone))
    }

    companion object {
        const val FORMAT = "ble-remote-data"
        private const val MAX_DELETED = 5_000

        fun prefix(kind: DataKind) = "${kind.name.lowercase()}:"

        /** The newest deletions; very old ones have reached every device by now. */
        fun remember(all: Map<String, Long>): Map<String, Long> =
            if (all.size <= MAX_DELETED) all else all.entries.sortedByDescending { it.value }.take(MAX_DELETED).associate { it.key to it.value }

        /**
         * What is [here] with a [backup] added. Things deleted since then come back for good:
         * they count as new, so that syncing does not delete them again.
         */
        fun restore(here: UserData, backup: UserData, now: Long): UserData {
            fun <T> back(kind: DataKind, list: List<T>, id: (T) -> String, touch: (T) -> T): List<T> =
                list.map { if (prefix(kind) + id(it) in here.deleted) touch(it) else it }
            return merge(
                here,
                backup.copy(
                    records = back(DataKind.RECORDS, backup.records, { it.id }) { it.copy(changedAt = now) },
                    chats = back(DataKind.CHATS, backup.chats, { it.id }) { it.copy(changedAt = now) },
                    memory = back(DataKind.MEMORY, backup.memory, { it.id }) { it.copy(at = now) },
                    usage = back(DataKind.USAGE, backup.usage, { it.key }) { it.copy(changedAt = now) },
                    programs = back(DataKind.PROGRAMS, backup.programs, { it.id }) { it.copy(changedAt = now) },
                    personas = back(DataKind.PERSONAS, backup.personas, { it.id }) { it.copy(changedAt = now) },
                    places = back(DataKind.PLACES, backup.places, { it.id }) { it.copy(changedAt = now) },
                    skills = back(DataKind.SKILLS, backup.skills, { it.id }) { it.copy(changedAt = now) },
                    rules = back(DataKind.SKILLS, backup.rules, { it.id }) { it.copy(changedAt = now) },
                    devices = back(DataKind.DEVICES, backup.devices, { it.id }) { it.copy(changedAt = now) },
                    spotLabels = back(DataKind.LOCATIONS, backup.spotLabels, { it.id }) { it.copy(changedAt = now) },
                    wayLabels = back(DataKind.LOCATIONS, backup.wayLabels, { it.id }) { it.copy(changedAt = now) },
                    modeNamesAt = if (backup.modeNames.isNotEmpty() && here.modeNames.isEmpty()) now else backup.modeNamesAt,
                    favouritesAt = if (backup.favourites.isNotEmpty() && here.favourites.isEmpty()) now else backup.favouritesAt,
                    deleted = emptyMap(),
                ),
            )
        }

        /**
         * What this device has after syncing with the file. Where someone was is not part of
         * syncing: this device keeps exactly the locations it has, and gets none.
         */
        fun synced(mine: UserData, file: UserData): UserData {
            val both = merge(mine, file.only(DataKind.usual))
            val records = mine.records.associateBy { it.id }
            val places = mine.places.associateBy { it.id }
            return both.copy(
                records = both.records.map { r -> records[r.id]?.let { r.locatedAs(it) } ?: r.withoutLocation() },
                places = both.places.map { p -> p.copy(spot = places[p.id]?.spot) },
            )
        }

        /**
         * Two devices brought together: everything from both, the newer version of what is in
         * both, and without what was deleted on either after it was last changed. The order of
         * the two does not matter, and doing it again changes nothing.
         */
        fun merge(a: UserData, b: UserData): UserData {
            val deleted = remember((a.deleted.keys + b.deleted.keys).associateWith { maxOf(a.deleted[it] ?: 0, b.deleted[it] ?: 0) })
            fun <T> join(kind: DataKind, x: List<T>, y: List<T>, id: (T) -> String, at: (T) -> Long, text: (T) -> String): List<T> =
                (x + y).groupBy(id).map { (_, same) -> same.maxWith(compareBy(at).thenBy(text)) }
                    .filter { (deleted[prefix(kind) + id(it)] ?: -1) < at(it) }
            val located = (a.records + b.records).filter { it.located }.associateBy { it.id }
            val names = listOf(a, b).maxWith(compareBy<UserData> { it.modeNamesAt }.thenBy { it.modeNames.size }.thenBy { it.modeNames.toString() })
            val stars = listOf(a, b).maxWith(compareBy<UserData> { it.favouritesAt }.thenBy { it.favourites.size }.thenBy { it.favourites.toString() })
            return UserData(
                savedAt = maxOf(a.savedAt, b.savedAt),
                records = join(DataKind.RECORDS, a.records, b.records, { it.id }, { maxOf(it.changedAt, it.startedAt) }, { it.toString() })
                    // A file made without locations does not take away the ones that are here.
                    .map { r -> if (r.located) r else located[r.id]?.takeIf { it.changedAt >= r.changedAt }?.let(r::locatedAs) ?: r }
                    .sortedWith(compareByDescending<SessionRecord> { it.startedAt }.thenBy { it.id }),
                chats = join(DataKind.CHATS, a.chats, b.chats, { it.id }, { it.changedAt }, { it.toString() }).sortedWith(compareByDescending<Chat> { it.changedAt }.thenBy { it.id }),
                memory = join(DataKind.MEMORY, a.memory, b.memory, { it.id }, { it.at }, { it.toString() }).sortedWith(compareByDescending<MemoryNote> { it.at }.thenBy { it.id }),
                usage = join(DataKind.USAGE, a.usage, b.usage, { it.key }, { it.changedAt }, { it.toString() }).sortedWith(compareBy<UsageDay> { it.day }.thenBy { it.key }),
                programs = join(DataKind.PROGRAMS, a.programs, b.programs, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                personas = join(DataKind.PERSONAS, a.personas, b.personas, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                places = join(DataKind.PLACES, a.places, b.places, { it.id }, { it.changedAt }, { (if (it.spot != null) "1" else "0") + it }).sortedBy { it.id },
                skills = join(DataKind.SKILLS, a.skills, b.skills, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                rules = join(DataKind.SKILLS, a.rules, b.rules, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                devices = join(DataKind.DEVICES, a.devices, b.devices, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                spotLabels = join(DataKind.LOCATIONS, a.spotLabels, b.spotLabels, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                wayLabels = join(DataKind.LOCATIONS, a.wayLabels, b.wayLabels, { it.id }, { it.changedAt }, { it.toString() }).sortedBy { it.id },
                modeNames = names.modeNames,
                modeNamesAt = names.modeNamesAt,
                favourites = stars.favourites,
                favouritesAt = stars.favouritesAt,
                deleted = deleted,
            )
        }
    }
}

/** The file for a backup or for syncing: readable JSON, or locked with a password. */
object DataFile {

    sealed interface Opened {
        data class Data(val data: UserData) : Opened
        /** Locked, and no password was given. */
        data object NeedsPassword : Opened
        data object WrongPassword : Opened
        data object NotOurs : Opened
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        classDiscriminator = "type"
    }

    fun write(data: UserData, password: String? = null, random: SecureRandom = SecureRandom()): ByteArray {
        val plain = json.encodeToString(UserData.serializer(), data).toByteArray()
        if (password.isNullOrEmpty()) return plain
        val packed = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(plain) } }.toByteArray()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(MAGIC)
        return MAGIC + salt + iv + cipher.doFinal(packed)
    }

    fun read(bytes: ByteArray, password: String? = null): Opened {
        if (bytes.size > MAX_SIZE) return Opened.NotOurs
        if (!locked(bytes)) return parse(bytes)
        if (password.isNullOrEmpty()) return Opened.NeedsPassword
        val at = MAGIC.size
        if (bytes.size < at + SALT + IV + TAG_BITS / 8) return Opened.NotOurs
        val packed = runCatching {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(password, bytes.copyOfRange(at, at + SALT)), GCMParameterSpec(TAG_BITS, bytes, at + SALT, IV))
            cipher.updateAAD(MAGIC)
            cipher.doFinal(bytes, at + SALT + IV, bytes.size - at - SALT - IV)
        }.getOrNull() ?: return Opened.WrongPassword
        return unpack(packed)?.let(::parse) ?: Opened.NotOurs
    }

    fun locked(bytes: ByteArray) = bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    /** Checked like everything that comes from outside: sizes, levels and programs. */
    private fun parse(bytes: ByteArray): Opened {
        val data = runCatching { json.decodeFromString(UserData.serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()
        if (data == null || data.format != UserData.FORMAT) return Opened.NotOurs
        return Opened.Data(
            data.copy(
                records = data.records.filter { it.totalSeconds >= 0 && it.activeSeconds >= 0 && it.peakLevel in 0..Command.MODE_COUNT }.map { it.copy(feeling = it.feeling.coerceIn(0, 5), spot = it.spot?.takeIf { p -> p.valid }) },
                chats = data.chats.map(Chat::tidy),
                memory = data.memory.filter { it.text.isNotBlank() }.map { it.copy(text = it.text.take(Memories.MAX_TEXT)) },
                usage = data.usage.filter { runCatching { LocalDate.parse(it.day) }.isSuccess },
                programs = data.programs.filter { it.spec !is ProgramSpec.Live && it.spec.title != null && it.spec.validate() == null },
                personas = data.personas.map { it.tidy() },
                places = data.places.map { it.tidy() },
                skills = data.skills.map { it.tidy() }.filter { it.name.isNotBlank() },
                rules = data.rules.map { it.copy(text = it.text.trim().take(Rule.MAX_TEXT)) }.filter { it.text.isNotEmpty() }.take(Rule.MAX),
                devices = data.devices.map { it.copy(name = it.name.trim().take(KnownDevice.MAX_NAME)) }.filter { it.name.isNotEmpty() },
                spotLabels = WhereLabels.checkSpots(data.spotLabels),
                wayLabels = WhereLabels.checkWays(data.wayLabels),
                modeNames = data.modeNames.filterKeys { it in 1..Command.MODE_COUNT }.mapValues { it.value.trim().take(ModeNames.MAX_LENGTH) }.filterValues { it.isNotEmpty() },
                favourites = Favourites.encode(Favourites.decode(data.favourites)),
            ),
        )
    }

    private fun unpack(packed: ByteArray): ByteArray? = runCatching {
        val out = ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(packed)).use { input ->
            val buffer = ByteArray(16_384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_SIZE) return null
            }
        }
        out.toByteArray()
    }.getOrNull()

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private val MAGIC = "BLRDATA1".toByteArray()
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val SALT = 16
    private const val IV = 12
    private const val TAG_BITS = 128
    private const val ROUNDS = 310_000
    private const val MAX_SIZE = 64_000_000
}
