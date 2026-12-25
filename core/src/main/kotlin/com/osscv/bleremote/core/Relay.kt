package com.osscv.bleremote.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A meeting place on the person's own server. The [key] is only in the link, after the #,
 * which browsers never send: the server passes on what it cannot read. Whoever has the
 * link still needs the PIN from the phone.
 */
data class RelayLink(val server: String, val key: String) {

    /** Where the two sides meet; tells the server nothing about the key. */
    val room: String by lazy { encode(MessageDigest.getInstance("SHA-256").digest(("room|$key").toByteArray()).copyOf(16)) }

    val text: String get() = "$server/#$key"

    companion object {
        private val KEY = Regex("[A-Za-z0-9_-]{43}")

        fun create(server: String, random: SecureRandom = SecureRandom()) = RelayLink(server, encode(ByteArray(32).also(random::nextBytes)))

        /** Reads a link as it was sent, also inside a longer message. */
        fun parse(text: String): RelayLink? {
            val found = Regex("(https?://[^\\s#]+)#([A-Za-z0-9_-]{43})(?![A-Za-z0-9_-])").find(text.trim()) ?: return null
            val server = server(found.groupValues[1]) ?: return null
            return RelayLink(server, found.groupValues[2].takeIf(KEY::matches) ?: return null)
        }

        /**
         * A server address in its usual form, or null. Without https only addresses inside
         * the home network count, so the password and who is talking stay private.
         */
        fun server(address: String): String? {
            val typed = address.trim().trimEnd('/')
            if (typed.isEmpty()) return null
            val withScheme = if (Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(typed)) typed else (if (isHome(typed.substringBefore('/').substringBefore(':'))) "http://" else "https://") + typed
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
            if (uri.scheme.lowercase() !in setOf("https", "http") || uri.scheme.lowercase() == "http" && !isHome(host)) return null
            return uri.scheme.lowercase() + "://" + host + (if (uri.port > 0) ":${uri.port}" else "") + uri.path.orEmpty().trimEnd('/')
        }

        fun isHome(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
            val p = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})").matchEntire(host)?.groupValues?.drop(1)?.map { it.toInt() } ?: return false
            if (p.any { it > 255 }) return false
            // 100.64/10 is what private networks such as Tailscale use.
            return p[0] == 10 || p[0] == 127 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31 || p[0] == 100 && p[1] in 64..127
        }

        internal fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        internal fun decode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    }
}

/** What a guest asks, before it is locked. */
@Serializable
data class RelayAsk(
    /** The guest's own random name for itself, and the number of this request: an old one is never answered again. */
    val c: String,
    val n: Long,
    val m: String,
    val p: String,
    val t: String? = null,
    val b: String = "",
    /** The phone's latest [RelayWord], from its last answer. */
    val e: String = "",
)

@Serializable
data class RelayReply(val s: Int, val b: String, /** The word to use from now on. */ val e: String = "")

/**
 * A random word that the phone puts into every answer and wants to see in every request. It
 * changes each minute, and the one before still counts. So a server that keeps a request
 * back, or saves it for after the phone was started again, cannot use it any more.
 */
class RelayWord(private val random: SecureRandom = SecureRandom(), private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var before = ""
    private var word = new()
    private var since = clock()

    @Synchronized
    fun now(): String {
        val age = clock() - since
        if (age >= CHANGE_MS) {
            before = if (age < 2 * CHANGE_MS) word else ""
            word = new()
            since = clock()
        }
        return word
    }

    @Synchronized
    fun isGood(given: String): Boolean = given.isNotEmpty() && (given == now() || given == before)

    private fun new() = RelayLink.encode(ByteArray(12).also(random::nextBytes))

    companion object {
        const val CHANGE_MS = 60_000L

        /** Answer to a request with an old word: ask again with the one that came along. Nothing was done. */
        const val AGAIN = 428
    }
}

