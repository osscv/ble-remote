package com.osscv.bleremote.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.Socket

/** Talks to the real server over a local socket. */
class LanTest {
    private var now = 0L
    private val access = LanAccess { now }
    private val calls = mutableListOf<String>()
    private var held = false
    private lateinit var server: LanServer

    private val host = object : LanHost {
        override fun state(guest: LanGuest) = LanState("running", "Waves <b>", "Mode 3", "05:00", "left", 3, 6, held, (1..9).map { "Mode $it" })
        override fun items() = listOf(LanItem("s:waves", "Waves", "Scenes", "Loops", 2))
        override fun play(itemId: String, guest: LanGuest) = refuse() ?: run { calls += "play $itemId ${guest.name}"; null }
        override fun level(level: Int, guest: LanGuest) = refuse() ?: run { calls += "level $level"; null }
        override fun stop(guest: LanGuest): String? { calls += "stop"; return null }
        private fun refuse() = if (held) "On hold" else null
    }

    @Before
    fun setUp() {
        server = LanServer(InetAddress.getByName("127.0.0.1"), HostApi(access, host), port = 0)
    }

    @After
    fun tearDown() = server.close()

    private fun raw(text: String): String = Socket("127.0.0.1", server.port).use { s ->
        s.soTimeout = 8_000
        s.getOutputStream().write(text.toByteArray())
        s.getOutputStream().flush()
        s.getInputStream().readBytes().toString(Charsets.UTF_8)
    }

    private fun call(method: String, path: String, body: String? = null, token: String? = null, extra: String = "", hostHeader: String = "127.0.0.1:${server.port}"): Pair<Int, String> {
        val answer = raw(
            "$method $path HTTP/1.1\r\nHost: $hostHeader\r\n" + (token?.let { "X-Token: $it\r\n" } ?: "") + extra +
                (body?.let { "Content-Length: ${it.toByteArray().size}\r\n" } ?: "") + "\r\n" + (body ?: ""),
        )
        if (answer.isEmpty()) return 0 to ""
        return answer.substringAfter(' ').take(3).toInt() to answer.substringAfter("\r\n\r\n")
    }

    private fun join(): String {
        val (status, body) = call("POST", "/api/pair", """{"pin":"${access.pin}","name":"Sam"}""")
        assertEquals(200, status)
        return body.substringAfter("\"token\":\"").substringBefore('"')
    }

    @Test
    fun guestJoinsWithThePinAndControls() {
        assertEquals(401, call("GET", "/api/state").first)
        assertEquals(401, call("POST", "/api/stop", "{}", token = "guess").first)
        val token = join()
        val (status, state) = call("GET", "/api/state", token = token)
        assertEquals(200, status)
        assertTrue(state.contains("\"maxLevel\":6"))
        assertEquals(200, call("POST", "/api/play", """{"id":"s:waves"}""", token).first)
        assertEquals(200, call("POST", "/api/level", """{"level":4}""", token).first)
        assertEquals(400, call("POST", "/api/level", """{"level":40}""", token).first)
        assertEquals(200, call("POST", "/api/stop", "{}", token).first)
        assertEquals(listOf("play s:waves Sam", "level 4", "stop"), calls)
        assertEquals("Sam", access.guests().single().name)
    }

    @Test
    fun heldAndRemovedGuestsCannotControl() {
        val token = join()
        held = true
        val (status, body) = call("POST", "/api/level", """{"level":4}""", token)
        assertEquals(409, status)
        assertTrue(body.contains("On hold"))
        assertEquals(200, call("POST", "/api/stop", "{}", token).first) // STOP always works
        access.remove(access.guests().single().id)
        assertEquals(401, call("GET", "/api/state", token = token).first)
    }

    @Test
    fun guessingThePinIsPointless() {
        val pin = access.pin
        val wrong = if (pin == "000000") "000001" else "000000"
        repeat(LanAccess.MAX_FAILURES - 1) { assertEquals(403, call("POST", "/api/pair", """{"pin":"$wrong"}""").first) }
        assertEquals(429, call("POST", "/api/pair", """{"pin":"$wrong"}""").first)
        assertFalse(access.pin == pin && access.pin == wrong)
        // Locked even with the right PIN, until the wait is over.
        assertEquals(429, call("POST", "/api/pair", """{"pin":"${access.pin}"}""").first)
        now += LanAccess.LOCK_MS + 1
        join()
    }

    @Test
    fun onlyRequestsMeantForThisAddressAreAnswered() {
        val token = join()
        assertEquals(403, call("GET", "/api/state", token = token, hostHeader = "evil.example:${server.port}").first)
        assertEquals(403, call("POST", "/api/stop", "{}", token, extra = "Origin: http://evil.example\r\n").first)
        assertTrue(calls.isEmpty())
        assertEquals(404, call("GET", "/../../etc/passwd", token = token).first)
    }

