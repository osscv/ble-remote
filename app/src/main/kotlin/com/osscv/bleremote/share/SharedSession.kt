package com.osscv.bleremote.share

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.control.points
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.HostApi
import com.osscv.bleremote.core.LanAccess
import com.osscv.bleremote.core.LanGuest
import com.osscv.bleremote.core.LanHost
import com.osscv.bleremote.core.LanItem
import com.osscv.bleremote.core.LanPoint
import com.osscv.bleremote.core.LanServer
import com.osscv.bleremote.core.LanState
import com.osscv.bleremote.core.McpHost
import com.osscv.bleremote.core.McpRules
import com.osscv.bleremote.core.McpServer
import com.osscv.bleremote.core.NowPlaying
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PartyChat
import com.osscv.bleremote.core.PartyMessage
import com.osscv.bleremote.core.PartyPlayer
import com.osscv.bleremote.core.PartyQuestion
import com.osscv.bleremote.core.PartyRun
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.Points
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.QueueLine
import com.osscv.bleremote.core.RelayHost
import com.osscv.bleremote.core.RelayLink
import com.osscv.bleremote.core.SceneInfo
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.ShareMode
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.service.RunNotifications
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lets others in on this phone: people on the same Wi-Fi from their browser, people
 * anywhere through the person's own server, and another AI. The person holding this phone
 * stays in charge: they choose who can do what, see who is there, can remove anyone, and
 * STOP here puts everyone on hold until allowed again. Main thread, except for what the
 * servers call.
 */
class SharedSession(context: Context, private val onIdle: () -> Unit) {

    data class State(
        /** Address to open in a browser on the same Wi-Fi, or null while there is none. */
        val url: String?,
        /** Link for people elsewhere, while a server is chosen. */
        val link: String?,
        val server: RelayHost.State?,
        val pin: String,
        val guests: List<LanGuest>,
        val held: Boolean,
        val mode: ShareMode,
        val turns: Boolean,
        val line: List<QueueLine>,
        val aiPlayers: List<Persona>,
        /** The other AI that may connect: its name and when it was last heard (wall clock), or null when that is off. */
        val mcp: Pair<String, Long>?,
        /** Waits for an answer from the person. */
        val question: PartyQuestion?,
        /** Number of the newest chat message. */
        val said: Int,
        /** The camera or microphone is open for a call. */
        val call: Boolean,
        /** Wrong PINs since the last time the person looked after it, and for how many minutes joining is paused (0: it is not). */
        val wrongPins: Int,
        val lockedMinutes: Int,
    )

    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val main = Handler(Looper.getMainLooper())
    private val access = LanAccess { SystemClock.elapsedRealtime() }
    private val nearby = NearbyHost(app)
    private var wifi: LanServer? = null
    private var address: InetAddress? = null
    private var relay: RelayHost? = null
    private var link: RelayLink? = null
    private var relayOf: Any? = null
    private var mcp: McpServer? = null
    private var lastGuestMs = SystemClock.elapsedRealtime()
    private var online = emptySet<Int>()

    /** What runs because someone who joined, or an AI, started it. */
    private var theirSession = 0L
    private var stoppedMs = 0L

    /** Someone who joined started what plays now. */
    val playsForOthers: Boolean get() = SessionStore.gate.mayContinue(theirSession)

    // What the other AI may do: until when it needs no new yes, whether it has to ask in any
    // case (after somebody's STOP), and when what it started ends whatever it sends.
    @Volatile
    private var allowedAiUntil = 0L
    @Volatile
    private var aiMustAsk = false
    private var aiSession = 0L
    private var aiEndsMs = 0L

    @Volatile
    private var serverState: RelayHost.State? = null

    /** A call is open on this phone. */
    @Volatile
    var call = false
        set(value) {
            field = value
            main.post(::publish)
        }

