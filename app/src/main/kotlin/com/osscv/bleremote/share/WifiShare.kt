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
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanAccess
import com.osscv.bleremote.core.LanGuest
import com.osscv.bleremote.core.LanHost
import com.osscv.bleremote.core.LanItem
import com.osscv.bleremote.core.LanServer
import com.osscv.bleremote.core.LanState
import com.osscv.bleremote.core.NowPlaying
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SceneInfo
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.core.capped
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lets people on the same Wi-Fi control this phone from their browser, using a PIN. The
 * person holding this phone stays in charge: they choose the highest level, see who is
 * there, can remove anyone, and STOP here puts everyone on hold until allowed again.
 */
class WifiShare(context: Context, private val onIdle: () -> Unit) : LanHost {

    data class State(
        /** Address to open in a browser, or null while there is no Wi-Fi. */
        val url: String?,
        val pin: String,
        val guests: List<LanGuest>,
        val held: Boolean,
    )

    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val main = Handler(Looper.getMainLooper())
    private val access = LanAccess { SystemClock.elapsedRealtime() }
    private val nearby = NearbyHost(app)
    private var server: LanServer? = null
    private var address: InetAddress? = null
    private var lastGuestMs = SystemClock.elapsedRealtime()

    /** The session a guest's slider belongs to. */
    private var guestSession = 0L
    private var guestStoppedMs = 0L

    @Volatile
    private var held = false

    private val networks = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = main.post { refresh() }.let {}
        override fun onLost(network: Network) = main.post { refresh() }.let {}
    }

    private val ticker = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val guests = access.guests()
            guests.maxOfOrNull { it.lastSeenMs }?.let { lastGuestMs = maxOf(lastGuestMs, it) }
            if (now - lastGuestMs > IDLE_OFF_MS) {
                onIdle()
                return
            }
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
        refresh()
        ticker.run()
    }

    fun close() {
        main.removeCallbacksAndMessages(null)
        runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks) }
        nearby.hide()
        server?.close()
        server = null
        access.reset()
        current = null
        mutable.value = null
    }

    /** STOP was pressed on this phone: guests may watch but not start anything. */
    fun hold() {
        held = true
        publish()
    }

    fun allowAgain() {
        held = false
        publish()
    }

    fun remove(id: Int) {
        access.remove(id)
        publish()
    }

    private fun refresh() {
        val current = wifiAddress()
        if (current == address && server != null) return
        nearby.hide()
        server?.close()
        server = null
        address = current
        if (current != null) server = runCatching { LanServer(current, access, this) }.getOrNull()
        server?.let { nearby.announce(it.port) }
        publish()
    }

    private fun publish() {
        mutable.value = State(server?.url, access.pin, access.guests(), held)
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

    // --- What guests can see and do (called on server threads) ---

    override fun state(): LanState {
        val session = SessionStore.state.value
        val names = prefs.modeNames
        val np = NowPlaying.from(session, SystemClock.elapsedRealtime(), names)
        val phase = session.phase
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
            held = held,
            names = (1..Command.MODE_COUNT).map(names::mode),
            progress = np.progress,
        )
    }

    override fun items(): List<LanItem> =
        Scenes.all.map { LanItem("scene:${it.id}", it.title, it.category.label, SceneInfo.lengthLabel(it.spec), it.strength, it.description, LanItem.wave(it.spec)) } +
            ProgramStore(app).all().map { LanItem("program:${it.id}", it.spec.name, "Programs", SceneInfo.lengthLabel(it.spec), SceneInfo.strength(it.spec), it.spec.describe(prefs.modeNames), LanItem.wave(it.spec)) }

    override fun play(itemId: String, guest: LanGuest): String? {
        val id = itemId.substringAfter(':')
        val spec = when (itemId.substringBefore(':')) {
            "scene" -> Scenes.byId(id)?.spec
            "program" -> ProgramStore(app).get(id)?.spec
            else -> null
        } ?: return app.getString(R.string.guest_gone)
        return onMain {
            refusal() ?: if (RemoteCommands.start(app, spec.capped(prefs.shareMaxLevel), Origin.GUEST)) null else app.getString(R.string.guest_failed)
        }
    }

    override fun level(level: Int, guest: LanGuest): String? = onMain {
        // A slider message that was already on its way must not undo a STOP.
        if (SystemClock.elapsedRealtime() - guestStoppedMs < STOP_GUARD_MS) return@onMain null
        refusal() ?: run {
            val capped = level.coerceIn(0, prefs.shareMaxLevel)
            val program = ProgramSpec.Live(if (capped == 0) 0 else Command.mode(capped).code, app.getString(R.string.guest_title))
            when {
                RemoteCommands.update(app, program, guestSession) -> null
                capped == 0 && !SessionStore.isActive -> null
                else -> {
                    guestSession = RemoteCommands.open(app, program, Origin.GUEST)
                    if (guestSession != 0L) null else app.getString(R.string.guest_failed)
                }
            }
        }
    }

    override fun stop(guest: LanGuest): String? = onMain {
        guestStoppedMs = SystemClock.elapsedRealtime()
        if (RemoteCommands.stop(app, byGuest = true)) null else app.getString(R.string.guest_failed)
    }

    private fun refusal(): String? = if (held) app.getString(R.string.guest_held) else Situation.blocks(app, Starter.GUEST)

    /** Sessions are handled on the main thread; waits briefly for the result. */
    private fun onMain(action: () -> String?): String? {
        val result = AtomicReference<String?>(app.getString(R.string.guest_failed))
        val done = CountDownLatch(1)
        main.post {
            try {
                result.set(action())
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
        private val mutable = MutableStateFlow<State?>(null)

        /** The running share, for removing guests. */
        var current: WifiShare? = null
            private set

        /** What to show on the Connect screen, or null while sharing is off. */
        val state: StateFlow<State?> = mutable.asStateFlow()
    }
}
