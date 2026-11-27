package com.example.bleremote.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Channel
import com.example.bleremote.core.Command
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.ProgramStore
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class MainActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var sessionBar: SessionBar
    private lateinit var store: ProgramStore

    private lateinit var modesPanel: View
    private lateinit var programsPanel: View
    private lateinit var programList: LinearLayout
    private lateinit var emptyPrograms: TextView
    private lateinit var planText: TextView
    private lateinit var runLayout: TextInputLayout
    private lateinit var pauseLayout: TextInputLayout
    private lateinit var runInput: TextInputEditText
    private lateinit var pauseInput: TextInputEditText
    private val modeButtons = mutableListOf<MaterialButton>()
    private var styledMode: Int? = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProgramStore(this)

        modesPanel = findViewById(R.id.modes_panel)
        programsPanel = findViewById(R.id.programs_panel)
        programList = findViewById(R.id.program_list)
        emptyPrograms = findViewById(R.id.empty_programs)
        planText = findViewById(R.id.plan_text)
        runLayout = findViewById(R.id.run_layout)
        pauseLayout = findViewById(R.id.pause_layout)
        runInput = findViewById(R.id.run_input)
        pauseInput = findViewById(R.id.pause_input)

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener { item ->
            val target = when (item.itemId) {
                R.id.action_schedule -> ScheduleActivity::class.java
                R.id.action_test -> TestActivity::class.java
                R.id.action_settings -> SettingsActivity::class.java
                else -> return@setOnMenuItemClickListener false
            }
            startActivity(Intent(this, target))
            true
        }

        val tabs = findViewById<TabLayout>(R.id.tabs)
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = showTab(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
        val initialTab = savedInstanceState?.getInt(STATE_TAB) ?: 0
        tabs.getTabAt(initialTab)?.select()
        showTab(initialTab)

        runInput.setText(prefs.runMinutes.toString())
        pauseInput.setText(prefs.pauseMinutes.toString())
        runInput.doAfterTextChanged { onTimerChanged() }
        pauseInput.doAfterTextChanged { onTimerChanged() }
        onTimerChanged()

        buildModeButtons(findViewById(R.id.mode_grid))

        findViewById<MaterialButton>(R.id.new_custom).setOnClickListener { openEditor(ProgramEditorActivity.TYPE_CUSTOM) }
        findViewById<MaterialButton>(R.id.new_ramp).setOnClickListener { openEditor(ProgramEditorActivity.TYPE_RAMP) }
        findViewById<MaterialButton>(R.id.new_random).setOnClickListener { openEditor(ProgramEditorActivity.TYPE_RANDOM) }

        sessionBar = SessionBar(this, gate, ::onSessionState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, if (programsPanel.visibility == View.VISIBLE) 1 else 0)
    }

    override fun onUnlocked() {
        sessionBar.refresh()
        val names = prefs.modeNames
        modeButtons.forEachIndexed { i, b -> b.text = names.mode(i + 1) }
        renderPrograms()
    }

    private fun showTab(position: Int) {
        modesPanel.visibility = if (position == 0) View.VISIBLE else View.GONE
        programsPanel.visibility = if (position == 1) View.VISIBLE else View.GONE
    }

    // --- Modes ---

    private fun buildModeButtons(grid: GridLayout) {
        val height = resources.getDimensionPixelSize(R.dimen.mode_button_height)
        val margin = resources.getDimensionPixelSize(R.dimen.mode_button_margin)
        for (n in 1..Command.MODE_COUNT) {
            val button = layoutInflater.inflate(R.layout.item_mode_button, grid, false) as MaterialButton
            button.text = prefs.modeNames.mode(n)
            button.setOnClickListener { onModeTapped(n) }
            val params = GridLayout.LayoutParams(
                GridLayout.spec((n - 1) / 3, 1f),
                GridLayout.spec((n - 1) % 3, 1f),
            ).apply {
                width = 0
                this.height = height
                setMargins(margin, margin, margin, margin)
            }
            grid.addView(button, params)
            modeButtons += button
        }
    }

    private fun onSessionState(state: SessionState) {
        val activeMode = (state.phase as? SessionPhase.Active)?.command
            ?.takeIf { it.channel == Channel.ALL }?.mode
        if (activeMode != styledMode) {
            styledMode = activeMode
            modeButtons.forEachIndexed { i, b -> styleModeButton(b, activeMode == i + 1) }
        }
    }

    private fun styleModeButton(button: MaterialButton, active: Boolean) {
        val bg = if (active) {
            androidx.appcompat.R.attr.colorPrimary
        } else {
            com.google.android.material.R.attr.colorSecondaryContainer
        }
        val fg = if (active) {
            com.google.android.material.R.attr.colorOnPrimary
        } else {
            com.google.android.material.R.attr.colorOnSecondaryContainer
        }
        button.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(button, bg))
        button.setTextColor(MaterialColors.getColor(button, fg))
    }

    private fun onTimerChanged() {
        val run = RunPlan.parseMinutes(runInput.text?.toString())
        val pause = RunPlan.parseMinutes(pauseInput.text?.toString())
        runLayout.error = if (run == null) getString(R.string.minutes_error, RunPlan.MAX_MINUTES) else null
        pauseLayout.error = if (pause == null) getString(R.string.minutes_error, RunPlan.MAX_MINUTES) else null
        if (run != null) prefs.runMinutes = run
        if (pause != null) prefs.pauseMinutes = pause
        planText.text = if (run != null && pause != null) StatusFormatter.planSummary(RunPlan(run, pause)) else ""
    }

    private fun onModeTapped(mode: Int) {
        val run = RunPlan.parseMinutes(runInput.text?.toString())
        val pause = RunPlan.parseMinutes(pauseInput.text?.toString())
        if (run == null || pause == null) {
            Snackbar.make(programList, R.string.fix_timer, Snackbar.LENGTH_SHORT).show()
            return
        }
        val program = ProgramSpec.Timer(Command.mode(mode).code, run, pause)
        gate.run(needsBluetooth = true) { RemoteCommands.start(this, program) }
    }

    // --- Programs ---

    private fun renderPrograms() {
        programList.removeAllViews()
        val presets = store.all()
        emptyPrograms.visibility = if (presets.isEmpty()) View.VISIBLE else View.GONE
        val names = prefs.modeNames
        for (preset in presets) {
            val row = layoutInflater.inflate(R.layout.item_program, programList, false)
            row.findViewById<TextView>(R.id.program_name).text = preset.spec.name
            row.findViewById<TextView>(R.id.program_kind).setText(kindLabel(preset.spec))
            row.findViewById<TextView>(R.id.program_description).text = preset.spec.describe(names)
            row.setOnClickListener {
                startActivity(
                    Intent(this, ProgramEditorActivity::class.java)
                        .putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, preset.id),
                )
            }
            row.findViewById<MaterialButton>(R.id.program_start).setOnClickListener {
                gate.run(needsBluetooth = true) { RemoteCommands.start(this, preset.spec) }
            }
            programList.addView(row)
        }
    }

    private fun kindLabel(spec: ProgramSpec): Int = when (spec) {
        is ProgramSpec.Custom -> R.string.kind_custom
        is ProgramSpec.Ramp -> R.string.kind_ramp
        is ProgramSpec.RandomMix -> R.string.kind_random
        is ProgramSpec.Timer -> R.string.kind_timer
    }

    private fun openEditor(type: String) {
        startActivity(Intent(this, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_TYPE, type))
    }

    private companion object {
        const val STATE_TAB = "tab"
    }
}