    @Test
    fun malformedAndOversizedRequestsAreDropped() {
        assertEquals("", raw("NONSENSE\r\n\r\n"))
        // Endless headers: closed without an answer (possibly as a reset).
        assertEquals("", runCatching { raw("GET / HTTP/1.1\r\n" + "A: b\r\n".repeat(5_000) + "\r\n") }.getOrDefault(""))
        assertEquals(0, call("POST", "/api/pair", "x".repeat(70_000)).first)
        assertEquals("", raw("POST /api/pair HTTP/1.1\r\nHost: x\r\nContent-Length: -1\r\n\r\n"))
        assertEquals(200, call("GET", "/").first) // still serving
    }

    @Test
    fun pageIsSelfContained() {
        val answer = raw("GET / HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\n\r\n")
        assertTrue(answer.contains("Content-Security-Policy: default-src 'none'"))
        assertFalse(Regex("(src|href)=\"http").containsMatchIn(answer))
        assertFalse(answer.contains("innerHTML"))
    }

    @Test
    fun joiningIsLimited() {
        repeat(LanAccess.MAX_GUESTS) { join() }
        assertEquals(403, call("POST", "/api/pair", """{"pin":"${access.pin}"}""").first)
        val names = LanAccess { now }
        assertTrue(names.pair(names.pin, "a\u0000\nb" + "c".repeat(50)) is LanAccess.PairResult.Ok)
        assertEquals("ab" + "c".repeat(22), names.guests().single().name)
        assertNull(names.guest(null))
    }

    @Test
    fun theAppItselfCanBeTheGuest() {
        val client = LanClient("127.0.0.1", server.port)
        val wrong = runCatching { client.join(if (access.pin == "000000") "000001" else "000000", "TV") }.exceptionOrNull()
        assertTrue(wrong is LanClient.Refused && !wrong.pinNeeded)
        assertFalse(client.joined)
        assertTrue((runCatching { client.state() }.exceptionOrNull() as LanClient.Refused).pinNeeded)

        client.join(access.pin, "TV \"living room\"")
        assertEquals("Waves <b>", client.state().title)
        assertEquals(listOf("s:waves"), client.items().map { it.id })
        client.level(4)
        client.play("s:waves")
        client.stop()
        assertEquals("level 4", calls[0])
        assertTrue(calls[1].startsWith("play s:waves TV"))
        assertEquals("stop", calls[2])

        held = true
        val no = runCatching { client.level(2) }.exceptionOrNull() as LanClient.Refused
        assertEquals("On hold", no.message)
        client.stop() // Always allowed.

        access.reset()
        assertTrue((runCatching { client.state() }.exceptionOrNull() as LanClient.Refused).pinNeeded)
        assertFalse(client.joined)
    }

    @Test
    fun onlyHomeNetworkAddressesAreAccepted() {
        assertEquals("192.168.1.23" to 8787, LanClient.parse(" http://192.168.1.23:8787/ ")?.let { it.host to it.port })
        assertEquals("10.0.0.5" to LanServer.DEFAULT_PORT, LanClient.parse("10.0.0.5")?.let { it.host to it.port })
        assertEquals("172.20.1.1" to 9000, LanClient.parse("172.20.1.1:9000")?.let { it.host to it.port })
        for (bad in listOf("", "8.8.8.8", "172.32.0.1", "192.168.1", "192.168.1.300", "192.168.1.2:99999", "https://192.168.1.2", "example.com", "192.168.1.2/x")) {
            assertNull(bad, LanClient.parse(bad))
        }
    }

    @Test
    fun thePageBringsItsOwnTypeface() {
        val (status, font) = call("GET", "/jakarta-bold.woff2")
        assertEquals(200, status)
        assertTrue(font.startsWith("wOF2"))
        assertEquals(401, call("GET", "/jakarta-other.woff2").first)
    }

    @Test
    fun everySceneHasAPictureThatStaysInItsFrame() {
        for (scene in Scenes.all) {
            val path = LanItem.wave(scene.spec)
            assertTrue(scene.id, Regex("M[\\d. ]+(C[\\d. ]+)+").matches(path))
            val numbers = Regex("[\\d.]+").findAll(path).map { it.value.toFloat() }.toList()
            assertTrue(scene.id, numbers.filterIndexed { i, _ -> i % 2 == 0 }.all { it in 0f..LanItem.WAVE_WIDTH.toFloat() })
            assertTrue(scene.id, numbers.filterIndexed { i, _ -> i % 2 == 1 }.all { it in -0.1f..LanItem.WAVE_HEIGHT + 0.1f })
        }
    }
}
