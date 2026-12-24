package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Something a guest can start. */
@Serializable
data class LanItem(
    val id: String,
    val title: String,
    val group: String,
    val length: String,
    val strength: Int,
    val description: String = "",
    /** The shape of the program, as an SVG path in a [WAVE_WIDTH] x [WAVE_HEIGHT] box. */
    val wave: String = "",
) {
    companion object {
        const val WAVE_WIDTH = 240
        const val WAVE_HEIGHT = 72

        fun wave(spec: ProgramSpec): String = WaveShape.svg(spec.timeline(), WAVE_WIDTH.toFloat(), WAVE_HEIGHT.toFloat())
    }
}

/** What a guest's page shows. */
@Serializable
data class LanState(
    /** "idle", "running", "paused" or "stopping". */
    val kind: String,
    val title: String,
    val detail: String?,
    val clock: String?,
    val clockLabel: String?,
    /** Level playing now, 0 when paused, null when idle. */
    val level: Int?,
    /** The highest level guests may use. */
    val maxLevel: Int,
    /** The host pressed STOP: guests can only watch until the host allows control again. */
    val held: Boolean,
    val names: List<String>,
    /** How much of it has played, 0 to 1, or null when it has no end. */
    val progress: Float? = null,
)

/** The phone's side: called on server threads. A string result is a reason it was refused. */
interface LanHost {
    fun state(): LanState
    fun items(): List<LanItem>
    fun play(itemId: String, guest: LanGuest): String?
    fun level(level: Int, guest: LanGuest): String?
    fun stop(guest: LanGuest): String?
}

/**
 * A small web server for the same Wi-Fi: it serves one control page and a JSON API, so
 * anyone nearby can join from a phone's browser. It only listens on the Wi-Fi address,
 * accepts only requests addressed to it, and needs the PIN for everything but the page.
 */
