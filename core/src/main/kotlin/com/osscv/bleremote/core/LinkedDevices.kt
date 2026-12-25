package com.osscv.bleremote.core

import java.security.MessageDigest
import kotlin.math.roundToInt

/** One write to a connected device. */
class LinkedPacket(val characteristic: String, val bytes: ByteArray)

/**
 * How one family of connectable devices takes a level. Only families with a documented
 * way to stop are listed.
 *
 * [names] are hashes of the advertised names (see [LinkedDrivers.hash]); to add a device,
 * hash its exact name. [prefixes] are plain, for names that end in a number.
 */
class LinkedDriver internal constructor(
    val id: String,
    internal val names: Set<String>,
    val service: String,
    /** The device's own highest value; levels 1..9 are spread over 1..max. */
    private val max: Int,
    private val level: (Int) -> List<LinkedPacket>,
    private val stop: (() -> List<LinkedPacket>)? = null,
    /** Sent once after connecting. */
    val hello: List<LinkedPacket> = emptyList(),
    internal val prefixes: List<String> = emptyList(),
    /** The service exists on no other family, so the name does not matter. */
    internal val unique: Boolean = false,
    /** Where text replies arrive, for devices that answer. */
    val notify: String? = null,
    /** Asked now and then; the answer is read by [LinkedReplies]. */
    val askBattery: LinkedPacket? = null,
    /** For models with a second part that takes a level of its own: its highest value and how to set it. */
    private val second: (model: String?) -> LinkedDriver.SecondPart? = { null },
) {
    /** [alone]: how to set the first part without touching the second, when that differs from the usual way. */
    internal class SecondPart(val max: Int, val level: (Int) -> List<LinkedPacket>, val alone: ((Int) -> List<LinkedPacket>)? = null)

    /** True when [model], as the device itself reports it, has a second part the app can set. */
    fun hasSecond(model: String?) = second(model) != null

    /** Sets both parts. Without a second part, [b] is ignored. */
    fun play(a: Int, b: Int, model: String?): List<LinkedPacket> {
        val part = second(model) ?: return play(a)
        fun value(level: Int, top: Int) = level.coerceIn(0, Command.MODE_COUNT).let { if (it == 0) 0 else scale(it, top) }
        return (part.alone ?: level)(value(a, max)) + part.level(value(b, part.max))
    }

    fun stopPackets(model: String?): List<LinkedPacket> = stopPackets() + (second(model)?.level?.invoke(0) ?: emptyList())


    fun play(level: Int): List<LinkedPacket> {
        val l = level.coerceIn(0, Command.MODE_COUNT)
        if (l == 0) return stopPackets()
        return level(scale(l, max))
    }

    fun stopPackets(): List<LinkedPacket> = stop?.invoke() ?: level(0)

    internal fun fits(name: String?): Boolean =
        name != null && (LinkedDrivers.hash(name) in names || prefixes.any { name.startsWith(it, ignoreCase = true) })

    companion object {
        internal fun scale(level: Int, max: Int) = (level * max / Command.MODE_COUNT.toDouble()).roundToInt().coerceAtLeast(1)
    }
}

object LinkedDrivers {

    /** Names are compared by hash, so the source does not list products. */
    fun hash(name: String): String = MessageDigest.getInstance("SHA-256")
        .digest(name.trim().lowercase().toByteArray())
        .joinToString("") { "%02x".format(it) }.take(12)

    private fun short(id: String) = "0000$id-0000-1000-8000-00805f9b34fb"

    private fun at(characteristic: String, vararg bytes: Int): List<LinkedPacket> =
        listOf(LinkedPacket(if (characteristic.length == 4) short(characteristic) else characteristic, ByteArray(bytes.size) { bytes[it].toByte() }))

    private fun text(characteristic: String, command: String) = LinkedPacket(characteristic, command.toByteArray(Charsets.US_ASCII))

