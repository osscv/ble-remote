package com.osscv.bleremote.share

import android.content.Context
import android.os.SystemClock
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanClient
import com.osscv.bleremote.core.LanItem
import com.osscv.bleremote.core.LanState
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.core.SyncFollower
import com.osscv.bleremote.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The other phone this one controls, for as long as the app runs. It also plays along on
 * this phone's own device when the person wants that (two-way sync): never above their own
 * level, and it ends when the other side stops or falls silent, or on any STOP here. Main
 * thread.
 */
object Joined {
    /** [problem]: why the last thing did not work. [ended]: not connected any more; [problem] says why. */
    data class View(val state: LanState?, val items: List<LanItem>, val problem: String?, val ended: Boolean, val following: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(View(null, emptyList(), null, ended = false, following = false))
    val view: StateFlow<View> = mutable.asStateFlow()

    var client: LanClient? = null
        private set

    /** One request at a time, in the order they were tapped. */
    private val line = Mutex()

    /** Counts STOPs: what was still waiting when STOP was pressed is dropped. */
    @Volatile
    private var stops = 0
    @Volatile
    private var items: List<LanItem> = emptyList()
    private val follower = SyncFollower()
    private var session = 0L
    private var looking: Job? = null

    /** Screens that show it right now. */
    var watchers = 0
        set(value) {
            field = value
            val app = context
            if (value > 0 && app != null) look(app)
        }

    private var context: Context? = null

    fun connected(app: Context, to: LanClient) {
        context = app.applicationContext
        client = to
        mutable.value = View(null, emptyList(), null, ended = false, following = false)
        items = emptyList()
        send { items = it.items() }
        look(app)
    }

    fun leave() {
        client?.leave()
        end(null)
    }

    private fun end(why: String?) {
        follow(false)
        client = null
        mutable.value = View(null, emptyList(), why, ended = true, following = false)
    }

    fun seen() {
        mutable.value = mutable.value.copy(problem = null, ended = false)
    }

    /** Does [action] on the other phone, then looks how things are there. */
    fun send(action: (LanClient) -> Unit) {
        val c = client ?: return
        val before = stops
        scope.launch { ask(c) { if (stops == before) action(it) } }
    }

    /** STOP goes out at once, not behind anything else. [onFailed] when it did not arrive. */
    fun stop(onFailed: () -> Unit) {
        val c = client?.takeIf { it.joined } ?: return
        stops++
        scope.launch { if (withContext(Dispatchers.IO) { attempt { c.stop() } } != null) onFailed() }
        // A request that was already on its way may arrive after it: check, and stop again if so.
        scope.launch { ask(c) { if (it.state().kind in setOf("running", "paused")) it.stop() } }
    }

    private suspend fun ask(c: LanClient, action: (LanClient) -> Unit) = line.withLock {
        var state: LanState? = null
        val problem = withContext(Dispatchers.IO) {
            val refused = attempt { action(c) }
            attempt { state = c.state() } ?: refused
        }
        if (c !== client) return@withLock
        if (!c.joined) return@withLock end(problem)
        mutable.value = mutable.value.copy(state = state ?: mutable.value.state, items = items, problem = problem)
        state?.let { heard(it) }
    }

    private fun look(app: Context) {
        context = app.applicationContext
        if (looking?.isActive == true) return
        looking = scope.launch {
            // Goes on without a screen only while this phone plays along.
            while (client != null && (watchers > 0 || session != 0L)) {
                client?.let { c ->
                    // An answer that takes long must not keep this phone playing.
                    val asked = launch { ask(c) {} }
                    delay(POLL_MS)
                    while (asked.isActive) {
                        follower.tick(SystemClock.elapsedRealtime())?.let(::play)
                        delay(500)
                    }
                    follower.tick(SystemClock.elapsedRealtime())?.let(::play)
                }
            }
        }
    }

    // --- Playing along ---

    fun follow(on: Boolean) {
        val app = context ?: return
        if (on) {
            follower.maxLevel = Prefs(app).followMaxLevel
            follower.turnOn(SystemClock.elapsedRealtime())
            mutable.value.state?.let { heard(it) }
        } else {
            follower.turnOff()
            play(SyncFollower.Do.Stop)
        }
        mutable.value = mutable.value.copy(following = follower.on)
    }

    /** STOP was pressed on this phone: that holds, whatever the other one plays. */
    fun stoppedHere() {
        session = 0
        follower.turnOff()
        mutable.value = mutable.value.copy(following = false)
    }

    /** What played along here ended without the other side: STOP, the time limit, or something else that was started. */
    private fun endedHere(): Boolean {
        if (session == 0L || SessionStore.gate.mayContinue(session)) return false
        stoppedHere()
        return true
    }

    private fun heard(state: LanState) {
        val app = context ?: return
        if (endedHere()) return
        follower.maxLevel = Prefs(app).followMaxLevel
        follower.heard(state, SystemClock.elapsedRealtime())?.let(::play)
    }

    private fun play(what: SyncFollower.Do) {
        val app = context ?: return
        if (endedHere()) return
        when (what) {
            is SyncFollower.Do.Play -> {
                val program = ProgramSpec.Live(if (what.level == 0) 0 else Command.mode(what.level).code, app.getString(R.string.join_along_title))
                if (session != 0L && RemoteCommands.update(app, program, session)) return
                if (what.level == 0) return
                val blocked = Situation.blocks(app, Starter.GUEST) ?: if (SessionStore.gate.state == SessionGate.State.OPEN) app.getString(R.string.join_along_busy) else null
                if (blocked == null) session = RemoteCommands.open(app, program, Origin.GUEST)
                if (blocked != null || session == 0L) {
                    follower.turnOff()
                    mutable.value = mutable.value.copy(following = false, problem = blocked ?: app.getString(R.string.guest_failed))
                }
            }
            SyncFollower.Do.Stop -> {
                RemoteCommands.end(app, session)
                session = 0
            }
        }
    }

    /** Null when it worked, otherwise what to tell the person. */
    fun attempt(action: () -> Unit): String? = try {
        action()
        null
    } catch (e: LanClient.Refused) {
        e.message
    } catch (_: IOException) {
        context?.getString(R.string.join_lost) ?: "No answer"
    } catch (_: IllegalArgumentException) {
        // Something else answered at that address.
        context?.getString(R.string.join_lost) ?: "No answer"
    }

    private const val POLL_MS = 1_000L
}
