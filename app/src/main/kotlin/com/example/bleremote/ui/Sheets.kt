package com.example.bleremote.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import com.example.bleremote.R
import com.example.bleremote.core.Durations
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.Prefs
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup

/** Bottom sheets used on the main screen. */
object Sheets {

    const val TYPE_DESCRIBE = "describe"

    /** Timer for the mode buttons, chosen with chips. [onDone] runs after a change is saved. */
    fun timer(context: Context, onDone: () -> Unit) {
        val prefs = Prefs(context)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_timer, null)
        val summary = view.findViewById<TextView>(R.id.timer_summary)
        val thenLabel = view.findViewById<View>(R.id.then_label)
        var run = prefs.runMinutes
        var pause = prefs.pauseMinutes

        lateinit var thenChoice: ChipChoice
        fun refresh() {
            summary.text = StatusFormatter.planSummary(RunPlan(run, pause))
            val timed = run > 0
            thenChoice.isEnabled = timed
            thenLabel.alpha = if (timed) 1f else 0.4f
        }

        ChipChoice(
            view.findViewById<ChipGroup>(R.id.run_chips),
            presets = listOf(context.getString(R.string.no_limit) to 0) +
                listOf(5, 10, 15, 30, 60).map { context.getString(R.string.n_min, it) to it },
            initial = run,
            format = { Durations.short(it * 60) },
            pickCustom = { current, done ->
                Dialogs.number(
                    context,
                    context.getString(R.string.run_for),
                    current.takeIf { it > 0 } ?: 25,
                    1..RunPlan.MAX_MINUTES,
                    context.getString(R.string.minutes_suffix),
                    done,
                )
            },
        ) {
            run = it
            refresh()
        }
        thenChoice = ChipChoice(
            view.findViewById(R.id.then_chips),
            presets = listOf(context.getString(R.string.then_stop) to 0) +
                listOf(1, 5, 10, 15).map { context.getString(R.string.pause_n_min, it) to it },
            initial = pause,
            format = { context.getString(R.string.pause_custom, Durations.short(it * 60)) },
            pickCustom = { current, done ->
                Dialogs.number(
                    context,
                    context.getString(R.string.pause_for),
                    current.takeIf { it > 0 } ?: 20,
                    1..RunPlan.MAX_MINUTES,
                    context.getString(R.string.minutes_suffix),
                    done,
                )
            },
        ) {
            pause = it
            refresh()
        }
        refresh()

        val dialog = BottomSheetDialog(context)
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        view.findViewById<MaterialButton>(R.id.timer_done).setOnClickListener {
            val changed = run != prefs.runMinutes || pause != prefs.pauseMinutes
            prefs.runMinutes = run
            prefs.pauseMinutes = pause
            dialog.dismiss()
            if (changed) onDone()
        }
        dialog.show()
    }

    /** Lets the user pick which kind of program to create. */
    fun newProgram(context: Context, onPick: (String) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_new_program, null)
        val dialog = BottomSheetDialog(context)
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        mapOf(
            R.id.new_sequence to ProgramEditorActivity.TYPE_CUSTOM,
            R.id.new_ramp to ProgramEditorActivity.TYPE_RAMP,
            R.id.new_random to ProgramEditorActivity.TYPE_RANDOM,
            R.id.new_describe to TYPE_DESCRIBE,
        ).forEach { (id, type) ->
            view.findViewById<View>(id).setOnClickListener {
                dialog.dismiss()
                onPick(type)
            }
        }
        dialog.show()
    }
}
