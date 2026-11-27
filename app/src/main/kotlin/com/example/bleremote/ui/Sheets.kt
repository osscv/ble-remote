package com.example.bleremote.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Pace
import com.example.bleremote.core.Preset
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.Scene
import com.example.bleremote.core.SceneInfo
import com.example.bleremote.core.SceneTuning
import com.example.bleremote.core.Strength
import com.example.bleremote.data.ProgramStore
import com.google.android.material.button.MaterialButtonToggleGroup
import com.example.bleremote.R
import com.example.bleremote.ai.ModelCatalog
import com.example.bleremote.ai.ModelOption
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

    /**
     * A scene's details with quick adjustments (softer/stronger, shorter/longer), then
     * Start or Save as program.
     */
    fun scene(activity: BaseActivity, gate: CommandGate, scene: Scene, onSaved: (Preset) -> Unit) {
        val prefs = Prefs(activity)
        val names = prefs.modeNames
        val view = LayoutInflater.from(activity).inflate(R.layout.sheet_scene, null)
        val dialog = BottomSheetDialog(activity)
        view.findViewById<TextView>(R.id.scene_sheet_title).text = scene.title
        view.findViewById<TextView>(R.id.scene_sheet_category).text = scene.category.label
        view.findViewById<TextView>(R.id.scene_sheet_description).text = scene.description
        view.findViewById<ImageView>(R.id.scene_sheet_icon).setImageResource(MainActivity.iconFor(scene.spec))
        val timeline = view.findViewById<TimelineView>(R.id.scene_sheet_timeline)
        val stats = view.findViewById<TextView>(R.id.scene_sheet_stats)
        val summary = view.findViewById<TextView>(R.id.scene_sheet_summary)
        val strengthGroup = view.findViewById<MaterialButtonToggleGroup>(R.id.strength_group)
        val paceGroup = view.findViewById<MaterialButtonToggleGroup>(R.id.pace_group)
        strengthGroup.check(R.id.strength_original)
        paceGroup.check(R.id.pace_original)

        fun current(): ProgramSpec = SceneTuning.tune(
            scene.spec,
            when (strengthGroup.checkedButtonId) {
                R.id.strength_softer -> Strength.SOFTER
                R.id.strength_stronger -> Strength.STRONGER
                else -> Strength.ORIGINAL
            },
            when (paceGroup.checkedButtonId) {
                R.id.pace_shorter -> Pace.SHORTER
                R.id.pace_longer -> Pace.LONGER
                else -> Pace.ORIGINAL
            },
        )

        fun refresh() {
            val spec = current()
            timeline.setTimeline(spec.timeline())
            stats.text = activity.getString(R.string.scene_stats, SceneInfo.lengthLabel(spec), SceneInfo.strengthLabel(spec))
            summary.text = spec.describe(names)
        }
        strengthGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        paceGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        refresh()

        view.findViewById<MaterialButton>(R.id.scene_sheet_save).setOnClickListener {
            val preset = ProgramStore(activity).save(null, current())
            Toast.makeText(activity, activity.getString(R.string.scene_saved, preset.spec.name), Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            onSaved(preset)
        }
        view.findViewById<MaterialButton>(R.id.scene_sheet_start).setOnClickListener {
            it.confirmTap()
            val spec = current()
            gate.run(needsBluetooth = true) {
                RemoteCommands.start(activity, spec)
                dialog.dismiss()
            }
        }
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    /** Lists downloadable AI models. */
    fun models(context: Context, onPick: (ModelOption) -> Unit) {
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_models, null)
        val list = view.findViewById<android.widget.LinearLayout>(R.id.model_list)
        val dialog = BottomSheetDialog(context)
        for (option in ModelCatalog.all) {
            val row = LayoutInflater.from(context).inflate(R.layout.item_model_option, list, false)
            row.findViewById<TextView>(R.id.model_title).text = option.title
            row.findViewById<TextView>(R.id.model_meta).text = context.getString(
                if (option.needsToken) R.string.ai_model_meta_account else R.string.ai_model_meta_open,
                option.sizeLabel,
            )
            row.findViewById<TextView>(R.id.model_description).text = option.description
            row.setOnClickListener {
                dialog.dismiss()
                onPick(option)
            }
            list.addView(row)
        }
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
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
