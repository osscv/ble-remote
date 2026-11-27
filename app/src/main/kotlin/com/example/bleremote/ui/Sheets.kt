package com.example.bleremote.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.bleremote.ai.Assistant
import com.example.bleremote.ai.LocalAi
import com.example.bleremote.core.GenStyle
import com.example.bleremote.core.SceneGenerator
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Pace
import com.example.bleremote.core.Preset
import com.example.bleremote.core.ProgramLength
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
import com.example.bleremote.core.withName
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
        var lengthMinutes = 0

        fun current(): ProgramSpec {
            val tuned = SceneTuning.tune(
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
            if (lengthMinutes == 0) return tuned
            val seconds = lengthMinutes * 60
            return ProgramLength.fit(tuned, seconds).withName(ProgramLength.nameWith(tuned.name, seconds))
        }

        fun refresh() {
            val spec = current()
            timeline.setTimeline(spec.timeline())
            stats.text = activity.getString(R.string.scene_stats, SceneInfo.lengthLabel(spec), SceneInfo.strengthLabel(spec))
            summary.text = spec.describe(names)
        }
        strengthGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        paceGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        lengthChoice(activity, view.findViewById(R.id.length_chips), 0, allowAsDesigned = true) {
            lengthMinutes = it
            refresh()
        }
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

    /**
     * Creates new scenes: pick a style, a length and how wild it may be. Every change
     * shows a new take at once; Another makes a different one. With an AI model
     * installed (and switched on here), the model writes them instead.
     */
    fun generate(activity: BaseActivity, gate: CommandGate, onSaved: (Preset) -> Unit) {
        val prefs = Prefs(activity)
        val names = prefs.modeNames
        val view = LayoutInflater.from(activity).inflate(R.layout.sheet_generate, null)
        val dialog = BottomSheetDialog(activity)
        val assistant = Assistant(activity.applicationContext)
        val nameText = view.findViewById<TextView>(R.id.gen_name)
        val timeline = view.findViewById<TimelineView>(R.id.gen_timeline)
        val stats = view.findViewById<TextView>(R.id.gen_stats)
        val note = view.findViewById<TextView>(R.id.gen_note)
        val busy = view.findViewById<View>(R.id.gen_busy)
        val another = view.findViewById<MaterialButton>(R.id.gen_another)
        val save = view.findViewById<MaterialButton>(R.id.gen_save)
        val start = view.findViewById<MaterialButton>(R.id.gen_start)
        val useAi = view.findViewById<MaterialSwitch>(R.id.gen_use_ai)
        val slider = view.findViewById<Slider>(R.id.gen_variety)

        var style = GenStyle.entries.firstOrNull { it.name == prefs.generateStyle } ?: GenStyle.MIXED
        var minutes = prefs.generateMinutes
        var seed = Random.nextLong()
        var current: ProgramSpec? = null
        var request = 0
        var pending: Job? = null
        val hasModel = LocalAi.isInstalled(activity)
        useAi.visibility = if (hasModel) View.VISIBLE else View.GONE
        useAi.isChecked = prefs.generateUseAi
        view.findViewById<View>(R.id.gen_ai_tip).visibility = if (hasModel) View.GONE else View.VISIBLE
        slider.value = (Math.round(prefs.generateVariety * 10) / 10f).coerceIn(0f, 1f)

        fun setBusy(on: Boolean) {
            busy.visibility = if (on) View.VISIBLE else View.GONE
            save.isEnabled = !on && current != null
            start.isEnabled = !on && current != null
        }

        fun show(result: Assistant.Result) {
            val spec = result.spec ?: return
            current = spec
            nameText.text = spec.name
            timeline.setTimeline(spec.timeline())
            stats.text = activity.getString(R.string.scene_stats, SceneInfo.lengthLabel(spec), SceneInfo.strengthLabel(spec))
            val engine = when (result.engine) {
                Assistant.Engine.AI -> activity.getString(R.string.generate_by_ai)
                Assistant.Engine.RULES -> activity.getString(R.string.generate_by_phone)
                Assistant.Engine.AI_FELL_BACK -> result.error
                    ?.let { activity.getString(R.string.generate_ai_failed_reason, it) }
                    ?: activity.getString(R.string.generate_ai_failed)
            }
            note.text = if (spec is ProgramSpec.Custom) {
                activity.getString(R.string.generate_note, SceneInfo.shape(spec, names), engine)
            } else {
                engine
            }
            save.setText(R.string.scene_save_program)
            setBusy(false)
        }

        /** Builds a scene from the current choices; the AI runs in the background after a short pause. */
        fun create(newSeed: Boolean, delayMs: Long = 0) {
            if (newSeed) seed = Random.nextLong()
            val id = ++request
            val variety = slider.value
            pending?.cancel()
            if (!(hasModel && useAi.isChecked)) {
                show(Assistant.Result(SceneGenerator.generate(style, minutes, variety, seed), Assistant.Engine.RULES))
                return
            }
            setBusy(true)
            val chosenStyle = style
            val chosenMinutes = minutes
            val chosenSeed = seed
            pending = activity.lifecycleScope.launch {
                delay(delayMs)
                val result = withContext(Dispatchers.Default) {
                    assistant.scene(chosenStyle, chosenMinutes, variety, chosenSeed, useAi = true, names = names)
                }
                if (id == request && dialog.isShowing) show(result)
            }
        }

        val styleGroup = view.findViewById<ChipGroup>(R.id.gen_style_chips)
        for (option in GenStyle.entries) {
            val chip = LayoutInflater.from(activity).inflate(R.layout.item_choice_chip, styleGroup, false) as Chip
            chip.id = View.generateViewId()
            chip.text = option.label
            styleGroup.addView(chip)
            if (option == style) styleGroup.check(chip.id)
            chip.setOnClickListener {
                if (style != option) {
                    style = option
                    prefs.generateStyle = option.name
                    create(newSeed = false, delayMs = AI_DEBOUNCE_MS)
                }
            }
        }
        lengthChoice(activity, view.findViewById(R.id.gen_length_chips), minutes, allowAsDesigned = false) {
            minutes = it
            prefs.generateMinutes = it
            create(newSeed = false, delayMs = AI_DEBOUNCE_MS)
        }
        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                prefs.generateVariety = value
                create(newSeed = false, delayMs = AI_DEBOUNCE_MS)
            }
        }
        useAi.setOnCheckedChangeListener { _, checked ->
            prefs.generateUseAi = checked
            create(newSeed = true)
        }
        another.setOnClickListener {
            it.confirmTap()
            create(newSeed = true)
        }
        save.setOnClickListener {
            val spec = current ?: return@setOnClickListener
            val preset = ProgramStore(activity).save(null, spec)
            Toast.makeText(activity, activity.getString(R.string.scene_saved, preset.spec.name), Toast.LENGTH_SHORT).show()
            save.isEnabled = false
            save.setText(R.string.saved)
            onSaved(preset)
        }
        start.setOnClickListener {
            val spec = current ?: return@setOnClickListener
            it.confirmTap()
            gate.run(needsBluetooth = true) {
                RemoteCommands.start(activity, spec)
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            request++
            pending?.cancel()
            // A generation may still be running; release the model once it is done.
            Thread { assistant.close() }.start()
        }
        create(newSeed = false)
        dialog.setContentView(view)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private const val AI_DEBOUNCE_MS = 700L

    /**
     * "How long" chips in minutes: As designed (0, when [allowAsDesigned]), common lengths,
     * and Custom… for any length up to 24 hours.
     */
    fun lengthChoice(
        context: Context,
        group: ChipGroup,
        initialMinutes: Int,
        allowAsDesigned: Boolean,
        onChange: (Int) -> Unit,
    ): ChipChoice = ChipChoice(
        group,
        presets = (if (allowAsDesigned) listOf(context.getString(R.string.length_as_designed) to 0) else emptyList()) +
            ProgramLength.CHOICES_MINUTES.map { context.getString(R.string.n_min, it) to it },
        initial = initialMinutes,
        format = { Durations.short(it * 60) },
        pickCustom = { current, done ->
            Dialogs.number(
                context,
                context.getString(R.string.length_play_for),
                current.takeIf { it > 0 } ?: 25,
                1..RunPlan.MAX_MINUTES,
                context.getString(R.string.minutes_suffix),
                done,
            )
        },
        onChange = onChange,
    )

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
