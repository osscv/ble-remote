package com.osscv.bleremote.ui

import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.Scene
import com.osscv.bleremote.core.SceneCategory
import com.osscv.bleremote.core.SceneInfo
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore

/** Ready-made scenes and the person's own programs. */
class LibraryTab(private val activity: MainActivity, private val gate: CommandGate) {

    private val prefs = Prefs(activity)
    private val store = ProgramStore(activity)
    private var filter: SceneCategory? = null
    private var playing: String? = null
    private lateinit var scenes: LinearLayout
    private lateinit var programs: LinearLayout
    private lateinit var scenePage: LinearLayout
    private lateinit var programPage: LinearLayout
    private lateinit var toggle: Segments
    private lateinit var scroll: NestedScrollView

    val view: View = activity.column {
        toggle = Segments(context, listOf(context.getString(R.string.scenes_title), context.getString(R.string.programs_title))) { shown ->
            scenePage.visibility = if (shown == 0) View.VISIBLE else View.GONE
            programPage.visibility = if (shown == 1) View.VISIBLE else View.GONE
            scroll.scrollTo(0, 0)
        }
        add(toggle, top = 16)
        (toggle.layoutParams as LinearLayout.LayoutParams).apply { marginStart = context.dp(16); marginEnd = context.dp(16) }
        scroll = NestedScrollView(context).fade().apply {
            clipToPadding = false
            addView(
                activity.column {
                    scenePage = activity.column { buildScenes() }
                    programPage = activity.column { buildPrograms() }
                    add(scenePage)
                    add(programPage)
                }.apply { setPadding(context.dp(16), 0, context.dp(16), context.dp(16)) },
            )
        }
        add(scroll, height = 0, weight = 1f)
        toggle.select(0)
    }

    private fun LinearLayout.buildScenes() {
        val chips = chipRow()
        val options = listOf<Pair<String, SceneCategory?>>(context.getString(R.string.scenes_all) to null) + SceneCategory.entries.map { it.label to it }
        for ((label, category) in options) {
            val chip = LayoutInflater.from(context).inflate(R.layout.item_choice_chip, chips, false) as com.google.android.material.chip.Chip
            chip.id = View.generateViewId()
            chip.text = label
            chips.addView(chip)
            chip.setOnClickListener {
                filter = category
                renderScenes()
            }
            if (category == null) chips.check(chip.id)
        }
        card(top = 4, fill = M.attr.colorPrimaryContainer, onClick = { Sheets.generate(activity, gate) { renderPrograms() } }) {
            row(R.drawable.ic_auto_awesome, context.getString(R.string.generate_title), context.getString(R.string.generate_hint)).onTint()
        }
        scenes = context.column()
        add(scenes)
    }

    private fun LinearLayout.chipRow(): com.google.android.material.chip.ChipGroup {
        val scroll = HorizontalScrollView(context).fade(sideways = true).apply { isHorizontalScrollBarEnabled = false }
        val group = com.google.android.material.chip.ChipGroup(context).apply {
            isSingleLine = true
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = context.dp(8)
        }
        scroll.addView(group)
        add(scroll, top = 6)
        return group
    }

    private fun LinearLayout.buildPrograms() {
        buttons(
            context.makeButton(context.getString(R.string.new_program), R.drawable.ic_add, Kind.FILLED) { Sheets.newProgram(activity, activity::openEditor) },
            context.makeButton(context.getString(R.string.share_import), R.drawable.ic_share, Kind.TONAL) { ShareSheet.show(activity) { renderPrograms() } },
        )
        programs = context.column().apply { id = R.id.program_list }
        add(programs, top = 8)
    }

    fun showPrograms() = toggle.select(1)

    fun showScenes() = toggle.select(0)

    fun refresh() {
        renderPrograms()
        if (scenes.childCount == 0) renderScenes()
    }

    fun onSession(state: SessionState) {
        val title = when (val phase = state.phase) {
            is SessionPhase.Active -> phase.title
            is SessionPhase.Paused -> phase.title
            else -> null
        }
        if (title == playing) return
        playing = title
        renderScenes()
        renderPrograms()
    }

