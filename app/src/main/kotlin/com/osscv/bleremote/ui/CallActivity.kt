package com.osscv.bleremote.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.core.LanServer
import com.osscv.bleremote.share.Joined
import com.osscv.bleremote.share.SharedSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Video and voice with the people who joined, or with the phone this one controls. Picture
 * and sound go straight from device to device; only this screen uses camera and
 * microphone, and leaving it ends the call. STOP stays on the screen.
 */
class CallActivity : BaseActivity() {

    private val joined by lazy { intent.getBooleanExtra(EXTRA_JOINED, false) }
    private var web: WebView? = null
    private lateinit var stop: StopButton
    private var over = false

    private val asked = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        stop = findViewById(R.id.stop_button)
        stop.setOnClickListener {
            it.stopTap()
            onStopKey()
        }
        if (joined) {
            findViewById<LinearLayout>(R.id.call_controls).buttons(
                makeButton(getString(R.string.guide_less), kind = Kind.TONAL) { step(-1) },
                makeButton(getString(R.string.guide_pause), kind = Kind.TONAL) { Joined.send { it.level(0) } },
                makeButton(getString(R.string.guide_more), kind = Kind.TONAL) { step(1) },
                top = 8,
            )
        }
        lifecycleScope.launch {
            while (true) {
                stop.state = state()
                delay(500)
            }
        }
        val missing = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filterNot(::has)
        // Without them this side can still watch and listen.
        if (missing.isEmpty()) begin() else asked.launch(missing.toTypedArray())
    }

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun state(): StopButton.State = if (joined) {
        when (Joined.view.value.state?.kind) {
            "running", "paused" -> StopButton.State.PLAYING
            "stopping" -> StopButton.State.STOPPING
            else -> StopButton.State.IDLE
        }
    } else if (SessionStore.isActive) StopButton.State.PLAYING else StopButton.State.IDLE

    private fun step(by: Int) {
        val s = Joined.view.value.state ?: return
        val now = s.level ?: 0
        Joined.send { it.level((now + by).coerceIn(if (now == 0) 0 else 1, s.maxLevel)) }
    }

    override fun onStart() {
        super.onStart()
        if (joined) Joined.watchers++
    }

    override fun onStop() {
        if (joined) Joined.watchers--
        super.onStop()
        // Android takes the camera away in the background; ending the call says so clearly.
        if (web != null) finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun begin() {
        if (over || web != null) return
        val view = runCatching { WebView(this) }.getOrNull()
        if (view == null) {
            Dialogs.message(this, getString(R.string.call_title), getString(R.string.call_no_webview))
            return
        }
        web = view
        Situation.ownCall = true
        if (!joined) SharedSession.current?.call = true
        getSystemService(AudioManager::class.java).isSpeakerphoneOnCompat = true
        view.setBackgroundColor(0xFF0D0B14.toInt())
        view.settings.apply {
            javaScriptEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        view.webViewClient = OwnPage()
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                val allowed = request.resources.filter {
                    it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && has(Manifest.permission.CAMERA) ||
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && has(Manifest.permission.RECORD_AUDIO)
                }
                if (allowed.isEmpty() || request.origin.host != HOST) request.deny() else request.grant(allowed.toTypedArray())
            }
        }
        view.addJavascriptInterface(Bridge(), "Phone")
        findViewById<FrameLayout>(R.id.call_frame).addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.loadUrl("https://$HOST/call.html")
    }

    /** Only the app's own files; nothing else can be opened here. */
    private inner class OwnPage : WebViewClient() {
        private var started = false

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val type = FILES[request.url.path?.drop(1)].takeIf { request.url.host == HOST }
                ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
            val headers = mapOf("Content-Security-Policy" to "default-src 'none'; style-src 'unsafe-inline'; script-src 'self'; font-src 'self'")
            return WebResourceResponse(type, "utf-8", 200, "OK", headers, LanServer.file(request.url.path!!.drop(1)).inputStream())
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (started) return
            started = true
            lifecycleScope.launch {
                val ice = withContext(Dispatchers.IO) { iceServers() }
                val options = buildJsonObject {
                    put("host", !joined)
                    putJsonObject("media") {
                        put("audio", has(Manifest.permission.RECORD_AUDIO))
                        put("video", has(Manifest.permission.CAMERA))
                    }
                    put("ice", ice)
                }
                run("begin($options)")
                passNotes()
            }
        }
    }

    /** How the two sides find each other when they are not on the same network; from the person's own server only. */
    private fun iceServers(): JsonArray {
        val url = (if (joined) Joined.client?.iceUrl else SharedSession.current?.iceUrl()) ?: return JsonArray(emptyList())
        return runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            c.inputStream.bufferedReader().use { Json.parseToJsonElement(it.readText().take(20_000)).jsonObject["iceServers"] as JsonArray }
        }.getOrDefault(JsonArray(emptyList()))
    }

    private suspend fun passNotes() {
        while (!over) {
            if (joined) {
                val c = Joined.client ?: return finish()
                withContext(Dispatchers.IO) { runCatching { c.notes(emptyList()) }.getOrNull() }?.forEach { take(it, 0, "") }
            } else {
                val share = SharedSession.current ?: return finish()
                val names = SharedSession.state.value?.guests.orEmpty().associate { it.id to it.name }
                share.callNotes().forEach { (from, note) -> take(note, from, names[from].orEmpty()) }
            }
            delay(600)
        }
    }

    private fun take(note: String, from: Int, name: String) = run("take(${JsonPrimitive(note)}, $from, ${JsonPrimitive(name)})")

    private fun run(script: String) {
        // These two end a line in older JavaScript, but not in JSON.
        web?.evaluateJavascript(script.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029"), null)
    }

    private inner class Bridge {
        @JavascriptInterface
        fun send(to: Int, note: String) {
            if (joined) runCatching { Joined.client?.notes(listOf(note)) }.getOrNull()?.forEach { n -> runOnUiThread { take(n, 0, "") } } else SharedSession.current?.callNote(to, note)
        }

        @JavascriptInterface
        fun ended(why: String) = runOnUiThread {
            if (over) return@runOnUiThread
            if (why.isNotEmpty()) android.widget.Toast.makeText(this@CallActivity, why, android.widget.Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun finish() {
        if (!over) {
            over = true
            // Tells the others; the page is closed a moment later.
            run("finish()")
            Situation.ownCall = false
            if (!joined) SharedSession.current?.call = false
            getSystemService(AudioManager::class.java).isSpeakerphoneOnCompat = false
            val view = web
            web = null
            view?.postDelayed({
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }, 600)
        }
        super.finish()
    }

    override fun onDestroy() {
        if (!over) finish()
        super.onDestroy()
    }

    override fun onStopKey(): Boolean {
        if (SessionStore.isActive) RemoteCommands.stop(this)
        if (joined) Joined.stop { if (!isFinishing) Dialogs.message(this, getString(R.string.stop), getString(R.string.join_stop_failed)) }
        return true
    }

    @Suppress("DEPRECATION") // Its replacement needs Android 12; this works on all.
    private var AudioManager.isSpeakerphoneOnCompat: Boolean
        get() = isSpeakerphoneOn
        set(value) {
            isSpeakerphoneOn = value
        }

    companion object {
        /** Never looked up: every file comes from the app itself. */
        private const val HOST = "call.ble-remote.invalid"
        private const val EXTRA_JOINED = "joined"
        private val FILES = mapOf("call.html" to "text/html", "call.js" to "text/javascript", "phone.js" to "text/javascript", "jakarta-semibold.woff2" to "font/woff2")

        /** [joined]: this phone controls the other one; otherwise people joined here. */
        fun open(context: Context, joined: Boolean) = context.startActivity(Intent(context, CallActivity::class.java).putExtra(EXTRA_JOINED, joined))
    }
}
