package com.osscv.bleremote.sense

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.osscv.bleremote.core.LiveLevels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Measures how loud it is around the phone, ten times a second. Audio is only measured,
 * never stored or sent anywhere.
 */
object LoudnessMeter {

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Runs until cancelled, calling [onLevel] (dBFS) on the main thread; false if there is no usable microphone. */
    @SuppressLint("MissingPermission") // Callers check allowed().
    suspend fun run(onLevel: (Float) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, RATE))
        } catch (_: Exception) {
            null
        }
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            return@withContext false
        }
        val buffer = ShortArray(RATE / 10)
        var smoothed = -90f
        try {
            record.startRecording()
            while (isActive) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) return@withContext false
                val db = LiveLevels.rmsDb(buffer, n)
                smoothed = if (db > smoothed) 0.6f * db + 0.4f * smoothed else 0.15f * db + 0.85f * smoothed
                val value = smoothed
                withContext(Dispatchers.Main) { onLevel(value) }
            }
        } catch (_: IllegalStateException) {
            return@withContext false
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        true
    }

    private const val RATE = 16_000
}
