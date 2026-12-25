package com.osscv.bleremote.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.MessageDigest

/** What the person lets another AI do. */
data class McpRules(
    /** It never goes higher. */
    val maxLevel: Int = 5,
    /** Nothing it starts plays longer. */
    val maxMinutes: Int = 30,
    /** The person confirms on the phone before it starts something. */
    val askFirst: Boolean = true,
    /** It may read totals and favourites from the records. */
    val history: Boolean = false,
)

/** The phone's side of [McpServer]. Strings are reasons why something was refused. Called on server threads. */
interface McpHost {
    fun rules(): McpRules
    fun state(): LanState
    fun items(): List<LanItem>

    /** Plays [program], held to the rules already. */
    fun play(program: ProgramSpec, from: String): String?
    fun program(itemId: String): ProgramSpec?
    fun save(program: ProgramSpec, from: String): String?

    /** Changes the level of what this AI plays, or starts it. */
    fun level(level: Int, from: String): String?
    fun stop(from: String): String?
    fun say(text: String, from: String)
    fun messages(after: Int): List<PartyMessage>
    fun ask(question: String, options: List<String>, from: String): Int
    fun answer(id: Int): PartyQuestion?
    fun history(): String
}

/**
 * Lets another AI, such as a desktop assistant, control this phone through the Model
 * Context Protocol (tools only, plain JSON answers). Off until the person switches it on, reachable only with the token
 * shown on the phone, and held to [McpRules] here, whatever the AI asks for. STOP on the
 * phone always wins, and STOP is the one thing the AI can always do too.
 */
class McpServer(private val token: String, private val host: McpHost, private val version: String = "1") {

    private val json = Json { ignoreUnknownKeys = true }

    /** What the other AI calls itself. */
    @Volatile
    var client: String = "AI"
        private set

    @Volatile
    var lastSeenMs: Long = 0
        private set

    fun handle(method: String, given: String?, body: String, headers: Map<String, String>? = null): HostApi.Reply {
        if (given == null || !MessageDigest.isEqual(given.toByteArray(), token.toByteArray())) return HostApi.Reply(401, """{"error":"The token is missing or wrong"}""")
        lastSeenMs = System.currentTimeMillis()
        // This server never speaks first, so there is no stream to open and no session to end.
        if (method != "POST") return HostApi.Reply(405, """{"error":"Only POST"}""")
        val message = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return HostApi.Reply(400, error(JsonNull, -32700, "Not JSON"))
        if (message is JsonArray) {
            // Only the oldest supported version sends several at once.
            if (message.isEmpty() || message.size > 20) return HostApi.Reply(400, error(JsonNull, -32600, "Invalid request"))
            // A tool may wait for the person, so only one of them at a time.
            var tools = 0
            val answers = message.mapNotNull { m ->
                val id = (m as? JsonObject)?.get("id")
                if ((m as? JsonObject)?.text("method") == "tools/call" && ++tools > 1) id?.let { error(known(it), -32600, "Send one tool call at a time") } else older(m)
            }
            return if (answers.isEmpty()) HostApi.Reply(202, "") else HostApi.Reply(200, answers.joinToString(",", "[", "]"))
        }
        val m = message as? JsonObject ?: return HostApi.Reply(400, error(JsonNull, -32600, "Invalid request"))
        val asked = m.params().meta().text(META_VERSION)
        val named = headers?.get("mcp-protocol-version")
        if (m.text("method") != "initialize" && (asked != null || named != null && named !in OLDER)) return newer(m, asked, headers)
        return older(m)?.let { HostApi.Reply(200, it) } ?: HostApi.Reply(202, "")
    }

