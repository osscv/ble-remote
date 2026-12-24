package com.osscv.bleremote.ui

import android.Manifest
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
import androidx.lifecycle.lifecycleScope
import com.osscv.bleremote.R
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.ai.Assistant
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.AskOption
import com.osscv.bleremote.core.Glimpse
import com.osscv.bleremote.core.GuideAction
import com.osscv.bleremote.core.GuideLine
import com.osscv.bleremote.core.GuidePlan
import com.osscv.bleremote.core.GuideSession
import com.osscv.bleremote.core.HeadGestures
import com.osscv.bleremote.core.MovementMeter
import com.osscv.bleremote.core.Sense
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.TaskTracker
import com.osscv.bleremote.sense.FaceSense
import com.osscv.bleremote.sense.LoudnessMeter
import com.osscv.bleremote.sense.Speaker
import com.osscv.bleremote.sense.SpeechListener
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.google.android.material.R as M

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
    private var request = 0
    private var thinkingNow = false
    private var shownLines = 0
    private var assistant: Assistant? = null
    private val checkIn = Runnable { onCheckIn() }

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
                text(getString(R.string.guide_intro_title), M.attr.textAppearanceHeadlineSmall, top = 14)
                soft(getString(R.string.guide_intro_text), top = 6)
            }
            header(getString(R.string.guide_senses), top = 16)
            card(top = 2, padding = 12) {
                if (SpeechListener.available(context)) {
                    switchRow(
                        R.drawable.ic_mic, getString(R.string.guide_voice),
                        getString(if (SpeechListener.onDevice(context)) R.string.guide_voice_text else R.string.guide_voice_service_text),
                        prefs.guideVoice,
                    ) { prefs.guideVoice = it }
                }
                if (FaceSense.available(context)) {
                    switchRow(R.drawable.ic_camera, getString(R.string.guide_camera), getString(R.string.guide_camera_text), prefs.guideCamera) { prefs.guideCamera = it }
                }
                switchRow(R.drawable.ic_walk, getString(R.string.guide_motion), getString(R.string.guide_motion_text), prefs.guideMotion) { prefs.guideMotion = it }
                switchRow(R.drawable.ic_volume, getString(R.string.guide_speaks), getString(R.string.guide_speaks_text), prefs.guideSpeaks) { prefs.guideSpeaks = it }
            }
            card(top = 10, padding = 12) {
                val label = AiSetup.label(context)
                if (label == null) {
                    row(R.drawable.ic_key, getString(R.string.guide_ai_none), getString(R.string.guide_ai_none_text)) { startActivity(Intent(context, AiActivity::class.java)) }
                } else {
                    val cloud = AiSetup.kind(context) == AiSetup.Kind.CLOUD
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
        shownLines = 0
        content.removeAllViews()
        glimpse = Glimpse()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val g = GuideSession(prefs.modeNames)
        g.senses = openSenses()
        guide = g
        SessionStore.tasks = 0 to 0
        apply(g.begin())
    }

    private fun openSenses(): Set<Sense> = buildSet {
        if (prefs.guideSpeaks) speaker = Speaker(this@GuideActivity) { speaking -> speech?.mute(speaking) }
        if (prefs.guideVoice && SpeechListener.available(this@GuideActivity) && LoudnessMeter.allowed(this@GuideActivity)) {
            add(Sense.VOICE)
            speech = SpeechListener(this@GuideActivity, continuous = true, onText = ::onHeard, onLoudness = { glimpse = glimpse.copy(loudness = it) }).also { it.start() }
        }
        if (prefs.guideCamera && FaceSense.available(this@GuideActivity) && FaceSense.allowed(this@GuideActivity)) {
            add(Sense.CAMERA)
            cameraCard.visibility = View.VISIBLE
            face = FaceSense(
                this@GuideActivity,
                onLook = { glimpse = glimpse.copy(face = it.face, movement = it.movement, smile = it.smile, eyesClosed = it.eyesClosed) },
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
            if (SessionStore.gate.mayContinue(session)) RemoteCommands.stop(this)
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
            session = RemoteCommands.open(this, plan.program())
            return session != 0L
        }
        return RemoteCommands.update(this, plan.program(), session)
    }

    private fun end(note: String) {
        val g = guide ?: return
        handler.removeCallbacks(checkIn)
        request++
        thinkingNow = false
        if (SessionStore.gate.mayContinue(session)) RemoteCommands.stop(this)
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
        val action = g.read(option)
        val scripted = g.pending?.id in setOf("length", "tasks", "start", "paused", "gentlest", "end")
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

    private fun askModel(g: GuideSession, event: String, after: GuideAction?, said: String) {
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
            if (reply == null) g.transcript += GuideLine(true, getString(R.string.guide_ai_failed))
            apply(
                when {
                    reply != null -> g.applyReply(reply, after, checkIn = false, nowMs = now())
                    after != null -> g.act(after, null, now())
                    else -> g.answerText(said, now(), recorded = true)
                },
            )
        }
    }

    // --- Voice and head ---

    private fun onHeard(text: String) {
        val g = guide ?: return
        if (g.ended) return
        hearing?.text = getString(R.string.voice_heard, text)
        val said = text.lowercase()
        val match = g.pending?.options?.firstOrNull { said == it.label.lowercase() || said.contains(it.label.lowercase()) }
        val clear = GuideAction.fromText(text, g.pending?.id)
        // Without a question, only clear wishes count, so talking to someone else changes nothing.
        if (match == null && clear == null && g.pending == null) return
        onAnswer(match ?: AskOption(text))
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
            content.addView(Bubbles.make(this, line.text, mine = !line.fromGuide))
        }
        shownLines = g.transcript.size
        thinking.visibility = if (thinkingNow) View.VISIBLE else View.GONE
        bottom.removeAllViews()
        taskText = null
        taskBar = null
        hearing = null
        if (g.ended) {
            bottom.button(getString(R.string.guide_again), R.drawable.ic_refresh, Kind.TONAL, top = 8) {
                closeSenses()
                guide = null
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

    private fun toEnd() = scroll.post { scroll.smoothScrollTo(0, scroll.getChildAt(0).height) }

    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val MODEL_TIMEOUT_MS = 45_000L
    }
}
