package com.osscv.bleremote.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The other side of [HostApi]: controls another phone from this app, for example from a TV
 * or a computer that cannot reach the device itself. Over the same Wi-Fi, or from anywhere
 * through the person's own server. Calls block.
 */
class LanClient(
    /** What to show: the other phone's address, or the server's name. */
    val host: String,
    /** 0 when it goes through a server. */
    val port: Int,
    private val transport: GuestTransport,
    /** Where to ask how two devices on different networks find each other for a call, or null on the same Wi-Fi. */
    val iceUrl: String? = null,
) {
    constructor(host: String, port: Int) : this(host, port, WifiTransport(host, port))
    constructor(link: RelayLink) : this(link.server.substringAfter("://"), 0, RelayTransport(link), "${link.server}/r/${link.room}/ice")

    /** The other phone answered, but said no. [pinNeeded] means joining again is the only way on. */
    class Refused(message: String, val pinNeeded: Boolean) : IOException(message)

    @Volatile
    private var token: String? = null
    private val json = Json { ignoreUnknownKeys = true }

    val joined: Boolean get() = token != null

    fun join(pin: String, name: String) {
        val reply = call("pair", body("pin" to JsonPrimitive(pin), "name" to JsonPrimitive(name)))
        token = json.parseToJsonElement(reply).jsonObject.getValue("token").jsonPrimitive.content
    }

    fun state(): LanState = json.decodeFromString(LanState.serializer(), call("state"))

    fun items(): List<LanItem> = json.decodeFromString(ListSerializer(LanItem.serializer()), call("items"))

    fun play(id: String) {
        call("play", body("id" to JsonPrimitive(id)))
    }

    /** 0 pauses. */
    fun level(level: Int) {
        call("level", body("level" to JsonPrimitive(level)))
    }

    /** A level for every part, in the order of [LanState.points]. */
    fun levels(levels: List<Int>) {
        call("level", body("levels" to JsonArray(levels.map(::JsonPrimitive))))
    }

    fun stop() {
        call("stop", "{}")
    }

    /** Gets in line, for control or to have [itemId] played. */
    fun turn(itemId: String? = null) {
        call("turn", body("id" to JsonPrimitive(itemId)))
    }

    fun leaveTurn(id: Int? = null) {
        call("leave", body("id" to JsonPrimitive(id)))
    }

    fun say(text: String) {
        call("say", body("text" to JsonPrimitive(text)))
    }

    fun messages(after: Int): List<PartyMessage> = json.decodeFromString(ListSerializer(PartyMessage.serializer()), call("messages", body("after" to JsonPrimitive(after))))

    /** Leaves notes for a call and picks up those that wait here. */
    fun notes(send: List<String>): List<String> =
        json.parseToJsonElement(call("notes", body("send" to JsonArray(send.map(::JsonPrimitive))))).jsonArray.map { it.jsonPrimitive.content }

    fun leave() {
        token = null
    }

    private fun body(vararg fields: Pair<String, JsonElement>) = buildJsonObject { fields.forEach { (k, v) -> put(k, v) } }.toString()

    private fun call(path: String, body: String? = null): String {
        val (status, text) = transport.call(if (body == null) "GET" else "POST", "/api/$path", token, body)
        if (status == 200) return text
        val reason = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
        if (status == 401) token = null
        throw Refused(reason ?: "That did not work", pinNeeded = status == 401)
    }

    /** Straight to the other phone on the same Wi-Fi. */
    private class WifiTransport(private val host: String, private val port: Int) : GuestTransport {
        override fun call(method: String, path: String, token: String?, body: String?): Pair<Int, String> {
            val connection = URL("http://$host:$port$path").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                token?.let { connection.setRequestProperty("X-Token", it) }
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    val bytes = body.toByteArray()
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val status = connection.responseCode
                val text = (if (status == 200) connection.inputStream else connection.errorStream)
                    ?.use { it.readNBytesCompat(MAX_REPLY_BYTES) }?.toString(Charsets.UTF_8).orEmpty()
                return status to text
            } finally {
                connection.disconnect()
            }
        }

        private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (true) {
                val n = read(buffer)
                if (n < 0) break
                if (out.size() + n > limit) throw IOException("The answer is too long")
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }

    companion object {
        private const val TIMEOUT_MS = 4_000
        private const val MAX_REPLY_BYTES = 512 * 1024

        /**
         * Reads what the other phone shows, with or without "http://" and the port. Only
         * addresses of a home network count: the PIN must not travel anywhere else.
         */
        fun parse(address: String): LanClient? {
            val text = address.trim().removePrefix("http://").trimEnd('/')
            val match = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})(?::(\\d{1,5}))?").matchEntire(text) ?: return null
            val parts = match.groupValues.subList(1, 5).map { it.toInt() }
            if (parts.any { it > 255 }) return null
            val (a, b) = parts
            val local = a == 10 || a == 172 && b in 16..31 || a == 192 && b == 168
            if (!local) return null
            val port = match.groupValues[5].ifEmpty { LanServer.DEFAULT_PORT.toString() }.toInt()
            return if (port in 1..65_535) LanClient(parts.joinToString("."), port) else null
        }
    }
}
