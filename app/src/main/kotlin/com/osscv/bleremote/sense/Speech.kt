package com.osscv.bleremote.sense

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.data.AppLanguage
import java.util.Locale

/**
 * Listens for speech and hands over what was said. Uses the phone's on-device recogniser
 * when it has one; otherwise the phone's normal speech service, asked to stay offline.
 * Main thread only.
 */
class SpeechListener(
    private val context: Context,
    /** Keep listening after each phrase until [stop]. */
    private val continuous: Boolean,
    private val onText: (String) -> Unit,
    /** 0..100 loudness while listening. */
    private val onLoudness: (Int) -> Unit = {},
    private val onState: (listening: Boolean) -> Unit = {},
    private val language: String = AppLanguage.speech,
) : RecognitionListener {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var wanted = false
    private var muted = false
    private var failures = 0
    private val again = Runnable { listen() }

    fun start() {
        wanted = true
        failures = 0
        listen()
    }

    fun stop() {
        wanted = false
        handler.removeCallbacks(again)
        recognizer?.destroy()
        recognizer = null
        onState(false)
    }

    /** While the phone itself is speaking, so it does not hear itself. */
    fun mute(value: Boolean) {
        if (muted == value) return
        muted = value
        if (value) recognizer?.cancel() else if (wanted) restart(300)
    }

    private fun listen() {
        if (!wanted || muted) return
        val r = recognizer ?: create().also { recognizer = it }
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
        )
        onState(true)
    }

    private fun create(): SpeechRecognizer {
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        r.setRecognitionListener(this)
        return r
    }

    private fun restart(delayMs: Long) {
        handler.removeCallbacks(again)
        handler.postDelayed(again, delayMs)
    }

    private fun texts(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()

    override fun onResults(results: Bundle?) {
        failures = 0
        texts(results).firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
        if (continuous && wanted) restart(150) else stop()
    }

    /** "Stop" must not wait for the end of the sentence. */
    override fun onPartialResults(partialResults: Bundle?) {
        if (!continuous) return
        val text = texts(partialResults).firstOrNull() ?: return
        if (com.osscv.bleremote.core.VoiceCommands().read(text) == com.osscv.bleremote.core.VoiceAction.Stop) {
            recognizer?.cancel()
            onText(text)
            if (wanted) restart(400)
        }
    }

    override fun onError(error: Int) {
        if (!wanted) return
        val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        if (!continuous) {
            stop()
            return
        }
        if (quiet) {
            restart(200)
            return
        }
        // Start afresh, a little later each time, and give up when it clearly does not work.
        failures++
        recognizer?.destroy()
        recognizer = null
        if (failures > 6) stop() else restart(500L * failures)
    }

    override fun onRmsChanged(rmsdB: Float) = onLoudness(((rmsdB + 2f) * 8f).toInt().coerceIn(0, 100))
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    companion object {
        fun available(context: Context): Boolean =
            SpeechRecognizer.isRecognitionAvailable(context) ||
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

        /** Speech stays on the phone for certain. */
        fun onDevice(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
}

/** Says lines aloud with the phone's own voice. */
class Speaker(context: Context, private val onSpeaking: (Boolean) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var ready = false
    private var waiting: String? = null
    private var rate = 1f
    private var pitch = 1f
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> handler.post { onReady(status) } }

    private fun onReady(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        if (tts.setLanguage(Lang.locale) < TextToSpeech.LANG_AVAILABLE) tts.language = Locale.getDefault()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = handler.post { onSpeaking(true) }.let {}
            override fun onDone(utteranceId: String?) = handler.post { onSpeaking(false) }.let {}

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = handler.post { onSpeaking(false) }.let {}
        })
        ready = true
        tone(rate, pitch)
        waiting?.let(::say)
        waiting = null
    }

    fun say(text: String) {
        if (!ready) {
            waiting = text
            return
        }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "line")
    }

    /** How it speaks: 1 is normal for both. */
    fun tone(rate: Float, pitch: Float) {
        this.rate = rate
        this.pitch = pitch
        if (ready) {
            tts.setSpeechRate(rate)
            tts.setPitch(pitch)
        }
    }

    fun quiet() {
        waiting = null
        if (ready) tts.stop()
        onSpeaking(false)
    }

    fun close() = tts.shutdown()
}
