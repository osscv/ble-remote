package com.osscv.bleremote.ui

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Channel
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Favourites
import com.osscv.bleremote.core.Moment
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.Planner
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.StatusFormatter
import com.osscv.bleremote.core.Suggestions
import com.osscv.bleremote.data.PhoneCalendar
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.hasBluetooth
import com.osscv.bleremote.share.SharedSession
import com.osscv.bleremote.surfaces.Surfaces
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The nine modes with their timer, and the other ways to control it. */
class HomeTab(private val activity: BaseActivity, private val gate: CommandGate) {

    private val prefs = Prefs(activity)
    private lateinit var modeGrid: ModeGrid
    private lateinit var timer: MaterialButton
    private lateinit var steps: LinearLayout
    private lateinit var stars: LinearLayout
    private lateinit var together: LinearLayout
    private lateinit var checkIn: LinearLayout
    private lateinit var ideas: LinearLayout
    private var playing = false

    val view: View = NestedScrollView(activity).fade().apply {
        clipToPadding = false
        addView(activity.column { build() }.apply { setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(16)) })
    }

    private fun LinearLayout.build() {
        steps = context.column()
        add(steps)
        if (!context.hasBluetooth) {
            // A TV or emulator without Bluetooth: say what does work, right away.
            card(top = 8, fill = M.attr.colorPrimaryContainer) {
                text(context.getString(R.string.no_bluetooth), M.attr.textAppearanceTitleMedium, M.attr.colorOnPrimaryContainer)
                text(context.getString(R.string.no_bluetooth_text), tint = M.attr.colorOnPrimaryContainer, top = 4)
                button(context.getString(R.string.join_title), R.drawable.ic_phone, top = 12) { open(JoinActivity::class.java) }
            }
        }
        together = context.column()
        add(together)
        checkIn = context.column()
        add(checkIn)
        timer = header(context.getString(R.string.modes_title), " ", R.drawable.ic_timer, top = 16) {
            Sheets.timer(activity, ::onTimerChanged)
        }!!
        timer.contentDescription = context.getString(R.string.timer_button_description)
        val grid = GridLayout(context).apply {
            id = R.id.mode_grid
            columnCount = 3
        }
        add(grid, top = 2)
        // The buttons have a small margin of their own; line the outer ones up with everything else.
        (grid.layoutParams as LinearLayout.LayoutParams).apply { marginStart = -context.dp(4); marginEnd = -context.dp(4) }
        modeGrid = ModeGrid(grid, ::onModeTapped, ::renameMode)
        stars = context.column()
        add(stars)
        ideas = context.column()
        add(ideas)
        header(context.getString(R.string.more_ways), top = 18)
        tiles(
            Tile(R.drawable.ic_pilot, context.getString(R.string.pilot_title), context.getString(R.string.tile_pilot), Hue.BLUE) { open(AutopilotActivity::class.java) },
            Tile(R.drawable.ic_wheel, context.getString(R.string.wheel_title), context.getString(R.string.tile_wheel), Hue.SAND) { open(WheelActivity::class.java) },
            Tile(R.drawable.ic_touch, context.getString(R.string.live_title), context.getString(R.string.tile_live), Hue.FEATURE) { open(LiveActivity::class.java) },
            Tile(R.drawable.ic_auto_awesome, context.getString(R.string.guide_title), context.getString(R.string.tile_guide), Hue.LILAC) { open(GuideActivity::class.java) },
            Tile(R.drawable.ic_movie, context.getString(R.string.video_title), context.getString(R.string.tile_video), Hue.AMBER) { open(VideoActivity::class.java) },
            Tile(R.drawable.ic_game, context.getString(R.string.games_title), context.getString(R.string.tile_games), Hue.MINT) { open(GamesActivity::class.java) },
            Tile(R.drawable.ic_bolt, context.getString(R.string.auto_title), context.getString(R.string.tile_auto), Hue.ROSE) { open(AutomaticActivity::class.java) },
            Tile(R.drawable.ic_group, context.getString(R.string.connect_title), context.getString(R.string.tile_connect), Hue.SAND) { open(ConnectActivity::class.java) },
        )
    }

    init {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                SharedSession.state.map { s -> s?.let { listOf(it.question, it.held, it.guests.size, it.line.firstOrNull { l -> l.now }?.name) } }.distinctUntilChanged().collect { showTogether() }
            }
        }
    }

    /** While others can join: that it is so, who has their turn, and what they want to know. */
    private fun showTogether() {
        together.removeAllViews()
        val state = SharedSession.state.value ?: return
        state.question?.let { together.question(it) }
        together.card(top = 8) {
            val turn = state.line.firstOrNull { it.now }?.name
            val text = when {
                state.held -> context.getString(R.string.connect_held)
                turn != null -> context.getString(R.string.home_turn, turn)
                state.guests.isEmpty() -> context.getString(R.string.connect_nobody)
                else -> context.resources.getQuantityString(R.plurals.home_people, state.guests.size, state.guests.size)
            }
            row(R.drawable.ic_group, context.getString(R.string.waiting_wifi), text) { open(ConnectActivity::class.java) }
        }
    }

    private fun open(screen: Class<*>) = activity.startActivity(Intent(activity, screen))

    fun refresh() {
        modeGrid.setNames(prefs.modeNames)
        timer.text = StatusFormatter.timerSummary(prefs.runPlan)
        firstSteps()
        favourites()
        suggest()
    }

    /** The way to a first session. Each step ticks itself off once it was done. */
    private fun firstSteps() {
        steps.removeAllViews()
        if (prefs.introDismissed) return
        val ready = prefs.playOn == PlayOn.PHONE || prefs.deviceConfirmedAt > 0 || prefs.deviceKind == DeviceKind.LINKED && prefs.linkedAddress != null
        val done = listOf(ready, prefs.playedOnce, prefs.stoppedOnce)
        if (done.all { it }) {
            prefs.introDismissed = true
            return
        }
        steps.card(top = 16) {
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(
                context.column {
                    text(context.getString(R.string.steps_title), M.attr.textAppearanceTitleMedium)
                    soft(context.getString(R.string.steps_count, done.count { it }, done.size), top = 0)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            clipChildren = false
            top.addAtEdge(context.makeButton(context.getString(R.string.steps_skip), kind = Kind.TEXT) {
                prefs.introDismissed = true
                firstSteps()
            })
            add(top)
            val next = done.indexOf(false)
            fun step(i: Int, icon: Int, title: Int, text: Int, onClick: (() -> Unit)?) {
                val row = row(if (done[i]) R.drawable.ic_check else icon, context.getString(title), context.getString(text).takeIf { i == next }, top = if (i == 0) 8 else 0, onClick = onClick.takeIf { i == next })
                row.title.alpha = if (done[i]) 0.6f else 1f
                row.root.contentDescription = if (done[i]) context.getString(R.string.steps_done, context.getString(title)) else null
            }
            step(0, R.drawable.ic_stat_remote, R.string.steps_device, R.string.steps_device_text) { DeviceSheet.show(activity, gate) { firstSteps() } }
            step(1, R.drawable.ic_play, R.string.steps_play, R.string.steps_play_text) { play(1) }
            step(2, R.drawable.ic_stop, R.string.steps_stop, R.string.steps_stop_text, null)
        }
    }

    /** One tap plays it; a long press takes it off. In front, what was played last. */
    private fun favourites() {
        stars.removeAllViews()
        val starred = prefs.favourites.filter { Targets.resolve(activity, it) != null }
        val last = RecordStore.get(activity).value.firstOrNull { !it.byHand }
            ?.let { Favourites.played(it.title, prefs.modeNames, ProgramStore(activity).all()) }?.takeIf { it !in starred && it !is StartTarget.Mode }
        if (starred.isEmpty() && last == null) return
        stars.header(activity.getString(R.string.favourites_title), top = 18)
        val scroll = HorizontalScrollView(activity).fade(sideways = true).apply { isHorizontalScrollBarEnabled = false }
        val line = LinearLayout(activity)
        scroll.addView(line)
        stars.add(scroll, top = 2)
        fun pill(target: StartTarget, icon: Int, text: String) {
            val button = activity.makeButton(text, icon, Kind.TONAL) {
                val spec = Targets.resolve(activity, target) ?: return@makeButton
                gate.run(needsBluetooth = true) { RemoteCommands.start(activity, spec, if (target is StartTarget.Mode) Origin.MODES else Origin.PROGRAM) }
            }
            button.contentDescription = activity.getString(R.string.start_program, Targets.label(activity, target))
            if (target in starred) button.setOnLongClickListener {
                StarButton.toggle(activity, target)
                favourites()
                true
            }
            line.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = activity.dp(8) })
        }
        if (last != null) pill(last, R.drawable.ic_refresh, activity.getString(R.string.favourites_again, Targets.label(activity, last)))
        starred.forEach { pill(it, R.drawable.ic_play, Targets.label(activity, it)) }
    }

    /** What would fit right now, with the reason. Only suggests; a tap plays it. */
    private fun suggest() {
        ideas.removeAllViews()
        val records = RecordStore.get(activity).value
        // Without any history there is nothing to go by yet.
        if (playing || !prefs.memoryOn || records.isEmpty()) return
        val store = UserStore.get(activity)
        val now = java.time.ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        val free = if (prefs.useCalendar) Planner.untilNext(PhoneCalendar.busy(activity, ms, ms + 3 * 60 * 60_000L), ms) else null
        val battery = activity.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 1..100 }
        val fits = Suggestions.now(Moment(now, records, store.habits(), store.place, free, battery = battery), most = 2)
        if (fits.isEmpty()) return
        ideas.header(activity.getString(R.string.now_title), top = 18)
        ideas.card(top = 2) {
            for (s in fits) {
                val program = Targets.resolve(context, s.target) ?: continue
                row(R.drawable.ic_auto_awesome, s.title, "${s.why} · ${Durations.short(s.minutes * 60)}") {
                    gate.run(needsBluetooth = true) { RemoteCommands.start(activity, ProgramLength.fit(program, s.minutes * 60), Origin.PROGRAM) }
                }
            }
        }
    }

    /** Right after a session: how was it? One tap is enough, and it can be waved away. */
    fun askAbout(records: List<SessionRecord>) {
        checkIn.removeAllViews()
        val last = records.firstOrNull { !it.byHand } ?: return
        val ended = last.startedAt + last.totalSeconds * 1000L
        if (playing || last.noted || last.id == prefs.checkInSkipped || System.currentTimeMillis() - ended > ASK_FOR_MS) return
        checkIn.card(top = 16) {
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(
                context.column {
                    text(context.getString(R.string.log_title), M.attr.textAppearanceTitleMedium)
                    soft("${last.title.ifBlank { context.getString(R.string.records_untitled) }} · ${Durations.short(last.activeSeconds)}", top = 0, lines = 1)
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            top.addView(context.makeButton(context.getString(R.string.log_not_now), kind = Kind.TEXT) {
                prefs.checkInSkipped = last.id
                askAbout(records)
            })
            add(top)
            val row = LinearLayout(context)
            TrainingLog.faces(row, 0) { feeling ->
                RecordStore.get(activity).update(last.id) { it.copy(feeling = feeling) }
                TrainingLog.edit(activity, last.copy(feeling = feeling))
            }
            add(row, top = 8)
        }
    }

    fun onSession(state: SessionState) {
        val now = state.phase !is SessionPhase.Idle
        if (now != playing) {
            playing = now
            if (now) prefs.playedOnce = true
            favourites()
            askAbout(RecordStore.get(activity).records.value)
            suggest()
        }
        if (!prefs.introDismissed && now) {
            if (state.phase is SessionPhase.Stopping) prefs.stoppedOnce = true
            firstSteps()
        }
        // Only plain modes light up a button; programs show in the player instead.
        val plain = (state.phase as? SessionPhase.Active)?.takeIf { it.title == null }?.command
        modeGrid.setActive(plain?.takeIf { it.channel == Channel.ALL }?.mode)
    }

    fun play(mode: Int) = onModeTapped(mode)

    private fun onModeTapped(mode: Int) {
        val plan = prefs.runPlan
        gate.run(needsBluetooth = true) {
            RemoteCommands.start(activity, ProgramSpec.Timer(Command.mode(mode).code, plan.runMinutes, plan.pauseMinutes), Origin.MODES)
        }
    }

    private fun renameMode(mode: Int) {
        Dialogs.renameMode(activity, mode, prefs.modeName(mode)) { name ->
            prefs.setModeName(mode, name)
            refresh()
            Surfaces.update(activity)
        }
    }

    private fun onTimerChanged() {
        refresh()
        // A plain mode that is running picks up the new timer straight away.
        val phase = SessionStore.phase as? SessionPhase.Active ?: return
        val command = phase.command
        if (phase.title != null || command.channel != Channel.ALL || command.mode !in 1..Command.MODE_COUNT) return
        val plan = prefs.runPlan
        RemoteCommands.start(activity, ProgramSpec.Timer(command.code, plan.runMinutes, plan.pauseMinutes), Origin.MODES)
        Snackbar.make(view, activity.getString(R.string.timer_applied, prefs.modeNames.label(command)), Snackbar.LENGTH_SHORT).show()
    }

    private companion object {
        /** The question is only useful while the session is fresh. */
        const val ASK_FOR_MS = 6 * 60 * 60 * 1000L
    }
}