    /** Since 2026-07-28 every request stands on its own and says which version it speaks. */
    private fun newer(m: JsonObject, asked: String?, headers: Map<String, String>?): HostApi.Reply {
        val id = m["id"] ?: return HostApi.Reply(202, "")
        if (id !is JsonPrimitive) return HostApi.Reply(400, error(JsonNull, -32600, "Invalid request"))
        val method = m.text("method") ?: return HostApi.Reply(400, error(id, -32600, "Invalid request"))
        val params = m.params()
        val meta = params.meta()
        fun wrong(code: Int, text: String, data: JsonObject? = null) = HostApi.Reply(400, error(id, code, text, data))
        if (headers != null) {
            val expected = listOfNotNull("MCP-Protocol-Version" to asked, "Mcp-Method" to method, ("Mcp-Name" to params.text("name")).takeIf { method == "tools/call" })
            for ((name, value) in expected) {
                val given = headers[name.lowercase()]?.let(::plain) ?: return wrong(-32020, "Header mismatch: $name header is missing")
                if (value != null && given != value) return wrong(-32020, "Header mismatch: $name header value '${given.take(80)}' does not match body value '${value.take(80)}'")
            }
        }
        if (asked == null) return wrong(-32602, "Invalid params: _meta needs $META_VERSION")
        if (asked !in NEWER) return wrong(-32022, "Unsupported protocol version", buildJsonObject {
            putJsonArray("supported") { (NEWER + OLDER).forEach { add(it) } }
            put("requested", asked)
        })
        if (meta["io.modelcontextprotocol/clientCapabilities"] !is JsonObject) return wrong(-32602, "Invalid params: _meta needs io.modelcontextprotocol/clientCapabilities")
        introduce(meta["io.modelcontextprotocol/clientInfo"])
        fun complete(value: JsonObject, keepMs: Int? = null) = HostApi.Reply(200, result(id, JsonObject(buildMap {
            put("resultType", JsonPrimitive("complete"))
            putAll(value)
            if (keepMs != null) {
                put("ttlMs", JsonPrimitive(keepMs))
                put("cacheScope", JsonPrimitive("private"))
            }
        })))
        return when (method) {
            "server/discover" -> complete(
                buildJsonObject {
                    putJsonArray("supportedVersions") { NEWER.forEach { add(it) } }
                    putJsonObject("capabilities") { putJsonObject("tools") {} }
                    putJsonObject("_meta") { put("io.modelcontextprotocol/serverInfo", me()) }
                    put("instructions", INSTRUCTIONS)
                },
                keepMs = 3_600_000,
            )
            // Kept only briefly: what is offered follows the person's settings.
            "tools/list" -> complete(buildJsonObject { put("tools", tools()) }, keepMs = 30_000)
            "tools/call" -> {
                val name = params.text("name")
                if (name !in NAMES) HostApi.Reply(200, error(id, -32602, "Unknown tool: $name")) else complete(call(name!!, params.arguments()))
            }
            else -> HostApi.Reply(404, error(id, -32601, "Method not found"))
        }
    }

    /** Before that, a handshake comes first. Null for messages that want no answer. */
    private fun older(message: JsonElement): String? {
        val m = message as? JsonObject ?: return error(JsonNull, -32600, "Invalid request")
        val id = m["id"] ?: return null
        if (id !is JsonPrimitive) return error(JsonNull, -32600, "Invalid request")
        val method = m.text("method") ?: return error(id, -32600, "Invalid request")
        val params = m.params()
        return when (method) {
            "initialize" -> {
                introduce(params["clientInfo"])
                result(id, buildJsonObject {
                    put("protocolVersion", params.text("protocolVersion")?.takeIf { it in OLDER } ?: OLDER.first())
                    putJsonObject("capabilities") { putJsonObject("tools") { put("listChanged", false) } }
                    put("serverInfo", me())
                    put("instructions", INSTRUCTIONS)
                })
            }
            "ping" -> result(id, JsonObject(emptyMap()))
            "tools/list" -> result(id, buildJsonObject { put("tools", tools()) })
            "tools/call" -> {
                val name = params.text("name")
                if (name !in NAMES) error(id, -32602, "Unknown tool: $name") else result(id, call(name!!, params.arguments()))
            }
            else -> error(id, -32601, "Method not found")
        }
    }

    /** Only text and numbers are ids; anything else is not sent back. */
    private fun known(id: JsonElement): JsonElement = id as? JsonPrimitive ?: JsonNull

    private fun introduce(info: JsonElement?) {
        val i = info as? JsonObject ?: return
        (i.text("title") ?: i.text("name"))?.filterNot { it.isISOControl() }?.trim()?.take(24)?.takeIf { it.isNotEmpty() }?.let { client = it }
    }

    private fun me() = buildJsonObject {
        put("name", "ble-remote")
        put("title", "BLE Remote")
        put("version", version)
    }

