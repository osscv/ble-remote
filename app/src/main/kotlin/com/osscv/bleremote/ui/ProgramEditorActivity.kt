package com.osscv.bleremote.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.RampEnding
import com.osscv.bleremote.core.RunPlan
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.Timeline
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.schedule.Scheduler
import com.osscv.bleremote.surfaces.Surfaces
import com.osscv.bleremote.ui.Dialogs.setTextOrHide
import kotlin.math.abs

/**
 * Creates or edits a saved program. Everything except the name is picked with chips,
 * sliders and buttons, and a timeline shows the result as you go.
 */
class ProgramEditorActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var store: ProgramStore
    private var presetId: String? = null
    private lateinit var type: String

    private lateinit var nameInput: TextInputEditText
    private lateinit var timeline: TimelineView
    private lateinit var summaryText: TextView
    private lateinit var errorText: TextView
    private lateinit var saveButton: MaterialButton
    private lateinit var startButton: MaterialButton

    // Sequence
    private val steps = mutableListOf<SeqStep>()
    private lateinit var stepsContainer: LinearLayout
    private lateinit var repeatChoice: ChipChoice

    // Ramp
    private lateinit var rampRange: RangeSlider
    private lateinit var rampRangeLabel: TextView
    private lateinit var rampDirection: Segments
    private lateinit var rampStepChoice: ChipChoice
    private lateinit var rampEnding: Segments

    // Random
    private lateinit var modeChips: ChipGroup
    private lateinit var intervalSlider: RangeSlider
    private lateinit var intervalLabel: TextView
    private lateinit var totalChoice: ChipChoice

    /** Total length in seconds, or 0 to play the program as designed. */
    private var lengthSeconds = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_program_editor)
        store = ProgramStore(this)

        presetId = intent.getStringExtra(EXTRA_PRESET_ID)
        val saved = presetId?.let { store.get(it) }?.spec
        if (saved == null) presetId = null
        // A program with a length is edited as the program itself plus the length.
        lengthSeconds = (saved as? ProgramSpec.Limited)?.seconds ?: 0
        val existing = saved?.let(ProgramLength::unwrap)
        type = when (existing) {
            is ProgramSpec.Custom -> TYPE_CUSTOM
            is ProgramSpec.Ramp -> TYPE_RAMP
            is ProgramSpec.RandomMix -> TYPE_RANDOM
            else -> intent.getStringExtra(EXTRA_TYPE) ?: TYPE_CUSTOM
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.title = getString(
            when (type) {
                TYPE_RAMP -> if (existing == null) R.string.new_ramp else R.string.edit_ramp
                TYPE_RANDOM -> if (existing == null) R.string.new_random else R.string.edit_random
                else -> if (existing == null) R.string.new_sequence else R.string.edit_sequence
            },
        )
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.menu.findItem(R.id.action_delete).isVisible = presetId != null
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_delete) confirmDelete()
            true
        }

        nameInput = findViewById(R.id.name_input)
        timeline = findViewById(R.id.timeline)
        summaryText = findViewById(R.id.summary_text)
        errorText = findViewById(R.id.editor_error_text)
        saveButton = findViewById(R.id.save_button)
        startButton = findViewById(R.id.start_button)
        findViewById<View>(R.id.custom_section).visibility = if (type == TYPE_CUSTOM) View.VISIBLE else View.GONE
        findViewById<View>(R.id.ramp_section).visibility = if (type == TYPE_RAMP) View.VISIBLE else View.GONE
        findViewById<View>(R.id.random_section).visibility = if (type == TYPE_RANDOM) View.VISIBLE else View.GONE
        // Random programs have their own total length.
        findViewById<View>(R.id.length_section).visibility = if (type == TYPE_RANDOM) View.GONE else View.VISIBLE
        Sheets.lengthChoice(this, findViewById(R.id.editor_length_chips), (lengthSeconds + 59) / 60, allowAsDesigned = true) {
            lengthSeconds = it * 60
            refresh()
        }

        nameInput.setText(existing?.name ?: getString(defaultNameRes(), store.all().size + 1))

        when (type) {
            TYPE_CUSTOM -> setUpSequence(existing as? ProgramSpec.Custom)
            TYPE_RAMP -> setUpRamp(existing as? ProgramSpec.Ramp)
            TYPE_RANDOM -> setUpRandom(existing as? ProgramSpec.RandomMix)
        }
        nameInput.doAfterTextChanged { refresh() }

        saveButton.setOnClickListener {
            if (save() != null) {
                Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        startButton.setOnClickListener {
            val spec = save() ?: return@setOnClickListener
            it.confirmTap()
            gate.run(needsBluetooth = true) {
                RemoteCommands.start(this, spec, Origin.PROGRAM)
                finish()
            }
        }
        refresh()
    }

    private fun defaultNameRes() = when (type) {
        TYPE_RAMP -> R.string.default_ramp_name
        TYPE_RANDOM -> R.string.default_random_name
        else -> R.string.default_sequence_name
    }

    // --- Sequence ---

    private fun setUpSequence(spec: ProgramSpec.Custom?) {
        stepsContainer = findViewById(R.id.steps_container)
        steps += spec?.steps ?: listOf(SeqStep(1, 120), SeqStep(3, 60), SeqStep(6, 30))
        repeatChoice = ChipChoice(
            findViewById(R.id.repeat_chips),
            presets = listOf(
                getString(R.string.play_once) to 1,
                getString(R.string.play_times, 2) to 2,
                getString(R.string.play_times, 3) to 3,
                getString(R.string.play_times, 5) to 5,
                getString(R.string.play_loop) to 0,
            ),
            initial = spec?.repeat ?: 1,
            format = { getString(R.string.play_times, it) },
            pickCustom = { current, done ->
                Dialogs.number(
                    this,
                    getString(R.string.play_how_often),
                    current.coerceAtLeast(2),
                    1..ProgramSpec.MAX_REPEAT,
                    getString(R.string.times_suffix),
                    done,
                )
            },
        ) { refresh() }
        findViewById<MaterialButton>(R.id.add_step).setOnClickListener {
            if (steps.size >= ProgramSpec.MAX_STEPS) return@setOnClickListener
            val last = steps.lastOrNull()
            steps += SeqStep(last?.mode?.takeIf { it > 0 } ?: 1, last?.seconds ?: 60)
            renderSteps()
            refresh()
        }
        renderSteps()
    }

    private fun renderSteps() {
        stepsContainer.removeAllViews()
        val names = prefs.modeNames
        val inflater = LayoutInflater.from(this)
        steps.forEachIndexed { index, step ->
            val row = inflater.inflate(R.layout.item_step, stepsContainer, false)
            row.findViewById<TextView>(R.id.step_number).text = (index + 1).toString()

            row.findViewById<MaterialButton>(R.id.step_mode).apply {
                text = if (step.isPause) getString(R.string.pause_step) else names.mode(step.mode)
                setIconResource(if (step.isPause) R.drawable.ic_pause else R.drawable.ic_stat_remote)
                setOnClickListener {
                    Dialogs.mode(this@ProgramEditorActivity, names, step.mode, allowPause = true) { mode ->
                        steps[index] = steps[index].copy(mode = mode)
                        renderSteps()
                        refresh()
                    }
                }
            }
            row.findViewById<MaterialButton>(R.id.step_duration).apply {
                text = Dialogs.clock(step.seconds)
                contentDescription = getString(R.string.step_length_description, Durations.short(step.seconds))
                setOnClickListener {
                    Dialogs.duration(this@ProgramEditorActivity, getString(R.string.step_length), step.seconds, 180) {
                        steps[index] = steps[index].copy(seconds = it)
                        renderSteps()
                        refresh()
                    }
                }
            }
            row.findViewById<MaterialButton>(R.id.step_more).setOnClickListener { anchor ->
                PopupMenu(this, anchor).apply {
                    menuInflater.inflate(R.menu.step, menu)
                    menu.findItem(R.id.step_move_up).isEnabled = index > 0
                    menu.findItem(R.id.step_move_down).isEnabled = index < steps.size - 1
                    menu.findItem(R.id.step_duplicate).isEnabled = steps.size < ProgramSpec.MAX_STEPS
                    menu.findItem(R.id.step_delete).isEnabled = steps.size > 1
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            R.id.step_move_up -> steps.add(index - 1, steps.removeAt(index))
                            R.id.step_move_down -> steps.add(index + 1, steps.removeAt(index))
                            R.id.step_duplicate -> steps.add(index + 1, steps[index])
                            R.id.step_delete -> steps.removeAt(index)
                        }
                        renderSteps()
                        refresh()
                        true
                    }
                    show()
                }
            }
            stepsContainer.addView(row)
        }
    }

    // --- Ramp ---

    private fun setUpRamp(spec: ProgramSpec.Ramp?) {
        rampRange = findViewById(R.id.ramp_range)
        rampRangeLabel = findViewById(R.id.ramp_range_label)
        rampDirection = findViewById(R.id.ramp_direction)
        rampEnding = findViewById(R.id.ramp_ending)
        rampRange.setLabelFormatter { prefs.modeNames.mode(it.toInt()) }

        val from = spec?.fromMode ?: 1
        val to = spec?.toMode ?: Command.MODE_COUNT
        rampRange.values = listOf(minOf(from, to).toFloat(), maxOf(from, to).toFloat())
        rampStepChoice = ChipChoice(
            findViewById(R.id.ramp_step_chips),
            presets = listOf(5, 10, 15, 30, 60, 120, 300).map { Durations.short(it) to it },
            initial = spec?.stepSeconds ?: 30,
            format = { Durations.short(it) },
            pickCustom = { current, done ->
                Dialogs.duration(this, getString(R.string.time_per_step), current, 60, done)
            },
        ) { refresh() }

        rampRange.addOnChangeListener { _, _, _ -> refresh() }
        rampDirection.show(
            listOf(getString(R.string.dir_up), getString(R.string.dir_down), getString(R.string.dir_up_down)),
            when {
                spec?.andBack == true -> UP_DOWN
                from > to -> DOWN
                else -> UP
            },
        ) { refresh() }
        rampEnding.show(
            ENDINGS.map {
                getString(
                    when (it) {
                        RampEnding.STOP -> R.string.end_stop
                        RampEnding.HOLD -> R.string.end_hold
                        RampEnding.REPEAT -> R.string.end_repeat
                    },
                )
            },
            ENDINGS.indexOf(spec?.ending ?: RampEnding.STOP),
        ) { refresh() }
    }

    // --- Random ---

    private fun setUpRandom(spec: ProgramSpec.RandomMix?) {
        val names = prefs.modeNames
        modeChips = findViewById(R.id.mode_chips)
        val selected = spec?.modes?.toSet() ?: (1..Command.MODE_COUNT).toSet()
        val inflater = LayoutInflater.from(this)
        for (n in 1..Command.MODE_COUNT) {
            val chip = inflater.inflate(R.layout.item_mode_chip, modeChips, false) as Chip
            chip.id = View.generateViewId()
            chip.tag = n
            chip.text = names.mode(n)
            chip.isChecked = n in selected
            chip.setOnCheckedChangeListener { _, _ -> refresh() }
            modeChips.addView(chip)
        }
        findViewById<MaterialButton>(R.id.random_all).setOnClickListener {
            val all = chips().all { it.isChecked }
            chips().forEach { it.isChecked = !all }
        }

        intervalSlider = findViewById(R.id.random_interval)
        intervalLabel = findViewById(R.id.random_interval_label)
        intervalSlider.valueFrom = 0f
        intervalSlider.valueTo = (INTERVALS.size - 1).toFloat()
        intervalSlider.stepSize = 1f
        intervalSlider.setLabelFormatter { Durations.short(INTERVALS[it.toInt()]) }
        intervalSlider.values = listOf(
            nearestInterval(spec?.minSeconds ?: 10).toFloat(),
            nearestInterval(spec?.maxSeconds ?: 60).toFloat(),
        )
        intervalSlider.addOnChangeListener { _, _, _ -> refresh() }

        totalChoice = ChipChoice(
            findViewById(R.id.random_total_chips),
            presets = listOf(getString(R.string.until_stop) to 0) +
                listOf(5, 10, 15, 30, 60).map { getString(R.string.n_min, it) to it },
            initial = spec?.totalMinutes ?: 0,
            format = { Durations.short(it * 60) },
            pickCustom = { current, done ->
                Dialogs.number(
                    this,
                    getString(R.string.total_length),
                    current.takeIf { it > 0 } ?: 20,
                    1..RunPlan.MAX_MINUTES,
                    getString(R.string.minutes_suffix),
                    done,
                )
            },
        ) { refresh() }
    }

    private fun chips(): List<Chip> = (0 until modeChips.childCount).map { modeChips.getChildAt(it) as Chip }

    private fun nearestInterval(seconds: Int): Int = INTERVALS.indices.minBy { abs(INTERVALS[it] - seconds) }

    // --- Building and saving ---

    private fun buildSpec(name: String = nameInput.text?.toString()?.trim().orEmpty()): ProgramSpec {
        val program = buildProgram(name)
        return if (lengthSeconds > 0 && type != TYPE_RANDOM) ProgramSpec.Limited(program, lengthSeconds, name) else program
    }

    private fun buildProgram(name: String): ProgramSpec = when (type) {
        TYPE_RAMP -> {
            val low = rampRange.values[0].toInt()
            val high = rampRange.values[1].toInt()
            val direction = rampDirection.selected
            ProgramSpec.Ramp(
                name = name,
                fromMode = if (direction == DOWN) high else low,
                toMode = if (direction == DOWN) low else high,
                stepSeconds = rampStepChoice.value,
                andBack = direction == UP_DOWN,
                ending = ENDINGS[rampEnding.selected],
            )
        }
        TYPE_RANDOM -> ProgramSpec.RandomMix(
            name = name,
            modes = chips().filter { it.isChecked }.map { it.tag as Int },
            minSeconds = INTERVALS[intervalSlider.values[0].toInt()],
            maxSeconds = INTERVALS[intervalSlider.values[1].toInt()],
            totalMinutes = totalChoice.value,
        )
        else -> ProgramSpec.Custom(name, steps.toList(), repeatChoice.value)
    }

    private fun refresh() {
        if (type == TYPE_RAMP) {
            val names = prefs.modeNames
            rampRangeLabel.text = getString(
                R.string.ramp_range_label,
                names.mode(rampRange.values[0].toInt()),
                names.mode(rampRange.values[1].toInt()),
            )
        }
        if (type == TYPE_RANDOM) {
            val min = INTERVALS[intervalSlider.values[0].toInt()]
            val max = INTERVALS[intervalSlider.values[1].toInt()]
            intervalLabel.text = if (min == max) {
                getString(R.string.random_every, Durations.short(min))
            } else {
                getString(R.string.random_every_range, Durations.short(min), Durations.short(max))
            }
        }

        val spec = buildSpec()
        val problem = spec.validate()
        // Preview the shape even while the name is still missing.
        val previewable = buildSpec(name = "preview").takeIf { it.validate() == null }
        timeline.setTimeline(previewable?.timeline())
        summaryText.setTextOrHide(previewable?.let { describe(it) })
        errorText.setTextOrHide(problem)
        saveButton.isEnabled = problem == null
        startButton.isEnabled = problem == null
    }

    private fun describe(spec: ProgramSpec): String {
        if (spec is ProgramSpec.Limited) {
            return listOf(Durations.short(spec.seconds), getString(R.string.preview_then_stops)).joinToString(" · ")
        }
        val t = spec.timeline()
        val length = when {
            t.example -> getString(R.string.preview_random)
            else -> Durations.short(t.totalSeconds)
        }
        val ending = when (t.ending) {
            Timeline.Ending.STOPS -> getString(R.string.preview_then_stops)
            Timeline.Ending.LOOPS -> getString(R.string.preview_then_repeats)
            Timeline.Ending.HOLDS -> getString(R.string.preview_then_holds)
        }
        val times = (spec as? ProgramSpec.Custom)?.repeat?.takeIf { it > 1 }?.let { getString(R.string.preview_times, it) }
        return listOfNotNull(length, times, ending).joinToString(" · ")
    }

    /** Validates and saves; returns the saved program or null if invalid. */
    private fun save(): ProgramSpec? {
        val spec = buildSpec()
        if (spec.validate() != null) {
            refresh()
            return null
        }
        presetId = store.save(presetId, spec).id
        Surfaces.update(this)
        return spec
    }

    private fun confirmDelete() {
        val id = presetId ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_program_title)
            .setMessage(R.string.delete_program_message)
            .setPositiveButton(R.string.delete) { _, _ ->
                store.delete(id)
                val target = StartTarget.Program(id)
                if (prefs.favourite == target) prefs.favourite = StartTarget.DEFAULT
                if (target in prefs.favourites) prefs.favourites -= target
                if (prefs.autoTarget == target) prefs.autoTarget = StartTarget.DEFAULT
                // Its alarms stay, switched off, so nothing unexpected plays.
                Scheduler.all(this).filter { it.target == target.encode() }
                    .forEach { Scheduler.put(this, it.copy(enabled = false, target = StartTarget.DEFAULT.encode())) }
                Surfaces.update(this)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        private const val UP = 0
        private const val DOWN = 1
        private const val UP_DOWN = 2
        private val ENDINGS = listOf(RampEnding.STOP, RampEnding.HOLD, RampEnding.REPEAT)
        const val EXTRA_TYPE = "type"
        const val EXTRA_PRESET_ID = "preset_id"
        const val TYPE_CUSTOM = "custom"
        const val TYPE_RAMP = "ramp"
        const val TYPE_RANDOM = "random"

        /** Slider stops for random intervals, in seconds. */
        private val INTERVALS = listOf(3, 5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300, 600)
    }
}
