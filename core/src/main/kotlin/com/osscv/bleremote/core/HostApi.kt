package com.osscv.bleremote.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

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

/** One part that can be controlled on its own. */
@Serializable
data class LanPoint(val name: String, val level: Int = 0)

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
    val mode: ShareMode = ShareMode.CONTROL,
    /** People take turns: only the one whose turn it is controls. */
    val turns: Boolean = false,
    val line: List<QueueLine> = emptyList(),
    /** Whether this guest can change something right now. */
    val canControl: Boolean = true,
    /** Two or more when parts can be controlled one by one. */
    val points: List<LanPoint> = emptyList(),
    /** Number of the newest chat message. */
    val said: Int = 0,
    /** The other phone has its camera or microphone open for a call. */
    val call: Boolean = false,
    /** This guest's own number. */
    val you: Int = 0,
)

/** The phone's side: called on server threads. A string result is a reason it was refused. */
interface LanHost {
    fun state(guest: LanGuest): LanState
    fun items(): List<LanItem>
    fun play(itemId: String, guest: LanGuest): String?
    fun level(level: Int, guest: LanGuest): String?

    /** A level for every part, in the order of [LanState.points]. */
    fun levels(levels: List<Int>, guest: LanGuest): String? = level(levels.max(), guest)
    fun stop(guest: LanGuest): String?

    /** Gets in line, for control or (with [itemId]) to have something played. */
    fun turn(itemId: String?, guest: LanGuest): String? = tr("Taking turns is off")

    /** Gives the turn back, or takes wish [id] out of the line. */
    fun leaveTurn(id: Int?, guest: LanGuest) {}
    fun say(text: String, guest: LanGuest) {}
    fun messages(after: Int): List<PartyMessage> = emptyList()

    /** Leaves notes for setting up a call and picks up those that wait. */
    fun notes(send: List<String>, guest: LanGuest): List<String> = emptyList()

    /** What the person's own server says about finding each other for a call, as JSON; "" without one. */
    fun ice(): String = ""
}

/**
 * Answers requests from people who joined, however they arrive: over the same Wi-Fi
 * ([LanServer]) or through the person's own server ([RelayHost]). Everything but joining
 * needs the token that joining with the PIN gives.
 */
class HostApi(private val access: LanAccess, private val host: LanHost) {

    class Reply(val status: Int, val body: String)

    /** Another AI may connect while this is set. */
    @Volatile
    var mcp: McpServer? = null

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class PairBody(val pin: String = "", val name: String = "")

    @Serializable
    private data class PairReply(val token: String)

    @Serializable
    private data class ItemBody(val id: String? = null)

    @Serializable
    private data class LevelBody(val level: Int = -1, val levels: List<Int>? = null)

    @Serializable
    private data class LineBody(val id: Int? = null)

    @Serializable
    private data class TextBody(val text: String = "")

    @Serializable
    private data class AfterBody(val after: Int = 0)

    @Serializable
    private data class NotesBody(val send: List<String> = emptyList())

    @Serializable
    private data class Problem(val error: String)

    /** Like [handle], but whatever goes wrong inside is an answer too and never ends the app. */
    fun answer(method: String, path: String, token: String?, body: String, headers: Map<String, String>? = null): Reply =
        try {
            handle(method, path, token, body, headers)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            problem(503, tr("The other phone is closing the connection"))
        } catch (_: Throwable) { // Also an error such as a stack that is full, from a message made for that.
            problem(500, tr("That did not work on the other phone"))
        }

    /** [headers] (lower-case names) are only there when the request came straight over HTTP. */
    fun handle(method: String, path: String, token: String?, body: String, headers: Map<String, String>? = null): Reply {
        if (path == MCP) return mcp?.handle(method, token, body, headers) ?: problem(404, tr("Not switched on"))
        if (method == "POST" && path == "/api/pair") return pair(body)
        val guest = access.guest(token) ?: return problem(401, tr("Enter the PIN again"))
        return when ("$method $path") {
            "GET /api/state" -> ok(LanState.serializer(), host.state(guest))
            "GET /api/items" -> ok(ListSerializer(LanItem.serializer()), host.items())
            "POST /api/play" -> done(host.play(parse(ItemBody.serializer(), body)?.id.orEmpty(), guest))
            "POST /api/level" -> level(body, guest)
            "POST /api/stop" -> done(host.stop(guest))
            "POST /api/turn" -> done(host.turn(parse(ItemBody.serializer(), body)?.id, guest))
            "POST /api/leave" -> {
                host.leaveTurn(parse(LineBody.serializer(), body)?.id, guest)
                done(null)
            }
            "POST /api/say" -> {
                host.say(parse(TextBody.serializer(), body)?.text.orEmpty(), guest)
                done(null)
            }
            "POST /api/messages" -> ok(ListSerializer(PartyMessage.serializer()), host.messages(parse(AfterBody.serializer(), body)?.after ?: 0))
            "POST /api/notes" -> notes(body, guest)
            "GET /api/ice" -> Reply(200, host.ice().ifEmpty { """{"iceServers":[]}""" })
            else -> problem(404, tr("Not found"))
        }
    }

    private fun level(body: String, guest: LanGuest): Reply {
        val b = parse(LevelBody.serializer(), body)
        val range = 0..Command.MODE_COUNT
        val levels = b?.levels
        return when {
            levels != null && levels.isNotEmpty() && levels.size <= Point.entries.size && levels.all { it in range } -> done(host.levels(levels, guest))
            b != null && levels == null && b.level in range -> done(host.level(b.level, guest))
            else -> problem(400, tr("Bad level"))
        }
    }

    private fun notes(body: String, guest: LanGuest): Reply {
        val b = parse(NotesBody.serializer(), body) ?: return problem(400, tr("Bad request"))
        if (b.send.size > 10 || b.send.any { it.length > MAX_NOTE }) return problem(400, tr("Too long"))
        return ok(ListSerializer(kotlinx.serialization.serializer<String>()), host.notes(b.send, guest))
    }

    private fun pair(text: String): Reply {
        val body = parse(PairBody.serializer(), text) ?: return problem(400, tr("Bad request"))
        return when (val result = access.pair(body.pin, body.name)) {
            is LanAccess.PairResult.Ok -> ok(PairReply.serializer(), PairReply(result.token))
            LanAccess.PairResult.WrongPin -> problem(403, tr("That PIN is not right"))
            is LanAccess.PairResult.Locked -> problem(429, tr("Too many tries. Wait {0} s, then use the new PIN on the phone", result.seconds))
            LanAccess.PairResult.Full -> problem(403, tr("Too many people are connected"))
        }
    }

    private fun <T> parse(serializer: KSerializer<T>, body: String): T? = runCatching { json.decodeFromString(serializer, body) }.getOrNull()

    private fun <T> ok(serializer: KSerializer<T>, value: T) = Reply(200, json.encodeToString(serializer, value))

    private fun done(refused: String?) = if (refused == null) Reply(200, "{}") else problem(409, refused)

    fun problem(status: Int, message: String) = Reply(status, json.encodeToString(Problem.serializer(), Problem(message)))

    companion object {
        const val MCP = "/mcp"

        /** Largest request body; the notes for a call are the longest ones. */
        const val MAX_BODY = 64 * 1024
        private const val MAX_NOTE = 32 * 1024
    }
}
