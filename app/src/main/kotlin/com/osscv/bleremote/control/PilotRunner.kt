package com.osscv.bleremote.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.osscv.bleremote.core.Autopilot
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.Phrase
import com.osscv.bleremote.core.PlayStyle
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.Reaction
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.UserStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Keeps the autopilot going while its session is open, also with the screen off or another
 * app in front. It ends with the session: STOP from anywhere, a time limit, a call.
 */
object PilotRunner {

    data class State(
        val style: PlayStyle,
        val level: Int,
        val ceiling: Int,
        val max: Int,
        val phrase: Phrase,
        val progress: Float,
        val open: Boolean,
        /** The last levels, for drawing. */
        val trail: List<Int>,
        val liked: Phrase?,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val mutable = MutableStateFlow<State?>(null)
    /** What it does now, or null while it is off. */
    val state: StateFlow<State?> get() = mutable

    private var pilot: Autopilot? = null
    private var session = 0L
    private var max = Command.MODE_COUNT
    private var open = false
    private var app: Context? = null

    /** Only from a tap: opens a session and leads it. */
    fun start(context: Context): Boolean {
        val prefs = Prefs(context)
        max = minOf(prefs.pilotMax, UserStore.get(context).place.maxLevel)
        val seconds = prefs.pilotMinutes.takeIf { it > 0 }?.times(60)
        end()
        open = seconds == null
        // Starts low, whatever the highest level is.
        val p = Autopilot(prefs.pilotStyle, max, seconds, prefs.taste, start = minOf(3, max))
        val first = p.next()
        val id = RemoteCommands.open(context, live(p.style, first.level), Origin.AUTOPILOT)
        if (id == 0L) return false
        app = context.applicationContext
        pilot = p
        session = id
        show(first)
        handler.postDelayed(::step, first.seconds * 1_000L)
        return true
    }

    fun react(r: Reaction) {
        val p = pilot ?: return
        p.react(r)
        app?.let { Prefs(it).taste = p.taste }
        // Everything but "good" changes something, and at once.
        if (r != Reaction.GOOD) {
            handler.removeCallbacksAndMessages(null)
            step()
        }
    }

    /** Called when any session ends or another one starts. */
    fun check() {
        if (pilot != null && !SessionStore.gate.mayContinue(session)) end()
    }

    private fun step() {
        val p = pilot ?: return
        val context = app ?: return
        if (p.over) {
            val mine = SessionStore.gate.mayContinue(session)
            end()
            if (mine) RemoteCommands.stop(context)
            return
        }
        val beat = p.next()
        if (!RemoteCommands.update(context, live(p.style, beat.level), session)) return end()
        show(beat)
        handler.postDelayed(::step, beat.seconds * 1_000L)
    }

    private fun show(b: Autopilot.Beat) {
        val p = pilot ?: return
        mutable.value = State(p.style, b.level, p.ceiling, max, b.phrase, p.progress, open, (mutable.value?.trail.orEmpty() + b.level).takeLast(TRAIL), p.taste.favourite)
    }

    private fun end() {
        handler.removeCallbacksAndMessages(null)
        pilot = null
        session = 0
        mutable.value = null
    }

    private fun live(style: PlayStyle, level: Int) = ProgramSpec.Live(if (level == 0) 0 else Command.mode(level).code, style.label)

    private const val TRAIL = 40
}
