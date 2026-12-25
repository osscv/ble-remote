package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A device the person uses or used, under the name they gave it. */
@Serializable
data class KnownDevice(
    /** "id:" and the broadcast ID, or "bt:" and the Bluetooth address, or "phone". */
    val id: String,
    val name: String,
    val kind: DeviceKind,
    val addedAt: Long = 0,
    val changedAt: Long = 0,
    /** The name it sends, for finding its protocol again. */
    val sent: String? = null,
    val note: String = "",
) {
    val address: String? get() = id.removePrefix("bt:").takeIf { id.startsWith("bt:") }
    val broadcastId: DeviceId? get() = if (id.startsWith("id:")) DeviceId.parse(id.removePrefix("id:")) else null

    companion object {
        const val PHONE = "phone"
        const val MAX_NAME = 24
        fun broadcast(id: DeviceId) = "id:" + id.hex
        fun linked(address: String) = "bt:$address"
    }
}

/** When and how much a device was used. */
data class DeviceUse(val sessions: Int, val minutes: Float, val firstAt: Long?, val lastAt: Long?, val averageLevel: Float?)

object DeviceBook {
    private const val MAX = 30
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(devices: List<KnownDevice>): String = json.encodeToString(devices)
    fun decode(text: String?): List<KnownDevice> =
        text?.let { runCatching { json.decodeFromString<List<KnownDevice>>(it) }.getOrNull() }.orEmpty().filter { it.id.isNotBlank() }.distinctBy { it.id }.take(MAX)

    /** Adds a device that is new; one that is known keeps the person's name for it. */
    fun seen(book: List<KnownDevice>, id: String, name: String, kind: DeviceKind, now: Long, sent: String? = null): List<KnownDevice> {
        val old = book.firstOrNull { it.id == id }
        if (old != null) return if (old.sent == null && sent != null) book.map { if (it.id == id) it.copy(sent = sent) else it } else book
        return (book + KnownDevice(id, name.trim().take(KnownDevice.MAX_NAME).ifEmpty { tr("Device {0}", book.size + 1) }, kind, now, now, sent)).takeLast(MAX)
    }

    fun name(book: List<KnownDevice>, id: String): String? = if (id == KnownDevice.PHONE) tr("This phone") else book.firstOrNull { it.id == id }?.name

    fun use(records: List<SessionRecord>, id: String): DeviceUse {
        val mine = records.filter { id in it.devices }
        val measured = mine.filter { it.averageLevel > 0 }
        return DeviceUse(
            mine.size, mine.sumOf { it.activeSeconds } / 60f, mine.minOfOrNull { it.startedAt }, mine.maxOfOrNull { it.startedAt },
            measured.takeIf { it.isNotEmpty() }?.let { m -> (m.sumOf { it.averageLevel.toDouble() * it.activeSeconds } / m.sumOf { it.activeSeconds }.coerceAtLeast(1)).toFloat() },
        )
    }
}

/** What to look for in the records. Everything that is set has to fit. */
data class RecordFilter(
    val text: String = "",
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val device: String? = null,
    val place: String? = null,
    val origin: Origin? = null,
    /** Played at this level at some point. */
    val level: Int? = null,
    val feeling: Int? = null,
    val label: String? = null,
    val weekday: DayOfWeek? = null,
    /** Three-hour block of the day, 0 to 7. */
    val block: Int? = null,
    val near: GeoPoint? = null,
    /** Exactly these sessions, chosen on a statistics screen; [idsLabel] says what they have in common. */
    val ids: Set<String>? = null,
    val idsLabel: String = "",
) {
    val isEmpty: Boolean get() = this == RecordFilter()

    fun find(records: List<SessionRecord>, zone: ZoneId, book: List<KnownDevice> = emptyList()): List<SessionRecord> =
        records.filter { matches(it, zone, book) }.sortedByDescending { it.startedAt }

    fun matches(r: SessionRecord, zone: ZoneId, book: List<KnownDevice> = emptyList()): Boolean {
        val at = Instant.ofEpochMilli(r.startedAt).atZone(zone)
        val day = at.toLocalDate()
        return (from == null || day >= from) && (to == null || day <= to) &&
            (device == null || device in r.devices) &&
            (place == null || r.place == place) &&
            (origin == null || r.origin == origin) &&
            (level == null || r.steps.any { it.mode == level }) &&
            (feeling == null || r.feeling == feeling) &&
            (label == null || r.labels.any { it.equals(label, true) }) &&
            (weekday == null || at.dayOfWeek == weekday) &&
            (block == null || at.hour / 3 == block) &&
            (ids == null || r.id in ids) &&
            (near == null || r.spot != null && Geo.distance(near, r.spot) <= NEAR_METRES) &&
            words(r, book)
    }

    /** Every word has to be somewhere: title, note, labels, place, device or month. */
    private fun words(r: SessionRecord, book: List<KnownDevice>): Boolean {
        val wanted = text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return true
        val all = (listOf(r.title, r.note, r.place, r.origin.label) + r.labels + r.devices.mapNotNull { DeviceBook.name(book, it) }).joinToString(" ").lowercase()
        return wanted.all { it in all }
    }

    companion object {
        const val NEAR_METRES = Spot.SAME
        fun blockLabel(block: Int) = "%02d–%02d".format(block * 3, block * 3 + 3)
    }
}
