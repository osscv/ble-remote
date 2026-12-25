package com.osscv.bleremote.core

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException

/**
 * A small web server for the same Wi-Fi: it serves one control page and a JSON API, so
 * anyone nearby can join from a phone's browser. It only listens on the Wi-Fi address,
 * accepts only requests addressed to it, and leaves the rest to [HostApi].
 */
class LanServer(
    private val address: InetAddress,
    private val api: HostApi,
    port: Int = DEFAULT_PORT,
) : Closeable {

    private val socket = ServerSocket()
    private val pool = RelayHost.workers(MAX_THREADS, 32)

    /** Another AI may wait for the person's answer; nobody else waits for that. */
    private val slow = RelayHost.workers(3, 8)
    private val open = ConcurrentHashMap<InetAddress, Int>()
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
            val from = client.inetAddress
            if (open.merge(from, 1, Int::plus)!! > MAX_FROM_ONE) {
                done(client, from)
                continue
            }
            try {
                pool.execute { serve(client, from) }
            } catch (_: RejectedExecutionException) {
                done(client, from)
            }
        }
    }

    override fun close() {
        running = false
        runCatching { socket.close() }
        pool.shutdownNow()
        slow.shutdownNow()
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private class Response(val status: Int, val type: String, val body: ByteArray, val keep: Boolean = false)

    private fun done(client: Socket, from: InetAddress) {
        runCatching { client.close() }
        open.computeIfPresent(from) { _, n -> (n - 1).takeIf { it > 0 } }
    }

    private fun serve(client: Socket, from: InetAddress) {
        var handedOn = false
        try {
            client.soTimeout = READ_TIMEOUT_MS
            val request = read(BufferedInputStream(client.getInputStream())) ?: return
            if (request.path == HostApi.MCP) {
                slow.execute {
                    try {
                        write(client.getOutputStream(), answer(request))
                    } catch (_: java.io.IOException) {
                        // It is gone already.
                    } finally {
                        done(client, from)
                    }
                }
                handedOn = true
            } else {
                write(client.getOutputStream(), answer(request))
            }
        } catch (_: Exception) {
            // A broken or slow connection only affects itself.
        } finally {
            if (!handedOn) done(client, from)
        }
    }

    private fun answer(r: Request): Response {
        // Only answer requests made to this address, so a web page elsewhere cannot reach in.
        val expected = "${address.hostAddress}:$port"
        if (r.headers["host"] != expected) return problem(403, tr("Wrong address"))
        val origin = r.headers["origin"]
        if (origin != null && origin != "http://$expected") return problem(403, tr("Wrong origin"))

        if (r.method == "GET" && r.path == "/") return Response(200, "text/html; charset=utf-8", PAGE)
        if (r.method == "GET") SCRIPTS[r.path]?.let { return Response(200, "text/javascript; charset=utf-8", it.value) }
        if (r.method == "GET") FONTS[r.path]?.let { return Response(200, "font/woff2", it.value, keep = true) }
        val token = r.headers["x-token"] ?: r.headers["authorization"]?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
        val reply = api.answer(r.method, r.path, token, r.body, r.headers)
        return Response(reply.status, "application/json", reply.body.toByteArray())
    }

    private fun problem(status: Int, message: String) = api.problem(status, message).let { Response(it.status, "application/json", it.body.toByteArray()) }

    // --- A minimal, strict reading of HTTP/1.1 ---

    private fun read(input: InputStream): Request? {
        val budget = intArrayOf(MAX_HEADER_BYTES)
        // One byte now and then would keep a thread busy for hours.
        val until = System.nanoTime() + REQUEST_MS * 1_000_000
        val first = line(input, budget, until)?.split(' ') ?: return null
        if (first.size != 3 || first[0] !in setOf("GET", "POST", "DELETE") || !first[2].startsWith("HTTP/1.")) return null
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = line(input, budget, until) ?: return null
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
            if (n < 0 || System.nanoTime() > until) return null
            read += n
        }
        return Request(first[0], first[1].substringBefore('?'), headers, body.toString(Charsets.UTF_8))
    }

    private fun line(input: InputStream, budget: IntArray, until: Long): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || --budget[0] < 0 || System.nanoTime() > until) return null
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
    }

    private fun write(out: OutputStream, r: Response) {
        val reason = if (r.status in 200..299) "OK" else "Error"
        val head = "HTTP/1.1 ${r.status} $reason\r\n" +
            "Content-Type: ${r.type}\r\n" +
            "Content-Length: ${r.body.size}\r\n" +
            "Cache-Control: ${if (r.keep) "max-age=86400" else "no-store"}\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Frame-Options: DENY\r\n" +
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; connect-src 'self'; font-src 'self'; form-action 'none'; base-uri 'none'\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(r.body)
        out.flush()
    }

    companion object {
        const val DEFAULT_PORT = 8787
        private const val MAX_THREADS = 16

        /** A browser opens six at most for one page. */
        private const val MAX_FROM_ONE = 8
        private const val REQUEST_MS = 10_000L
        private const val READ_TIMEOUT_MS = 5_000
        private const val MAX_HEADER_BYTES = 8_192
        private const val MAX_BODY_BYTES = HostApi.MAX_BODY

        /** A file of the page; the app's own call screen uses the same call script. */
        fun file(name: String): ByteArray = LanServer::class.java.getResourceAsStream("/lan/$name")!!.use { it.readBytes() }

        private val PAGE: ByteArray by lazy { file("index.html") }

        private val SCRIPTS = listOf("words.js", "app.js", "call.js").associate { "/$it" to lazy { file(it) } }

        /** The app's typeface, so the page looks the same without fetching anything from elsewhere. */
        private val FONTS = listOf("regular", "medium", "semibold", "bold").associate { "/jakarta-$it.woff2" to lazy { file("jakarta-$it.woff2") } }
    }
}