    /** Header values with other than plain characters travel as "=?base64?...?=". */
    private fun plain(value: String): String =
        if (value.startsWith("=?base64?") && value.endsWith("?=")) runCatching { String(java.util.Base64.getDecoder().decode(value.removePrefix("=?base64?").removeSuffix("?="))) }.getOrDefault(value) else value

    // --- Tools ---

    private fun tools(): JsonArray = buildJsonArray {
        tool("get_status", "What plays right now, the level, the time left, and the limits the person set.", readOnly = true)
        tool("list_programs", "Everything that can be played: ready-made scenes and the person's own programs, with length, strength (1-3) and a description.", readOnly = true) {
            text("search", "Only those with this word in the name, group or description")
        }
        tool("play_program", "Plays a scene or program from list_programs.") {
            text("id", "The id from list_programs", required = true)
            number("max_level", "Never go above this level", 1, Command.MODE_COUNT)
            number("minutes", "How long, 1 to 240", 1, 240)
        }
        tool("set_level", "Plays one steady level, or changes the level that plays. 0 pauses.") {
            number("level", "0 to ${Command.MODE_COUNT}", 0, Command.MODE_COUNT, required = true)
        }
        tool("create_program", "Makes a program from steps and plays it, saves it, or both. Use it for waves, climbs, rounds with rests, or something that follows a story.") {
            text("name", "A short name", required = true)
            steps()
            number("repeat", "How often the steps are played; 0 goes on until stopped", 0, 99)
            flag("play", "Play it now (default true)")
            flag("save", "Keep it among the person's programs (default false)")
        }
        tool("stop", "Stops everything at once. Use it whenever the person wants to stop, or does not seem well.")
        tool("say", "Shows a short message to the person and everyone who is connected.") { text("text", "What to say", required = true) }
        tool("ask_person", "Asks the person something on their phone, with answers to tap; they can also write their own. Waits a few seconds; if there is no answer yet, use get_answer later.") {
            text("question", "One short question", required = true)
            list("options", "Two to six short answers")
        }
        tool("get_answer", "Looks whether the person has answered a question from ask_person.", readOnly = true) { number("id", "The number ask_person gave", 1, Int.MAX_VALUE, required = true) }
        tool("read_chat", "The latest messages people wrote.", readOnly = true) { number("after", "Only messages after this number", 0, Int.MAX_VALUE) }
        if (host.rules().history) tool("get_history", "Totals, favourites and habits from the person's records.", readOnly = true)
    }

    private fun call(name: String, a: JsonObject): JsonObject {
        val rules = host.rules()
        return try {
            when (name) {
                "get_status" -> said(status(rules))
                "list_programs" -> said(programs(a.text("search")))
                "play_program" -> {
                    val spec = host.program(a.text("id").orEmpty()) ?: return refused("There is no program with that id. Look at list_programs.")
                    val minutes = a.int("minutes")
                    val fitted = minutes?.takeIf { it > 0 }?.let { ProgramLength.fit(spec, it.coerceAtMost(240) * 60) } ?: spec
                    play(fitted.capped((a.int("max_level") ?: Command.MODE_COUNT).coerceIn(1, Command.MODE_COUNT)), rules)
                }
                "set_level" -> {
                    val level = a.int("level")?.takeIf { it in 0..Command.MODE_COUNT } ?: return refused("The level has to be 0 to ${Command.MODE_COUNT}.")
                    val held = level.coerceAtMost(rules.maxLevel)
                    outcome(host.level(held, client), if (held == 0) "Paused." else "Level $held plays." + if (held < level) " The person's limit is ${rules.maxLevel}." else "")
                }
                "create_program" -> create(a, rules)
                "stop" -> outcome(host.stop(client), "Stopped.")
                "say" -> {
                    host.say(a.text("text").orEmpty(), client)
                    said("Shown.")
                }
                "ask_person" -> ask(a)
                "get_answer" -> {
                    val q = host.answer(a.int("id") ?: 0) ?: return refused("There is no such question any more.")
                    said(q.answer?.let { "They answered: $it" } ?: "No answer yet.")
                }
                "read_chat" -> {
                    val list = host.messages(a.int("after") ?: 0).takeLast(30)
                    said(if (list.isEmpty()) "No new messages." else list.joinToString("\n") { "#${it.id} ${it.name}: ${it.text}" })
                }
                "get_history" -> if (rules.history) said(host.history()) else refused("The person did not allow reading the records.")
                else -> refused("Unknown tool")
            }
        } catch (e: IllegalArgumentException) {
            refused(e.message ?: "That did not work.")
        }
    }