/** Locks and unlocks what goes through the server (AES-256-GCM). Tied to the room, the side and the request. */
class RelayCipher(link: RelayLink, private val random: SecureRandom = SecureRandom()) {
    private val room = link.room
    private val key = SecretKeySpec(RelayLink.decode(link.key), "AES")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun lock(ask: RelayAsk): String = seal(json.encodeToString(RelayAsk.serializer(), ask), "ask|$room")
    fun openAsk(sealed: String): RelayAsk? = open(sealed, "ask|$room")?.let { runCatching { json.decodeFromString(RelayAsk.serializer(), it) }.getOrNull() }
    fun lock(reply: RelayReply, to: RelayAsk): String = seal(json.encodeToString(RelayReply.serializer(), reply), "reply|$room|${to.c}|${to.n}")
    fun openReply(sealed: String, to: RelayAsk): RelayReply? = open(sealed, "reply|$room|${to.c}|${to.n}")?.let { runCatching { json.decodeFromString(RelayReply.serializer(), it) }.getOrNull() }

    private fun seal(text: String, about: String): String {
        val iv = ByteArray(IV).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(about.toByteArray())
        return RelayLink.encode(iv + cipher.doFinal(text.toByteArray()))
    }

    private fun open(sealed: String, about: String): String? = runCatching {
        val bytes = RelayLink.decode(sealed)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV))
        cipher.updateAAD(about.toByteArray())
        String(cipher.doFinal(bytes, IV, bytes.size - IV))
    }.getOrNull()

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

/** Remembers which requests were answered, so the server cannot send one again. Requests may overtake each other a little. */
class SeenAsks {
    private class Window(var top: Long, var bits: Long)

    private val clients = object : LinkedHashMap<String, Window>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Window>) = size > MAX
    }

    /** True exactly once for each request. */
    @Synchronized
    fun fresh(ask: RelayAsk): Boolean {
        if (ask.n < 1 || ask.c.length !in 8..64) return false
        val w = clients.getOrPut(ask.c) { Window(0, 0) }
        val ahead = ask.n - w.top
        if (ahead > 0) {
            w.bits = if (ahead >= 64) 1 else (w.bits shl ahead.toInt()) or 1
            w.top = ask.n
            return true
        }
        val behind = -ahead
        if (behind >= 64) return false
        val bit = 1L shl behind.toInt()
        if (w.bits and bit != 0L) return false
        w.bits = w.bits or bit
        return true
    }

    private companion object {
        const val MAX = 1_000
    }
}

/** Small JSON-over-HTTP calls to the server; blocks. */
internal object RelayHttp {
    class Answer(val status: Int, val body: String)

    private const val MAX_REPLY = 1024 * 1024

    fun call(url: String, body: String?, headers: Map<String, String> = emptyMap(), readMs: Int = 10_000, onOpen: (HttpURLConnection) -> Unit = {}): Answer {
        val c = URL(url).openConnection() as HttpURLConnection
        onOpen(c)
        try {
            c.connectTimeout = 8_000
            c.readTimeout = readMs
            // A redirect could carry the password somewhere else.
            c.instanceFollowRedirects = false
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val bytes = body.toByteArray()
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val out = java.io.ByteArrayOutputStream()
            stream?.use { s ->
                val buffer = ByteArray(8_192)
                while (true) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_REPLY) throw IOException(tr("The answer is too long"))
                    out.write(buffer, 0, n)
                }
            }
            return Answer(status, out.toString(Charsets.UTF_8.name()))
        } finally {
            // The connection goes back to the pool once its answer was read.
            if (c.errorStream == null && runCatching { c.responseCode }.isFailure) c.disconnect()
        }
    }
}

/** What a server says about itself. */
@Serializable
data class RelayInfo(
    val app: String = "",
    val version: Int = 0,
    /** Rooms are only for those with the server's password. */
    val password: Boolean = false,
    /** It can help two phones find each other for a call. */
    val calls: Boolean = false,
    /** It can pass a call on when they cannot reach each other directly. */
    val turn: Boolean = false,
) {
    val ours: Boolean get() = app == NAME

    companion object {
        const val NAME = "ble-remote-relay"
        private val json = Json { ignoreUnknownKeys = true }

        /** Asks the server at [address]; null when something else answers there. Throws when nothing does. Blocks. */
        fun ask(address: String): RelayInfo? {
            val a = RelayHttp.call("$address/info", null, readMs = 6_000)
            return runCatching { json.decodeFromString(serializer(), a.body) }.getOrNull()?.takeIf { a.status == 200 && it.ours }
        }
    }
}

