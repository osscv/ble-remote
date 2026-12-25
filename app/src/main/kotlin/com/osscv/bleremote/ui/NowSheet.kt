package com.osscv.bleremote.ui

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Favourites
import com.osscv.bleremote.core.NowPlaying
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.ui.Dialogs.setTextOrHide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What is playing, in large: the wave, softer, pause and stronger, how long it goes on, and STOP. */
class NowSheet(private val activity: BaseActivity) {

    private val prefs = Prefs(activity)
    private val dialog = BottomSheetDialog(activity)
    private lateinit var title: TextView
    private lateinit var detail: TextView
    private lateinit var star: StarButton
    private lateinit var clock: TextView
    private lateinit var clockLabel: TextView
    private lateinit var wave: LiveWaveView
    private lateinit var controls: PlayerControls
    private lateinit var level: TextView
    private lateinit var time: LinearLayout
    private lateinit var limit: TextView
    private lateinit var stop: StopButton

    /** What [time] was built for, so that it is only built again when that changes. */
    private var timeFor: String? = null
    private var starFor: String? = null

    fun show() {
        dialog.setContentView(NestedScrollView(activity).apply { addView(activity.column(20) { build() }) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        render(SessionStore.state.value)
        val job = activity.lifecycleScope.launch {
            SessionStore.state.collectLatest { state ->
                while (true) {
                    if (state.phase is SessionPhase.Idle) {
                        dialog.dismiss()
                        break
                    }
                    render(state)
                    delay(TICK_MS)
                }
            }
        }
        dialog.setOnDismissListener { job.cancel() }
        dialog.show()
    }

    private fun LinearLayout.build() {
        card(top = 0, padding = 0) {
            background = StageDrawable.of(context, corner = 28, reach = 300)
            add(
                context.column(20) {
                    val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    top.addView(
                        context.column { title = text("", M.attr.textAppearanceHeadlineSmall, R.attr.onStage, lines = 2) },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    star = StarButton(context).also { it.ink = color(R.attr.onStage) }
                    top.addView(star, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
                    add(top)
                    detail = text("", tint = R.attr.onStageSoft, top = 2, lines = 2)
                    wave = LiveWaveView(context).also { it.color = color(R.attr.onStage) }
                    add(wave, top = 14, height = context.dp(120))
                    val times = LinearLayout(context).apply { gravity = Gravity.BOTTOM }
                    times.addView(context.column {
                        clock = text("", M.attr.textAppearanceDisplaySmall, R.attr.onStage)
                        clock.fontFeatureSettings = "tnum"
                    })
                    times.addView(context.column { clockLabel = text("", tint = R.attr.onStageSoft) }.apply { setPadding(context.dp(8), 0, 0, context.dp(6)) })
                    times.getChildAt(0).layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    times.getChildAt(1).layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    add(times, top = 10)
                },
            )
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
        fun round(size: Int) = RoundButton(context).also {
            it.circle = size
            row.addView(it, LinearLayout.LayoutParams(context.dp(size), context.dp(size)).apply { marginStart = context.dp(14); marginEnd = context.dp(14) })
        }
        val softer = round(64)
        val pause = round(80)
        val stronger = round(64)
        controls = PlayerControls(context, row, softer, pause, stronger)
        controls.colours(color(androidx.appcompat.R.attr.colorPrimary), color(M.attr.colorOnPrimary))
        add(row, top = 18)
        level = text("", M.attr.textAppearanceTitleSmall, top = 10)
        level.gravity = Gravity.CENTER
        time = context.column()
        add(time)
        limit = soft("", top = 10)
        stop = StopButton(context)
        stop.setOnClickListener {
            it.stopTap()
            RemoteCommands.stop(activity)
        }
        add(stop, top = 16)
    }

    private fun render(state: SessionState) {
        val np = NowPlaying.from(state, SystemClock.elapsedRealtime(), prefs.modeNames)
        val tuned = state.tuned.takeIf { np.kind == NowPlaying.Kind.RUNNING || np.kind == NowPlaying.Kind.PAUSED }
        title.text = np.title
        if (np.title != starFor) {
            starFor = np.title
            // Only what can be started again by name.
            val name = (state.phase as? SessionPhase.Active)?.title ?: (state.phase as? SessionPhase.Paused)?.title ?: (state.phase as? SessionPhase.Active)?.command?.let { prefs.modeNames.label(it) }
            star.show(name?.let { Favourites.played(it, prefs.modeNames, ProgramStore(activity).all()) })
        }
        detail.setTextOrHide(if (np.kind == NowPlaying.Kind.RUNNING && state.points.isNotEmpty()) state.points.joinToString("  ·  ") { "${it.name} ${it.level}" } else np.detail)
        clock.setTextOrHide(np.clock)
        clockLabel.setTextOrHide(np.clockLabel)
        wave.playing = np.kind == NowPlaying.Kind.RUNNING
        wave.setWave(state.wave)
        wave.visibility = if (state.wave == null) View.GONE else View.VISIBLE
        wave.invalidate()
        controls.render(tuned)
        val named = (state.phase as? SessionPhase.Active)?.title != null || (state.phase as? SessionPhase.Paused)?.title != null
        level.setTextOrHide(
            when {
                tuned == null -> activity.getString(R.string.player_steered).takeIf { np.kind != NowPlaying.Kind.STOPPING }
                tuned.windingDown -> activity.getString(R.string.player_winding)
                tuned.shift == 0 || !named -> null
                tuned.shift > 0 -> activity.getString(R.string.player_above, tuned.shift)
                else -> activity.getString(R.string.player_below, -tuned.shift)
            },
        )
        val key = tuned?.let { "${it.leftMs == null}${it.windingDown}" }
        if (key != timeFor) {
            timeFor = key
            buildTime(tuned?.leftMs == null, offered = tuned != null && !tuned.windingDown)
        }
        limit.setTextOrHide(np.limit?.let { if (time.childCount > 0) activity.getString(R.string.player_limit, it) else it })
        stop.state = if (np.kind == NowPlaying.Kind.STOPPING) StopButton.State.STOPPING else StopButton.State.PLAYING
    }

    /** More time for what has an end, an end for what has none, and a gentle way out. */
    private fun buildTime(open: Boolean, offered: Boolean) {
        time.removeAllViews()
        if (!offered) return
        time.header(activity.getString(if (open) R.string.player_end_title else R.string.player_more_title), top = 14)
        val minutes = if (open) listOf(5, 10, 15, 30) else listOf(1, 5, 10, 15)
        time.suggestions(minutes.map { (if (open) Durations.short(it * 60) else activity.getString(R.string.player_more, Durations.short(it * 60))) to it }, top = 0) {
            RemoteCommands.tune(activity, if (open) Tune.END_IN else Tune.LONGER, it * 60_000L)
        }
        time.button(activity.getString(R.string.player_wind_down), R.drawable.ic_trending_down, Kind.TONAL, top = 10) { RemoteCommands.tune(activity, Tune.WIND_DOWN) }
        time.soft(activity.getString(R.string.player_wind_down_text), top = 6)
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
