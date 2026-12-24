package com.osscv.bleremote.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.osscv.bleremote.R
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.ai.Assistant
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Alarms
import com.osscv.bleremote.core.Ask
import com.osscv.bleremote.core.AskOption
import com.osscv.bleremote.core.AssistantAction
import com.osscv.bleremote.core.AssistantAction.Companion.Routed
import com.osscv.bleremote.core.AssistantAction.Screen
import com.osscv.bleremote.core.Clarifier
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.ProgramLength
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.RecordStats
import com.osscv.bleremote.core.Refinement
import com.osscv.bleremote.core.SceneInfo
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.withName
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.schedule.Scheduler
import com.osscv.bleremote.sense.SpeechListener
import com.osscv.bleremote.surfaces.Surfaces
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random
import com.google.android.material.R as M

/**
 * One conversation for everything: describe a program and refine it ("a bit softer, 20
 * minutes"), create scenes, start and stop, set the alarm, open a screen, or just ask.
 * Clear requests are understood without AI; with one set up it also handles the rest.
 * Whatever the AI (not the person) decides on is confirmed with a tap.
 */
class AssistantTab(private val activity: MainActivity, private val gate: CommandGate, state: Bundle?) {

    private val prefs = Prefs(activity)
    private val store = ProgramStore(activity)
    private var assistant: Assistant? = null
    private var job: Job? = null

    // The conversation, kept as text so it survives rotation.
    private val lines = ArrayList<String>()

    // What is being worked on.
    private var proposal: ProgramSpec? = null
    private var playingProposal = false
    private var request: String? = null
    private var facts: Clarifier.Facts? = null
    private var question: Ask? = null
    private val asked = mutableSetOf<String>()
    private var undo: (() -> Unit)? = null

