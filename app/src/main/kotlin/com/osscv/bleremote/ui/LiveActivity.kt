package com.osscv.bleremote.ui

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.control.points
import com.osscv.bleremote.core.CadenceMeter
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DrawnLoop
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.LevelStabilizer
import com.osscv.bleremote.core.LiveLevels
import com.osscv.bleremote.core.LiveRecorder
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.Points
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.VoiceAction
import com.osscv.bleremote.core.VoiceCommands
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.feelsMovement
import com.osscv.bleremote.hasTouch
import com.osscv.bleremote.sense.LoudnessMeter
import com.osscv.bleremote.sense.SpeechListener
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Live control: the level follows a finger, a drawing, the phone's tilt, sound, walking
 * pace or spoken words. Everything it sends belongs to one session. Once that session is
 * stopped, by STOP, auto-stop or a shake, nothing here can start it again without a new
 * touch or a tap on Start. Leaving the screen stops it.
 */
class LiveActivity : BaseActivity() {

    private enum class Source(val label: Int, val icon: Int, val hint: Int, val needsStart: Boolean) {
        TOUCH(R.string.source_touch, R.drawable.ic_touch, R.string.live_hint_touch, false),
        DRAW(R.string.source_draw, R.drawable.ic_edit, R.string.live_hint_draw, false),
        TILT(R.string.source_tilt, R.drawable.ic_phone, R.string.live_hint_tilt, true),
        SOUND(R.string.source_sound, R.drawable.ic_mic, R.string.live_hint_sound, true),
        WALK(R.string.source_walk, R.drawable.ic_walk, R.string.live_hint_walk, true),
        VOICE(R.string.source_voice, R.drawable.ic_voice, R.string.live_hint_voice, true),

        /** A pad for every point, side by side. */
        POINTS(R.string.source_points, R.drawable.ic_points, R.string.live_hint_points, false),
    }

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var pad: LevelPadView
    private lateinit var draw: DrawPadView
    private lateinit var voicePanel: NestedScrollView
    private lateinit var controls: LinearLayout
    private lateinit var sources: ChipGroup
    private var startButton: MaterialButton? = null
    private var recordButton: MaterialButton? = null
    private var heard: TextView? = null
    private var source = Source.TOUCH

    /** One pad and one level for every point; empty while there is just one. */
    private lateinit var pads: LinearLayout
    private var pointLevels = IntArray(0)
    private var sentPoints: List<Int>? = null

    private val handler = Handler(Looper.getMainLooper())

    /** The session this screen is playing, or 0. Only a person's action opens one. */
    private var session = 0L

    /** Start was tapped: the chosen sensor is in charge until something stops it. */
    private var running = false
    private var pendingLevel: Int? = null
    private var sentLevel = -1
    private var lastSendAt = 0L
    private val flush = Runnable { flushLevel() }

    // --- Inputs ---