    private val player = object : PartyPlayer {
        override fun start(program: ProgramSpec, ai: Boolean): Boolean {
            val id = RemoteCommands.open(app, program, if (ai) Origin.AI else Origin.GUEST)
            // When it did not work, what played before is still theirs.
            if (id != 0L) theirSession = id
            return id != 0L
        }

        override fun level(levels: List<Int>): Boolean {
            val top = levels.max()
            val program = ProgramSpec.Live(if (top == 0) 0 else Command.mode(top).code, app.getString(R.string.guest_title), levels.takeIf { it.size > 1 && top > 0 })
            if (RemoteCommands.update(app, program, theirSession)) return true
            if (top == 0 && !SessionStore.isActive) return true
            val id = RemoteCommands.open(app, program, Origin.GUEST)
            if (id != 0L) theirSession = id
            return id != 0L
        }

        override fun stop(): Boolean {
            stoppedMs = SystemClock.elapsedRealtime()
            return RemoteCommands.stop(app, byGuest = true)
        }

        override fun end() {
            if (playsForOthers) RemoteCommands.stop(app, byGuest = true)
            theirSession = 0
        }

        override fun busy() = SessionStore.gate.state == SessionGate.State.OPEN && !playsForOthers

        override fun blocked(): String? = Situation.blocks(app, Starter.GUEST)
            // Paused at the phone itself: only the person there goes on.
            ?: app.getString(R.string.guest_paused_here).takeIf { SessionStore.state.value.tuned?.paused == true }
    }