/**
 * The phone's side of a meeting place: waits at the server for requests, answers them with
 * the same [HostApi] as on the same Wi-Fi, and comes back by itself after a break.
 */
class RelayHost(
    private val link: RelayLink,
    /** Proves to the server that the room is this phone's; guests never see it. */
    private val hostToken: String,
    private val password: String?,
    private val api: HostApi,
    private val onState: (State) -> Unit,
) : Closeable {

    enum class State { CONNECTING, ONLINE, NO_ANSWER, WRONG_PASSWORD, TAKEN, NOT_OURS }

    @Serializable
    private data class Ask(val id: Long, val data: String)

    @Serializable
    private data class Polled(val asks: List<Ask> = emptyList())

    @Serializable
    private data class Answered(val id: Long, val data: String)

    /** Requests this phone does not answer, so that they do not take up places at the server. */
    @Serializable
    private data class Listen(val drop: List<Long> = emptyList())

    private val cipher = RelayCipher(link)
    private val seen = SeenAsks()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val word = RelayWord()
    private val pool = workers(6, 64)

    /** Another AI may wait for the person's answer; nobody else waits for that, least of all a STOP. */
    private val slow = workers(3, 16)
    private var dropped = mutableListOf<Long>()
    private val base = "${link.server}/r/${link.room}"
    private val headers = mapOf("X-Host" to hostToken) + (password?.takeIf { it.isNotBlank() }?.let { mapOf("X-Password" to it) } ?: emptyMap())

    @Volatile
    private var running = true

    @Volatile
    private var waiting: HttpURLConnection? = null
    private val thread = Thread({ loop() }, "relay-host").apply { isDaemon = true }

    fun start() = thread.start()

    private fun loop() {
        var wait = 1_000L
        var open = false
        onState(State.CONNECTING)
        while (running) {
            val state = try {
                if (!open) {
                    when (RelayHttp.call("$base/open", "{}", headers).status) {
                        200 -> State.ONLINE.also { open = true }
                        401 -> State.WRONG_PASSWORD
                        403 -> State.TAKEN
                        // Too busy, or the proxy in front of it runs without it.
                        429, in 500..599 -> State.NO_ANSWER
                        else -> State.NOT_OURS
                    }
                } else {
                    val listen = json.encodeToString(Listen.serializer(), Listen(dropped))
                    dropped = mutableListOf()
                    val a = RelayHttp.call("$base/poll", listen, headers, readMs = POLL_READ_MS) { waiting = it }
                    if (a.status == 200) {
                        json.decodeFromString(Polled.serializer(), a.body).asks.forEach(::answer)
                    } else {
                        // The server started again and forgot the room.
                        open = false
                    }
                    State.ONLINE
                }
            } catch (_: IOException) {
                open = false
                State.NO_ANSWER
            } catch (_: IllegalArgumentException) {
                open = false
                State.NOT_OURS
            }
            if (!running) return
            onState(state)
            if (open) {
                wait = 1_000L
                continue
            }
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                return
            }
            wait = (wait * 2).coerceAtMost(MAX_WAIT_MS)
        }
    }

    private fun answer(ask: Ask) {
        // Wrong key, damaged or sent again: no answer, as if nobody was here.
        val request = cipher.openAsk(ask.data)?.takeIf(seen::fresh)
        if (request == null) {
            dropped += ask.id
            return
        }
        try {
            (if (request.p == HostApi.MCP) slow else pool).execute {
                val reply = when {
                    !word.isGood(request.e) -> HostApi.Reply(RelayWord.AGAIN, "")
                    request.b.length > HostApi.MAX_BODY -> api.problem(413, tr("Too long"))
                    else -> api.answer(request.m, request.p, request.t, request.b)
                }
                val body = json.encodeToString(Answered.serializer(), Answered(ask.id, cipher.lock(RelayReply(reply.status, reply.body, word.now()), request)))
                runCatching { RelayHttp.call("$base/reply", body, headers) }
            }
        } catch (_: RejectedExecutionException) {
            // Too busy; the guest asks again.
            dropped += ask.id
        }
    }

    /** How two devices on different networks find each other for a call, as the server knows it; "" when it does not say. Blocks. */
    fun ice(): String = runCatching { RelayHttp.call("$base/ice", null, headers, readMs = 5_000) }.getOrNull()?.takeIf { it.status == 200 }?.body.orEmpty()

    /** Leaves at once; the server is told so that guests hear about it. */
    override fun close() {
        if (!running) return
        running = false
        pool.shutdown()
        slow.shutdown()
        Thread({
            runCatching { waiting?.disconnect() }
            thread.interrupt()
            runCatching { RelayHttp.call("$base/close", "{}", headers, readMs = 3_000) }
        }, "relay-close").apply { isDaemon = true }.start()
    }

    companion object {
        /** A little longer than the server keeps a request waiting. */
        private const val POLL_READ_MS = 40_000
        private const val MAX_WAIT_MS = 30_000L

        /** [count] threads at once, gone when there is nothing to do; [waiting] more requests may wait. */
        internal fun workers(count: Int, waiting: Int) = ThreadPoolExecutor(count, count, 30, TimeUnit.SECONDS, ArrayBlockingQueue(waiting)).apply { allowCoreThreadTimeOut(true) }

        fun newToken(random: SecureRandom = SecureRandom()): String = RelayLink.encode(ByteArray(24).also(random::nextBytes))
    }
}

