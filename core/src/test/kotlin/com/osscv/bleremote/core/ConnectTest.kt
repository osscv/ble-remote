package com.osscv.bleremote.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Control through the person's own server, following along, and other AIs. */
class ConnectTest {
    private val access = LanAccess { System.currentTimeMillis() }
    private val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val chat = PartyChat()
    private val notes = CallNotes()
    private var process: Process? = null
    private var relay: RelayHost? = null

    private val host = object : LanHost {
        override fun state(guest: LanGuest) = LanState("running", "Waves", null, null, null, 3, 6, false, (1..9).map { "Mode $it" }, you = guest.id, said = chat.last)
        override fun items() = listOf(LanItem("scene:waves", "Waves", "Rhythm", "10 min", 2))
        override fun play(itemId: String, guest: LanGuest): String? { calls += "play $itemId"; return null }
        override fun level(level: Int, guest: LanGuest): String? { calls += "level $level"; return if (level > 6) "Too high" else null }
        override fun levels(levels: List<Int>, guest: LanGuest): String? { calls += "levels $levels"; return null }
        override fun stop(guest: LanGuest): String? { calls += "stop"; return null }
        override fun turn(itemId: String?, guest: LanGuest): String? { calls += "turn $itemId"; return null }
        override fun leaveTurn(id: Int?, guest: LanGuest) { calls += "leave $id" }
        override fun say(text: String, guest: LanGuest) { chat.say(guest.id, guest.name, text) }
        override fun messages(after: Int) = chat.after(after)
        override fun notes(send: List<String>, guest: LanGuest): List<String> { send.forEach { notes.fromGuest(guest.id, it) }; return notes.forGuest(guest.id) }
    }
    private val api = HostApi(access, host)

    @After
    fun tearDown() {
        relay?.close()
        process?.destroy()
    }

    // --- Links ---

    @Test
    fun `a link holds the key after the hash and the room gives nothing away`() {
        val link = RelayLink.create("https://remote.example/play")
        assertEquals(link, RelayLink.parse("Join me: ${link.text} !"))
        assertEquals(43, link.key.length)
        assertEquals(22, link.room.length)
        assertFalse(link.room in link.key || link.key.take(22) == link.room)
        assertNotEquals(link.room, RelayLink.create("https://remote.example").room)
        for (bad in listOf("https://remote.example/#short", "http://remote.example/#${link.key}", "https://remote.example/", "javascript:x#${link.key}", "https://remote.example/#${link.key}x")) assertNull(bad, RelayLink.parse(bad))
    }

    @Test
    fun `server addresses are cleaned up, and without https only at home`() {
        assertEquals("https://remote.example", RelayLink.server(" Remote.Example/ "))
        assertEquals("https://remote.example:8443/play", RelayLink.server("https://remote.example:8443/play/"))
        assertEquals("http://192.168.1.5:8788", RelayLink.server("192.168.1.5:8788"))
        assertEquals("http://100.101.102.103:8788", RelayLink.server("http://100.101.102.103:8788"))
        assertEquals("http://nas.local:8788", RelayLink.server("nas.local:8788"))
        for (bad in listOf("", "http://remote.example", "http://8.8.8.8", "ftp://remote.example", "https://user:pass@remote.example", "https://remote.example/?a=b", "not a server")) assertNull(bad, RelayLink.server(bad))
    }

    // --- Locking ---

    @Test
    fun `what the server passes on is locked and tied to its request`() {
        val link = RelayLink.create("https://remote.example")
        val a = RelayCipher(link)
        val ask = RelayAsk("client-one", 1, "POST", "/api/say", "token", "{\"text\":\"hello\"}")
        val sealed = a.lock(ask)
        assertFalse(sealed.contains("hello"))
        assertNotEquals("never the same twice", sealed, a.lock(ask))
        assertEquals(ask, RelayCipher(link).openAsk(sealed))
        assertNull("another key", RelayCipher(RelayLink.create("https://remote.example")).openAsk(sealed))
        assertNull("changed on the way", a.openAsk(sealed.dropLast(2) + (if (sealed.endsWith("AA")) "BB" else "AA")))
        assertNull(a.openAsk("rubbish"))
        val reply = a.lock(RelayReply(200, "{}"), ask)
        assertEquals(RelayReply(200, "{}"), a.openReply(reply, ask))
        assertNull("the answer to another request", a.openReply(reply, ask.copy(n = 2)))
        assertNull("an answer is not a request", a.openAsk(reply))
    }