class LanServer(
    private val address: InetAddress,
    private val access: LanAccess,
    private val host: LanHost,
    port: Int = DEFAULT_PORT,
) : Closeable {

    private val socket = ServerSocket()
    private val pool = ThreadPoolExecutor(2, MAX_THREADS, 30, TimeUnit.SECONDS, ArrayBlockingQueue(32))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val port: Int
    val url: String get() = "http://${address.hostAddress}:$port"

    @Volatile
    private var running = true

    init {
        socket.reuseAddress = true
        try {
            socket.bind(InetSocketAddress(address, port), 16)
        } catch (_: java.io.IOException) {
            // The usual port is taken: any free one will do.
            socket.bind(InetSocketAddress(address, 0), 16)
        }
        this.port = socket.localPort
        Thread({ acceptLoop() }, "lan-accept").apply { isDaemon = true }.start()
    }

    private fun acceptLoop() {
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: java.io.IOException) {
                break
            }
            try {
                pool.execute { serve(client) }
            } catch (_: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    override fun close() {
        running = false
        runCatching { socket.close() }
        pool.shutdownNow()
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private class Response(val status: Int, val type: String, val body: ByteArray, val keep: Boolean = false)

    @Serializable
    private data class PairBody(val pin: String = "", val name: String = "")

    @Serializable
    private data class PairReply(val token: String)

    @Serializable
    private data class PlayBody(val id: String = "")

    @Serializable
    private data class LevelBody(val level: Int = -1)

    @Serializable
    private data class Problem(val error: String)

    private fun serve(client: Socket) {
        client.use {
            try {
                client.soTimeout = READ_TIMEOUT_MS
                val request = read(BufferedInputStream(client.getInputStream())) ?: return
                write(client.getOutputStream(), answer(request))
            } catch (_: Exception) {
                // A broken or slow connection only affects itself.
            }
        }
    }

    private fun answer(r: Request): Response {
        // Only answer requests made to this address, so a web page elsewhere cannot reach in.
        val expected = "${address.hostAddress}:$port"
        if (r.headers["host"] != expected) return problem(403, "Wrong address")
        val origin = r.headers["origin"]
        if (origin != null && origin != "http://$expected") return problem(403, "Wrong origin")

        if (r.method == "GET" && r.path == "/") return Response(200, "text/html; charset=utf-8", PAGE)
        if (r.method == "GET") FONTS[r.path]?.let { return Response(200, "font/woff2", it.value, keep = true) }
        if (r.path == "/api/pair" && r.method == "POST") return pair(r)
        val guest = access.guest(r.headers["x-token"]) ?: return problem(401, "Enter the PIN again")
        return when (r.method + " " + r.path) {
            "GET /api/state" -> ok(json.encodeToString(LanState.serializer(), host.state()))
            "GET /api/items" -> ok(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(LanItem.serializer()), host.items()))
            "POST /api/play" -> done(host.play(parse(PlayBody.serializer(), r.body)?.id.orEmpty(), guest))
            "POST /api/level" -> {
                val level = parse(LevelBody.serializer(), r.body)?.level ?: -1
                if (level in 0..Command.MODE_COUNT) done(host.level(level, guest)) else problem(400, "Bad level")
            }
            "POST /api/stop" -> done(host.stop(guest))
            else -> problem(404, "Not found")
        }
    }

    private fun pair(r: Request): Response {
        val body = parse(PairBody.serializer(), r.body) ?: return problem(400, "Bad request")
        return when (val result = access.pair(body.pin, body.name)) {
            is LanAccess.PairResult.Ok -> ok(json.encodeToString(PairReply.serializer(), PairReply(result.token)))
            LanAccess.PairResult.WrongPin -> problem(403, "That PIN is not right")
            is LanAccess.PairResult.Locked -> problem(429, "Too many tries. Wait ${result.seconds} s, then use the new PIN on the phone")
            LanAccess.PairResult.Full -> problem(403, "Too many people are connected")
        }
    }

    private fun <T> parse(serializer: kotlinx.serialization.KSerializer<T>, body: String): T? =
        runCatching { json.decodeFromString(serializer, body) }.getOrNull()

    private fun done(refused: String?) = if (refused == null) ok("{}") else problem(409, refused)

    private fun ok(body: String) = Response(200, "application/json", body.toByteArray())

    private fun problem(status: Int, message: String) =
        Response(status, "application/json", json.encodeToString(Problem.serializer(), Problem(message)).toByteArray())

    // --- A minimal, strict reading of HTTP/1.1 ---

    private fun read(input: InputStream): Request? {
        val budget = intArrayOf(MAX_HEADER_BYTES)
        val first = line(input, budget)?.split(' ') ?: return null
        if (first.size != 3 || first[0] !in setOf("GET", "POST") || !first[2].startsWith("HTTP/1.")) return null
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = line(input, budget) ?: return null
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) return null
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        if (headers.containsKey("transfer-encoding")) return null
        val length = headers["content-length"]?.let { it.toIntOrNull() ?: return null } ?: 0
        if (length !in 0..MAX_BODY_BYTES) return null
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) return null
            read += n
        }
        return Request(first[0], first[1].substringBefore('?'), headers, body.toString(Charsets.UTF_8))
    }

    private fun line(input: InputStream, budget: IntArray): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || --budget[0] < 0) return null
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun write(out: OutputStream, r: Response) {
        val reason = if (r.status == 200) "OK" else "Error"
        val head = "HTTP/1.1 ${r.status} $reason\r\n" +
            "Content-Type: ${r.type}\r\n" +
            "Content-Length: ${r.body.size}\r\n" +
            "Cache-Control: ${if (r.keep) "max-age=86400" else "no-store"}\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Frame-Options: DENY\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; font-src 'self'; form-action 'none'; base-uri 'none'\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(r.body)
        out.flush()
    }

    companion object {
        const val DEFAULT_PORT = 8787
        private const val MAX_THREADS = 8
        private const val READ_TIMEOUT_MS = 5_000
        private const val MAX_HEADER_BYTES = 8_192
        private const val MAX_BODY_BYTES = 4_096

        private fun file(name: String): ByteArray = LanServer::class.java.getResourceAsStream("/lan/$name")!!.use { it.readBytes() }

        private val PAGE: ByteArray by lazy { file("index.html") }

        /** The app's typeface, so the page looks the same without fetching anything from elsewhere. */
        private val FONTS = listOf("regular", "medium", "semibold", "bold").associate { "/jakarta-$it.woff2" to lazy { file("jakarta-$it.woff2") } }
    }
}
