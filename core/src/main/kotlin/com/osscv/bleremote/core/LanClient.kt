package com.osscv.bleremote.core

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The other side of [LanServer]: controls a phone on the same Wi-Fi from this app, for
 * example from a TV or a computer that cannot reach the device itself. Calls block.
 */
class LanClient(val host: String, val port: Int) {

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

    fun stop() {
        call("stop", "{}")
    }

    fun leave() {
        token = null
    }

    private fun body(vararg fields: Pair<String, JsonPrimitive>) = buildJsonObject { fields.forEach { (k, v) -> put(k, v) } }.toString()

    private fun call(path: String, body: String? = null): String {
        val connection = URL("http://$host:$port/api/$path").openConnection() as HttpURLConnection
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
            if (status == 200) return text
            val reason = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
            if (status == 401) token = null
            throw Refused(reason ?: "That did not work", pinNeeded = status == 401)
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