/** How a guest's requests reach the other phone. Returns status and body; throws when it cannot be reached. */
fun interface GuestTransport {
    fun call(method: String, path: String, token: String?, body: String?): Pair<Int, String>
}

/** Over the person's own server. */
class RelayTransport(private val link: RelayLink) : GuestTransport {
    private val cipher = RelayCipher(link)
    private val me = RelayLink.encode(ByteArray(12).also(SecureRandom()::nextBytes))
    private val count = java.util.concurrent.atomic.AtomicLong()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile
    private var word = ""

    @Serializable
    private data class Sealed(val data: String = "")

    override fun call(method: String, path: String, token: String?, body: String?): Pair<Int, String> {
        val first = once(method, path, token, body)
        val reply = if (first.s == RelayWord.AGAIN) once(method, path, token, body) else first
        return reply.s to reply.b
    }

    private fun once(method: String, path: String, token: String?, body: String?): RelayReply {
        val ask = RelayAsk(me, count.incrementAndGet(), method, path, token, body.orEmpty(), word)
        val a = RelayHttp.call("${link.server}/r/${link.room}/ask", json.encodeToString(Sealed.serializer(), Sealed(cipher.lock(ask))), readMs = 25_000)
        if (a.status != 200) throw IOException(if (a.status == 503 || a.status == 404) tr("The other phone is not connected") else tr("The server did not pass it on"))
        val sealed = runCatching { json.decodeFromString(Sealed.serializer(), a.body) }.getOrNull()
        val reply = sealed?.let { cipher.openReply(it.data, ask) } ?: throw IOException(tr("The answer could not be read"))
        word = reply.e
        return reply
    }
}

/** A server the person runs (or someone they trust runs) as a meeting place. Its password is stored apart from this. */
@Serializable
data class OwnServer(val id: String, val name: String, val address: String) {
    companion object {
        const val MAX = 10
        private val json = Json { ignoreUnknownKeys = true }
        fun encode(list: List<OwnServer>): String = json.encodeToString(list)
        fun decode(text: String?): List<OwnServer> =
            text?.let { runCatching { json.decodeFromString<List<OwnServer>>(it) }.getOrNull() }.orEmpty()
                .mapNotNull { s -> RelayLink.server(s.address)?.let { s.copy(name = s.name.trim().take(24).ifEmpty { it.substringAfter("://") }, address = it) } }.distinctBy { it.id }.take(MAX)
    }
}