    @Test
    fun `every request counts once, also when they overtake each other`() {
        val seen = SeenAsks()
        fun ask(n: Long, c: String = "client-one") = seen.fresh(RelayAsk(c, n, "GET", "/"))
        assertTrue(ask(1))
        assertFalse(ask(1))
        assertTrue(ask(5))
        assertTrue(ask(3))
        assertFalse(ask(3))
        assertFalse(ask(5))
        assertTrue(ask(5, "client-two"))
        assertTrue(ask(100))
        assertFalse("too old to tell", ask(20))
        assertTrue(ask(99))
        assertFalse(ask(0))
        assertFalse(ask(1, "x"))
    }

    // --- Through the real server ---

    private fun server(vararg env: Pair<String, String>): String {
        val script = File("../server/relay.mjs")
        assumeTrue("needs node", script.exists() && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val port = java.net.ServerSocket(0).use { it.localPort }
        val b = ProcessBuilder("node", script.path).redirectErrorStream(true)
        b.environment().putAll(mapOf("PORT" to "$port", "HOST" to "127.0.0.1", "STUN_PORT" to "0") + env)
        val p = b.start()
        process = p
        check(p.inputStream.bufferedReader().readLine().contains("port $port"))
        return "http://127.0.0.1:$port"
    }

    private fun share(link: RelayLink, password: String? = null, token: String = RelayHost.newToken()): java.util.concurrent.LinkedBlockingQueue<RelayHost.State> {
        val states = java.util.concurrent.LinkedBlockingQueue<RelayHost.State>()
        relay = RelayHost(link, token, password, api) { if (states.lastOrNull() != it) states += it }.also { it.start() }
        return states
    }

    private fun java.util.concurrent.LinkedBlockingQueue<RelayHost.State>.until(wanted: RelayHost.State) {
        val end = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < end) if (poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) == wanted) return
        throw AssertionError("never $wanted")
    }

    @Test
    fun `a guest controls, chats and calls from anywhere`() {
        val link = RelayLink.create(server("PASSWORD" to "pw"))
        assertEquals(true, RelayInfo.ask(link.server)?.password)
        share(link, "pw").until(RelayHost.State.ONLINE)
        val guest = LanClient(RelayLink.parse(link.text)!!)
        val wrong = if (access.pin == "000000") "000001" else "000000"
        assertEquals("That PIN is not right", (runCatching { guest.join(wrong, "Sam") }.exceptionOrNull() as LanClient.Refused).message)
        guest.join(access.pin, "Sam")
        assertEquals("Waves", guest.state().title)
        assertEquals("scene:waves", guest.items().single().id)
        guest.level(4)
        guest.levels(listOf(2, 0))
        assertEquals("Too high", (runCatching { guest.level(9) }.exceptionOrNull() as LanClient.Refused).message)
        guest.play("scene:waves")
        guest.turn()
        guest.turn("scene:waves")
        guest.leaveTurn(3)
        guest.stop()
        assertEquals(listOf("level 4", "levels [2, 0]", "level 9", "play scene:waves", "turn null", "turn scene:waves", "leave 3", "stop"), calls.toList())
        guest.say("Hi there")
        assertEquals("Hi there", guest.messages(0).single().text)
        assertEquals(emptyList<PartyMessage>(), guest.messages(1))
        notes.fromHost(guest.state().you, "answer")
        assertEquals(listOf("answer"), guest.notes(listOf("offer")))
        assertEquals("offer", notes.forHost().single().second)
        // Someone else at the same time.
        val second = LanClient(link).apply { join(access.pin, "Kim") }
        val threads = (1..8).map { n -> Thread { (if (n % 2 == 0) guest else second).state() }.apply { start() } }
        threads.forEach { it.join(8_000) }
        assertEquals(2, access.guests().size)
        // The phone leaves.
        relay!!.close()
        val end = System.currentTimeMillis() + 5_000
        var gone: Throwable? = null
        while (gone == null && System.currentTimeMillis() < end) gone = runCatching { guest.state() }.exceptionOrNull()
        assertTrue("$gone", gone is IOException && gone !is LanClient.Refused)
    }

    @Test
    fun `the phone says why the server does not let it in, and comes back after a break`() {
        val address = server("PASSWORD" to "pw")
        val link = RelayLink.create(address)
        share(link, "nope").until(RelayHost.State.WRONG_PASSWORD)
        relay!!.close()
        val token = RelayHost.newToken()
        val states = share(link, "pw", token)
        states.until(RelayHost.State.ONLINE)
        val first = relay!!
        share(link, "pw").until(RelayHost.State.TAKEN)
        relay!!.close()
        relay = first
        process!!.destroy()
        process!!.waitFor()
        states.until(RelayHost.State.NO_ANSWER)
        assertNull(runCatching { RelayInfo.ask(address) }.getOrNull())
    }

    @Test
    fun `another AI gets through the server with the bridge`() {
        val link = RelayLink.create(server())
        api.mcp = mcp
        share(link).until(RelayHost.State.ONLINE)
        fun talk(vararg options: String): String {
            val p = ProcessBuilder("node", "../server/mcp-bridge.mjs", *options, "--token", "tok").start()
            p.outputStream.bufferedWriter().use { it.write("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"set_level","arguments":{"level":3}}}""" + "\n") }
            return p.inputStream.bufferedReader().readLine().orEmpty().also { p.destroy() }
        }
        val first = talk("--link", link.text)
        assertTrue(first, first.contains("\"id\":1") && !first.contains("isError\":true"))
        LanServer(java.net.InetAddress.getByName("127.0.0.1"), api, 0).use { wifi ->
            val second = talk("--url", wifi.url.removeSuffix("/") + "/mcp")
            assertTrue(second, second.contains("result"))
        }
        assertEquals(listOf("level 3", "level 3"), calls.toList())
    }

    // --- Following ---

    private fun state(kind: String, level: Int?, mode: ShareMode = ShareMode.SYNC) = LanState(kind, "x", null, null, null, level, 9, false, emptyList(), mode = mode)

    @Test
    fun `following plays along up to the own limit and stops with the other side`() {
        val f = SyncFollower(maxLevel = 4)
        assertNull("off until switched on", f.heard(state("running", 3), 0))
        f.turnOn(0)
        assertEquals(SyncFollower.Do.Play(3), f.heard(state("running", 3), 1_000))
        assertNull("nothing new", f.heard(state("running", 3), 2_000))
        assertEquals(SyncFollower.Do.Play(4), f.heard(state("running", 9), 3_000))
        assertEquals(SyncFollower.Do.Play(0), f.heard(state("paused", 0), 4_000))
        assertEquals(SyncFollower.Do.Stop, f.heard(state("idle", null), 5_000))
        assertNull(f.heard(state("idle", null), 6_000))
        assertEquals(SyncFollower.Do.Play(2), f.heard(state("running", 2), 7_000))
        // No longer two-way: stop playing along.
        assertEquals(SyncFollower.Do.Stop, f.heard(state("running", 2, ShareMode.CONTROL), 8_000))
    }

    @Test
    fun `following ends when the other side falls silent or STOP is pressed here`() {
        val f = SyncFollower()
        f.turnOn(0)
        f.heard(state("running", 5), 1_000)
        assertNull(f.tick(5_000))
        assertEquals(SyncFollower.Do.Stop, f.tick(1_000 + SyncFollower.SILENCE_MS))
        assertNull(f.tick(60_000))
        assertEquals("it comes back with the connection", SyncFollower.Do.Play(5), f.heard(state("running", 5), 61_000))
        f.turnOff()
        assertNull("STOP here holds", f.heard(state("running", 6), 62_000))
        assertFalse(f.on)
    }

    @Test
    fun `the chat keeps what is new, tidy and short`() {
        val c = PartyChat()
        assertFalse(c.say(1, "Sam", "  \u0000 "))
        repeat(250) { c.say(1, "Sam", "m$it") }
        assertEquals(200, c.after(0).size)
        assertEquals("m249", c.after(249).single().text)
        c.say(1, "Sam", "x".repeat(2_000))
        assertEquals(PartyChat.MAX_TEXT, c.after(250).single().text.length)
        c.clear()
        assertTrue(c.after(0).isEmpty())
        assertEquals("numbers go on, so nothing is missed", 251, c.last)
    }

    // --- Another AI ---

    private var rules = McpRules(maxLevel = 5, maxMinutes = 10, askFirst = false)
    private val questions = PartyQuestions()
    private val played = mutableListOf<ProgramSpec>()
    private val saved = mutableListOf<ProgramSpec>()
    private var refuse: String? = null

    private val mcpHost = object : McpHost {
        override fun rules() = rules
        override fun state() = LanState("idle", "Ready", null, null, null, null, 9, false, (1..9).map { ModeNames.DEFAULT.mode(it) }.toMutableList().also { it[0] = "Purr" })
        override fun items() = host.items()
        override fun play(program: ProgramSpec, from: String): String? = refuse ?: run { played += program; calls += "from $from"; null }
        override fun program(itemId: String) = if (itemId == "scene:waves") ProgramSpec.Custom("Waves", listOf(SeqStep(8, 60), SeqStep(2, 60)), 30) else null
        override fun save(program: ProgramSpec): String? { saved += program; return null }
        override fun level(level: Int, from: String): String? { calls += "level $level"; return null }
        override fun stop(from: String): String? { calls += "stop"; return null }
        override fun say(text: String, from: String) { chat.say(9, from, text) }
        override fun messages(after: Int) = chat.after(after)
        override fun ask(question: String, options: List<String>, from: String) = questions.ask(from, question, options)
        override fun answer(id: Int) = questions.get(id)
        override fun history() = "12 sessions"
    }
    private val mcp = McpServer("tok", mcpHost)

    private fun rpc(body: String, headers: Map<String, String>? = null, token: String? = "tok"): Pair<Int, JsonObject> {
        val r = mcp.handle("POST", token, body, headers)
        return r.status to (runCatching { Json.parseToJsonElement(r.body).jsonObject }.getOrNull() ?: JsonObject(emptyMap()))
    }

    private fun JsonObject.at(path: String): JsonObject = path.split('.').fold(this) { o, k -> o.getValue(k).jsonObject }
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    private fun tool(name: String, args: String = "{}"): Pair<Boolean, String> {
        val r = rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$args}}""").second.at("result")
        return (r["isError"]?.jsonPrimitive?.content != "true") to r.getValue("content").jsonArray[0].jsonObject.str("text")
    }

    @Test
    fun `an older client shakes hands first`() {
        val (status, hello) = rpc("""{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"desk","title":"Desk AI"}}}""")
        assertEquals(200, status)
        assertEquals("2025-06-18", hello.at("result").str("protocolVersion"))
        assertEquals("Desk AI", mcp.client)
        assertEquals(202, rpc("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").first)
        val listed = rpc("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", mapOf("mcp-protocol-version" to "2025-06-18")).second.at("result").getValue("tools").jsonArray
        assertTrue(listed.any { it.jsonObject.str("name") == "stop" })
        assertTrue("no history without permission", listed.none { it.jsonObject.str("name") == "get_history" })
        assertEquals("2025-11-25", rpc("""{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""").second.at("result").str("protocolVersion"))
        assertEquals("-32601", rpc("""{"jsonrpc":"2.0","id":3,"method":"nope"}""").second.at("error").str("code"))
        assertEquals("[", mcp.handle("POST", "tok", """[{"jsonrpc":"2.0","id":1,"method":"ping"},{"jsonrpc":"2.0","method":"notifications/x"}]""").body.take(1))
    }

    @Test
    fun `a newer client needs no handshake and is checked strictly`() {
        val meta = """"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientInfo":{"name":"new"},"io.modelcontextprotocol/clientCapabilities":{}}"""
        fun h(method: String, name: String? = null, version: String = "2026-07-28") = listOfNotNull("mcp-protocol-version" to version, "mcp-method" to method, name?.let { "mcp-name" to it }).toMap()
        val (s1, d) = rpc("""{"jsonrpc":"2.0","id":"a","method":"server/discover","params":{$meta}}""", h("server/discover"))
        assertEquals(200, s1)
        assertEquals("complete", d.at("result").str("resultType"))
        assertEquals("ble-remote", d.at("result._meta").getValue("io.modelcontextprotocol/serverInfo").jsonObject.str("name"))
        assertTrue(d.at("result").containsKey("ttlMs") && d.at("result").containsKey("cacheScope"))
        val list = rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{$meta}}""", h("tools/list")).second.at("result")
        assertEquals("private", list.str("cacheScope"))
        val call = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"stop","arguments":{},$meta}}"""
        assertEquals("complete", rpc(call, h("tools/call", "stop")).second.at("result").str("resultType"))
        assertEquals("complete", rpc(call, h("tools/call", "=?base64?c3RvcA==?=")).second.at("result").str("resultType"))
        // Without HTTP headers, as through a bridge.
        assertEquals("complete", rpc(call).second.at("result").str("resultType"))
        assertEquals(listOf("stop", "stop", "stop"), calls.toList())
        fun problem(r: Pair<Int, JsonObject>) = r.first to r.second.at("error").str("code").toInt()
        assertEquals(400 to -32020, problem(rpc(call, h("tools/call", "play_program"))))
        assertEquals(400 to -32020, problem(rpc(call, h("tools/call"))))
        assertEquals(400 to -32020, problem(rpc(call, h("tools/call", "stop", "2025-11-25"))))
        assertEquals(400 to -32602, problem(rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", h("tools/list"))))
        val old = rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{"_meta":{"io.modelcontextprotocol/protocolVersion":"2030-01-01"}}}""", h("tools/list", version = "2030-01-01"))
        assertEquals(400 to -32022, problem(old))
        assertEquals("2030-01-01", old.second.at("error.data").str("requested"))
        assertEquals(404 to -32601, problem(rpc("""{"jsonrpc":"2.0","id":1,"method":"ping","params":{$meta}}""", h("ping"))))
        assertEquals("nothing went through that should not", 3, calls.size)
    }

    @Test
    fun `only with the token`() {
        for (t in listOf(null, "", "tok2", "TOK")) assertEquals(401, rpc("{}", token = t).first)
        assertEquals(405, mcp.handle("GET", "tok", "").status)
        assertEquals(400, mcp.handle("POST", "tok", "nonsense").status)
        assertEquals("off until switched on", 404, api.handle("POST", "/mcp", "tok", "{}").status)
        api.mcp = mcp
        assertEquals(401, api.handle("POST", "/mcp", access.pin, "{}").status)
    }

    @Test
    fun `whatever the AI asks for, the person's limits hold`() {
        assertTrue(tool("play_program", """{"id":"scene:waves"}""").first)
        val held = played.single()
        assertTrue(held.timeline().segments.maxOf { it.mode } <= 5)
        assertEquals(600, ProgramLength.seconds(held))
        assertTrue(tool("play_program", """{"id":"scene:waves","minutes":2,"max_level":3}""").second.contains("plays"))
        assertEquals(120, ProgramLength.seconds(played.last()))
        assertTrue(played.last().timeline().segments.maxOf { it.mode } <= 3)
        assertTrue(tool("set_level", """{"level":9}""").second.contains("limit is 5"))
        assertTrue("level 5" in calls)
        assertFalse(tool("set_level", """{"level":12}""").first)
        assertFalse(tool("play_program", """{"id":"scene:nope"}""").first)
        val (ok, _) = tool("create_program", """{"name":"Rounds","steps":[{"level":9,"seconds":600},{"level":0,"seconds":20}],"repeat":0,"save":true}""")
        assertTrue(ok)
        assertTrue(saved.single().timeline().segments.maxOf { it.mode } <= 5)
        assertTrue(ProgramLength.seconds(saved.single())!! <= 600)
        assertFalse(tool("create_program", """{"name":"Bad","steps":[{"level":3}]}""").first)
        assertFalse(tool("create_program", """{"name":"Empty","steps":[]}""").first)
        refuse = "The person said no"
        assertEquals(false to "The person said no", tool("play_program", """{"id":"scene:waves"}"""))
    }

    @Test
    fun `it can look, talk and ask, and read the records only when allowed`() {
        val status = tool("get_status").second
        assertTrue(status, status.contains("Nothing plays") && status.contains("level 5 at most") && status.contains("1 = Purr") && !status.contains("2 = "))
        assertTrue(tool("list_programs", """{"search":"rhythm"}""").second.startsWith("scene:waves | Waves"))
        assertEquals("Nothing found.", tool("list_programs", """{"search":"zzz"}""").second)
        tool("say", """{"text":"Hello"}""")
        assertTrue(tool("read_chat").second.contains("AI: Hello"))
        Thread { Thread.sleep(300); questions.open?.let { questions.answer(it.id, "Softer") } }.start()
        assertEquals("They answered: Softer", tool("ask_person", """{"question":"How is it?","options":["Good","Softer"]}""").second)
        assertTrue(tool("get_answer", """{"id":1}""").second.contains("Softer"))
        assertFalse(tool("get_answer", """{"id":7}""").first)
        assertFalse(tool("get_history").first)
        rules = rules.copy(history = true)
        assertEquals("12 sessions", tool("get_history").second)
        assertEquals("-32602", rpc("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"delete_everything"}}""").second.at("error").str("code"))
    }

    // --- Who may do what ---

    private class FakePlayer : PartyPlayer {
        val log = mutableListOf<String>()
        var playing: ProgramSpec? = null
        var why: String? = null
        override fun start(program: ProgramSpec, ai: Boolean): Boolean { playing = program; log += "start ${program.name}"; return true }
        override fun level(levels: List<Int>): Boolean { log += "level $levels"; return true }
        override fun stop(): Boolean { playing = null; log += "stop"; return true }
        override fun end() { playing = null }
        override fun blocked() = why
    }

    private var ms = 0L
    private val phone = FakePlayer()
    private fun party() = PartyRun(phone, kotlin.random.Random(1)) { ms }
    private val sam = PartyRun.guest(1)
    private val kim = PartyRun.guest(2)
    private val short = ProgramSpec.Custom("Short", listOf(SeqStep(9, 60)))

    @Test
    fun `without turns everybody controls, up to the limit, and hold holds`() {
        val p = party().apply { maxLevel = 6 }
        assertNull(p.level(listOf(9), sam, "Sam"))
        assertNull(p.play(short, kim, "Kim"))
        assertEquals("level [6]", phone.log[0])
        assertEquals(6, phone.playing!!.timeline().segments.maxOf { it.mode })
        p.hold()
        assertEquals(PartyRun.HELD, p.level(listOf(2), sam, "Sam"))
        assertEquals(PartyRun.HELD, p.play(short, sam, "Sam"))
        assertFalse(p.mayControl(sam))
        assertNull("STOP always works", p.stop(sam))
        p.allowAgain()
        p.mode = ShareMode.WATCH
        assertEquals("You can only watch", p.level(listOf(2), sam, "Sam"))
        assertNull("another AI has its own switch", p.refusal(PartyRun.MCP))
        p.mode = ShareMode.CONTROL
        phone.why = "Not during a call"
        assertEquals("Not during a call", p.level(listOf(2), sam, "Sam"))
    }

    @Test
    fun `people take turns and the next one follows when the time is over`() {
        val p = party().apply { turns = true; queue.turnSeconds = 60 }
        assertNull("nobody waits: touching it is enough", p.level(listOf(3), sam, "Sam"))
        assertTrue(p.mayControl(sam))
        assertEquals("It is not your turn yet", p.level(listOf(4), kim, "Kim"))
        assertNull("a program gets in line instead", p.play(short, kim, "Kim"))
        assertNull(p.turn(sam, "Sam"))
        assertEquals(listOf("Sam", "Kim", "Sam"), p.queue.lines(ms, sam).map { it.name })
        assertEquals(listOf(true, false, true), p.queue.lines(ms, sam).map { it.mine })
        ms += 59_000
        p.tick()
        assertTrue(p.mayControl(sam))
        ms += 1_000
        p.tick()
        assertEquals("Short", phone.playing!!.name)
        p.leaveTurn(kim, null)
        assertTrue("the next one is on", p.mayControl(sam))
        assertNull("and what played before is over", phone.playing)
        assertNull(p.stop(kim))
        assertTrue("STOP empties the line", p.queue.isEmpty)
        assertEquals("stop", phone.log.last())
    }

    @Test
    fun `AI characters play in turns with people until their time is over`() {
        val p = party().apply { maxLevel = 5 }
        assertNull(p.addPlayer(Persona.BUILT_IN[0], 60, 5))
        assertNull(p.addPlayer(Persona.BUILT_IN[1].copy(maxLevel = 2), 60, 5))
        assertTrue(p.turns)
        val names = mutableListOf<String>()
        repeat(12) {
            phone.playing?.let { spec ->
                names += spec.name
                val top = spec.timeline().segments.maxOf { it.mode }
                assertTrue("$top", top <= if (spec.name == "Luna") 2 else 5)
                assertEquals(60, ProgramLength.seconds(spec))
            }
            ms += 60_000
            p.tick()
        }
        assertEquals(listOf("Nova", "Luna", "Nova", "Luna", "Nova"), names.take(5))
        assertTrue("$names", names.size in 5..7)
        assertNull(phone.playing)
        assertTrue(p.aiPlayers.isEmpty())
        assertTrue(p.chat.after(0).any { it.name == "Luna" })

        p.addPlayer(Persona.BUILT_IN[2], 60, 5)
        ms += 60_000
        p.tick()
        assertEquals("alone, it goes on by itself", "Sunny", phone.playing!!.name)
        p.turn(sam, "Sam")
        ms += 60_000
        p.tick()
        assertTrue(p.mayControl(sam))
        p.hold()
        ms += 600_000
        p.tick()
        assertTrue("after STOP nothing comes back", p.queue.isEmpty && p.aiPlayers.isEmpty())
    }
}
