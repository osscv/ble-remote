package com.example.bleremote.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.Command
import com.example.bleremote.core.Durations
import com.example.bleremote.core.LevelStabilizer
import com.example.bleremote.core.LiveLevels
import com.example.bleremote.core.LiveRecorder
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.data.ProgramStore
import com.example.bleremote.remoteController
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Live control: pick the level in real time with a touch pad, by tilting the phone, or
 * from the loudness of sound around it. Leaving the screen stops live control.
 */
class LiveActivity : BaseActivity() {

    private enum class Source { TOUCH, TILT, SOUND }

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var pad: LevelPadView
    private lateinit var hint: TextView
    private lateinit var holdSwitch: MaterialSwitch
    private lateinit var soundControls: View
    private lateinit var recordButton: MaterialButton
    private var source = Source.TOUCH

    private val handler = Handler(Looper.getMainLooper())
    private var sentLevel = -1
    private var pendingLevel: Int? = null
    private var lastSendAt = 0L
    private var lastGateAt = -GATE_INTERVAL_MS
    private val flushRunnable = Runnable { flush() }

    private val recorder = LiveRecorder()
    private val recordTicker = object : Runnable {
        override fun run() {
            if (!recorder.isRecording) return
            recordButton.text = getString(R.string.live_recording, Durations.elapsed(recorder.elapsedMs(now())))
            handler.postDelayed(this, 500)
        }
    }

    // Tilt
    private val gravity = FloatArray(3)
    private var tiltStabilizer = LevelStabilizer(TILT_HOLD_MS)
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            for (i in 0..2) gravity[i] = gravity[i] + LOW_PASS * (event.values[i] - gravity[i])
            val angle = LiveLevels.tiltAngle(gravity[0], gravity[1], gravity[2])
            val raw = LiveLevels.fromTilt(angle, tiltStabilizer.current)
            tiltStabilizer.feed(raw, now())?.let { onLevel(it) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // Sound
    private var soundJob: Job? = null
    private var soundStabilizer = LevelStabilizer(SOUND_HOLD_MS)
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            selectSource(Source.SOUND)
        } else {
            Toast.makeText(this, R.string.live_mic_denied, Toast.LENGTH_LONG).show()
            findViewById<MaterialButtonToggleGroup>(R.id.live_source).check(R.id.source_touch)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_live)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        // Live control needs the screen; keep it on while this screen is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        pad = findViewById(R.id.live_pad)
        hint = findViewById(R.id.live_hint)
        holdSwitch = findViewById(R.id.hold_switch)
        soundControls = findViewById(R.id.sound_controls)
        recordButton = findViewById(R.id.record_button)

        pad.setNames(prefs.modeNames)
        pad.listener = object : LevelPadView.Listener {
            override fun onLevelTouched(level: Int) = onLevel(level)
            override fun onReleased() {
                if (source == Source.TOUCH && holdSwitch.isChecked) stopLive()
            }
        }

        holdSwitch.isChecked = prefs.liveHoldToRun
        holdSwitch.setOnCheckedChangeListener { _, checked -> prefs.liveHoldToRun = checked }

        val sensitivity = findViewById<Slider>(R.id.sound_sensitivity)
        sensitivity.value = prefs.liveSoundSensitivity.toFloat()
        sensitivity.addOnChangeListener { _, value, _ -> prefs.liveSoundSensitivity = value.toInt() }

        recordButton.setOnClickListener { toggleRecording() }

        val toggle = findViewById<MaterialButtonToggleGroup>(R.id.live_source)
        toggle.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            when (id) {
                R.id.source_touch -> selectSource(Source.TOUCH)
                R.id.source_tilt -> selectSource(Source.TILT)
                R.id.source_sound -> if (micGranted()) selectSource(Source.SOUND) else micPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        val saved = when (prefs.liveSource) {
            "tilt" -> R.id.source_tilt
            "sound" -> if (micGranted()) R.id.source_sound else R.id.source_touch
            else -> R.id.source_touch
        }
        toggle.check(saved)

        panel = SessionPanel(this, gate)
    }

    override fun onUnlocked() {
        panel.refresh()
        pad.setNames(prefs.modeNames)
    }

    override fun onStart() {
        super.onStart()
        startInput()
    }

    override fun onStop() {
        stopInput()
        if (recorder.isRecording) finishRecording()
        // Live control is hands-on: leaving the screen ends it.
        if (isLiveSession()) RemoteCommands.stop(this)
        sentLevel = -1
        super.onStop()
    }

    private fun micGranted() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun selectSource(newSource: Source) {
        stopInput()
        source = newSource
        prefs.liveSource = newSource.name.lowercase()
        pad.interactive = newSource == Source.TOUCH
        pad.level = null
        holdSwitch.visibility = if (newSource == Source.TOUCH) View.VISIBLE else View.GONE
        soundControls.visibility = if (newSource == Source.SOUND) View.VISIBLE else View.GONE
        hint.setText(
            when (newSource) {
                Source.TOUCH -> R.string.live_hint_touch
                Source.TILT -> R.string.live_hint_tilt
                Source.SOUND -> R.string.live_hint_sound
            },
        )
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startInput()
    }