    /** The serial-style text protocol: commands ending in ";", answers likewise. */
    private fun textDriver(service: String, write: String, notify: String) = LinkedDriver(
        "T", emptySet(), service, 20,
        level = { v -> listOf(text(write, "Vibrate:$v;")) },
        hello = listOf(text(write, "DeviceType;")),
        prefixes = listOf("LVS-", "LOVE-"),
        unique = true,
        notify = notify,
        askBattery = text(write, "Battery;"),
        second = { model ->
            when (model) {
                "P" -> LinkedDriver.SecondPart(20, { v -> listOf(text(write, "Vibrate2:$v;")) }, alone = { v -> listOf(text(write, "Vibrate1:$v;")) })
                "A", "C" -> LinkedDriver.SecondPart(20, { v -> listOf(text(write, "Rotate:$v;")) })
                "B" -> LinkedDriver.SecondPart(5, { v -> listOf(text(write, "Air:Level:$v;")) })
                else -> null
            }
        },
    )

    /** Its service id differs between models, so the driver is made to fit. */
    private fun textDriverFor(service: String): LinkedDriver? {
        val s = service.lowercase()
        return when {
            s == short("fff0") -> textDriver(s, short("fff2"), short("fff1"))
            s == "6e400001-b5a3-f393-e0a9-e50e24dcca9e" || THIRD.matches(s) -> textDriver(s, s.replaceRange(4, 8, "0002"), s.replaceRange(4, 8, "0003"))
            else -> null
        }
    }

    private val THIRD = Regex("[0-9a-f]{2}300001-002[0-9a-f]-4bd4-bbd5-a6920e4c5653")

    private const val F0 = "0451-4000-b000-000000000000"
    private const val M1 = "78667579-a914-49a4-8333-aa3c0cd8fedc"
    private const val S1 = "c5e7-47c7-8a6e-47ebc99d80e8"

