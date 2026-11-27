package com.example.bleremote.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Command
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.RampEnding
import com.example.bleremote.core.SeqStep
import com.example.bleremote.core.StartTarget
import com.example.bleremote.data.ProgramStore
import com.example.bleremote.schedule.Scheduler
import com.example.bleremote.surfaces.Surfaces
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Creates or edits a saved program: custom chain, ramp or random mix. */
class ProgramEditorActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var store: ProgramStore
    private var presetId: String? = null
    private lateinit var type: String

    private lateinit var nameInput: TextInputEditText
    private lateinit var summaryText: TextView
    private lateinit var errorText: TextView

    // Custom
    private val steps = mutableListOf<SeqStep>()
    private lateinit var stepsContainer: LinearLayout
    private lateinit var repeatInput: TextInputEditText

    // Ramp
    private lateinit var fromDropdown: Dropdown
    private lateinit var toDropdown: Dropdown
    private lateinit var endingDropdown: Dropdown
    private lateinit var stepSecondsInput: TextInputEditText
    private lateinit var andBackSwitch: MaterialSwitch

    // Random
    private lateinit var modeChips: ChipGroup
    private lateinit var minInput: TextInputEditText
    private lateinit var maxInput: TextInputEditText
    private lateinit var totalInput: TextInputEditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_program_editor)
        store = ProgramStore(this)

        presetId = intent.getStringExtra(EXTRA_PRESET_ID)
        val existing = presetId?.let { store.get(it) }?.spec
        type = when (existing) {
            is ProgramSpec.Custom -> TYPE_CUSTOM
            is ProgramSpec.Ramp -> TYPE_RAMP
            is ProgramSpec.RandomMix -> TYPE_RANDOM
            else -> intent.getStringExtra(EXTRA_TYPE) ?: TYPE_CUSTOM
        }
        if (existing == null) presetId = null

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setTitle(
            when (type) {
                TYPE_RAMP -> R.string.kind_ramp
                TYPE_RANDOM -> R.string.kind_random
                else -> R.string.kind_custom
            },
        )
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.menu.findItem(R.id.action_delete).isVisible = presetId != null
        toolbar.setOnMenuItemClickListener {
            if (it.itemId == R.id.action_delete) confirmDelete()
            true
        }

        nameInput = findViewById(R.id.name_input)
        summaryText = findViewById(R.id.summary_text)
        errorText = findViewById(R.id.editor_error_text)
        findViewById<View>(R.id.custom_section).visibility = if (type == TYPE_CUSTOM) View.VISIBLE else View.GONE
        findViewById<View>(R.id.ramp_section).visibility = if (type == TYPE_RAMP) View.VISIBLE else View.GONE
        findViewById<View>(R.id.random_section).visibility = if (type == TYPE_RANDOM) View.VISIBLE else View.GONE

        val count = store.all().size + 1
        nameInput.setText(existing?.name ?: getString(defaultNameRes(), count))
        nameInput.doAfterTextChanged { updateSummary() }

        when (type) {
            TYPE_CUSTOM -> setUpCustom(existing as? ProgramSpec.Custom)
            TYPE_RAMP -> setUpRamp(existing as? ProgramSpec.Ramp)
            TYPE_RANDOM -> setUpRandom(existing as? ProgramSpec.RandomMix)
        }

        findViewById<MaterialButton>(R.id.save_button).setOnClickListener {
            if (save() != null) {
                Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        findViewById<MaterialButton>(R.id.start_button).setOnClickListener {
            val spec = save() ?: return@setOnClickListener
            gate.run(needsBluetooth = true) {
                RemoteCommands.start(this, spec)
                finish()
            }
        }
        updateSummary()
    }

    private fun defaultNameRes() = when (type) {
        TYPE_RAMP -> R.string.default_ramp_name
        TYPE_RANDOM -> R.string.default_random_name
        else -> R.string.default_custom_name
    }

    // --- Custom ---

    private fun setUpCustom(spec: ProgramSpec.Custom?) {
        stepsContainer = findViewById(R.id.steps_container)
        repeatInput = findViewById(R.id.repeat_input)
        steps += spec?.steps ?: listOf(SeqStep(1, 120), SeqStep(3, 60), SeqStep(6, 30))
        repeatInput.setText((spec?.repeat ?: 1).toString())
        repeatInput.doAfterTextChanged { updateSummary() }
        findViewById<MaterialButton>(R.id.add_step).setOnClickListener {
            if (steps.size >= ProgramSpec.MAX_STEPS) return@setOnClickListener
            steps += SeqStep(steps.lastOrNull()?.mode?.takeIf { it > 0 } ?: 1, 60)
            renderSteps()
            updateSummary()
        }
        renderSteps()
    }

    private fun renderSteps() {
        stepsContainer.removeAllViews()
        val names = prefs.modeNames
        val choices = (1..Command.MODE_COUNT).map { names.mode(it) } + getString(R.string.pause)
        steps.forEachIndexed { index, step ->
            val row = layoutInflater.inflate(R.layout.item_step, stepsContainer, false)
            row.findViewById<TextView>(R.id.step_title).text = getString(R.string.step_title, index + 1)

            val modeIndex = if (step.isPause) Command.MODE_COUNT else step.mode - 1
            Dropdown(row.findViewById(R.id.step_mode), choices, modeIndex) { selected ->
                val mode = if (selected == Command.MODE_COUNT) 0 else selected + 1
                steps[index] = steps[index].copy(mode = mode)
                updateSummary()
            }

            val minLayout = row.findViewById<TextInputLayout>(R.id.step_min_layout)
            val secLayout = row.findViewById<TextInputLayout>(R.id.step_sec_layout)
            val minInput = row.findViewById<TextInputEditText>(R.id.step_min)
            val secInput = row.findViewById<TextInputEditText>(R.id.step_sec)
            minInput.setText((step.seconds / 60).toString())
            secInput.setText((step.seconds % 60).toString())
            val onTime = {
                val m = minInput.text?.toString()?.trim()?.ifEmpty { "0" }?.toIntOrNull()
                val s = secInput.text?.toString()?.trim()?.ifEmpty { "0" }?.toIntOrNull()
                minLayout.error = if (m == null) " " else null
                secLayout.error = if (s == null || s > 59) " " else null
                val total = if (m != null && s != null && s <= 59) m * 60 + s else 0
                steps[index] = steps[index].copy(seconds = total)
                updateSummary()
            }
            minInput.doAfterTextChanged { onTime() }
            secInput.doAfterTextChanged { onTime() }

            row.findViewById<MaterialButton>(R.id.step_up).apply {
                isEnabled = index > 0
                setOnClickListener { move(index, index - 1) }
            }
            row.findViewById<MaterialButton>(R.id.step_down).apply {
                isEnabled = index < steps.size - 1
                setOnClickListener { move(index, index + 1) }
            }
            row.findViewById<MaterialButton>(R.id.step_remove).apply {
                isEnabled = steps.size > 1
                setOnClickListener {
                    steps.removeAt(index)
                    renderSteps()
                    updateSummary()
                }
            }
            stepsContainer.addView(row)
        }
    }

    private fun move(from: Int, to: Int) {
        if (to !in steps.indices) return
        val step = steps.removeAt(from)
        steps.add(to, step)
        renderSteps()
        updateSummary()
    }

    // --- Ramp ---

    private fun setUpRamp(spec: ProgramSpec.Ramp?) {
        val names = prefs.modeNames
        val modes = (1..Command.MODE_COUNT).map { names.mode(it) }
        fromDropdown = Dropdown(findViewById(R.id.from_input), modes, (spec?.fromMode ?: 1) - 1) { updateSummary() }
        toDropdown = Dropdown(findViewById(R.id.to_input), modes, (spec?.toMode ?: Command.MODE_COUNT) - 1) {
            updateSummary()
        }
        val endings = listOf(getString(R.string.ending_stop), getString(R.string.ending_hold), getString(R.string.ending_repeat))
        endingDropdown = Dropdown(
            findViewById<MaterialAutoCompleteTextView>(R.id.ending_input),
            endings,
            (spec?.ending ?: RampEnding.STOP).ordinal,
        ) { updateSummary() }
        stepSecondsInput = findViewById(R.id.step_seconds_input)
        stepSecondsInput.setText((spec?.stepSeconds ?: 30).toString())
        stepSecondsInput.doAfterTextChanged { updateSummary() }
        andBackSwitch = findViewById(R.id.and_back_switch)
        andBackSwitch.isChecked = spec?.andBack ?: false
        andBackSwitch.setOnCheckedChangeListener { _, _ -> updateSummary() }
    }

    // --- Random ---

    private fun setUpRandom(spec: ProgramSpec.RandomMix?) {
        val names = prefs.modeNames
        modeChips = findViewById(R.id.mode_chips)
        val selected = spec?.modes?.toSet() ?: (1..Command.MODE_COUNT).toSet()
        for (n in 1..Command.MODE_COUNT) {
            val chip = layoutInflater.inflate(R.layout.item_mode_chip, modeChips, false) as Chip
            chip.id = View.generateViewId()
            chip.tag = n
            chip.text = names.mode(n)
            chip.isChecked = n in selected
            chip.setOnCheckedChangeListener { _, _ -> updateSummary() }
            modeChips.addView(chip)
        }
        minInput = findViewById(R.id.min_input)
        maxInput = findViewById(R.id.max_input)
        totalInput = findViewById(R.id.total_input)
        minInput.setText((spec?.minSeconds ?: 10).toString())
        maxInput.setText((spec?.maxSeconds ?: 60).toString())
        totalInput.setText((spec?.totalMinutes ?: 0).toString())
        listOf(minInput, maxInput, totalInput).forEach { it.doAfterTextChanged { updateSummary() } }
    }

    // --- Building and saving ---

    private fun number(input: TextInputEditText, blank: Int): Int =
        input.text?.toString()?.trim()?.let { if (it.isEmpty()) blank else it.toIntOrNull() } ?: -1

    private fun buildSpec(): ProgramSpec {
        val name = nameInput.text?.toString()?.trim().orEmpty()
        return when (type) {
            TYPE_RAMP -> ProgramSpec.Ramp(
                name = name,
                fromMode = fromDropdown.selected + 1,
                toMode = toDropdown.selected + 1,
                stepSeconds = number(stepSecondsInput, blank = -1),
                andBack = andBackSwitch.isChecked,
                ending = RampEnding.entries[endingDropdown.selected],
            )
            TYPE_RANDOM -> ProgramSpec.RandomMix(
                name = name,
                modes = (0 until modeChips.childCount)
                    .map { modeChips.getChildAt(it) as Chip }
                    .filter { it.isChecked }
                    .map { it.tag as Int },
                minSeconds = number(minInput, blank = -1),
                maxSeconds = number(maxInput, blank = -1),
                totalMinutes = number(totalInput, blank = 0),
            )
            else -> ProgramSpec.Custom(name, steps.toList(), number(repeatInput, blank = 1))
        }
    }

    private fun updateSummary() {
        val spec = buildSpec()
        val problem = spec.validate()
        errorText.text = problem
        errorText.visibility = if (problem == null) View.GONE else View.VISIBLE
        summaryText.text = if (problem == null) spec.describe(prefs.modeNames) else ""
    }

    /** Validates and saves; returns the saved program or null if invalid. */
    private fun save(): ProgramSpec? {
        val spec = buildSpec()
        val problem = spec.validate()
        if (problem != null) {
            updateSummary()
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
                if (prefs.scheduleTarget == target) {
                    prefs.scheduleEnabled = false
                    prefs.scheduleTarget = StartTarget.DEFAULT
                    Scheduler.apply(this)
                }
                Surfaces.update(this)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        const val EXTRA_TYPE = "type"
        const val EXTRA_PRESET_ID = "preset_id"
        const val TYPE_CUSTOM = "custom"
        const val TYPE_RAMP = "ramp"
        const val TYPE_RANDOM = "random"
    }
}
