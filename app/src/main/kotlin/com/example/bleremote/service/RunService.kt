package com.example.bleremote.service

import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.bleremote.R
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.AdvertisingFormat
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.LiveWave
import com.example.bleremote.core.ProgramCodec
import com.example.bleremote.core.ProgramLength
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.ShakeDetector
import com.example.bleremote.core.Step
import com.example.bleremote.core.StepCursor
import com.example.bleremote.core.WaveEvent
import com.example.bleremote.core.WaveStep
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Foreground service that plays programs step by step, so timers keep working with the
 * screen off. Commands arrive as intents (see RemoteCommands).
 *
 * STOP is sent when a program ends, when the session limit is reached, when STOP is
 * requested, and when the service is destroyed with a session still open.
 */
class RunService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { remoteController }
    private lateinit var prefs: Prefs
    private lateinit var wakeLock: PowerManager.WakeLock

    private var sessionJob: Job? = null
    private var sessionDeviceId: DeviceId? = null

    /** True from the first command until the session has been closed with STOP. */
    private var sessionOpen = false

    /** Monotonic time at which the session limit forces a stop; kept across program switches. */
    private var limitAt: Long? = null

    private var receiverRegistered = false
    private var lastWakeRefresh = 0L

    private class LimitReached : Exception()

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    val phase = SessionStore.phase
                    val id = sessionDeviceId
                    if (phase is SessionPhase.Active && id != null) {
                        controller.send(id, phase.command) // Resume the packet.
                    } else {
                        SessionStore.setError(null)
                    }
                }
                BluetoothAdapter.STATE_OFF -> SessionStore.setError(LegacyAdvertiser.ERROR_BLUETOOTH_OFF)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BleRemote:timer")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) handleStart(intent) else handleStop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        scope.cancel()
        unregisterBluetoothReceiver()
        unregisterEnvironment()
        releaseWakeLock()
        SessionStore.setLimit(null)
        if (sessionOpen) {
            // Destroyed with a session open: still send STOP. Runs in the app-wide
            // controller scope, so it is not cancelled with this service.
            sessionOpen = false
            val job = controller.sendStop(sessionDeviceId ?: prefs.deviceId)
            SessionStore.setPhase(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
            job.invokeOnCompletion {
                if (SessionStore.phase is SessionPhase.Stopping) SessionStore.setPhase(SessionPhase.Idle)
            }
        } else if (SessionStore.phase !is SessionPhase.Stopping) {
            SessionStore.setPhase(SessionPhase.Idle)
        }
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val program = ProgramCodec.decode(intent.getStringExtra(EXTRA_PROGRAM))?.takeIf { it.validate() == null }
        if (program == null) {
            handleStop()
            return
        }
        val deviceId = DeviceId.parse(intent.getStringExtra(EXTRA_DEVICE_ID)) ?: prefs.deviceId
        // The notification is replaced by the first step right away.
        if (!goForeground(SessionPhase.Idle)) {
            stopSelf()
            return
        }
        startSession(program, deviceId)
    }

    private fun handleStop() {
        val foreground = goForeground(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
        sessionJob?.cancel()
        limitAt = null
        SessionStore.setLimit(null)
        val deviceId = sessionDeviceId ?: prefs.deviceId
        if (!foreground) {
            // Without foreground status there is no point keeping the service alive.
            sessionOpen = false
            controller.sendStop(deviceId)
            finishSession()
            return
        }
        sessionOpen = true
        sessionJob = scope.launch {
            runStopSequence(deviceId)
            finishSession()
        }
    }

    private fun startSession(program: ProgramSpec, deviceId: DeviceId) {
        sessionJob?.cancel()
        sessionDeviceId = deviceId
        // The wave keeps its history while switching programs within one session.
        if (!sessionOpen) waveHistory.clear()
        sessionOpen = true
        SessionStore.setError(null)
        SessionStore.setNotice(null)
        registerBluetoothReceiver()
        registerEnvironment()

        // The limit starts with the first command and survives switching modes or programs,
        // so it cannot be extended by tapping another button.
        val currentLimit = limitAt
        if (currentLimit == null || currentLimit <= now()) {
            val maxMinutes = prefs.maxSessionMinutes
            limitAt = if (maxMinutes > 0) now() + maxMinutes * 60_000L else null
        }
        SessionStore.setLimit(limitAt)

        val title = program.title
        val programStart = now()
        SessionStore.setProgramTimes(programStart, ProgramLength.seconds(program)?.let { programStart + it * 1_000L })
        val steps = StepCursor(program.expand(Random.Default))
        cursor = steps
        sessionJob = scope.launch {
            try {
                while (true) {
                    val step = steps.next() ?: break
                    when (step) {
                        is Step.Send -> {
                            controller.send(deviceId, step.command)
                            val start = now()
                            val end = step.durationMs?.let { start + it }
                            publish(SessionPhase.Active(step.command, start, end, title, step.progress), waveAt(start, step, end))
                            if (end == null) waitIndefinitely() else waitUntil(end)
                        }
                        is Step.Pause -> {
                            val start = now()
                            controller.sendStop(deviceId)
                            val duration = step.durationMs
                            if (duration == null) {
                                // Live control: silent until the next command.
                                publish(SessionPhase.Paused(null, title, step.progress, startedAtMs = start), waveAt(start, step, null))
                                waitIndefinitely()
                            } else {
                                val end = start + max(duration, AdvertisingFormat.STOP_DURATION_MS)
                                publish(SessionPhase.Paused(end, title, step.progress, startedAtMs = start), waveAt(start, step, end))
                                waitUntil(end)
                            }
                        }
                    }
                }
            } catch (_: LimitReached) {
                limitAt = null
                SessionStore.setLimit(null)
                val minutes = prefs.maxSessionMinutes
                SessionStore.setNotice("Stopped automatically at the $minutes-minute session limit")
            }
            runStopSequence(deviceId)
            finishSession()
        }
    }

    /** Advertises STOP for about 3 seconds, then stops advertising. */
    private suspend fun runStopSequence(deviceId: DeviceId) {
        keepAwake()
        val job = controller.sendStop(deviceId)
        val start = now()
        val end = start + AdvertisingFormat.STOP_DURATION_MS
        cursor = null
        SessionStore.setProgramTimes(null, null)
        recordLevel(start, 0)
        publish(SessionPhase.Stopping(end, startedAtMs = start), LiveWave(waveHistory.toList(), end, emptyList(), endsAfterUpcoming = true))
        job.join()
    }

    private fun finishSession() {
        sessionJob = null
        sessionOpen = false
        cursor = null
        waveHistory.clear()
        limitAt = null
        SessionStore.setLimit(null)
        SessionStore.setPhase(SessionPhase.Idle)
        unregisterBluetoothReceiver()
        unregisterEnvironment()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Suspends until the monotonic clock reaches [deadline], holding a wake lock.
     * Throws [LimitReached] if the session limit comes first.
     */
    private suspend fun waitUntil(deadline: Long) {
        while (true) {
            val t = now()
            val cap = limitAt
            if (cap != null && t >= cap) throw LimitReached()
            if (t >= deadline) return
            keepAwake()
            val next = if (cap != null) min(deadline, cap) else deadline
            delay((next - t).coerceIn(1, TICK_MS))
        }
    }

    /** For steps without an end: wait for the session limit, or forever if there is none. */
    private suspend fun waitIndefinitely() {
        val cap = limitAt
        if (cap != null) {
            waitUntil(Long.MAX_VALUE)
        } else {
            releaseWakeLock() // Nothing time-based happens; advertising runs in the radio.
            awaitCancellation()
        }
    }

    private fun keepAwake() {
        val t = now()
        if (!wakeLock.isHeld || t - lastWakeRefresh > WAKE_REFRESH_MS) {
            wakeLock.acquire(WAKE_TIMEOUT_MS)
            lastWakeRefresh = t
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    // --- The animated wave: what was played, what plays now, and what comes next ---

    private val waveHistory = ArrayDeque<WaveEvent>()
    private var cursor: StepCursor? = null

    private fun recordLevel(at: Long, level: Int) {
        if (waveHistory.lastOrNull()?.level != level) waveHistory.addLast(WaveEvent(at, level))
        // Keep the last event before the window so the wave starts at the right level.
        while (waveHistory.size > 2 && waveHistory[1].atMs < at - WAVE_HISTORY_MS) waveHistory.removeFirst()
        while (waveHistory.size > WAVE_MAX_EVENTS) waveHistory.removeFirst()
    }

    private fun waveAt(start: Long, step: Step, end: Long?): LiveWave {
        recordLevel(start, LiveWave.levelOf(step))
        val steps = cursor
        val upcoming = if (end == null || steps == null) emptyList() else steps.peek(WAVE_PEEK_STEPS, WAVE_PEEK_MS)
        return LiveWave(
            history = waveHistory.toList(),
            currentEndsAtMs = end,
            upcoming = upcoming.map {
                // Pauses last at least as long as the STOP packet, as in the loop above.
                val ms = if (it is Step.Pause) it.durationMs?.let { d -> max(d, AdvertisingFormat.STOP_DURATION_MS) } else it.durationMs
                WaveStep(LiveWave.levelOf(it), ms)
            },
            endsAfterUpcoming = end != null && steps?.peekedAll == true,
        )
    }

    private fun publish(phase: SessionPhase, wave: LiveWave? = null) {
        SessionStore.setPhase(phase, wave)
        try {
            getSystemService(NotificationManager::class.java)
                .notify(RunNotifications.ID, RunNotifications.build(this, phase, SessionStore.state.value.programEndsAtMs))
        } catch (_: SecurityException) {
            // Notifications not allowed; the in-app status still updates.
        }
    }

    private fun goForeground(phase: SessionPhase): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, RunNotifications.ID, RunNotifications.build(this, phase), type)
        true
    } catch (e: Exception) {
        SessionStore.setError("Could not start the run service: ${e.message}")
        false
    }

    private fun registerBluetoothReceiver() {
        if (receiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterBluetoothReceiver() {
        if (!receiverRegistered) return
        unregisterReceiver(bluetoothReceiver)
        receiverRegistered = false
    }

    // --- Environment: shake to STOP, STOP when the screen turns off ---

    private val shakeDetector = ShakeDetector()
    private var shakeRegistered = false
    private var screenOffRegistered = false

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val v = event.values
            if (shakeDetector.feed(v[0], v[1], v[2], now())) stopBecause(R.string.notice_shake)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stopBecause(R.string.notice_screen_off)
    }

    private fun stopBecause(reason: Int) {
        if (!sessionOpen || SessionStore.phase is SessionPhase.Stopping) return
        vibrate()
        handleStop()
        SessionStore.setNotice(getString(reason))
    }

    private fun registerEnvironment() {
        if (prefs.shakeToStop && !shakeRegistered) {
            val sensors = getSystemService(SensorManager::class.java)
            val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accelerometer != null) {
                shakeRegistered = sensors.registerListener(shakeListener, accelerometer, SensorManager.SENSOR_DELAY_UI)
            }
        }
        if (prefs.stopOnScreenOff && !screenOffRegistered) {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenOffRegistered = true
        }
    }

    private fun unregisterEnvironment() {
        if (shakeRegistered) {
            getSystemService(SensorManager::class.java)?.unregisterListener(shakeListener)
            shakeRegistered = false
        }
        if (screenOffRegistered) {
            unregisterReceiver(screenOffReceiver)
            screenOffRegistered = false
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        const val ACTION_START = "com.example.bleremote.action.START"
        const val ACTION_STOP = "com.example.bleremote.action.STOP"
        const val EXTRA_PROGRAM = "program"
        const val EXTRA_DEVICE_ID = "device_id"

        private const val TICK_MS = 1_000L
        private const val WAVE_HISTORY_MS = 15 * 60_000L
        private const val WAVE_MAX_EVENTS = 400
        private const val WAVE_PEEK_STEPS = 80
        private const val WAVE_PEEK_MS = 10 * 60_000L
        private const val WAKE_REFRESH_MS = 30_000L
        private const val WAKE_TIMEOUT_MS = 120_000L
    }
}
