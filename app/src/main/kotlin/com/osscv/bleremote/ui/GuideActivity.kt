package com.osscv.bleremote.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.osscv.bleremote.R
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.ai.Assistant
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.AskOption
import com.osscv.bleremote.core.CalledName
import com.osscv.bleremote.core.Chat
import com.osscv.bleremote.core.ChatLine
import com.osscv.bleremote.core.Glimpse
import com.osscv.bleremote.core.GuideAction
import com.osscv.bleremote.core.GuideAnalysis
import com.osscv.bleremote.core.GuideLine
import com.osscv.bleremote.core.GuidePlan
import com.osscv.bleremote.core.GuideSession
import com.osscv.bleremote.core.GuideStyle
import com.osscv.bleremote.core.Habits
import com.osscv.bleremote.core.HeadGestures
import com.osscv.bleremote.core.Manner
import com.osscv.bleremote.core.Memories
import com.osscv.bleremote.core.Mood
import com.osscv.bleremote.core.MoodReader
import com.osscv.bleremote.core.MovementMeter
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.Sense
import com.osscv.bleremote.core.SessionBrief
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.SpokenChoice
import com.osscv.bleremote.core.TaskTracker
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.sense.FaceSense
import com.osscv.bleremote.sense.LoudnessMeter
import com.osscv.bleremote.sense.Speaker
import com.osscv.bleremote.sense.SpeechListener
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A guided session that talks, listens, looks and gives tasks. Everything the guide plays
 * belongs to one session that the person's own answer opened; once that is stopped the
 * guide is over and cannot start anything again.
 */
class GuideActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var scroll: NestedScrollView
    private lateinit var content: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var thinking: View
    private lateinit var cameraCard: View
    private lateinit var camera: PreviewView
    private val handler = Handler(Looper.getMainLooper())

    private var guide: GuideSession? = null
    private var session = 0L
    private var stopsBefore = 0L
    private var request = 0
    private var thinkingNow = false
    private var shownLines = 0
    private var assistant: Assistant? = null
    private val checkIn = Runnable { onCheckIn() }

    // Who guides, and the talk as it is kept
    private lateinit var user: UserStore
    private var placeText: TextView? = null
    private var persona = Persona.BUILT_IN.first()
    private var place = PlaceMode.HOME
    private var chat: Chat? = null
    private var savedLines = 0
    private val stats = mutableMapOf<Int, String>()
    private var moods = MoodReader()
    private var looking = 0

    // What it notices
    private var speech: SpeechListener? = null
    private var speaker: Speaker? = null
    private var face: FaceSense? = null
    private var glimpse = Glimpse()
    private val meter = MovementMeter()
    private var tracker: TaskTracker? = null
    private var taskText: TextView? = null
    private var taskBar: ProgressLine? = null
    private var hearing: TextView? = null
    private val motion = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            meter.feed(event.values[0], event.values[1], event.values[2])
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private val taskTicker = object : Runnable {
        override fun run() {
            val t = tracker ?: return
            val state = t.feed(seen(), now())
            taskBar?.fraction = t.progress
            taskText?.text = getString(if (t.onTrack) R.string.guide_task_good else R.string.guide_task_waiting, t.task.text)
            if (state == TaskTracker.State.RUNNING) {
                handler.postDelayed(this, 200)
            } else {
                tracker = null
                guide?.let { apply(it.taskFinished(state == TaskTracker.State.DONE, now())) }
            }
        }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guide)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        scroll = findViewById(R.id.guide_scroll)
        content = findViewById(R.id.guide_content)
        bottom = findViewById(R.id.guide_bottom)
        thinking = findViewById(R.id.guide_thinking)
        cameraCard = findViewById(R.id.guide_camera_card)
        camera = findViewById(R.id.guide_camera)
        panel = SessionPanel(this, gate, ::onSession)
        user = UserStore.get(this)
        chat = user.chat(intent.getStringExtra(EXTRA_CHAT))
        persona = user.persona(chat?.persona ?: prefs.personaId)
        place = user.place
        setUp()
    }

    override fun onUnlocked() {
        panel.refresh()
        if (guide == null) setUp()
    }

    override fun onStop() {
        // The guide needs the person in front of it: leaving the screen ends it.
        end(getString(R.string.guide_stopped))
        assistant?.let { a -> Thread { a.close() }.start() }
        assistant = null
        super.onStop()
    }

    override fun onDestroy() {
        face?.close()
        super.onDestroy()
    }

    // --- Before it starts ---

    private fun setUp() {
        content.removeAllViews()
        bottom.removeAllViews()
        content.apply {
            card(top = 4, padding = 20) {
                addView(badge(R.drawable.ic_auto_awesome, size = 56))
                text(getString(R.string.guide_intro_title_name, persona.name), M.attr.textAppearanceHeadlineSmall, top = 14)
                soft(getString(R.string.guide_intro_text), top = 6)
                row(R.drawable.ic_person, getString(R.string.guide_who), PersonaSheet.describe(persona), top = 8) {
                    PersonaSheet.pick(this@GuideActivity, persona.id) {
                        persona = it
                        prefs.personaId = it.id
                        setUp()
                    }
                }.subtitle.maxLines = 2
            }
            chat?.let { old ->
                card(top = 10, padding = 12) {
                    row(R.drawable.ic_voice, getString(R.string.guide_continues), old.title, iconButton(R.drawable.ic_close, getString(R.string.guide_continue_not)) {
                        chat = null
                        setUp()
                    })
                }
            }
            header(getString(R.string.guide_plan), top = 16)
            card(top = 2) {
                soft(getString(R.string.guide_plan_text), top = 0)
                val input = field(getString(R.string.guide_plan_hint), prefs.guidePlan, SessionBrief.MAX_WORDS, lines = 6)
                val understood = text("", M.attr.textAppearanceBodyMedium, androidx.appcompat.R.attr.colorPrimary, top = 8)
                fun show() {
                    val points = SessionBrief.read(prefs.guidePlan, prefs.modeNames).points(prefs.modeNames)
                    understood.text = if (points.isEmpty()) "" else getString(R.string.guide_plan_understood, points.joinToString(" · "))
                    understood.visibility = if (points.isEmpty()) View.GONE else View.VISIBLE
                }
                input.doAfterTextChanged {
                    prefs.guidePlan = it?.toString().orEmpty()
                    show()
                }
                show()
            }
            header(getString(R.string.place_title), top = 16)
            card(top = 2, padding = 12) {
                choice(user.places.value.map { it.name to it.id }, place.id) { id ->
                    place = user.places.value.first { it.id == id }
                    prefs.placeId = id
                    placeText?.text = PlaceSheet.describe(this@GuideActivity, place)
                }
                placeText = soft(PlaceSheet.describe(this@GuideActivity, place), top = 6)
            }
            header(getString(R.string.guide_senses), top = 16)
            card(top = 2, padding = 12) {
                if (SpeechListener.available(context)) {
                    switchRow(
                        R.drawable.ic_mic, getString(R.string.guide_voice),
                        getString(if (SpeechListener.onDevice(context)) R.string.guide_voice_text else R.string.guide_voice_service_text),
                        prefs.guideVoice,
                    ) { prefs.guideVoice = it }
                    switchRow(R.drawable.ic_voice, getString(R.string.guide_mood), getString(R.string.guide_mood_text), prefs.guideMood) { prefs.guideMood = it }
                }
                if (FaceSense.available(context)) {
                    switchRow(R.drawable.ic_camera, getString(R.string.guide_camera), getString(R.string.guide_camera_text), prefs.guideCamera) { prefs.guideCamera = it }
                }
                switchRow(R.drawable.ic_walk, getString(R.string.guide_motion), getString(R.string.guide_motion_text), prefs.guideMotion) { prefs.guideMotion = it }
                switchRow(R.drawable.ic_trophy, getString(R.string.guide_tasks), getString(R.string.guide_tasks_text), prefs.guideTasks) { prefs.guideTasks = it }
                switchRow(R.drawable.ic_volume, getString(R.string.guide_speaks), getString(R.string.guide_speaks_text), prefs.guideSpeaks) { prefs.guideSpeaks = it }
            }
            card(top = 10, padding = 12) {
                val label = AiSetup.label(context)
                if (label == null) {
                    row(R.drawable.ic_key, getString(R.string.guide_ai_none), getString(R.string.guide_ai_none_text)) { startActivity(Intent(context, AiActivity::class.java)) }
                } else {
                    val cloud = AiSetup.place(context) == AiPlace.SERVICE
                    switchRow(
                        R.drawable.ic_auto_awesome, getString(R.string.guide_use_ai),
                        if (cloud) getString(R.string.guide_ai_cloud, label) else label, prefs.guideUseAi,
                    ) { prefs.guideUseAi = it }
                }
            }
        }
        bottom.button(getString(R.string.guide_start), R.drawable.ic_play, top = 8) { start() }
        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun start() {
        val wanted = buildList {
            if (prefs.guideVoice && SpeechListener.available(this@GuideActivity) && !LoudnessMeter.allowed(this@GuideActivity)) add(Manifest.permission.RECORD_AUDIO)
            if (prefs.guideCamera && FaceSense.available(this@GuideActivity) && !FaceSense.allowed(this@GuideActivity)) add(Manifest.permission.CAMERA)
        }
        if (wanted.isEmpty()) begin() else permissions.launch(wanted.toTypedArray())
    }

    /** Starts with whatever the person allowed; a refused sense is simply left out. */
    private fun begin() = gate.run(needsBluetooth = true) {
        request++
        session = 0
        stopsBefore = SessionStore.gate.stops
        shownLines = 0
        content.removeAllViews()
        glimpse = Glimpse()
        moods = MoodReader()
        stats.clear()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val may = !(prefs.guideUseAi && AiSetup.ready(this)) && prefs.memoryOn || AiSetup.mayKnow(this)
        val notes = if (may) user.memory.value else emptyList()
        val words = prefs.guidePlan.trim()
        val g = GuideSession(
            prefs.modeNames,
            style = GuideStyle(
                persona = persona,
                callName = Memories.callName(user.memory.value),
                habits = if (may) user.habits() else Habits.NONE,
                notes = notes,
                brief = words.takeIf { it.isNotEmpty() }?.let { SessionBrief.read(it, prefs.modeNames) },
                place = place,
                tasks = prefs.guideTasks,
                skills = user.skills.value,
                rules = user.rulesFor(chat?.id, persona.id),
            ),
        )
        g.senses = openSenses()
        guide = g
        // Going on with an earlier talk: it is shown again, and the guide knows how it ended.
        val old = chat ?: Chat(UUID.randomUUID().toString(), createdAt = System.currentTimeMillis(), changedAt = System.currentTimeMillis(), guided = true)
        chat = old.copy(persona = persona.id, request = words)
        old.lines.takeLast(30).forEachIndexed { i, line ->
            g.transcript += GuideLine(!line.mine, line.text)
            if (line.stats.isNotEmpty()) stats[i] = line.stats
        }
        savedLines = g.transcript.size
        SessionStore.tasks = 0 to 0
        apply(g.begin())
    }

    private fun openSenses(): Set<Sense> = buildSet {
        if (prefs.guideSpeaks && !place.quiet) {
            speaker = Speaker(this@GuideActivity) { speaking -> speech?.mute(speaking) }.apply {
                when (persona.manner) {
                    Manner.WARM -> tone(0.95f, 1f)
                    Manner.PLAYFUL -> tone(1.1f, 1.12f)
                    Manner.CALM -> tone(0.82f, 0.95f)
                    Manner.COACH -> tone(1.05f, 0.92f)
                }
            }
        }
        if (prefs.guideVoice && SpeechListener.available(this@GuideActivity) && LoudnessMeter.allowed(this@GuideActivity)) {
            add(Sense.VOICE)
            speech = SpeechListener(this@GuideActivity, continuous = true, onText = ::onHeard, onLoudness = {
                glimpse = glimpse.copy(loudness = it)
                moods.loudness(it, now())
            }).also { it.start() }
        }
        if (prefs.guideCamera && FaceSense.available(this@GuideActivity) && FaceSense.allowed(this@GuideActivity)) {
            add(Sense.CAMERA)
            cameraCard.visibility = View.VISIBLE
            face = FaceSense(
                this@GuideActivity,
                onLook = {
                    glimpse = glimpse.copy(face = it.face, movement = it.movement, smile = it.smile, eyesClosed = it.eyesClosed)
                    onSeen()
                },
                onGesture = ::onGesture,
                onProblem = {
                    cameraCard.visibility = View.GONE
                    face?.close()
                    face = null
                    glimpse = glimpse.copy(face = null, movement = null, smile = null, eyesClosed = null)
                    guide?.let { it.senses -= Sense.CAMERA }
                    Toast.makeText(this@GuideActivity, R.string.guide_camera_failed, Toast.LENGTH_LONG).show()
                },
            ).also { it.start(this@GuideActivity, camera) }
        }
        if (prefs.guideMotion) {
            val sensors = getSystemService(SensorManager::class.java)
            sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                add(Sense.MOTION)
                sensors.registerListener(motion, it, SensorManager.SENSOR_DELAY_UI)
            }
        }
    }

    private fun closeSenses() {
        getSystemService(SensorManager::class.java)?.unregisterListener(motion)
        speech?.stop()
        speech = null
        speaker?.close()
        speaker = null
        face?.close()
        face = null
        cameraCard.visibility = View.GONE
        handler.removeCallbacks(taskTicker)
        tracker = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** What is noticed right now; the camera's idea of movement counts together with the phone's own. */
    private fun seen(): Glimpse {
        val phone = if (guide?.senses?.contains(Sense.MOTION) == true) meter.movement else null
        return glimpse.copy(movement = listOfNotNull(glimpse.movement, phone).maxOrNull())
    }

    /** Being in the picture with open eyes counts as being there; now and then the face says how it feels. */
    private fun onSeen() {
        val g = guide ?: return
        if (glimpse.face == true && glimpse.eyesClosed != true) g.sign(now())
        if (!prefs.guideMood || ++looking % LOOKS_PER_GUESS != 0 || thinkingNow || g.ended) return
        moods.seen(seen())?.let { guess -> g.feel(guess, now())?.let(::apply) }
    }

    // --- The session ---

    private fun apply(turn: GuideSession.Turn) {
        val g = guide ?: return
        handler.removeCallbacks(checkIn)
        turn.plan?.let { plan ->
            if (!play(plan)) {
                end(getString(R.string.guide_stopped))
                return
            }
        }
        turn.say?.let { speaker?.say(listOfNotNull(it, turn.ask?.text).joinToString(" ")) } ?: turn.ask?.let { speaker?.say(it.text) }
        if (g.task == null) {
            handler.removeCallbacks(taskTicker)
            tracker = null
        }
        turn.task?.let {
            tracker = TaskTracker(it, now())
            handler.post(taskTicker)
        }
        SessionStore.tasks = g.tasksDone to g.tasksGiven
        if (turn.stop) {
            RemoteCommands.end(this, session)
            session = 0
            // Let the last words be heard.
            handler.postDelayed({ if (guide === g) closeSenses() }, 4_000)
        } else {
            turn.checkInAtMs?.let { handler.postDelayed(checkIn, (it - now()).coerceAtLeast(0)) }
        }
        render()
    }

    /** The first plan opens the session (it always follows the person's own answer); later ones only continue it. */
    private fun play(plan: GuidePlan): Boolean {
        if (session == 0L) {
            // STOP while it was still thinking counts too.
            if (SessionStore.gate.stops != stopsBefore) return false
            session = RemoteCommands.open(this, plan.program(), Origin.AI)
            return session != 0L
        }
        return RemoteCommands.update(this, plan.program(), session)
    }

    private fun end(note: String) {
        val g = guide ?: return
        handler.removeCallbacks(checkIn)
        request++
        thinkingNow = false
        RemoteCommands.end(this, session)
        session = 0
        closeSenses()
        if (!g.ended) {
            g.act(GuideAction.Stop, null, now())
            g.transcript += GuideLine(true, note)
        }
        render()
    }

    private fun onSession(@Suppress("UNUSED_PARAMETER") state: SessionState) {
        // Stopped from elsewhere (STOP, auto-stop, shake, another program): the guide is over.
        val g = guide ?: return
        if (session != 0L && !g.ended && !SessionStore.gate.mayContinue(session)) end(getString(R.string.guide_stopped))
    }

    private fun onCheckIn() {
        val g = guide ?: return
        if (g.ended) return
        if (thinkingNow) {
            handler.postDelayed(checkIn, 2_000)
            return
        }
        g.seen = seen()
        if (prefs.guideUseAi && AiSetup.ready(this) && g.mayImprovise(now())) {
            askModel(g, "Nobody said anything. Lead on by yourself: say something fitting and, if you like, change one small thing.", null, "", leading = true)
            return
        }
        apply(g.checkIn(now()))
    }

    /** Less, Pause/Continue and More act at once, without waiting for the model. */
    private fun quick(action: GuideAction, label: String) {
        val g = guide ?: return
        if (g.ended || g.plan == null) return
        request++ // A reply still on its way is now out of date.
        thinkingNow = false
        apply(g.act(action, label, now()))
    }

    private fun onAnswer(option: AskOption) {
        val g = guide ?: return
        if (g.ended) return
        g.sign(now())
        g.seen = seen()
        val action = g.read(option)
        val scripted = g.pending?.id in setOf("feel", "place", "plan", "length", "tasks", "start", "paused", "gentlest", "end", "limit", "here") || g.beyondLimit(action)
        // Going down, pausing and stopping never wait; the opening and wrap-up follow the script.
        val instant = action is GuideAction.Less || action == GuideAction.Pause || action == GuideAction.Stop
        if (thinkingNow) {
            if (!instant) return
            request++
            thinkingNow = false
        }
        if (!(prefs.guideUseAi && AiSetup.ready(this)) || g.plan == null || scripted || instant) {
            apply(g.answer(option, now()))
            return
        }
        g.note(option.label)
        askModel(g, "The person answered: \"${option.label}\"", action, option.label)
    }

    private fun askModel(g: GuideSession, event: String, after: GuideAction?, said: String, leading: Boolean = false) {
        val id = ++request
        thinkingNow = true
        render()
        val a = assistant ?: Assistant(applicationContext).also { assistant = it }
        val state = g.snapshot(now(), seen())
        lifecycleScope.launch {
            val result = withTimeoutOrNull(MODEL_TIMEOUT_MS) { withContext(Dispatchers.Default) { a.guide(state, event) } }
            if (id != request || g !== guide || g.ended) return@launch
            thinkingNow = false
            val reply = result?.reply
            val used = a.takeStats()
            if (reply == null && !leading) g.transcript += GuideLine(true, getString(R.string.guide_ai_failed))
            if (reply?.say != null && used != null) stats[g.transcript.size] = used
            apply(
                when {
                    reply != null -> g.applyReply(reply, after, checkIn = leading, nowMs = now())
                    leading -> g.checkIn(now())
                    after != null -> g.act(after, null, now())
                    else -> g.answerText(said, now(), recorded = true)
                },
            )
        }
    }

    // --- Voice and head ---

    private fun onHeard(heard: String) {
        val g = guide ?: return
        if (g.ended) return
        hearing?.text = getString(R.string.voice_heard, heard)
        val called = CalledName.heard(heard, persona.name)
        // Only the name: it listens, and shows that it does.
        if (called != null && called.isEmpty()) {
            g.sign(now())
            g.transcript += GuideLine(false, heard)
            g.transcript += GuideLine(true, getString(R.string.guide_called))
            speaker?.say(getString(R.string.guide_called))
            render()
            return
        }
        val text = called ?: heard
        val guess = if (prefs.guideMood) moods.heard(text, now(), seen()) else null
        val match = g.pending?.let { SpokenChoice.pick(text, it.options) }
        val clear = GuideAction.fromText(text, g.pending?.id)
        // Too much is acted on before anything else.
        if (guess?.mood == Mood.TOO_MUCH && guess.sure && g.plan != null && clear != GuideAction.Stop) {
            request++
            thinkingNow = false
            g.transcript += GuideLine(false, heard)
            g.feel(guess, now())?.let(::apply)
            return
        }
        if (g.plan != null) user.learn(text)?.let { note -> Toast.makeText(this, getString(R.string.memory_learned, note.text), Toast.LENGTH_SHORT).show() }
        // Without a question or its name, only clear wishes count, so talking to someone else changes nothing.
        if (match != null || clear != null || g.pending != null || called != null) {
            onAnswer(match ?: AskOption(text))
            return
        }
        if (guess != null && !thinkingNow) g.feel(guess, now())?.let(::apply)
    }

    private fun onGesture(gesture: HeadGestures.Gesture) {
        val g = guide ?: return
        if (g.ended || thinkingNow || tracker != null) return
        val yes = gesture == HeadGestures.Gesture.NOD
        val option = g.yesNo(yes) ?: return
        hearing?.text = getString(if (yes) R.string.guide_nod else R.string.guide_shake)
        onAnswer(option)
    }

    // --- Drawing ---

    private fun render() {
        val g = guide ?: return
        for (i in shownLines until g.transcript.size) {
            val line = g.transcript[i]
            content.addView(Bubbles.make(this, line.text, mine = !line.fromGuide, stats = stats[i].orEmpty()))
        }
        shownLines = g.transcript.size
        keep(g)
        thinking.visibility = if (thinkingNow) View.VISIBLE else View.GONE
        bottom.removeAllViews()
        taskText = null
        taskBar = null
        hearing = null
        if (!g.ended) g.analysis?.let(::analysis)
        if (g.ended) {
            bottom.button(getString(R.string.guide_again), R.drawable.ic_refresh, Kind.TONAL, top = 8) {
                closeSenses()
                guide = null
                chat = null
                setUp()
            }
            toEnd()
            return
        }
        if (speech != null) {
            hearing = bottom.soft(getString(R.string.assistant_listening), top = 4)
        }
        tracker?.let { t ->
            bottom.card(top = 6, padding = 14, fill = M.attr.colorPrimaryContainer) {
                taskText = text(getString(R.string.guide_task_waiting, t.task.text), M.attr.textAppearanceTitleMedium, M.attr.colorOnPrimaryContainer)
                val line = ProgressLine(context).apply { color = this@card.color(androidx.appcompat.R.attr.colorPrimary) }
                add(line, top = 10, height = dp(10))
                taskBar = line
                button(getString(R.string.guide_skip), kind = Kind.TEXT, top = 2) { quick(GuideAction.SkipTask, getString(R.string.guide_skip)) }
            }
        }
        g.pending?.let { ask ->
            if (!thinkingNow) Questions.bind(bottom.chips(), ask, onPick = ::onAnswer, onOther = { Dialogs.answer(this, ask.text) { onAnswer(AskOption(it)) } })
        }
        val plan = g.plan
        if (plan != null) {
            fun side(label: Int, action: GuideAction, kind: Kind = Kind.TONAL): MaterialButton = makeButton(getString(label), kind = kind) { quick(action, getString(label)) }
            bottom.buttons(
                side(R.string.guide_less, GuideAction.Less()),
                if (plan.paused) side(R.string.guide_continue, GuideAction.Resume(), Kind.FILLED) else side(R.string.guide_pause, GuideAction.Pause),
                side(R.string.guide_more, GuideAction.More()),
                top = 6,
            )
        }
        toEnd()
    }

    /** What it noticed, what it does and why, in one line; more with a tap. */
    private fun analysis(a: GuideAnalysis) {
        val card = bottom.card(top = 6, padding = 10, onClick = {
            val noticed = a.noticed.ifEmpty { listOf(getString(R.string.guide_noticed_nothing)) }.joinToString("\n") { "• $it" }
            Dialogs.message(this, getString(R.string.guide_analysis), getString(R.string.guide_analysis_text, noticed, a.doing, a.why))
        }) {
            text(a.doing, M.attr.textAppearanceLabelLarge, lines = 1)
            text(listOfNotNull(a.noticed.firstOrNull(), a.why).joinToString(" · "), M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant, top = 1, lines = 2)
        }
        card.contentDescription = getString(R.string.guide_analysis) + ": " + a.doing + ". " + a.why
    }

    /** Keeps the talk, so it can be read and gone on with later. */
    private fun keep(g: GuideSession) {
        var c = chat ?: return
        if (g.transcript.size == savedLines) return
        for (i in savedLines until g.transcript.size) {
            val line = g.transcript[i]
            c = c.with(ChatLine(!line.fromGuide, line.text, stats[i].orEmpty()), System.currentTimeMillis())
        }
        savedLines = g.transcript.size
        chat = c.copy(title = if (c.lines.count { it.mine } > 0 && !c.title.startsWith(getString(R.string.guide_title))) "${getString(R.string.guide_title)}: ${c.title}" else c.title)
        chat?.let(user::saveChat)
    }

    private fun toEnd() = scroll.post { scroll.smoothScrollTo(0, scroll.getChildAt(0).height) }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        private const val MODEL_TIMEOUT_MS = 45_000L
        /** The camera looks many times a second; a guess every now and then is enough. */
        private const val LOOKS_PER_GUESS = 150
        private const val EXTRA_CHAT = "chat"

        fun continueChat(context: Context, id: String): Intent = Intent(context, GuideActivity::class.java).putExtra(EXTRA_CHAT, id)
    }
}
