package com.osscv.bleremote.auto

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.osscv.bleremote.core.AutoTrigger
import com.osscv.bleremote.core.CadenceMeter
import com.osscv.bleremote.core.HoldTrigger
import com.osscv.bleremote.core.NoiseLevel
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.sense.LoudnessMeter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Waits for noise or walking and says when it begins and ends. Owned by the run service
 * while waiting; STOP and auto-stop end the waiting too, so nothing starts again after
 * someone has stopped it.
 */
class AutoStart(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onChange: (HoldTrigger.Change) -> Unit,
    /** Walking level (1..9) while "follow my pace" is on. */
    private val onPace: (Int) -> Unit,
    private val onFailed: () -> Unit,
) {
    data class State(
        val trigger: AutoTrigger,
        /** When the waiting ends by itself (monotonic ms). */
        val untilMs: Long,
        /** The trigger is active right now. */
        val active: Boolean = false,
        /** 0..100 loudness, or steps per minute. */
        val reading: Int = 0,
    )

    private val prefs = Prefs(context)
    private var job: Job? = null
    private var trigger = HoldTrigger(1_000, 10_000)
    private val cadence = CadenceMeter()
    private var lastPace = 0
    private var lastRead = 0L

    private val steps = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val t = now()
            cadence.feed(event.values[0], event.values[1], event.values[2], t)
            if (t - lastRead < READ_GAP_MS) return
            lastRead = t
            val pace = cadence.stepsPerMinute(t)
            feed(pace >= CadenceMeter.WALKING_SPM, pace)
            if (trigger.isOn && prefs.autoFollowPace) {
                val level = CadenceMeter.level(pace)
                if (level > 0 && level != lastPace) {
                    lastPace = level
                    onPace(level)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun start(kind: AutoTrigger, untilMs: Long) {
        stop()
        mutable.value = State(kind, untilMs)
        when (kind) {
            AutoTrigger.NOISE -> {
                trigger = HoldTrigger(onHoldMs = 700, offHoldMs = prefs.autoQuietSeconds * 1000L)
                job = scope.launch {
                    val worked = LoudnessMeter.run { db ->
                        feed(db >= NoiseLevel.thresholdDb(prefs.autoNoiseSensitivity), NoiseLevel.percent(db))
                    }
                    if (!worked) onFailed()
                }
            }
            AutoTrigger.WALKING -> {
                trigger = HoldTrigger(onHoldMs = 1_500, offHoldMs = prefs.autoQuietSeconds * 1000L)
                val sensors = context.getSystemService(SensorManager::class.java)
                val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (accelerometer == null || !sensors.registerListener(steps, accelerometer, SensorManager.SENSOR_DELAY_GAME)) onFailed()
            }
        }
    }

    private fun feed(active: Boolean, reading: Int) {
        val state = mutable.value ?: return
        val change = trigger.feed(active, now())
        if (change != null || reading != state.reading) mutable.value = state.copy(active = trigger.isOn, reading = reading)
        if (change != null) {
            lastPace = 0
            onChange(change)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        context.getSystemService(SensorManager::class.java)?.unregisterListener(steps)
        trigger.reset()
        lastPace = 0
        mutable.value = null
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        private const val READ_GAP_MS = 200L
        private val mutable = MutableStateFlow<State?>(null)

        /** What it is waiting for, or null. */
        val state: StateFlow<State?> = mutable.asStateFlow()
    }
}
