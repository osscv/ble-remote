package com.osscv.bleremote.ui

import android.content.Context
import android.view.View
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.Tuned

/** Softer, pause (or go on) and stronger, on the player and in its large view. */
class PlayerControls(private val context: Context, private val row: View, private val softer: RoundButton, private val pause: RoundButton, private val stronger: RoundButton) {

    private var tuned: Tuned? = null

    val shown: Boolean get() = row.visibility == View.VISIBLE

    init {
        softer.show(R.drawable.ic_remove, context.getString(R.string.tune_softer))
        stronger.show(R.drawable.ic_add, context.getString(R.string.tune_stronger))
        softer.setOnClickListener { press(it, Tune.SOFTER) }
        stronger.setOnClickListener { press(it, Tune.STRONGER) }
        pause.setOnClickListener { press(it, if (tuned?.paused == true) Tune.RESUME else Tune.PAUSE) }
        row.visibility = View.GONE
        label(paused = false)
    }

    private fun press(view: View, what: Tune) {
        view.confirmTap()
        RemoteCommands.tune(context, what)
    }

    /** Null hides them: something else steers what plays, or nothing does. */
    fun render(new: Tuned?) {
        if (new == tuned && (new != null) == shown) return
        if (new != null && new.paused != tuned?.paused) label(new.paused)
        tuned = new
        row.visibility = if (new == null) View.GONE else View.VISIBLE
        if (new == null) return
        softer.isEnabled = new.canSoften
        stronger.isEnabled = new.canStrengthen
    }

    private fun label(paused: Boolean) =
        if (paused) pause.show(R.drawable.ic_play, context.getString(R.string.tune_resume)) else pause.show(R.drawable.ic_pause, context.getString(R.string.tune_pause))

    fun colours(ink: Int, ground: Int) {
        softer.colours(ink, ground, strong = false)
        stronger.colours(ink, ground, strong = false)
        pause.colours(ink, ground, strong = true)
    }
}