    private val gravity = FloatArray(3)
    private var tilt = LevelStabilizer(TILT_HOLD_MS)
    private var sound = LevelStabilizer(SOUND_HOLD_MS)
    private var walk = LevelStabilizer(WALK_HOLD_MS)
    private var cadence = CadenceMeter()
    private var soundJob: Job? = null
    private var speech: SpeechListener? = null
    private val motion = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = event.values
            if (source == Source.WALK) {
                cadence.feed(x, y, z, now())
                walk.feed(CadenceMeter.level(cadence.stepsPerMinute(now())), now())?.let(::onLevel)
                return
            }
            for (i in 0..2) gravity[i] += LOW_PASS * (event.values[i] - gravity[i])
            val angle = LiveLevels.tiltAngle(gravity[0], gravity[1], gravity[2])
            tilt.feed(LiveLevels.fromTilt(angle, tilt.current), now())?.let(::onLevel)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else Toast.makeText(this, R.string.live_mic_denied, Toast.LENGTH_LONG).show()
    }

    // --- Drawing ---

    private var loopStart = 0L
    private val loopTicker = object : Runnable {
        override fun run() {
            if (session == 0L || draw.loop.isEmpty) return
            val t = now() - loopStart
            draw.playheadMs = t
            onLevel(draw.loop.levelAt(t))
            handler.postDelayed(this, 60)
        }
    }

    private val recorder = LiveRecorder()
    private val recordTicker = object : Runnable {
        override fun run() {
            if (!recorder.isRecording) return
            recordButton?.text = getString(R.string.live_recording, Durations.elapsed(recorder.elapsedMs(now())))
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        // Live control needs the screen; keep it on while this screen is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        controls = findViewById(R.id.live_controls)
        voicePanel = findViewById(R.id.voice_panel)
        pad = findViewById(R.id.live_pad)
        pad.setNames(prefs.modeNames)
        pad.listener = object : LevelPadView.Listener {
            // Putting a finger down is the person's action that may open a session; sliding only continues it.
            override fun onPressed() = openIfNeeded()
            override fun onLevelTouched(level: Int) = onLevel(level)
            override fun onReleased() {
                if (prefs.liveHoldToRun) stopLive()
            }
        }
        draw = DrawPadView(this)
        findViewById<FrameLayout>(R.id.live_stage).addView(draw)
        draw.listener = object : DrawPadView.Listener {
            override fun onDrawStart() {
                handler.removeCallbacks(loopTicker)
                openIfNeeded()
            }
            override fun onLevel(level: Int) = this@LiveActivity.onLevel(level)
            override fun onDrawEnd(loop: DrawnLoop) {
                if (session == 0L) return
                if (loop.isEmpty) {
                    stopLive()
                } else {
                    loopStart = now()
                    loopTicker.run()
                }
            }
        }

        pads = LinearLayout(this)
        findViewById<FrameLayout>(R.id.live_stage).addView(pads)
        sources = findViewById(R.id.live_source)
        val usable = Source.entries.filter {
            when (it) {
                Source.TOUCH -> true
                Source.DRAW -> hasTouch
                Source.TILT, Source.WALK -> feelsMovement
                Source.SOUND -> packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
                Source.VOICE -> SpeechListener.available(this)
                Source.POINTS -> points(this, prefs).size > 1
            }
        }
        val saved = usable.firstOrNull { it.name.equals(prefs.liveSource, true) } ?: Source.TOUCH
        for (s in usable) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_choice_chip, sources, false) as Chip
            chip.id = View.generateViewId()
            chip.setText(s.label)
            chip.setChipIconResource(s.icon)
            chip.isChipIconVisible = true
            sources.addView(chip)
            chip.setOnClickListener { select(s) }
            if (s == saved) sources.check(chip.id)
        }
        panel = SessionPanel(this, gate, ::onSession)
        select(saved)
    }

    override fun onUnlocked() {
        panel.refresh()
        pad.setNames(prefs.modeNames)
        if (source == Source.VOICE) showVoice()
    }

    override fun onStop() {
        if (recorder.isRecording) finishRecording()
        // Live control is hands-on: leaving the screen ends it.
        stopLive()
        super.onStop()
    }

    // --- Choosing ---

    private fun select(next: Source) {
        if (next != source) stopLive()
        source = next
        prefs.liveSource = next.name.lowercase()
        pad.interactive = next == Source.TOUCH
        pad.level = null
        pad.visibility = if (next == Source.DRAW || next == Source.VOICE || next == Source.POINTS) View.GONE else View.VISIBLE
        pads.visibility = if (next == Source.POINTS) View.VISIBLE else View.GONE
        if (next == Source.POINTS) buildPads()
        draw.visibility = if (next == Source.DRAW) View.VISIBLE else View.GONE
        draw.clear()
        voicePanel.visibility = if (next == Source.VOICE) View.VISIBLE else View.GONE
        if (next == Source.VOICE) showVoice()
        buildControls()
    }

    private fun buildPads() {
        pads.removeAllViews()
        val all = points(this, prefs)
        val settings = prefs.points
        pointLevels = IntArray(all.size)
        all.forEachIndexed { i, p ->
            val column = column(0) {}
            column.addView(android.widget.TextView(this).apply {
                setTextAppearance(resolve(M.attr.textAppearanceTitleSmall))
                text = Points.name(p, settings)
                gravity = android.view.Gravity.CENTER
                maxLines = 2
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            val one = LevelPadView(this)
            one.setNames(prefs.modeNames)
            one.listener = object : LevelPadView.Listener {
                override fun onPressed() = openIfNeeded()
                override fun onLevelTouched(level: Int) = onPoint(i, level)
                override fun onReleased() {
                    if (!prefs.liveHoldToRun) return
                    one.level = 0
                    if (pointLevels.withIndex().all { (k, l) -> k == i || l == 0 }) stopLive() else onPoint(i, 0)
                }
            }
            column.addView(one, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            pads.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
    }

    private fun onPoint(index: Int, level: Int) {
        if (index in pointLevels.indices) pointLevels[index] = level
        onLevel(pointLevels.maxOrNull() ?: 0)
    }

    private fun buildControls() {
        controls.removeAllViews()
        startButton = null
        recordButton = null
        controls.soft(getString(source.hint), top = 8)
        if (source == Source.SOUND) {
            controls.slider(0f, 100f, 5f, prefs.liveSoundSensitivity.toFloat(), getString(R.string.live_sensitivity)) { prefs.liveSoundSensitivity = it.toInt() }
        }
        val record = makeButton(getString(R.string.live_record), R.drawable.ic_record, Kind.OUTLINED) { toggleRecording() }
        when {
            source == Source.TOUCH || source == Source.POINTS -> {
                val row = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                val hold = MaterialSwitch(this)
                hold.setText(R.string.live_hold)
                hold.isChecked = prefs.liveHoldToRun
                hold.setOnCheckedChangeListener { _, on -> prefs.liveHoldToRun = on }
                row.addView(hold, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(record, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(16) })
                controls.add(row)
                recordButton = record
            }
            source == Source.DRAW -> controls.buttons(
                makeButton(getString(R.string.draw_clear), kind = Kind.OUTLINED) { stopLive(); draw.clear() },
                makeButton(getString(R.string.draw_save), kind = Kind.TONAL) { saveDrawing() },
                top = 6,
            )
            else -> {
                val start = makeButton(getString(R.string.start), R.drawable.ic_play) { if (running) stopLive() else tryBegin() }
                startButton = start
                if (source == Source.VOICE) controls.buttons(start, top = 6) else {
                    controls.buttons(record, start, top = 6)
                    recordButton = record
                }
            }
        }
        renderStart()
    }

    private fun renderStart() {
        startButton?.apply {
            setText(if (running) R.string.live_end else R.string.start)
            setIconResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
        }
    }

    // --- Starting and ending ---

    private fun tryBegin() {
        if (source == Source.SOUND || source == Source.VOICE) {
            if (!LoudnessMeter.allowed(this)) {
                microphone.launch(Manifest.permission.RECORD_AUDIO)
                return
            }
        }
        begin()
    }

    private fun begin() = gate.run(needsBluetooth = true) {
        running = true
        when (source) {
            Source.TILT, Source.WALK -> {
                tilt = LevelStabilizer(TILT_HOLD_MS)
                walk = LevelStabilizer(WALK_HOLD_MS)
                cadence = CadenceMeter()
                val sensors = getSystemService(SensorManager::class.java)
                val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (accelerometer == null) {
                    Toast.makeText(this, R.string.live_no_sensor, Toast.LENGTH_LONG).show()
                    running = false
                } else {
                    openIfNeeded()
                    sensors.registerListener(motion, accelerometer, SensorManager.SENSOR_DELAY_GAME)
                }
            }
            Source.SOUND -> {
                sound = LevelStabilizer(SOUND_HOLD_MS)
                openIfNeeded()
                soundJob = lifecycleScope.launch {
                    val worked = LoudnessMeter.run { db ->
                        val raw = LiveLevels.fromSound(db, prefs.liveSoundSensitivity / 100f, sound.current)
                        sound.feed(raw, now())?.let(::onLevel)
                    }
                    if (!worked && running) {
                        Toast.makeText(this@LiveActivity, R.string.live_no_mic, Toast.LENGTH_LONG).show()
                        stopLive()
                    }
                }
            }
            // Voice starts silent and waits for a word.
            Source.VOICE -> listen()
            else -> Unit
        }
        renderStart()
    }

    /** Opens a session at the person's request; it starts paused until the first level arrives. */
    private fun openIfNeeded() {
        if (SessionStore.gate.mayContinue(session)) return
        gate.run(needsBluetooth = true) {
            sentLevel = LiveLevels.PAUSED
            session = RemoteCommands.open(this, live(LiveLevels.PAUSED), Origin.LIVE)
            if (session == 0L) running = false
            // A level that came in while permissions were being asked for.
            pendingLevel?.let(::onLevel)
        }
    }

    private fun live(level: Int) = ProgramSpec.Live(if (level == LiveLevels.PAUSED) 0 else Command.mode(level).code, LIVE_TITLE, pointLevels.toList().takeIf { source == Source.POINTS && level > 0 })

    /** Ends the session if it is still ours, and silences every input. */
    private fun stopLive() {
        val mine = SessionStore.gate.mayContinue(session)
        silence()
        if (mine) RemoteCommands.stop(this)
    }

    /** From here on nothing on this screen sends anything until the person starts again. */
    private fun silence() {
        session = 0
        running = false
        pendingLevel = null
        sentLevel = -1
        handler.removeCallbacks(flush)
        handler.removeCallbacks(loopTicker)
        getSystemService(SensorManager::class.java)?.unregisterListener(motion)
        soundJob?.cancel()
        soundJob = null
        speech?.stop()
        speech = null
        draw.playheadMs = null
        pad.level = null
        pointLevels.fill(0)
        sentPoints = null
        for (i in 0 until pads.childCount) ((pads.getChildAt(i) as LinearLayout).getChildAt(1) as LevelPadView).level = null
        recorder.record(now(), LiveLevels.PAUSED)
        renderStart()
    }

    private fun onSession(state: SessionState) {
        // Stopped from anywhere else (STOP, auto-stop, shake, notification) or replaced: give up at once.
        if (session != 0L && !SessionStore.gate.mayContinue(session)) silence()
        if (source == Source.VOICE && state.phase is SessionPhase.Active) pad.level = state.phase.let { (it as SessionPhase.Active).command.mode }
    }

    // --- Sending ---

    private fun onLevel(level: Int) {
        if (session == 0L) {
            // Waiting for a permission question to be answered; sensors never get here.
            pendingLevel = level.takeIf { source == Source.TOUCH || source == Source.DRAW || source == Source.POINTS }
            return
        }
        pad.level = level
        recorder.record(now(), level)
        pendingLevel = level
        val wait = SEND_INTERVAL_MS - (now() - lastSendAt)
        handler.removeCallbacks(flush)
        if (wait <= 0) flushLevel() else handler.postDelayed(flush, wait)
    }

    /** Sends the latest level, at most every [SEND_INTERVAL_MS]. */
    private fun flushLevel() {
        val level = pendingLevel ?: return
        pendingLevel = null
        val program = live(level)
        if (level == sentLevel && program.points == sentPoints) return
        lastSendAt = now()
        if (RemoteCommands.update(this, program, session)) {
            sentLevel = level
            sentPoints = program.points
        } else {
            silence()
        }
    }

    // --- Voice ---

    private fun listen() {
        heard?.text = getString(R.string.assistant_listening)
        speech = SpeechListener(this, continuous = true, onText = ::onHeard).also { it.start() }
    }

    private fun onHeard(text: String) {
        val action = VoiceCommands(prefs.voiceKeywords, prefs.modeNames).read(text)
        heard?.text = getString(if (action == null) R.string.voice_unknown else R.string.voice_heard, text)
        val current = (SessionStore.phase as? SessionPhase.Active)?.command?.mode ?: 0
        when (action) {
            null -> return
            VoiceAction.Stop -> {
                RemoteCommands.stop(this)
                // Keep listening: "stop" ends what plays, and a new spoken command may start again.
                session = 0
                sentLevel = -1
            }
            VoiceAction.Pause -> voiceLevel(LiveLevels.PAUSED)
            VoiceAction.Resume -> voiceLevel(lastVoiceLevel)
            VoiceAction.More -> voiceLevel((current + 1).coerceIn(1, LiveLevels.MAX))
            VoiceAction.Less -> voiceLevel((current - 1).coerceAtLeast(1))
            is VoiceAction.Level -> voiceLevel(action.level)
            is VoiceAction.Play -> Targets.resolve(this, action.target)?.let { session = RemoteCommands.open(this, it, Origin.LIVE) }
            is VoiceAction.Scene -> Scenes.byId(action.id)?.let { session = RemoteCommands.open(this, it.spec, Origin.LIVE) }
        }
    }

    private var lastVoiceLevel = 1

    /** A spoken command is a person's own action, so it may open a session. */
    private fun voiceLevel(level: Int) {
        if (level > 0) lastVoiceLevel = level
        if (SessionStore.gate.mayContinue(session)) {
            RemoteCommands.update(this, live(level), session)
        } else if (level > 0) {
            session = RemoteCommands.open(this, live(level), Origin.LIVE)
        }
    }

    private fun showVoice() {
        voicePanel.removeAllViews()
        voicePanel.addView(
            column {
                card(top = 0, fill = M.attr.colorPrimaryContainer) {
                    heard = text(getString(R.string.voice_ready), M.attr.textAppearanceTitleMedium, M.attr.colorOnPrimaryContainer)
                    text(
                        getString(if (SpeechListener.onDevice(context)) R.string.voice_on_device else R.string.voice_service),
                        M.attr.textAppearanceBodySmall, M.attr.colorOnPrimaryContainer, top = 4,
                    )
                }
                header(getString(R.string.voice_words), top = 12)
                card(top = 2) {
                    VoiceCommands.HELP.forEachIndexed { i, (say, does) ->
                        if (i > 0) divider()
                        text(say, M.attr.textAppearanceBodyLarge)
                        soft(does, top = 0)
                    }
                }
                header(getString(R.string.voice_own), getString(R.string.voice_add), R.drawable.ic_add, top = 12) { addKeyword() }
                val own = prefs.voiceKeywords
                if (own.isEmpty()) {
                    soft(getString(R.string.voice_own_none))
                } else {
                    card(top = 2, padding = 10) {
                        for (k in own) row(R.drawable.ic_voice, "“${k.phrase}”", describe(VoiceAction.decode(k.action)), makeButton(getString(R.string.remove), kind = Kind.TEXT) {
                            prefs.voiceKeywords = prefs.voiceKeywords - k
                            showVoice()
                        })
                    }
                }
            },
        )
    }

    private fun describe(a: VoiceAction?): String = when (a) {
        VoiceAction.Stop -> getString(R.string.act_stop)
        VoiceAction.Pause -> getString(R.string.guide_pause)
        VoiceAction.Resume -> getString(R.string.guide_continue)
        VoiceAction.More -> getString(R.string.refine_stronger)
        VoiceAction.Less -> getString(R.string.refine_softer)
        is VoiceAction.Level -> prefs.modeNames.mode(a.level)
        is VoiceAction.Play -> Targets.label(this, a.target)
        is VoiceAction.Scene -> Scenes.byId(a.id)?.title.orEmpty()
        null -> ""
    }

    private fun addKeyword() = KeywordDialog.show(this, prefs) { showVoice() }

    // --- Recording and saving ---

    private fun toggleRecording() {
        if (recorder.isRecording) {
            finishRecording()
        } else {
            recorder.start(now(), pad.level ?: LiveLevels.PAUSED)
            recordButton?.setIconResource(R.drawable.ic_stop)
            handler.post(recordTicker)
        }
    }

    private fun finishRecording() {
        val steps = recorder.stop(now())
        handler.removeCallbacks(recordTicker)
        recordButton?.setText(R.string.live_record)
        recordButton?.setIconResource(R.drawable.ic_record)
        if (steps.none { !it.isPause }) {
            Toast.makeText(this, R.string.live_nothing_recorded, Toast.LENGTH_SHORT).show()
            return
        }
        askName(R.string.save_recording) { ProgramSpec.Custom(it, steps, repeat = 1) }
    }

    private fun saveDrawing() {
        if (draw.loop.toProgram("x") == null) {
            Toast.makeText(this, R.string.draw_nothing, Toast.LENGTH_SHORT).show()
            return
        }
        askName(R.string.draw_save) { draw.loop.toProgram(it) }
    }

    private fun askName(title: Int, make: (String) -> ProgramSpec?) {
        val store = ProgramStore(this)
        val suggested = getString(R.string.recording_name, store.all().size + 1)
        Dialogs.text(this, getString(title), suggested, getString(R.string.program_name)) { name ->
            val spec = make(name.ifBlank { suggested }) ?: return@text
            if (spec.validate() == null) {
                store.save(null, spec)
                Toast.makeText(this, R.string.recording_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        /** For [Prefs.liveSource], to open with one pad per point. */
        const val POINTS = "points"
        private const val LIVE_TITLE = "Live"
        private const val SEND_INTERVAL_MS = 250L
        private const val TILT_HOLD_MS = 250L
        private const val SOUND_HOLD_MS = 400L
        private const val WALK_HOLD_MS = 900L
        private const val LOW_PASS = 0.15f
    }
}