    private fun renderScenes() {
        scenes.removeAllViews()
        for (pair in Scenes.inCategory(filter).chunked(2)) {
            val line = LinearLayout(activity)
            line.isBaselineAligned = false
            pair.forEachIndexed { i, scene ->
                line.addView(sceneCard(scene, line), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = activity.dp(12) })
            }
            if (pair.size == 1) line.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = activity.dp(12) })
            scenes.add(line, top = 12)
        }
    }

    /** Tap for details and adjustments, ▶ to start at once, long-press to copy. */
    private fun sceneCard(scene: Scene, parent: LinearLayout): View {
        val card = LayoutInflater.from(activity).inflate(R.layout.item_scene, parent, false) as MaterialCardView
        val hue = hue(scene.category)
        card.findViewById<View>(R.id.scene_picture).background = activity.picture(hue.deep)
        card.findViewById<TextView>(R.id.scene_title).text = scene.title
        card.findViewById<TextView>(R.id.scene_description).text = scene.description
        card.findViewById<TextView>(R.id.scene_meta).apply {
            text = SceneInfo.shortLength(scene.spec)
            setCompoundDrawablesRelativeWithIntrinsicBounds(StrengthDots(activity, scene.strength), null, null, null)
            compoundDrawablePadding = activity.dp(8)
        }
        card.findViewById<TimelineView>(R.id.scene_timeline).apply {
            tint = activity.getColor(R.color.white)
            setTimeline(scene.spec.timeline())
        }
        mark(card, playing?.startsWith(scene.title) == true)
        card.contentDescription = activity.getString(R.string.scene_description, scene.title, scene.description)
        card.setOnClickListener { Sheets.scene(activity, gate, scene) { renderPrograms() } }
        card.setOnLongClickListener {
            store.save(null, scene.spec)
            renderPrograms()
            Snackbar.make(view, activity.getString(R.string.scene_copied, scene.title), Snackbar.LENGTH_SHORT).show()
            true
        }
        card.findViewById<MaterialButton>(R.id.scene_play).apply {
            contentDescription = activity.getString(R.string.start_program, scene.title)
            setOnClickListener {
                it.confirmTap()
                gate.run(needsBluetooth = true) { RemoteCommands.start(activity, scene.spec, Origin.PROGRAM) }
            }
        }
        return card
    }

    fun renderPrograms() {
        programs.removeAllViews()
        val presets = store.all()
        if (presets.isEmpty()) {
            programs.card(padding = 24) {
                addView(context.badge(R.drawable.ic_library, size = 56).apply { (layoutParams as LinearLayout.LayoutParams).gravity = android.view.Gravity.CENTER_HORIZONTAL })
                text(context.getString(R.string.programs_none), M.attr.textAppearanceTitleMedium, top = 12).gravity = android.view.Gravity.CENTER
                soft(context.getString(R.string.programs_empty)).gravity = android.view.Gravity.CENTER
            }
            return
        }
        val names = prefs.modeNames
        for (preset in presets) {
            val spec = preset.spec
            val card = LayoutInflater.from(activity).inflate(R.layout.item_program, programs, false) as MaterialCardView
            val active = playing != null && playing == spec.title
            card.findViewById<TextView>(R.id.program_name).text = spec.name
            card.findViewById<TextView>(R.id.program_description).text = if (active) activity.getString(R.string.playing_now) else keepUnits(spec.describe(names))
            card.findViewById<ImageView>(R.id.program_icon).setImageResource(iconFor(spec))
            card.findViewById<TimelineView>(R.id.program_timeline).setTimeline(spec.timeline())
            mark(card, active)
            card.setOnClickListener {
                activity.startActivity(Intent(activity, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, preset.id))
            }
            card.setOnLongClickListener {
                val target = StartTarget.Program(preset.id)
                val star = if (target in prefs.favourites) R.string.favourites_remove else R.string.favourites_add
                val items = listOfNotNull(star, R.string.share, R.string.program_draw.takeIf { spec is ProgramSpec.Custom })
                MaterialAlertDialogBuilder(activity).setTitle(spec.name).setItems(items.map(activity::getString).toTypedArray()) { _, i ->
                    when (items[i]) {
                        star -> StarButton.toggle(activity, target)
                        R.string.share -> ShareSheet.shareProgram(activity, spec)
                        else -> activity.startActivity(WaveActivity.intent(activity, preset.id))
                    }
                }.show()
                true
            }
            card.findViewById<MaterialButton>(R.id.program_start).apply {
                contentDescription = activity.getString(R.string.start_program, spec.name)
                setOnClickListener {
                    it.confirmTap()
                    gate.run(needsBluetooth = true) { RemoteCommands.start(activity, spec, Origin.PROGRAM) }
                }
            }
            programs.addView(card)
        }
        programs.soft(activity.getString(R.string.programs_hint), top = 4)
    }

    private fun mark(card: MaterialCardView, active: Boolean) {
        card.strokeWidth = if (active) activity.dp(3) else 0
        card.strokeColor = card.color(androidx.appcompat.R.attr.colorPrimary)
    }

    private fun hue(category: SceneCategory): Hue = when (category) {
        SceneCategory.GENTLE -> Hue.MINT
        SceneCategory.BUILD -> Hue.BLUE
        SceneCategory.RHYTHM -> Hue.LILAC
        SceneCategory.INTENSE -> Hue.ROSE
        SceneCategory.SURPRISE -> Hue.AMBER
    }
}