    private fun startInput() {
        when (source) {
            Source.TOUCH -> Unit
            Source.TILT -> {
                tiltStabilizer = LevelStabilizer(TILT_HOLD_MS)
                val sensors = getSystemService(SensorManager::class.java)
                val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (accelerometer == null) {
                    hint.setText(R.string.live_no_sensor)
                } else {
                    sensors.registerListener(tiltListener, accelerometer, SensorManager.SENSOR_DELAY_GAME)
                }
            }
            Source.SOUND -> if (micGranted()) startSound()
        }
    }

    private fun stopInput() {
        getSystemService(SensorManager::class.java)?.unregisterListener(tiltListener)
        soundJob?.cancel()
        soundJob = null
    }

    @SuppressLint("MissingPermission") // Checked by micGranted() before starting.
    private fun startSound() {
        if (soundJob?.isActive == true) return
        soundStabilizer = LevelStabilizer(SOUND_HOLD_MS)
        soundJob = lifecycleScope.launch(Dispatchers.IO) {
            val rate = 16_000
            val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, rate))
            } catch (e: Exception) {
                null
            }
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                record?.release()
                withContext(Dispatchers.Main) { hint.setText(R.string.live_no_mic) }
                return@launch
            }
            // Audio is only measured for loudness, never stored or sent anywhere.
            val buffer = ShortArray(rate / 10)
            var smoothed = -90f
            try {
                record.startRecording()
                while (isActive) {
                    val n = record.read(buffer, 0, buffer.size)
                    if (n <= 0) continue
                    val db = LiveLevels.rmsDb(buffer, n)
                    smoothed = if (db > smoothed) 0.6f * db + 0.4f * smoothed else 0.15f * db + 0.85f * smoothed
                    val value = smoothed
                    withContext(Dispatchers.Main) { onSound(value) }
                }
            } finally {
                record.stop()
                record.release()
            }
        }
    }

    private fun onSound(db: Float) {
        val sensitivity = prefs.liveSoundSensitivity / 100f
        val raw = LiveLevels.fromSound(db, sensitivity, soundStabilizer.current)
        soundStabilizer.feed(raw, now())?.let { onLevel(it) }
    }

    // --- Sending ---

    private fun onLevel(level: Int) {
        val controller = remoteController
        if (!controller.hasPermission() || !controller.isBluetoothOn()) {
            // One prompt per few seconds, not one per touch event.
            if (now() - lastGateAt > GATE_INTERVAL_MS) {
                lastGateAt = now()
                gate.run(needsBluetooth = true) {}
            }
            return
        }
        pad.level = level
        recorder.record(now(), level)
        pendingLevel = level
        val wait = SEND_INTERVAL_MS - (now() - lastSendAt)
        handler.removeCallbacks(flushRunnable)
        if (wait <= 0) flush() else handler.postDelayed(flushRunnable, wait)
    }

    /** Sends the latest level, at most every [SEND_INTERVAL_MS]. */
    private fun flush() {
        val level = pendingLevel ?: return
        pendingLevel = null
        if (level == sentLevel && isLiveSession()) return
        sentLevel = level
        lastSendAt = now()
        val command = if (level == LiveLevels.PAUSED) 0 else Command.mode(level).code
        RemoteCommands.start(this, ProgramSpec.Live(command))
    }

    private fun stopLive() {
        handler.removeCallbacks(flushRunnable)
        pendingLevel = null
        sentLevel = -1
        pad.level = null
        recorder.record(now(), LiveLevels.PAUSED)
        if (isLiveSession()) RemoteCommands.stop(this)
    }

    private fun isLiveSession(): Boolean = when (val phase = SessionStore.phase) {
        is SessionPhase.Active -> phase.title == LIVE_TITLE
        is SessionPhase.Paused -> phase.title == LIVE_TITLE
        else -> false
    }

    // --- Recording ---

    private fun toggleRecording() {
        if (recorder.isRecording) {
            finishRecording()
        } else {
            recorder.start(now(), pad.level ?: LiveLevels.PAUSED)
            recordButton.setIconResource(R.drawable.ic_stop)
            handler.post(recordTicker)
        }
    }

    private fun finishRecording() {
        val steps = recorder.stop(now())
        handler.removeCallbacks(recordTicker)
        recordButton.setText(R.string.live_record)
        recordButton.setIconResource(R.drawable.ic_record)
        if (steps.none { !it.isPause }) {
            Toast.makeText(this, R.string.live_nothing_recorded, Toast.LENGTH_SHORT).show()
            return
        }
        val store = ProgramStore(this)
        val suggested = getString(R.string.recording_name, store.all().size + 1)
        Dialogs.text(this, getString(R.string.save_recording), suggested, getString(R.string.program_name)) { name ->
            val spec = ProgramSpec.Custom(name.ifBlank { suggested }, steps, repeat = 1)
            if (spec.validate() == null) {
                store.save(null, spec)
                Toast.makeText(this, R.string.recording_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val LIVE_TITLE = "Live"
        const val SEND_INTERVAL_MS = 250L
        const val TILT_HOLD_MS = 250L
        const val SOUND_HOLD_MS = 400L
        const val LOW_PASS = 0.15f
        const val GATE_INTERVAL_MS = 3_000L
    }
}