    internal val all: List<LinkedDriver> = listOf(
        LinkedDriver(
            "A1", setOf("255d67603e20"), short("ff00"), 127,
            level = { v -> at("ff01", 0xF1, v) + at("ff01", 0xF2, v) },
            stop = { at("ff01", 0xF1, 0) + at("ff01", 0xF2, 0) },
        ),
        LinkedDriver(
            "A2", setOf("6a228a11186c"), short("ffe0"), 10,
            level = { v -> at("ffe1", 0x01, 0x80, 0x01, v) },
            stop = { at("ffe1", 0x01, 0x80, 0x01, 0) + at("ffe1", 0x01, 0x80, 0x02, 0) },
        ),
        LinkedDriver(
            "A3", setOf("dc120c772cff"), short("ffe0"), 10,
            level = { v -> at("ffe1", 0x55, 0x03, 0x03, 0x00, 0x01, v) },
            stop = { at("ffe1", 0x55, 0x03, 0x03, 0x00, 0x01, 0) + at("ffe1", 0x55, 0x07, 0x00, 0x00, 0x00, 0x00) },
        ),
        LinkedDriver(
            "A4", setOf("02b9af0d7fc4", "a7e3623504b6", "81c5c24b356d", "4088bc62e649", "9bc54af45f1a", "dc494b9c8409"), short("fff0"), 10,
            level = { v -> at("fff1", 0x01, 0x01, v) },
            stop = { at("fff1", 0x01, 0xFF, 0x00) },
        ),
        LinkedDriver(
            "A5", setOf("4304ce1008a2", "6efcb31beefe"), short("ff00"), 127,
            level = { v -> at("ff01", 0xF3, 0x00, v) },
            stop = { at("ff01", 0xF3, 0x00, 0x00) + at("ff01", 0xF4, 0x64) },
        ),
        LinkedDriver(
            "A6", setOf("a0048678496d"), short("ffe0"), 50,
            level = { v -> at("ffe1", 0xC5, 0x55, v, 0xAA) },
        ),
        LinkedDriver(
            "A7", setOf("48590a281977"), short("fff0"), 8,
            level = { v -> at("fff1", 0x01, v, v) },
            stop = { at("fff1", 0x02, 0x00, 0x00) },
        ),
        LinkedDriver(
            "A8", setOf("d9b0cd297f41"), short("fff0"), 4,
            level = { v -> at("fff1", 0x01, v, v) },
            stop = { at("fff1", 0x02, 0x00, 0x00) },
        ),
        LinkedDriver(
            "A9", setOf("93d1ca07caaa"), short("eea0"), 68,
            level = { v -> at("eea1", 0x69, 0x96, 0x03, 0x03, 0x01, 0x01, v) },
            stop = { at("eea1", 0x69, 0x96, 0x03, 0x03, 0x01, 0x00, 0x00) },
        ),
        LinkedDriver(
            "B1", setOf("f50e56baac3e"), short("eea0"), 100,
            level = { v -> at("ee01", 0x69, 0x96, 0x04, 0x02, v, 0x2C, v) },
        ),
        LinkedDriver(
            "B2", setOf("b2a085e8d23a"), short("fff0"), 99,
            level = { v -> at("fff2", 0x66, 0x3A, 0x00, 0x06, 0x00, 0x06, 0x01, 0x02, 0x00, 0x02, 0x04, v, 0xB5 + v) },
        ),
        LinkedDriver(
            "B3", setOf("dd11a608060c", "9a5a9799175f", "3144fdeb9b61", "8a768ea3806f"), short("ffe0"), 100,
            level = { v -> at("ffe1", 0xA1, 0x08, 0x01, 0x00, 0x00, 0x00, 0x64, v, 0x00, 0x64, 0xDF, 0x55) },
        ),
        LinkedDriver(
            "B4", setOf("6657c099de2c"), short("fff0"), 10,
            level = { v -> at("fff1", 0x01, 0x01, v) },
        ),
        LinkedDriver(
            "B5", setOf("891db618c2eb"), short("fff0"), 3,
            level = { v -> at("fff3", 0xB2, v - 1) },
            stop = { at("fff3", 0x80, 0x03) },
        ),
        LinkedDriver(
            "B6", setOf("6a11d2caa249", "d55920e29112"), short("fff0"), 100,
            level = { v -> at("fff2", 0x03, 0x02, v, 0x00) },
            stop = { at("fff2", 0x03, 0x02, 0x00, 0x00) + at("fff2", 0x02, 0x01, 0x00, 0x00) },
        ),
        LinkedDriver(
            "B7", setOf("7d5296dccba5"), short("fff0"), 100,
            level = { v -> at("fff5", 0x55, 0xAA, 0xF0, 0x01, 0x01, 0x0B, 0x65, 0xF7, 0x01, 0x01, v) },
        ),
        LinkedDriver(
            "B8", setOf("359906b4dbc5"), short("ffa0"), 3,
            level = { v -> at("ffa1", 0xA0, 0x01, 0x00, 0x00, v, 0x00) },
        ),
        LinkedDriver(
            "B9", setOf("e96c049a117f", "204bfcd0ea2a", "5d059be48eaf"), short("ffe0"), 6,
            level = { v -> at("ffe1", 0xA1, 0x01, v, 0x77, 0x55) },
        ),
        LinkedDriver(
            "C1", setOf("e894ea122d27", "2f89e3128b8d", "a6bbb8fa41b4", "80e423f30131", "88478c670eee", "8d0cffedee70", "de7fe4cacac9", "fc6819a53d33", "cd262e443dbb"), short("6000"), 100,
            level = { v -> at("6001", v) },
            stop = { at("6001", 0) + at("6002", 0) },
        ),
        LinkedDriver(
            "C2", setOf("6b9cf1ec107a", "20fd6dc3b6d3"), "53300001-0023-4bd4-bbd5-a6920e4c5653", 19,
            level = { v -> at("53300003-0023-4bd4-bbd5-a6920e4c5653", 0xFD, 0x8B, 0xDB, 0xAD, 0x95, 0x3C, 0x30, v, 0x9D - v) },
        ),
        LinkedDriver(
            "C3", setOf("c9ede9a2525e", "34659fd61a72", "b002a634647c", "426bd089d92a", "2a431f021a22", "a71939613b68", "19e05df6b2e5", "d6386c59a6bc", "fb9ca2061cd7", "75c75efe327a", "4d22004ddf81", "091e60675261"), "f000bb03-$F0", 15,
            level = { v -> at("f000c000-$F0", 0x0F, 0x03, 0x00, v * 16 + v, 0x00, 0x03, 0x00, 0x00) },
            stop = { at("f000c000-$F0", 0x0F, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00) },
            unique = true,
        ),
        LinkedDriver(
            "C4", emptySet(), "f000aa64-$F0", 100,
            level = { v -> at("f000aa68-$F0", v) },
            hello = at("f000aa65-$F0", 0x01),
            prefixes = listOf("PTVEA", "PBT", "PCS", "PHT"),
        ),
        LinkedDriver(
            "C5", setOf("979b1e88c831"), "a0d70001-4c16-4ba7-977a-d394920e13a3", 100,
            level = { v -> at("a0d70002-4c16-4ba7-977a-d394920e13a3", 0x01, v) },
            unique = true,
        ),
        LinkedDriver(
            "C6", setOf("d929deea3731"), "78667579-7b48-43db-b8c5-7928a6b0a335", 100,
            level = { v -> at(M1, 0x10, 0xFF, 0x04, 0x0A, 0x32, 0x32, 0x00, 0x04, 0x08, v, 0x64, 0x00, 0x04, 0x08, v, 0x64, 0x01) },
        ),
        LinkedDriver(
            "C7", setOf("ef9d96a13c8f"), "78667579-7b48-43db-b8c5-7928a6b0a335", 100,
            level = { v -> at(M1, 0x04, 0x08, v, 0x64, 0x00) },
        ),
        // Sends no name at all; it is recognised once connected.
        LinkedDriver(
            "C8", emptySet(), "51361500-$S1", 100,
            level = { v -> at("51361501-$S1", 0x01) + at("51361502-$S1", 0x00, 0x00, 0x00, v) },
            stop = { at("51361502-$S1", 0x00, 0x00, 0x00, 0x00) + at("51361501-$S1", 0x07) },
            unique = true,
        ),
    )

