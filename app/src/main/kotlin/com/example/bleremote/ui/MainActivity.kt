package com.example.bleremote.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.Channel
import com.example.bleremote.core.Command
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.SceneCategory
import com.example.bleremote.core.SceneInfo
import com.example.bleremote.core.Scenes
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.ProgramStore
import com.example.bleremote.surfaces.Surfaces
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar

/**
 * Main screen: what is running at the top, then the mode buttons with their timer, then
 * saved programs. STOP is always at the bottom.
 */
class MainActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var store: ProgramStore
    private lateinit var modeGrid: ModeGrid
    private lateinit var timerButton: MaterialButton
    private lateinit var programList: LinearLayout
    private lateinit var emptyPrograms: View
    private lateinit var introCard: View
    private var playingTitle: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = ProgramStore(this)

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener { item ->
            val target = when (item.itemId) {
                R.id.action_schedule -> ScheduleActivity::class.java
                R.id.action_settings -> SettingsActivity::class.java
                else -> return@setOnMenuItemClickListener false
            }
            startActivity(Intent(this, target))
            true
        }

        modeGrid = ModeGrid(findViewById(R.id.mode_grid), ::onModeTapped, ::renameMode)
        timerButton = findViewById(R.id.timer_button)
        timerButton.setOnClickListener { Sheets.timer(this, ::onTimerChanged) }

        programList = findViewById(R.id.program_list)
        emptyPrograms = findViewById(R.id.empty_programs)
        val newProgram = View.OnClickListener { Sheets.newProgram(this, ::openEditor) }
        findViewById<View>(R.id.new_program).setOnClickListener(newProgram)
        findViewById<View>(R.id.empty_create).setOnClickListener(newProgram)

        introCard = findViewById(R.id.intro_card)
        findViewById<View>(R.id.intro_dismiss).setOnClickListener {
            prefs.introDismissed = true
            introCard.visibility = View.GONE
        }

        findViewById<View>(R.id.live_button).setOnClickListener { startActivity(Intent(this, LiveActivity::class.java)) }
        buildSceneFilters(findViewById(R.id.scene_filters))
        findViewById<MaterialButton>(R.id.scenes_create).setOnClickListener {
            Sheets.generate(this, gate) { renderPrograms() }
        }
        renderScenes()

        panel = SessionPanel(this, gate, ::onSessionState)
    }

    // --- Scenes ---

    private var sceneFilter: SceneCategory? = null

    private fun buildSceneFilters(group: ChipGroup) {
        val inflater = LayoutInflater.from(this)
        val options = listOf<Pair<String, SceneCategory?>>(getString(R.string.scenes_all) to null) +
            SceneCategory.entries.map { it.label to it }
        for ((label, category) in options) {
            val chip = inflater.inflate(R.layout.item_choice_chip, group, false) as Chip
            chip.id = View.generateViewId()
            chip.text = label
            chip.isChecked = category == sceneFilter
            chip.setOnClickListener {
                sceneFilter = category
                renderScenes()
            }
            group.addView(chip)
        }
        group.isSingleSelection = true
        group.isSelectionRequired = true
    }

    /** Scene cards: tap for details and adjustments, ▶ to start at once, long-press to copy. */
    private fun renderScenes() {
        val container = findViewById<LinearLayout>(R.id.scene_list)
        container.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (scene in Scenes.inCategory(sceneFilter)) {
            val card = inflater.inflate(R.layout.item_scene, container, false) as MaterialCardView
            val (bg, fg) = sceneColors(scene.category)
            val fgColor = MaterialColors.getColor(card, fg)
            card.setCardBackgroundColor(MaterialColors.getColor(card, bg))
            card.findViewById<TextView>(R.id.scene_category).apply {
                text = scene.category.label
                setTextColor(fgColor)
            }
            card.findViewById<TextView>(R.id.scene_title).apply {
                text = scene.title
                setTextColor(fgColor)
            }
            card.findViewById<TextView>(R.id.scene_description).apply {
                text = scene.description
                setTextColor(fgColor)
            }
            card.findViewById<TextView>(R.id.scene_meta).apply {
                text = getString(R.string.scene_meta, SceneInfo.lengthLabel(scene.spec), "●".repeat(scene.strength) + "○".repeat(3 - scene.strength))
                setTextColor(fgColor)
            }
            card.findViewById<ImageView>(R.id.scene_icon).apply {
                setImageResource(iconFor(scene.spec))
                imageTintList = ColorStateList.valueOf(fgColor)
            }
            card.findViewById<TimelineView>(R.id.scene_timeline).setTimeline(scene.spec.timeline())
            val playing = playingTitle?.startsWith(scene.title) == true
            if (playing) {
                card.strokeWidth = resources.getDimensionPixelSize(R.dimen.playing_stroke) * 2
                card.strokeColor = MaterialColors.getColor(card, androidx.appcompat.R.attr.colorPrimary)
            }
            card.contentDescription = getString(R.string.scene_description, scene.title, scene.description)
            card.setOnClickListener { Sheets.scene(this, gate, scene) { renderPrograms() } }
            card.findViewById<MaterialButton>(R.id.scene_play).apply {
                contentDescription = getString(R.string.start_program, scene.title)
                setOnClickListener {
                    it.confirmTap()
                    gate.run(needsBluetooth = true) { RemoteCommands.start(this@MainActivity, scene.spec) }
                }
            }
            card.setOnLongClickListener {
                val preset = store.save(null, scene.spec)
                Toast.makeText(this, getString(R.string.scene_copied, scene.title), Toast.LENGTH_SHORT).show()
                startActivity(
                    Intent(this, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, preset.id),
                )
                true
            }
            container.addView(card)
        }
    }

    private fun sceneColors(category: SceneCategory): Pair<Int, Int> = when (category) {
        SceneCategory.GENTLE -> com.google.android.material.R.attr.colorSecondaryContainer to
            com.google.android.material.R.attr.colorOnSecondaryContainer
        SceneCategory.BUILD -> com.google.android.material.R.attr.colorPrimaryContainer to
            com.google.android.material.R.attr.colorOnPrimaryContainer
        SceneCategory.RHYTHM -> com.google.android.material.R.attr.colorTertiaryContainer to
            com.google.android.material.R.attr.colorOnTertiaryContainer
        SceneCategory.INTENSE -> com.google.android.material.R.attr.colorErrorContainer to
            com.google.android.material.R.attr.colorOnErrorContainer
        SceneCategory.SURPRISE -> com.google.android.material.R.attr.colorSurfaceContainerHighest to
            com.google.android.material.R.attr.colorOnSurface
    }

    override fun onUnlocked() {
        panel.refresh()
        modeGrid.setNames(prefs.modeNames)
        timerButton.text = StatusFormatter.timerSummary(prefs.runPlan)
        introCard.visibility = if (prefs.introDismissed) View.GONE else View.VISIBLE
        renderPrograms()
    }

    private fun onSessionState(state: SessionState) {
        val phase = state.phase
        // Only plain modes light up a button; programs show on their card instead.
        val plainMode = (phase as? SessionPhase.Active)?.takeIf { it.title == null }?.command
        modeGrid.setActive(plainMode?.takeIf { it.channel == Channel.ALL }?.mode)
        val title = when (phase) {
            is SessionPhase.Active -> phase.title
            is SessionPhase.Paused -> phase.title
            else -> null
        }
        if (title != playingTitle) {
            playingTitle = title
            renderPrograms()
            renderScenes()
        }
    }

    // --- Modes ---

    private fun onModeTapped(mode: Int) {
        val plan = prefs.runPlan
        val program = ProgramSpec.Timer(Command.mode(mode).code, plan.runMinutes, plan.pauseMinutes)
        gate.run(needsBluetooth = true) { RemoteCommands.start(this, program) }
    }

    private fun renameMode(mode: Int) {
        Dialogs.renameMode(this, mode, prefs.modeName(mode)) { name ->
            prefs.setModeName(mode, name)
            modeGrid.setNames(prefs.modeNames)
            renderPrograms()
            panel.refresh()
            Surfaces.update(this)
        }
    }

    private fun onTimerChanged() {
        val plan = prefs.runPlan
        timerButton.text = StatusFormatter.timerSummary(plan)
        // A plain mode that is running picks up the new timer straight away.
        val phase = SessionStore.phase
        val command = (phase as? SessionPhase.Active)?.command
        if (phase is SessionPhase.Active && phase.title == null && command != null &&
            command.channel == Channel.ALL && command.mode in 1..Command.MODE_COUNT
        ) {
            RemoteCommands.start(this, ProgramSpec.Timer(command.code, plan.runMinutes, plan.pauseMinutes))
            Snackbar.make(
                programList,
                getString(R.string.timer_applied, prefs.modeNames.label(command)),
                Snackbar.LENGTH_SHORT,
            ).show()
        }
    }

    // --- Programs ---

    private fun renderPrograms() {
        programList.removeAllViews()
        val presets = store.all()
        emptyPrograms.visibility = if (presets.isEmpty()) View.VISIBLE else View.GONE
        val names = prefs.modeNames
        val inflater = LayoutInflater.from(this)
        for (preset in presets) {
            val spec = preset.spec
            val card = inflater.inflate(R.layout.item_program, programList, false) as MaterialCardView
            val playing = playingTitle != null && playingTitle == spec.title
            card.findViewById<TextView>(R.id.program_name).text = spec.name
            card.findViewById<TextView>(R.id.program_description).text =
                if (playing) getString(R.string.playing_now) else spec.describe(names)
            card.findViewById<ImageView>(R.id.program_icon).setImageResource(iconFor(spec))
            card.findViewById<TimelineView>(R.id.program_timeline).setTimeline(spec.timeline())
            if (playing) {
                card.strokeWidth = resources.getDimensionPixelSize(R.dimen.playing_stroke)
                card.strokeColor = MaterialColors.getColor(card, androidx.appcompat.R.attr.colorPrimary)
            }
            card.setOnClickListener {
                startActivity(
                    Intent(this, ProgramEditorActivity::class.java)
                        .putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, preset.id),
                )
            }
            card.findViewById<MaterialButton>(R.id.program_start).apply {
                contentDescription = getString(R.string.start_program, spec.name)
                setOnClickListener {
                    it.confirmTap()
                    gate.run(needsBluetooth = true) { RemoteCommands.start(this@MainActivity, spec) }
                }
            }
            programList.addView(card)
        }
    }

    private fun openEditor(type: String) {
        if (type == Sheets.TYPE_DESCRIBE) {
            startActivity(Intent(this, DescribeActivity::class.java))
            return
        }
        startActivity(Intent(this, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_TYPE, type))
    }

    companion object {
        fun iconFor(spec: ProgramSpec): Int = when (spec) {
            is ProgramSpec.Custom -> R.drawable.ic_list
            is ProgramSpec.Ramp -> R.drawable.ic_trending_up
            is ProgramSpec.RandomMix -> R.drawable.ic_shuffle
            is ProgramSpec.Timer -> R.drawable.ic_timer
            is ProgramSpec.Live -> R.drawable.ic_touch
            is ProgramSpec.Limited -> iconFor(spec.program)
        }
    }
}
