package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.DrawnWave
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramCodec
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.surfaces.Surfaces

/** Drawing a wave by hand, or changing a saved one, to play, keep and share it. */
class WaveActivity : ScreenActivity(R.string.wave_title) {

    private var wave = DrawnWave.EMPTY
    private val undo = ArrayDeque<DrawnWave>()
    private var name: EditText? = null
    private var typed = ""
    private var repeat = 1
    private var id: String? = null
    private var pad: WavePadView? = null
    private var undoButton: MaterialButton? = null
    private var play: MaterialButton? = null
    private var playing = false
    private var session = 0L
    private var started = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = savedInstanceState?.getString(STATE_ID) ?: intent.getStringExtra(EXTRA_ID)
        val spec = savedInstanceState?.getString(STATE_WAVE)?.let(ProgramCodec::decode) ?: ProgramStore(this).get(id.orEmpty())?.spec
        if (spec is ProgramSpec.Custom) {
            wave = DrawnWave.from(spec)
            typed = spec.name
            repeat = spec.repeat
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ID, id)
        if (!wave.empty) outState.putString(STATE_WAVE, ProgramCodec.encode(program()))
    }

    override fun render() {
        content.removeAllViews()
        val view = WavePadView(this, wave)
        pad = view
        view.onStroke = { before ->
            undo.addLast(before)
            if (undo.size > MAX_UNDO) undo.removeFirst()
            changed(view.wave)
        }
        content.add(view, top = 4, height = dp(260))
        content.soft(getString(R.string.wave_help), top = 8)
        val back = makeButton(getString(R.string.wave_undo), R.drawable.ic_refresh, Kind.OUTLINED) { undo.removeLastOrNull()?.let(::changed) }
        undoButton = back
        content.buttons(
            back,
            makeButton(getString(R.string.wave_smooth), kind = Kind.OUTLINED) { change { it.smooth() } },
            makeButton(getString(R.string.draw_clear), kind = Kind.OUTLINED) { change { it.copy(points = DrawnWave.EMPTY.points) } },
        )
        content.text(getString(R.string.wave_shapes), M.attr.textAppearanceTitleMedium, top = 16)
        content.add(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { box ->
            val group = box.chips()
            Questions.bind(
                group,
                com.osscv.bleremote.core.Ask("", "", DrawnWave.SHAPES.map { com.osscv.bleremote.core.AskOption(it.first) }, allowOther = false),
                onPick = { picked -> change { it.copy(points = DrawnWave.SHAPES.first { s -> s.first == picked.label }.second.points) } }, onOther = {},
            )
        })
        content.text(getString(R.string.wave_length), M.attr.textAppearanceTitleMedium, top = 12)
        val lengths = (DrawnWave.LENGTHS + wave.seconds).distinct().sorted()
        content.choice(lengths.map { Durations.short(it) to it }, wave.seconds) { seconds -> change { it.copy(seconds = seconds) } }
        content.text(getString(R.string.wave_repeat), M.attr.textAppearanceTitleMedium, top = 12)
        val repeats = (listOf(1, 3, 5, 10, 0) + repeat).distinct()
        content.choice(repeats.map { (if (it == 0) getString(R.string.wave_until_stop) else getString(R.string.wave_times, it)) to it }, repeat) { repeat = it }
        name = content.field(getString(R.string.wave_name), typed, ProgramSpec.MAX_NAME, top = 16)
        val start = makeButton(getString(R.string.start), R.drawable.ic_play) { togglePlay() }
        play = start
        content.buttons(start, makeButton(getString(R.string.save), R.drawable.ic_check, Kind.TONAL) { save() }, top = 16)
        content.button(getString(R.string.share), R.drawable.ic_share, Kind.TEXT, top = 4) { if (ready()) ShareSheet.shareProgram(this, program()) }
        refreshButtons()
    }

    override fun onPause() {
        typed = name?.text?.toString() ?: typed
        super.onPause()
    }

    private fun change(block: (DrawnWave) -> DrawnWave) {
        undo.addLast(wave)
        if (undo.size > MAX_UNDO) undo.removeFirst()
        changed(block(wave))
    }

    private fun changed(new: DrawnWave) {
        wave = new
        pad?.wave = new
        refreshButtons()
        // While it plays, the new drawing is used from its beginning.
        if (!new.empty && RemoteCommands.update(this, program(), session)) started = SystemClock.elapsedRealtime()
    }

    private fun refreshButtons() {
        undoButton?.isEnabled = undo.isNotEmpty()
        play?.setText(if (playing) R.string.stop else R.string.start)
        play?.setIconResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play)
    }

    private fun program(): ProgramSpec.Custom =
        wave.toProgram((name?.text?.toString() ?: typed).ifBlank { getString(R.string.wave_default_name) }, repeat)

    private fun ready(): Boolean {
        if (!wave.empty) return true
        Toast.makeText(this, R.string.wave_nothing, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun togglePlay() {
        if (playing) {
            RemoteCommands.stop(this)
            return
        }
        if (!ready()) return
        gate.run(needsBluetooth = true) {
            session = RemoteCommands.open(this, program(), Origin.PROGRAM)
            playing = session != 0L
            started = SystemClock.elapsedRealtime()
            refreshButtons()
            tick()
        }
    }

    private fun save() {
        if (!ready()) return
        val spec = program()
        id = ProgramStore(this).save(id, spec).id
        Surfaces.update(this)
        Toast.makeText(this, getString(R.string.wave_saved, spec.name), Toast.LENGTH_SHORT).show()
    }

    override fun onSession(state: SessionState) {
        // Stopped from anywhere, or something else plays now.
        if (playing && !SessionStore.gate.mayContinue(session)) {
            playing = false
            pad?.playhead = null
            refreshButtons()
        }
    }

    private fun tick() {
        val view = pad ?: return
        if (!playing || isDestroyed) return
        view.playhead = ((SystemClock.elapsedRealtime() - started) % (wave.seconds * 1000L)) / (wave.seconds * 1000f)
        view.postDelayed(::tick, 50)
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val STATE_ID = "id"
        private const val STATE_WAVE = "wave"
        private const val MAX_UNDO = 40

        fun intent(context: Context, id: String? = null): Intent = Intent(context, WaveActivity::class.java).putExtra(EXTRA_ID, id)
    }
}