    /** True when a name seen while searching belongs to a device the app can use. */
    fun knows(name: String?): Boolean =
        name != null && (listOf("LVS-", "LOVE-").any { name.startsWith(it, ignoreCase = true) } || all.any { it.fits(name) })

    /**
     * The driver for a connected device: by name and service first, then by a service that
     * only one family has. Null means the app does not know how to talk to it.
     */
    fun find(name: String?, services: Collection<String>): LinkedDriver? {
        val ids = services.map { it.lowercase() }
        all.firstOrNull { it.service in ids && it.fits(name) }?.let { return it }
        all.firstOrNull { it.service in ids && it.unique }?.let { return it }
        val texts = ids.mapNotNull(::textDriverFor)
        // fff0 is used by many devices, so there the name has to match as well.
        return texts.firstOrNull { it.service != short("fff0") || it.fits(name) }
    }
}

/** Reads the text answers of devices that give them. */
class LinkedReplies {

    sealed interface Reply {
        data class Battery(val percent: Int) : Reply
        data class Identity(val model: String, val firmware: String) : Reply
        data object Ok : Reply
        data object Error : Reply
    }

    private val buffer = StringBuilder()

    /** Takes one notification, which may hold part of an answer, and returns the complete ones. */
    fun feed(text: String): List<Reply> {
        buffer.append(text)
        if (buffer.length > 1_000) buffer.setLength(0)
        val replies = mutableListOf<Reply>()
        while (true) {
            val end = buffer.indexOf(";")
            if (end < 0) break
            parse(buffer.substring(0, end).trim())?.let(replies::add)
            buffer.delete(0, end + 1)
        }
        return replies
    }

    private fun parse(s: String): Reply? = when {
        s.equals("OK", true) -> Reply.Ok
        s.startsWith("ERR", true) -> Reply.Error
        // While running, some models answer "s85" instead of "85".
        Regex("s?\\d{1,3}").matches(s) -> s.removePrefix("s").toInt().takeIf { it in 0..100 }?.let(Reply::Battery)
        Regex("[A-Za-z]{1,2}:\\d+:[0-9A-Fa-f]{12}").matches(s) -> s.split(':').let { Reply.Identity(it[0].uppercase(), it[1]) }
        else -> null
    }
}

/** Which kind of device is used. */
enum class DeviceKind(val labelEn: String) {
    /** Only listens to advertising packets; nothing can be known about it. */
    BROADCAST("Broadcast"),

    /** Connects over Bluetooth, so the app knows whether it is there and often how full it is. */
    LINKED("Connectable");

    val label: String get() = tr(labelEn)
}