    private val party = PartyRun(player) { SystemClock.elapsedRealtime() }
    private val api = HostApi(access, Guests())

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = main.post { refreshWifi() }.let {}
        override fun onLost(network: Network) = main.post { refreshWifi() }.let {}
    }

    private val ticker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val guests = access.guests()
            val here = guests.filter { now - it.lastSeenMs < GONE_MS }.map { it.id }.toSet()
            // Someone who went away does not keep the others waiting.
            (online - here).forEach { party.gone(PartyRun.guest(it)) }
            online = here
            guests.maxOfOrNull { it.lastSeenMs }?.let { lastGuestMs = maxOf(lastGuestMs, it) }
            mcp?.lastSeenMs?.takeIf { it > 0 }?.let { lastGuestMs = maxOf(lastGuestMs, now - (System.currentTimeMillis() - it)) }
            if (party.aiPlayers.isNotEmpty() || call) lastGuestMs = now
            if (now - lastGuestMs > IDLE_OFF_MS) {
                onIdle()
                return
            }
            if (now > aiEndsMs && SessionStore.gate.mayContinue(aiSession)) {
                // However it keeps changing the level: this is as long as it may play in one go.
                aiSession = 0
                aiHasToAsk()
                player.end()
            }
            party.tick()
            publish()
            main.postDelayed(this, 1_000)
        }
    }

    fun start() {
        current = this
        app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
            networks,
        )
        apply()
        ticker.run()
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks) }
        nearby.hide()
        wifi?.close()
        wifi = null
        relay?.close()
        relay = null
        api.mcp = null
        mcp = null
        access.reset()
        party.hold()
        party.chat.clear()
        party.questions.clear()
        party.notes.clear()
        RunNotifications.dropQuestion(app)
        current = null
        mutable.value = null
    }

    /** Takes over what was changed on the screens. */
    fun apply() {
        party.mode = prefs.shareMode
        party.maxLevel = prefs.shareMaxLevel
        party.turns = prefs.shareTurns
        party.queue.turnSeconds = prefs.turnSeconds
        refreshWifi()
        refreshRelay()
        refreshMcp()
        publish()
    }

    // --- The ways in ---

    private fun refreshWifi() {
        val now = if (prefs.shareWifi) wifiAddress() else null
        if (now == address && (wifi != null || now == null)) return publish()
        nearby.hide()
        wifi?.close()
        wifi = null
        address = now
        if (now != null) wifi = runCatching { LanServer(now, api) }.getOrNull()
        wifi?.let { nearby.announce(it.port) }
        publish()
    }

    private fun refreshRelay() {
        val server = prefs.shareServer
        val secrets = server?.let { Servers.secrets(app, it) }
        val key = server?.let { listOf(it, secrets) }
        if (key == relayOf) return
        relayOf = key
        relay?.close()
        relay = null
        link = null
        serverState = null
        if (server == null || secrets == null) return
        val next = RelayLink(server.address, secrets.key)
        link = next
        // A late word from a connection that was replaced does not count.
        relay = RelayHost(next, secrets.token, secrets.password, api) { state -> main.post { if (relayOf == key) { serverState = state; publish() } } }.also { it.start() }
    }

    private fun refreshMcp() {
        if (!prefs.mcpOn) {
            mcp = null
            api.mcp = null
            allowedAiUntil = 0
            aiMustAsk = false
            return
        }
        if (mcp == null) {
            val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "1"
            mcp = McpServer(Servers.mcpToken(app), OtherAi(), version).also { api.mcp = it }
        }
    }

    /** After a new token was made. */
    fun renewMcp() {
        mcp = null
        allowedAiUntil = 0
        refreshMcp()
        publish()
    }

    // --- What the person here does ---

    /** STOP was pressed on this phone: the others may watch but not start anything. */
    fun hold() {
        party.hold()
        allowedAiUntil = 0
        publish()
    }

    fun allowAgain() {
        party.allowAgain()
        publish()
    }

    /** Lets people try the PIN again, which is a new one now. */
    fun unlock() {
        access.unlock()
        publish()
    }

    /** They also need the new PIN if they want to come back. */
    fun remove(id: Int) {
        access.remove(id)
        party.gone(PartyRun.guest(id))
        publish()
    }

    fun say(text: String) {
        party.chat.say(PartyChat.HOST, app.getString(R.string.party_host), text)
        publish()
    }

    fun messages(after: Int): List<PartyMessage> = party.chat.after(after)

    fun addPlayer(persona: Persona): String? {
        prefs.shareTurns = true
        return party.addPlayer(persona, prefs.turnSeconds, AI_MINUTES).also { publish() }
    }

    fun removePlayer(persona: Persona) = party.removePlayer(persona).also { publish() }
    fun skip() = party.skip().also { publish() }
    fun first(id: Int) = party.queue.first(id).also { publish() }
    fun removeWish(id: Int) = party.queue.remove(id).also { publish() }
    fun extend() = party.queue.extend(60).also { publish() }

    fun answer(id: Int, text: String) {
        if (party.questions.get(id) == null) return
        party.questions.answer(id, text)
        if (id == permission) {
            val yes = text == app.getString(R.string.mcp_yes)
            allowedAiUntil = if (yes) SystemClock.elapsedRealtime() + ALLOWED_MS else 0
            if (yes) aiMustAsk = false
            permission = 0
        }
        RunNotifications.dropQuestion(app)
        publish()
    }

    /** Notes for setting up a call, from everyone who joined. */
    fun callNotes(): List<Pair<Int, String>> = party.notes.forHost()
    fun callNote(guest: Int, note: String) = party.notes.fromHost(guest, note)

    /** How two devices on different networks find each other for a call, from the person's own server. Blocks. */
    fun ice(): String = relay?.ice().orEmpty()

    /** After STOP by someone who joined, or at the end of its time: it does not start again without a yes. */
    private fun aiHasToAsk() {
        allowedAiUntil = 0
        aiMustAsk = true
    }

    private fun publish() {
        if (current !== this) return
        val question = party.questions.open
        if (question != null && question != mutable.value?.question) RunNotifications.ask(app, question)
        val now = SystemClock.elapsedRealtime()
        mutable.value = State(
            url = wifi?.url,
            link = link?.text,
            server = serverState,
            pin = access.pin,
            guests = access.guests(),
            held = party.held,
            mode = party.mode,
            turns = party.turns,
            line = party.queue.lines(now, PartyRun.HOST),
            aiPlayers = party.aiPlayers,
            mcp = mcp?.let { it.client to it.lastSeenMs },
            question = question,
            said = party.chat.last,
            call = call,
            wrongPins = access.wrongPins,
            lockedMinutes = ((access.lockedMs() + 59_999) / 60_000).toInt(),
        )
    }

    /** This phone's address on the Wi-Fi it is on, or on the hotspot it provides. */
    private fun wifiAddress(): InetAddress? {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // The callback triggers this; the list is only read here.
        for (network in cm.allNetworks) {
            if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) continue
            cm.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.let { return it }
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && Regex("^(wlan|swlan|ap|softap)\\d*").containsMatchIn(it.name) }
                .flatMap { it.inetAddresses.asSequence() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }.getOrNull()
    }

    // --- What others see and do (called on server threads) ---

    private fun look(guest: Int, who: String): LanState {
        val session = SessionStore.state.value
        val names = prefs.modeNames
        val now = SystemClock.elapsedRealtime()
        val np = NowPlaying.from(session, now, names)
        val phase = session.phase
        val settings = prefs.points
        val parts = points(app, prefs)
        return LanState(
            kind = np.kind.name.lowercase(),
            title = if (np.kind == NowPlaying.Kind.IDLE) app.getString(R.string.state_ready) else np.title,
            detail = if (np.kind == NowPlaying.Kind.IDLE) null else np.detail,
            clock = np.clock,
            clockLabel = np.clockLabel,
            level = when (phase) {
                is SessionPhase.Active -> phase.command.mode
                is SessionPhase.Paused -> 0
                else -> null
            },
            maxLevel = prefs.shareMaxLevel,
            held = party.held,
            names = (1..Command.MODE_COUNT).map(names::mode),
            progress = np.progress,
            mode = party.mode,
            turns = party.turns,
            line = party.queue.lines(now, who),
            canControl = party.mayControl(who),
            points = if (parts.size < 2) emptyList() else parts.mapIndexed { i, p -> LanPoint(Points.name(p, settings), session.points.getOrNull(i)?.level ?: 0) },
            said = party.chat.last,
            call = call,
            you = guest,
        )
    }

    private fun allItems(): List<LanItem> =
        Scenes.all.map { LanItem("scene:${it.id}", it.title, it.category.label, SceneInfo.lengthLabel(it.spec), it.strength, it.description, LanItem.wave(it.spec)) } +
            ProgramStore(app).all().map { LanItem("program:${it.id}", it.spec.name, tr("Programs"), SceneInfo.lengthLabel(it.spec), SceneInfo.strength(it.spec), it.spec.describe(prefs.modeNames), LanItem.wave(it.spec)) }

    private fun find(itemId: String): ProgramSpec? {
        val id = itemId.substringAfter(':')
        return when (itemId.substringBefore(':')) {
            "scene" -> Scenes.byId(id)?.spec
            "program" -> ProgramStore(app).get(id)?.spec
            else -> null
        }
    }

    private inner class Guests : LanHost {
        override fun state(guest: LanGuest) = look(guest.id, PartyRun.guest(guest.id))
        override fun items() = allItems()

        override fun play(itemId: String, guest: LanGuest): String? {
            val spec = find(itemId) ?: return app.getString(R.string.guest_gone)
            return onMain { party.play(spec, PartyRun.guest(guest.id), guest.name) }
        }

        override fun level(level: Int, guest: LanGuest) = levels(listOf(level), guest)

        override fun levels(levels: List<Int>, guest: LanGuest): String? = onMain {
            // A slider message that was already on its way must not undo a STOP.
            if (justStopped()) null else party.level(levels, PartyRun.guest(guest.id), guest.name)
        }

        override fun stop(guest: LanGuest): String? = onMain {
            aiHasToAsk()
            party.stop(PartyRun.guest(guest.id))
        }

        override fun turn(itemId: String?, guest: LanGuest): String? {
            val spec = itemId?.let { find(it) ?: return app.getString(R.string.guest_gone) }
            return onMain { party.turn(PartyRun.guest(guest.id), guest.name, spec) }
        }

        override fun leaveTurn(id: Int?, guest: LanGuest) {
            onMain {
                party.leaveTurn(PartyRun.guest(guest.id), id)
                null
            }
        }

        override fun say(text: String, guest: LanGuest) {
            party.chat.say(guest.id, guest.name, text)
        }

        override fun messages(after: Int) = party.chat.after(after)

        override fun notes(send: List<String>, guest: LanGuest): List<String> {
            send.forEach { party.notes.fromGuest(guest.id, it) }
            return party.notes.forGuest(guest.id)
        }

        override fun ice() = this@SharedSession.ice()
    }

    /** The question whose "yes" lets the other AI start things for a while, or 0. */
    @Volatile
    private var permission = 0

    private inner class OtherAi : McpHost {
        override fun rules() = McpRules(prefs.mcpMaxLevel, prefs.mcpMaxMinutes, prefs.mcpAskFirst, prefs.mcpHistory)
        override fun state() = look(0, PartyRun.MCP)
        override fun items() = allItems()
        override fun program(itemId: String) = find(itemId)

        override fun play(program: ProgramSpec, from: String): String? {
            onMain { if (party.held || player.busy()) party.refusal(PartyRun.MCP) else null }?.let { return it }
            allowed(app.getString(R.string.mcp_may_play, from, program.name))?.let { return it }
            return onMain {
                val waits = party.turns && !party.queue.isEmpty && !party.queue.mayControl(PartyRun.MCP)
                timed { party.play(program, PartyRun.MCP, from) } ?: if (waits) IN_LINE else null
            }
        }

        /** What it starts ends by itself, also when it is live control without an end of its own. */
        private fun timed(action: () -> String?): String? {
            val before = theirSession
            return action().also {
                if (theirSession != before && playsForOthers) {
                    aiSession = theirSession
                    aiEndsMs = SystemClock.elapsedRealtime() + prefs.mcpMaxMinutes * 60_000L + 5_000
                }
            }
        }

        override fun level(level: Int, from: String): String? {
            onMain { if (party.held || player.busy()) party.refusal(PartyRun.MCP) else null }?.let { return it }
            // Pausing never needs to be asked for, nor going softer in what plays for others already.
            val softer = AtomicBoolean(level == 0)
            onMain {
                val now = (SessionStore.phase as? SessionPhase.Active)?.command?.mode ?: 0
                if (playsForOthers && level <= now) softer.set(true)
                null
            }
            if (!softer.get()) allowed(app.getString(R.string.mcp_may_level, from, prefs.modeNames.mode(level)))?.let { return it }
            return onMain { if (justStopped()) app.getString(R.string.mcp_just_stopped) else timed { party.level(listOf(level), PartyRun.MCP, from) } }
        }

        override fun stop(from: String): String? = onMain { party.stop(PartyRun.MCP) }
        override fun save(program: ProgramSpec, from: String): String? {
            if (ProgramStore(app).all().size >= MAX_PROGRAMS) return app.getString(R.string.mcp_library_full)
            allowed(app.getString(R.string.mcp_may_save, from, program.name))?.let { return it }
            return onMain {
                ProgramStore(app).save(null, program)
                null
            }
        }

        override fun say(text: String, from: String) {
            party.chat.say(PartyRun.AI_NUMBER, from, text)
        }

        override fun messages(after: Int) = party.chat.after(after)
        override fun ask(question: String, options: List<String>, from: String): Int = party.questions.ask(from, question, options).also { main.post(::publish) }
        override fun answer(id: Int) = party.questions.get(id)
        override fun history(): String = UserStore.get(app).habits().let { h -> h.sentences().joinToString("\n").ifEmpty { app.getString(R.string.mcp_no_records) } }

        /** With "ask me first": null once the person said yes, otherwise why it may not. */
        private fun allowed(question: String): String? {
            fun granted() = !aiMustAsk && !prefs.mcpAskFirst || SystemClock.elapsedRealtime() < allowedAiUntil
            if (granted()) return null
            val id = synchronized(this@SharedSession) {
                val open = party.questions.get(permission)?.takeIf { it.answer == null }
                if (open?.text == question) return@synchronized open.id
                // Only the newest wish waits for a yes.
                if (open != null) party.questions.drop(open.id)
                ask(question, listOf(app.getString(R.string.mcp_yes), app.getString(R.string.mcp_no)), "").also { permission = it }
            }
            val until = SystemClock.elapsedRealtime() + ASK_WAIT_MS
            while (SystemClock.elapsedRealtime() < until) {
                val answer = (party.questions.get(id) ?: break).answer
                if (answer != null) return if (granted()) null else app.getString(R.string.mcp_said_no, answer)
                Thread.sleep(200)
            }
            return app.getString(R.string.mcp_no_answer)
        }
    }

    private fun justStopped() = SystemClock.elapsedRealtime() - stoppedMs < STOP_GUARD_MS

    /** Sessions are handled on the main thread; waits briefly for the result. */
    private fun onMain(action: () -> String?): String? {
        val result = AtomicReference<String?>(app.getString(R.string.guest_failed))
        val done = CountDownLatch(1)
        main.post {
            try {
                result.set(action())
                publish()
            } finally {
                done.countDown()
            }
        }
        done.await(2, TimeUnit.SECONDS)
        return result.get()
    }

    companion object {
        private const val IDLE_OFF_MS = 30 * 60_000L
        private const val STOP_GUARD_MS = 1_200L

        /** Not heard for this long: their turn passes to the next. */
        private const val GONE_MS = 30_000L
        private const val AI_MINUTES = 60
        private const val ALLOWED_MS = 30 * 60_000L
        private const val ASK_WAIT_MS = 12_000L
        private const val MAX_PROGRAMS = 200
        private const val IN_LINE = "It is in the line and plays when its turn comes. Do not send it again."
        private val mutable = MutableStateFlow<State?>(null)

        /** The running share. */
        var current: SharedSession? = null
            private set

        /** What to show on the screens, or null while nobody can join. */
        val state: StateFlow<State?> = mutable.asStateFlow()
    }
}