    private lateinit var chat: LinearLayout
    private lateinit var scroll: NestedScrollView
    private lateinit var input: EditText
    private lateinit var mic: MaterialButton
    private lateinit var thinking: LinearProgressIndicator
    private lateinit var skipAi: MaterialButton
    private lateinit var welcome: LinearLayout
    private var speech: SpeechListener? = null
    private val micPermission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen() }

    val view: View = activity.column {
        scroll = NestedScrollView(context).apply {
            clipToPadding = false
            isFillViewport = true
            addView(
                activity.column {
                    gravity = Gravity.BOTTOM
                    welcome = activity.column()
                    add(welcome)
                    chat = activity.column()
                    add(chat)
                }.apply { setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8)) },
            )
        }
        add(scroll, height = 0, weight = 1f)
        thinking = LinearProgressIndicator(context).apply { isIndeterminate = true; visibility = View.GONE }
        add(thinking)
        skipAi = context.makeButton(context.getString(R.string.ai_dont_wait), kind = Kind.TEXT) { useRules() }
        skipAi.visibility = View.GONE
        add(skipAi)
        add(inputRow())
    }

    init {
        state?.getStringArrayList(STATE_LINES)?.forEach { line ->
            if (line.startsWith("me:")) me(line.drop(3)) else say(line.drop(4))
        }
        refresh()
    }

    // --- Layout ---

    private fun inputRow(): View {
        val row = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(16), activity.dp(4), activity.dp(8), 0)
        }
        input = EditText(activity).apply {
            setBackgroundResource(R.drawable.input_field)
            hint = activity.getString(R.string.assistant_hint)
            setTextAppearance(activity.style(M.attr.textAppearanceBodyLarge))
            setTextColor(color(M.attr.colorOnSurface))
            setHintTextColor(color(M.attr.colorOnSurfaceVariant))
            maxLines = 4
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES or EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT
            setHorizontallyScrolling(false)
            imeOptions = EditorInfo.IME_ACTION_SEND
            filters = arrayOf(android.text.InputFilter.LengthFilter(400))
            setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
            minHeight = activity.dp(48)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_SEND || event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) {
                    send()
                    true
                } else {
                    false
                }
            }
            setOnFocusChangeListener { _, focused -> if (focused) warmUp() }
        }
        row.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        mic = iconButton(R.drawable.ic_mic, R.string.assistant_speak) { toggleMic() }
        if (SpeechListener.available(activity)) row.addView(mic)
        row.addView(iconButton(R.drawable.ic_send, R.string.send) { send() })
        return row
    }

    private fun iconButton(icon: Int, label: Int, onClick: () -> Unit) =
        MaterialButton(activity, null, M.attr.materialIconButtonStyle).apply {
            setIconResource(icon)
            contentDescription = activity.getString(label)
            iconTint = ColorStateList.valueOf(color(androidx.appcompat.R.attr.colorPrimary))
            setOnClickListener { onClick() }
        }

    fun refresh() {
        welcome.removeAllViews()
        welcome.visibility = if (lines.isEmpty()) View.VISIBLE else View.GONE
        if (lines.isNotEmpty()) return
        welcome.addView(activity.badge(R.drawable.ic_auto_awesome, size = 56))
        welcome.text(activity.getString(R.string.assistant_welcome), M.attr.textAppearanceHeadlineSmall, top = 14)
        welcome.soft(activity.getString(R.string.assistant_welcome_text), top = 4)
        welcome.suggest(activity.resources.getStringArray(R.array.assistant_examples).toList(), top = 12)
        val label = AiSetup.label(activity)
        welcome.card(top = 16, padding = 10, onClick = { open(Screen.AI) }) {
            row(
                if (label == null) R.drawable.ic_key else R.drawable.ic_check,
                context.getString(if (label == null) R.string.ai_none_title else R.string.ai_on_title),
                label ?: context.getString(R.string.ai_none_text),
            )
        }
    }

    private fun LinearLayout.suggest(texts: List<String>, top: Int = 6) {
        val group = chips(top)
        Questions.bind(group, Ask("", "", texts.map { AskOption(it) }, allowOther = false), onPick = { submit(it.label) }, onOther = {})
    }

    fun onShown() {
        refresh()
        toEnd()
    }

    fun focus() {
        input.requestFocus()
        input.post { activity.getSystemService(InputMethodManager::class.java).showSoftInput(input, 0) }
    }

    fun save(out: Bundle) = out.putStringArrayList(STATE_LINES, ArrayList(lines.takeLast(40)))

    // --- Speaking and thinking ---

    private fun me(text: String) = bubble(text, mine = true).also { lines += "me:$text" }

    private fun say(text: String) = bubble(text, mine = false).also { lines += "say:$text" }

    private fun bubble(text: String, mine: Boolean) {
        welcome.visibility = View.GONE
        chat.addView(Bubbles.make(activity, text, mine))
        toEnd()
    }

    private fun toEnd() = scroll.post { scroll.smoothScrollTo(0, scroll.getChildAt(0).height) }

    private fun ai(): Assistant = assistant ?: Assistant(activity.applicationContext).also { assistant = it }

    private fun warmUp() {
        if (AiSetup.kind(activity) != AiSetup.Kind.ON_DEVICE) return
        val a = ai()
        activity.lifecycleScope.launch(Dispatchers.Default) { a.warmUp() }
    }

    /** Frees the model's memory while the app is not in use. */
    fun release() {
        stopListening()
        val a = assistant ?: return
        assistant = null
        Thread { a.close() }.start()
    }

    private fun busy(on: Boolean) {
        thinking.visibility = if (on) View.VISIBLE else View.GONE
        skipAi.visibility = if (on && AiSetup.ready(activity)) View.VISIBLE else View.GONE
    }

    private fun stopListening() {
        speech?.stop()
        speech = null
    }

    private fun toggleMic() {
        if (speech != null) {
            stopListening()
        } else if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listen()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun listen() {
        speech = SpeechListener(activity, continuous = false, onText = { submit(it) }, onState = { on ->
            mic.setIconResource(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
            input.hint = activity.getString(if (on) R.string.assistant_listening else R.string.assistant_hint)
            if (!on) speech = null
        }).also { it.start() }
    }

    // --- Understanding ---

    private fun send() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        input.setText("")
        submit(text)
    }

    private fun titles() = Scenes.all.map { it.title } + store.all().map { it.spec.name }

    private fun submit(text: String) {
        me(text)
        job?.cancel()
        busy(false)
        val names = prefs.modeNames
        val action = AssistantAction.read(text, names, titles())
        if (action == AssistantAction.Stop) {
            question = null
            perform(action)
            return
        }
        // An open question takes the answer, whatever it is.
        question?.let { q ->
            answer(AskOption(text), typed = true, q)
            return
        }
        val current = proposal
        if (current != null && (action == AssistantAction.More || action == AssistantAction.Less) && (playingProposal || !SessionStore.isActive)) {
            refine(current, listOf(if (action == AssistantAction.More) Refinement.Stronger else Refinement.Softer))
            return
        }
        if (action != null) {
            perform(action)
            return
        }
        if (current != null) {
            val changes = Refinement.read(text)
            if (changes.isNotEmpty()) {
                refine(current, changes)
                return
            }
        }
        describe(text)
    }

    /** A new request: built as written, or after a few questions, or sorted out by the AI. */
    private fun describe(text: String) {
        val names = prefs.modeNames
        request = text
        asked.clear()
        if (Clarifier.isDetailed(text, names)) {
            facts = null
            build(text, null)
            return
        }
        val known = Clarifier.factsFrom(text, names)
        facts = known
        val aboutFeel = known.strength != null || known.shape != null || known.modes != null || known.pace != null
        if (aboutFeel || !AiSetup.ready(activity)) {
            askNext()
            return
        }
        // It does not sound like a program: let the AI say what it is.
        busy(true)
        val a = ai()
        job = activity.lifecycleScope.launch {
            val routed = withContext(Dispatchers.Default) { a.route(text, names, titles()) }
            busy(false)
            when (routed) {
                is Routed.Do -> confirm(routed.action)
                is Routed.Say -> say(routed.text)
                Routed.Build, null -> askNext()
            }
        }
    }

    private fun askNext() {
        val known = facts ?: return
        val q = Clarifier.next(known, asked)
        question = q
        if (q == null) {
            build(request ?: return, facts)
            return
        }
        say(q.text)
        val group = chat.chips(top = 6)
        Questions.bind(group, q.copy(options = q.options + AskOption(activity.getString(R.string.question_skip), Clarifier.SKIP)), onPick = { option ->
            if (question === q) {
                Questions.setEnabled(group, false)
                me(option.label)
                answer(option, typed = false, q)
            }
        }, onOther = { focus() })
        toEnd()
    }

    private fun answer(option: AskOption, typed: Boolean, q: Ask) {
        val known = facts ?: return
        facts = if (typed) Clarifier.answer(known, q.id, null, option.label) else Clarifier.answer(known, q.id, option.code)
        asked += q.id
        askNext()
    }

    private fun build(text: String, known: Clarifier.Facts?, varied: Boolean = false) {
        question = null
        val names = prefs.modeNames
        if (!AiSetup.ready(activity)) {
            val spec = known?.let { Clarifier.build(it, com.osscv.bleremote.core.ProgramText.titleFrom(text)) }
                ?: com.osscv.bleremote.core.ProgramText.parse(text, names)
            propose(spec, activity.getString(R.string.assistant_here))
            return
        }
        busy(true)
        val a = ai()
        job = activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) { a.build(text, names, varied, known) }
            busy(false)
            propose(
                result.spec,
                when (result.engine) {
                    Assistant.Engine.AI -> activity.getString(R.string.assistant_here)
                    Assistant.Engine.RULES -> activity.getString(R.string.assistant_here)
                    Assistant.Engine.AI_FELL_BACK -> result.error?.let { activity.getString(R.string.assistant_fell_back_reason, it) }
                        ?: activity.getString(R.string.assistant_fell_back)
                },
            )
        }
    }

    /** "Don't wait": carry on without the AI. */
    private fun useRules() {
        job?.cancel()
        busy(false)
        val text = request ?: return
        val known = facts
        if (known != null && Clarifier.next(known, asked) != null) {
            askNext()
            return
        }
        val spec = known?.let { Clarifier.build(it, com.osscv.bleremote.core.ProgramText.titleFrom(text)) }
            ?: com.osscv.bleremote.core.ProgramText.parse(text, prefs.modeNames)
        propose(spec, activity.getString(R.string.assistant_here))
    }

    // --- Proposals ---

    private fun refine(spec: ProgramSpec, changes: List<Refinement>) {
        val next = Refinement.apply(spec, changes)
        propose(next, activity.getString(if (next == spec) R.string.assistant_same else R.string.assistant_changed))
        if (playingProposal && SessionStore.isActive) RemoteCommands.start(activity, next)
    }

    private fun propose(spec: ProgramSpec?, words: String) {
        if (spec == null) {
            say(activity.getString(R.string.assistant_lost))
            chat.suggest(activity.resources.getStringArray(R.array.assistant_examples).toList())
            toEnd()
            return
        }
        proposal = spec
        say(words)
        chat.card(top = 6) {
            row(iconFor(spec), spec.name, activity.getString(R.string.scene_stats, SceneInfo.lengthLabel(spec), SceneInfo.strengthLabel(spec)))
            add(TimelineView(context).apply { setTimeline(spec.timeline()) }, top = 8, height = context.dp(64))
            soft(spec.describe(prefs.modeNames), top = 8, lines = 3)
            buttons(
                context.makeButton(context.getString(R.string.save), kind = Kind.TONAL) { save(spec) },
                context.makeButton(context.getString(R.string.start), R.drawable.ic_play) {
                    gate.run(needsBluetooth = true) {
                        playingProposal = RemoteCommands.start(activity, spec)
                        proposal = spec
                    }
                },
            )
        }
        val changes = listOf(
            R.string.refine_stronger to Refinement.Stronger, R.string.refine_softer to Refinement.Softer,
            R.string.refine_faster to Refinement.Faster, R.string.refine_slower to Refinement.Slower,
            R.string.refine_longer to Refinement.Longer, R.string.refine_shorter to Refinement.Shorter,
        )
        val options = changes.map { AskOption(activity.getString(it.first)) } +
            (if (AiSetup.ready(activity) && request != null) listOf(AskOption(activity.getString(R.string.describe_another), "another")) else emptyList())
        Questions.bind(chat.chips(), Ask("", "", options, allowOther = false), onPick = { option ->
            me(option.label)
            if (option.code == "another") build(request ?: return@bind, facts, varied = true)
            else refine(spec, listOf(changes.first { activity.getString(it.first) == option.label }.second))
        }, onOther = {})
        toEnd()
    }

    private fun save(spec: ProgramSpec) {
        Dialogs.text(activity, activity.getString(R.string.program_name), spec.name, activity.getString(R.string.program_name)) { name ->
            val named = spec.withName(name.ifBlank { spec.name })
            if (named.validate() != null) return@text
            store.save(null, named)
            Surfaces.update(activity)
            say(activity.getString(R.string.scene_saved, named.name))
        }
    }

    // --- Doing things ---

    private fun confirm(action: AssistantAction) {
        // Stopping never needs a second tap.
        if (action == AssistantAction.Stop || action == AssistantAction.Summary || action == AssistantAction.Help) {
            perform(action)
            return
        }
        say(activity.getString(R.string.assistant_confirm, describeAction(action)))
        val group = chat.chips()
        Questions.bind(group, Ask("", "", listOf(AskOption(activity.getString(R.string.assistant_yes), "y"), AskOption(activity.getString(R.string.assistant_no), "n")), allowOther = false), onPick = {
            Questions.setEnabled(group, false)
            me(it.label)
            if (it.code == "y") perform(action) else say(activity.getString(R.string.assistant_okay))
        }, onOther = {})
        toEnd()
    }

    private fun describeAction(a: AssistantAction): String {
        val names = prefs.modeNames
        fun s(id: Int, vararg args: Any) = activity.getString(id, *args)
        return when (a) {
            is AssistantAction.Level -> s(R.string.act_play, names.mode(a.level))
            is AssistantAction.Play -> s(R.string.act_play, a.name)
            is AssistantAction.Create -> s(R.string.act_create, a.style.label, Durations.short(a.minutes * 60))
            is AssistantAction.AutoStop -> s(R.string.act_auto_stop, Durations.short(a.minutes * 60))
            is AssistantAction.Rename -> s(R.string.act_rename, a.mode, a.name)
            is AssistantAction.Schedule -> s(R.string.act_schedule, String.format(Locale.ROOT, "%02d:%02d", a.hour, a.minute))
            is AssistantAction.WaitFor -> s(R.string.act_wait, a.trigger.label)
            is AssistantAction.Open -> s(R.string.act_open, screenName(a.screen))
            AssistantAction.ScheduleOff -> s(R.string.act_schedule_off)
            AssistantAction.More -> s(R.string.refine_stronger)
            AssistantAction.Less -> s(R.string.refine_softer)
            AssistantAction.Pause -> s(R.string.guide_pause)
            AssistantAction.Resume -> s(R.string.guide_continue)
            else -> s(R.string.act_stop)
        }
    }

    private fun perform(action: AssistantAction) {
        val names = prefs.modeNames
        fun s(id: Int, vararg args: Any) = activity.getString(id, *args)
        when (action) {
            AssistantAction.Stop -> {
                RemoteCommands.stop(activity)
                say(s(R.string.assistant_stopping))
            }
            AssistantAction.Pause -> if (SessionStore.phase is SessionPhase.Active) {
                pausedLevel = (SessionStore.phase as SessionPhase.Active).command.mode
                RemoteCommands.start(activity, ProgramSpec.Live(0, s(R.string.state_paused)))
                say(s(R.string.assistant_paused))
            } else {
                say(s(R.string.assistant_nothing))
            }
            AssistantAction.Resume -> pausedLevel.let { level ->
                if (level == null || level == 0) say(s(R.string.assistant_nothing)) else play(AssistantAction.Level(level))
            }
            AssistantAction.More, AssistantAction.Less -> {
                val phase = SessionStore.phase as? SessionPhase.Active
                val mode = phase?.command?.mode
                if (mode == null || mode == 0) {
                    say(s(R.string.assistant_nothing))
                } else {
                    play(AssistantAction.Level((mode + if (action == AssistantAction.More) 1 else -1).coerceIn(1, Command.MODE_COUNT)))
                }
            }
            is AssistantAction.Level -> play(action)
            is AssistantAction.Play -> {
                val spec = Scenes.all.firstOrNull { it.title == action.name }?.spec ?: store.all().firstOrNull { it.spec.name == action.name }?.spec
                if (spec == null) {
                    say(s(R.string.assistant_lost))
                    return
                }
                val fitted = action.minutes?.let { ProgramLength.fit(spec, it * 60).withName(ProgramLength.nameWith(spec.name, it * 60)) } ?: spec
                gate.run(needsBluetooth = true) {
                    if (RemoteCommands.start(activity, fitted)) {
                        proposal = fitted
                        request = null
                        playingProposal = true
                        say(s(R.string.assistant_playing, fitted.name))
                    }
                }
            }
            is AssistantAction.Create -> {
                request = null
                busy(true)
                val a = ai()
                job = activity.lifecycleScope.launch {
                    val result = withContext(Dispatchers.Default) {
                        a.scene(action.style, action.minutes, prefs.generateVariety, Random.nextLong(), useAi = prefs.generateUseAi, names = names)
                    }
                    busy(false)
                    propose(result.spec, s(R.string.assistant_here))
                }
            }
            is AssistantAction.AutoStop -> {
                val before = prefs.maxSessionMinutes
                prefs.maxSessionMinutes = action.minutes
                done(if (action.minutes == 0) s(R.string.did_auto_stop_off) else s(R.string.did_auto_stop, Durations.short(action.minutes * 60))) { prefs.maxSessionMinutes = before }
            }
            is AssistantAction.Rename -> {
                val before = prefs.modeName(action.mode)
                prefs.setModeName(action.mode, action.name)
                Surfaces.update(activity)
                done(s(R.string.did_rename, action.mode, action.name)) { prefs.setModeName(action.mode, before) }
            }
            is AssistantAction.Schedule -> gate.run(needsBluetooth = false) { schedule(action) }
            AssistantAction.ScheduleOff -> {
                val on = Scheduler.all(activity).filter { it.enabled }
                on.forEach { Scheduler.put(activity, it.copy(enabled = false)) }
                done(s(R.string.did_schedule_off)) { on.forEach { Scheduler.put(activity, it) } }
            }
            is AssistantAction.WaitFor -> {
                prefs.autoTrigger = action.trigger
                say(s(R.string.assistant_set_up_here))
                activity.startActivity(Intent(activity, AutomaticActivity::class.java))
            }
            is AssistantAction.Open -> open(action.screen)
            AssistantAction.Summary -> say(summary())
            AssistantAction.Help -> {
                say(s(R.string.assistant_help))
                chat.suggest(activity.resources.getStringArray(R.array.assistant_examples).toList())
                toEnd()
            }
        }
    }

    private var pausedLevel: Int? = null

    private fun play(action: AssistantAction.Level) = gate.run(needsBluetooth = true) {
        val plan = prefs.runPlan
        val program = ProgramSpec.Timer(Command.mode(action.level).code, action.minutes ?: plan.runMinutes, if (action.minutes == null) plan.pauseMinutes else 0)
        playingProposal = false
        if (RemoteCommands.start(activity, program)) say(activity.getString(R.string.assistant_playing, prefs.modeNames.mode(action.level)))
    }

    private fun schedule(a: AssistantAction.Schedule) {
        val target = a.name?.let { name ->
            Scenes.all.firstOrNull { it.title == name }?.let { StartTarget.Scene(it.id) }
                ?: store.all().firstOrNull { it.spec.name == name }?.let { StartTarget.Program(it.id) }
        } ?: prefs.favourite
        val alarm = Alarm(
            id = Alarms.newId(Scheduler.all(activity)), hour = a.hour, minute = a.minute,
            days = a.days.map { it.value }.toSet(), repeats = a.daily, target = target.encode(),
            minutes = if (target is StartTarget.Mode) 15 else 0, gentle = a.gentle,
        )
        Scheduler.put(activity, alarm)
        val whenText = listOfNotNull(
            String.format(Locale.ROOT, "%02d:%02d", a.hour, a.minute),
            when {
                !a.daily -> null
                a.days.isEmpty() -> activity.getString(R.string.every_day)
                else -> a.days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
            },
        ).joinToString(" · ")
        done(activity.getString(R.string.did_schedule, com.osscv.bleremote.control.Targets.label(activity, target), whenText)) { Scheduler.remove(activity, alarm.id) }
        if (!Scheduler.canScheduleExact(activity)) say(activity.getString(R.string.schedule_inexact))
    }

    /** Says what changed and offers to undo it. */
    private fun done(text: String, revert: () -> Unit) {
        say(text)
        undo = revert
        val group = chat.chips()
        Questions.bind(group, Ask("", "", listOf(AskOption(activity.getString(R.string.undo))), allowOther = false), onPick = {
            Questions.setEnabled(group, false)
            revert()
            say(activity.getString(R.string.assistant_undone))
        }, onOther = {})
        toEnd()
    }

    private fun screenName(screen: Screen) = activity.getString(
        when (screen) {
            Screen.LIVE -> R.string.live_title
            Screen.GUIDE -> R.string.guide_title
            Screen.VIDEO -> R.string.video_title
            Screen.GAMES -> R.string.games_title
            Screen.CONNECT -> R.string.connect_title
            Screen.AUTOMATIC -> R.string.auto_title
            Screen.RECORDS -> R.string.tab_activity
            Screen.AI -> R.string.ai_title
            Screen.SETTINGS -> R.string.settings_title
            Screen.DEVICE -> R.string.device_title
            Screen.SHARE -> R.string.share_title
        },
    )

    private fun open(screen: Screen) {
        val target = when (screen) {
            Screen.LIVE -> LiveActivity::class.java
            Screen.GUIDE -> GuideActivity::class.java
            Screen.VIDEO -> VideoActivity::class.java
            Screen.GAMES -> GamesActivity::class.java
            Screen.CONNECT -> ConnectActivity::class.java
            Screen.AUTOMATIC -> AutomaticActivity::class.java
            Screen.AI -> AiActivity::class.java
            Screen.SETTINGS -> SettingsActivity::class.java
            Screen.RECORDS -> return activity.openTab(MainActivity.TAB_ACTIVITY)
            Screen.DEVICE -> return DeviceSheet.show(activity, gate) {}
            Screen.SHARE -> return ShareSheet.show(activity) {}
        }
        activity.startActivity(Intent(activity, target))
    }

    private fun summary(): String {
        val zone = ZoneId.systemDefault()
        val records = RecordStore.get(activity).records.value
        if (records.isEmpty()) return activity.getString(R.string.records_none_text)
        val s = RecordStats.of(records, LocalDate.now(zone), zone)
        val best = s.week.withIndex().maxBy { it.value }
        return activity.getString(
            R.string.assistant_summary,
            Durations.short((s.weekMinutes * 60).roundToInt()),
            activity.resources.getQuantityString(R.plurals.records_week, s.weekSessions, s.weekSessions),
            if (best.value > 0) DayOfWeek.of(best.index + 1).getDisplayName(TextStyle.FULL, Locale.getDefault()) else "–",
            activity.resources.getQuantityString(R.plurals.days, s.streakDays, s.streakDays),
            Durations.short((s.totalMinutes * 60).roundToInt()),
        )
    }

    fun onSession(state: SessionState) {
        if (state.phase is SessionPhase.Idle) playingProposal = false
    }

    private companion object {
        const val STATE_LINES = "assistant_lines"
    }
}

/** Chat bubbles, shared by the assistant and the guide. */
object Bubbles {
    fun make(context: android.content.Context, text: String, mine: Boolean): TextView = TextView(context).apply {
        this.text = text
        setTextAppearance(context.style(M.attr.textAppearanceBodyLarge))
        setBackgroundResource(if (mine) R.drawable.bubble_you else R.drawable.bubble_guide)
        setTextColor(color(if (mine) M.attr.colorOnPrimary else M.attr.colorOnSurface))
        setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
        maxWidth = (resources.displayMetrics.widthPixels * 0.8f).toInt()
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            topMargin = context.dp(8)
        }
    }
}