    /** Whatever was asked for, held to the person's limits. */
    private fun held(spec: ProgramSpec, rules: McpRules) = RuleLimits(maxLevel = rules.maxLevel, maxMinutes = rules.maxMinutes).apply(spec)

    private fun play(spec: ProgramSpec, rules: McpRules): JsonObject {
        val held = held(spec, rules)
        val note = if (held == spec) "" else " Held to the person's limits: level ${rules.maxLevel}, ${rules.maxMinutes} minutes."
        return outcome(host.play(held, client), "\"${held.name}\" plays.$note")
    }

    private fun create(a: JsonObject, rules: McpRules): JsonObject {
        val steps = (a["steps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { s ->
            val level = s.int("level")
            val seconds = s.int("seconds")
            require(level != null && level in 0..Command.MODE_COUNT && seconds != null && seconds > 0) { "Every step needs a level from 0 (rest) to ${Command.MODE_COUNT} and its seconds." }
            SeqStep(level, seconds)
        }
        val spec = ProgramSpec.Custom(a.text("name").orEmpty().trim().take(ProgramSpec.MAX_NAME), steps, (a.int("repeat") ?: 1).coerceIn(0, 99))
        spec.validate()?.let { return refused("$it.") }
        val save = a.flag("save") ?: false
        if (save) host.save(held(spec, rules), client)?.let { return refused(it) }
        if (a.flag("play") == false) return said(if (save) "Saved." else "The program is fine, but it was neither saved nor played.")
        val played = play(spec, rules)
        return if (save && (played["isError"] as? JsonPrimitive)?.contentOrNull == "true") said("Saved, but it does not play: ${played.first()}") else played
    }

    private fun ask(a: JsonObject): JsonObject {
        val question = a.text("question")?.trim().orEmpty()
        if (question.isEmpty()) return refused("Write a question.")
        val options = (a["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val id = host.ask(question, options, client)
        val until = System.nanoTime() + ASK_WAIT_MS * 1_000_000
        while (System.nanoTime() < until) {
            host.answer(id)?.answer?.let { return said("They answered: $it") }
            Thread.sleep(200)
        }
        return said("Asked (number $id). No answer yet; look with get_answer. Change nothing until then unless it is less or stop.")
    }

    private fun status(rules: McpRules): String {
        val s = host.state()
        val now = when (s.kind) {
            "running" -> "Playing \"${s.title}\" at level ${s.level}."
            "paused" -> "\"${s.title}\" is paused."
            "stopping" -> "Stopping."
            else -> "Nothing plays."
        }
        return listOfNotNull(
            now,
            s.clock?.let { "Time: $it ${s.clockLabel.orEmpty()}".trim() + "." },
            "Limits: level ${rules.maxLevel} at most, ${rules.maxMinutes} minutes at most.",
            "The person confirms on the phone before something starts.".takeIf { rules.askFirst },
            "Control is on hold: the person pressed STOP and has to allow it again.".takeIf { s.held },
            "People take turns: ${s.line.joinToString { "${it.name} (${if (it.now) "now" else "waiting"}, ${it.seconds} s)" }}".takeIf { s.turns && s.line.isNotEmpty() },
            s.names.withIndex().filter { it.value != ModeNames.DEFAULT.mode(it.index + 1) }.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Their names for levels: ") { "${it.index + 1} = ${it.value}" },
        ).joinToString("\n")
    }

    private fun programs(search: String?): String {
        val word = search?.trim()?.takeIf { it.isNotEmpty() }
        val list = host.items().filter { word == null || listOf(it.title, it.group, it.description).any { t -> t.contains(word, ignoreCase = true) } }
        return if (list.isEmpty()) "Nothing found." else list.joinToString("\n") { "${it.id} | ${it.title} | ${it.group} | ${it.length} | strength ${it.strength}/3 | ${it.description}" }
    }

    private fun outcome(refused: String?, done: String) = if (refused == null) said(done) else refused(refused)
    private fun said(text: String) = content(text, false)
    private fun refused(text: String) = content(text, true)

    private fun JsonObject.first() = ((get("content") as JsonArray).first() as JsonObject).text("text").orEmpty()

    private fun content(text: String, failed: Boolean) = buildJsonObject {
        putJsonArray("content") {
            add(buildJsonObject {
                put("type", "text")
                put("text", text)
            })
        }
        if (failed) put("isError", true)
    }

    private fun result(id: JsonElement, value: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", value)
    }.toString()

    private fun error(id: JsonElement, code: Int, message: String, data: JsonObject? = null) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        putJsonObject("error") {
            put("code", code)
            put("message", message)
            if (data != null) put("data", data)
        }
    }.toString()

    private fun JsonObject.params() = get("params") as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.meta() = get("_meta") as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.arguments() = get("arguments") as? JsonObject ?: JsonObject(emptyMap())

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String) = (get(key) as? JsonPrimitive)?.let { p -> p.intOrNull ?: p.contentOrNull?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && it in -1e6..1e6 }?.toInt() }
    private fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.lowercase()?.toBooleanStrictOrNull()

