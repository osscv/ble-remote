package com.osscv.bleremote.sense

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import com.osscv.bleremote.core.PhoneBuzz

/** Plays levels on the phone's own vibration motor, for use without a device. */
class PhoneBuzzer(context: Context) {
    @Suppress("DEPRECATION") // getSystemService(Vibrator) still returns the default motor.
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)
    private var playing = 0

    val available: Boolean get() = vibrator?.hasVibrator() == true

    /** Vibrates at [level] (1..9) until the next call; 0 stops. */
    fun level(level: Int) {
        if (level == playing) return
        playing = level
        val v = vibrator ?: return
        v.cancel()
        if (level <= 0) return
        val effect = if (v.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(longArrayOf(1_000, 1_000), intArrayOf(PhoneBuzz.amplitude(level), PhoneBuzz.amplitude(level)), 0)
        } else {
            val (on, off) = PhoneBuzz.pattern(level)
            if (off == 0L) VibrationEffect.createWaveform(longArrayOf(0, 1_000, 0), 1) else VibrationEffect.createWaveform(longArrayOf(0, on, off), 1)
        }
        play(v, effect)
    }

    /** One short buzz, for games. */
    fun tick(ms: Long, strength: Int) {
        val v = vibrator ?: return
        playing = -1
        play(v, VibrationEffect.createOneShot(ms, if (v.hasAmplitudeControl()) strength.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE))
    }

    fun stop() {
        playing = 0
        vibrator?.cancel()
    }

    private fun play(v: Vibrator, effect: VibrationEffect) {
        // "Media" keeps it going with the screen off and follows the phone's vibration settings.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        }
    }
}
