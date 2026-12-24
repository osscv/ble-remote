package com.osscv.bleremote.ui

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.control.PilotRunner
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Autopilot
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.PlayStyle
import com.osscv.bleremote.core.Reaction
import com.osscv.bleremote.core.Taste
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.google.android.material.R as M

/** Plays by itself in a chosen style, and does more of what the person likes. */
class AutopilotActivity : ScreenActivity(R.string.pilot_title) {

    private var running = false
    private var level: TextView? = null
    private var doing: TextView? = null
    private var trail: TrailView? = null
    private var progress: ProgressLine? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PilotRunner.state.collect { s ->
                    if ((s != null) != running) render()
                    if (s != null) update(s)
                }
            }
        }
    }

    override fun render() {
        content.removeAllViews()
        val s = PilotRunner.state.value
        running = s != null
        if (s != null) {
            playing(s)
            return
        }
        content.soft(getString(R.string.pilot_text), top = 0)
        lateinit var about: Row
        content.choice(PlayStyle.entries.map { it.label to it }, prefs.pilotStyle, top = 8) {
            prefs.pilotStyle = it
            about.title.text = it.label
            about.subtitle.text = it.about
            about.icon?.setImageResource(icon(it))
        }
        content.card(top = 8, padding = 12) { about = row(icon(prefs.pilotStyle), prefs.pilotStyle.label, prefs.pilotStyle.about) }
        content.header(getString(R.string.pilot_length))
        content.choice(listOf(5, 10, 15, 20, 30, 45).map { Durations.short(it * 60) to it } + (getString(R.string.pilot_open) to 0), prefs.pilotMinutes, top = 0) { prefs.pilotMinutes = it }
        val place = UserStore.get(this).place
        content.header(getString(R.string.pilot_max))
        lateinit var name: TextView
        content.card(top = 2) {
            name = text(prefs.modeNames.mode(prefs.pilotMax), M.attr.textAppearanceTitleMedium)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, prefs.pilotMax.toFloat(), getString(R.string.pilot_max)) {
                prefs.pilotMax = it.roundToInt()
                name.text = prefs.modeNames.mode(it.roundToInt())
            }
            soft(if (place.maxLevel < Command.MODE_COUNT) getString(R.string.pilot_place, place.name, prefs.modeNames.mode(place.maxLevel)) else getString(R.string.pilot_max_text))
        }
        content.button(getString(R.string.pilot_start), R.drawable.ic_play, top = 16) { gate.run(needsBluetooth = true) { PilotRunner.start(this) } }
        learned()
        content.button(getString(R.string.pilot_save), R.drawable.ic_library, Kind.TEXT, top = 6) { save() }
    }

    private fun icon(style: PlayStyle) = when (style) {
        PlayStyle.TEASE -> R.drawable.ic_bolt
        PlayStyle.BUILD -> R.drawable.ic_trending_up
        PlayStyle.WAVES -> R.drawable.ic_wave
        PlayStyle.SURPRISE -> R.drawable.ic_shuffle
        PlayStyle.LAZY -> R.drawable.ic_moon
        PlayStyle.LEARN -> R.drawable.ic_auto_awesome
    }

    private fun playing(s: PilotRunner.State) {
        content.card(top = 0, padding = 0) {
            background = StageDrawable.of(context, corner = 28, reach = 260)
            add(
                context.column(22) {
                    text(s.style.label, M.attr.textAppearanceTitleMedium, R.attr.onStageSoft)
                    level = text("", M.attr.textAppearanceDisplaySmall, R.attr.onStage, top = 4)
                    doing = text("", tint = R.attr.onStageSoft, top = 2)
                    trail = TrailView(context).also { add(it, top = 18, height = context.dp(96)) }
                },
            )
        }
        progress = if (s.open) null else ProgressLine(this).also { content.add(it, top = 14, height = dp(8)) }
        content.header(getString(R.string.pilot_how))
        content.buttons(
            makeButton(getString(R.string.pilot_less), R.drawable.ic_remove, Kind.TONAL) { react(Reaction.LESS) },
            makeButton(getString(R.string.pilot_good), R.drawable.ic_check) { react(Reaction.GOOD) },
            makeButton(getString(R.string.pilot_more), R.drawable.ic_add, Kind.TONAL) { react(Reaction.MORE) },
            top = 4,
        )
        content.buttons(
            makeButton(getString(R.string.pilot_bored), R.drawable.ic_refresh, Kind.OUTLINED) { react(Reaction.BORED) },
            makeButton(getString(R.string.pilot_too_much), R.drawable.ic_shield, Kind.OUTLINED) { react(Reaction.TOO_MUCH) },
            top = 8,
        )
        content.soft(getString(R.string.pilot_hint), top = 12)
        update(s)
    }

    private fun react(r: Reaction) {
        PilotRunner.react(r)
        content.announceForAccessibility(getString(R.string.pilot_noted))
    }

    private fun update(s: PilotRunner.State) {
        level?.text = if (s.level == 0) getString(R.string.pilot_rest) else prefs.modeNames.mode(s.level)
        doing?.text = getString(R.string.pilot_doing, s.phrase.label, prefs.modeNames.mode(s.ceiling)) + (s.liked?.let { " " + getString(R.string.pilot_likes, it.label) } ?: "")
        trail?.show(s.trail, s.ceiling)
        progress?.fraction = s.progress
    }

    private fun learned() {
        val taste = prefs.taste
        if (taste.scores.isEmpty()) return
        content.header(getString(R.string.pilot_learned))
        content.card(top = 2) {
            val liked = taste.scores.filter { it.value > 0.3f }.toList().sortedByDescending { it.second }
            val not = taste.scores.filter { it.value < -0.3f }.toList().sortedBy { it.second }
            fun words(list: List<Pair<String, Float>>) = list.take(3).joinToString(", ") { (k, _) ->
                when (k) {
                    "FAST" -> getString(R.string.pilot_fast)
                    "SLOW" -> getString(R.string.pilot_slow)
                    else -> com.osscv.bleremote.core.Phrase.entries.firstOrNull { it.name == k }?.label ?: k
                }
            }
            if (liked.isNotEmpty()) text(getString(R.string.pilot_liked, words(liked)))
            if (not.isNotEmpty()) text(getString(R.string.pilot_not, words(not)), top = 4)
            if (liked.isEmpty() && not.isEmpty()) text(getString(R.string.pilot_unsure))
            button(getString(R.string.pilot_forget), R.drawable.ic_delete, Kind.TEXT, top = 4) {
                MaterialAlertDialogBuilder(context).setTitle(R.string.pilot_forget)
                    .setPositiveButton(R.string.delete) { _, _ -> prefs.taste = Taste(); render() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
    }

    /** A fixed program in this style, to play again, change or share. */
    private fun save() {
        val minutes = prefs.pilotMinutes.takeIf { it > 0 } ?: 15
        val spec = Autopilot.program(prefs.pilotStyle, minutes * 60, prefs.pilotMax, prefs.taste)
        Dialogs.text(this, getString(R.string.pilot_save), getString(R.string.pilot_program, spec.name, minutes), getString(R.string.program_name)) { name ->
            ProgramStore(this).save(null, spec.copy(name = name.ifBlank { spec.name }))
            android.widget.Toast.makeText(this, R.string.saved, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSession(state: com.osscv.bleremote.core.SessionState) = PilotRunner.check()
}
