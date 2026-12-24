package com.osscv.bleremote.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.core.DoublePress
import com.osscv.bleremote.core.FaceDown
import com.osscv.bleremote.core.Guard
import com.osscv.bleremote.core.GuardSettings
import com.osscv.bleremote.core.Interruption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** While something plays: notices calls, events, headphones coming off, the phone turned over and the volume key. */
class GuardWatch(private val context: Context, private val scope: CoroutineScope, private val settings: GuardSettings, private val onStop: (Interruption) -> Unit) {

    private val guard = Guard(settings)
    private val audio = context.getSystemService(AudioManager::class.java)
    private var job: Job? = null
    private val faceDown = FaceDown()
    private val keys = DoublePress()
    private var volume = 0

    private val headphones = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = moment(Interruption.HEADPHONES)
    }

    private val tilt = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (faceDown.feed(event.values[2], SystemClock.elapsedRealtime())) moment(Interruption.FACE_DOWN)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    /** The keys themselves only reach an open screen; elsewhere the volume going down twice tells. */
    private val volumes = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            val now = volumeNow()
            if (now < volume && keys.press(SystemClock.elapsedRealtime())) moment(Interruption.KEYS)
            volume = now
        }
    }

    fun start() {
        // A call that is on already was allowed by the person when they started.
        guard.update(Situation.now(context, settings))
        job = scope.launch {
            while (true) {
                delay(1_000)
                guard.update(Situation.now(context, settings))?.let(onStop)
            }
        }
        if (settings.has(Interruption.HEADPHONES)) {
            ContextCompat.registerReceiver(context, headphones, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        if (settings.has(Interruption.FACE_DOWN)) {
            val sensors = context.getSystemService(SensorManager::class.java)
            sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(tilt, it, SensorManager.SENSOR_DELAY_UI) }
        }
        if (settings.has(Interruption.KEYS)) {
            volume = volumeNow()
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumes)
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        if (settings.has(Interruption.HEADPHONES)) runCatching { context.unregisterReceiver(headphones) }
        context.getSystemService(SensorManager::class.java)?.unregisterListener(tilt)
        context.contentResolver.unregisterContentObserver(volumes)
    }

    private fun moment(what: Interruption) {
        guard.update(Situation.now(context, settings) + what)?.let(onStop)
    }

    private fun volumeNow() = audio?.let { it.getStreamVolume(AudioManager.STREAM_MUSIC) + it.getStreamVolume(AudioManager.STREAM_RING) } ?: 0
}