    private class Fields {
        val all = linkedMapOf<String, JsonObject>()
        val required = mutableListOf<String>()

        fun text(name: String, about: String, required: Boolean = false) = put(name, "string", about, required)
        fun flag(name: String, about: String) = put(name, "boolean", about, false)
        fun number(name: String, about: String, from: Int, to: Int, required: Boolean = false) = put(name, "integer", about, required) {
            put("minimum", from)
            if (to < Int.MAX_VALUE) put("maximum", to)
        }

        fun list(name: String, about: String) = put(name, "array", about, false) { putJsonObject("items") { put("type", "string") } }

        fun steps() = put("steps", "array", "In order, one after the other", true) {
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("level") {
                        put("type", "integer")
                        put("description", "0 rests, 1 is gentle, ${Command.MODE_COUNT} is strong")
                        put("minimum", 0)
                        put("maximum", Command.MODE_COUNT)
                    }
                    putJsonObject("seconds") {
                        put("type", "integer")
                        put("minimum", 1)
                    }
                }
                putJsonArray("required") {
                    add("level")
                    add("seconds")
                }
            }
        }

        private fun put(name: String, type: String, about: String, needed: Boolean, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) {
            all[name] = buildJsonObject {
                put("type", type)
                put("description", about)
                more()
            }
            if (needed) required += name
        }
    }

    private fun kotlinx.serialization.json.JsonArrayBuilder.tool(name: String, about: String, readOnly: Boolean = false, fields: Fields.() -> Unit = {}) {
        val f = Fields().apply(fields)
        add(buildJsonObject {
            put("name", name)
            put("description", about)
            putJsonObject("inputSchema") {
                put("type", "object")
                put("properties", JsonObject(f.all))
                put("additionalProperties", false)
                if (f.required.isNotEmpty()) putJsonArray("required") { f.required.forEach { add(it) } }
            }
            putJsonObject("annotations") {
                put("readOnlyHint", readOnly)
                if (!readOnly) put("destructiveHint", false)
            }
        })
    }

    companion object {
        /** Without a handshake; every request says what it speaks. */
        val NEWER = listOf("2026-07-28")

        /** With "initialize" first. */
        val OLDER = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        private const val META_VERSION = "io.modelcontextprotocol/protocolVersion"
        private val INSTRUCTIONS = "Controls patterns on a person's remote. Levels go from 1 (gentle) to ${Command.MODE_COUNT} (strong). " +
            "Read get_status first: it shows the limits the person set, and they are enforced. Start low, go up one level at a time, " +
            "ask how it is with ask_person, and go down or stop at once when the answer is unclear or they want less. " +
            "Never press for more than they want. When something is refused, tell them why instead of trying again."
        private val NAMES = setOf("get_status", "list_programs", "play_program", "set_level", "create_program", "stop", "say", "ask_person", "get_answer", "read_chat", "get_history")

        /** Shorter than the time the server on the way lets a request wait. */
        private const val ASK_WAIT_MS = 12_000L
    }
}
