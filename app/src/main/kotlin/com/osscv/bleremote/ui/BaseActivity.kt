package com.osscv.bleremote.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.DoublePress
import com.osscv.bleremote.core.Interruption
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.core.Language
import com.osscv.bleremote.data.AppLanguage
import com.osscv.bleremote.data.Look
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.security.AppLock

/**
 * Base for all screens: edge-to-edge insets, the app lock overlay (with a STOP button
 * that works while locked) and FLAG_SECURE while the lock is on.
 */
abstract class BaseActivity : AppCompatActivity() {

    protected lateinit var prefs: Prefs
    private lateinit var look: Look
    private lateinit var language: Language
    private lateinit var content: View
    private lateinit var lockOverlay: View
    private lateinit var biometricPrompt: BiometricPrompt
    private var onAuthenticated: (() -> Unit)? = null
    private val volumeKeys = DoublePress()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguage.follow(this)
        language = Lang.current
        prefs = Prefs(this)
        look = prefs.look
        look.overlay?.let { theme.applyStyle(it, true) }
        // The area behind the status bar is dark in every look.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        biometricPrompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), authCallback)
    }

    override fun setContentView(layoutResID: Int) {
        val frame = FrameLayout(this)
        content = layoutInflater.inflate(layoutResID, frame, false)
        lockOverlay = layoutInflater.inflate(R.layout.view_lock, frame, false)
        frame.addView(content)
        frame.addView(lockOverlay)
        frame.addView(FocusRing(this))
        frame.background = StageDrawable.of(this)
        super.setContentView(frame)
        applySystemBarInsets(frame, listOfNotNull(content.findViewById(R.id.sheet), content.findViewById(R.id.side), lockOverlay), ::onKeyboard)

        lockOverlay.findViewById<MaterialButton>(R.id.unlock_button).setOnClickListener { promptUnlock() }
        // STOP never requires unlocking.
        lockOverlay.findViewById<StopButton>(R.id.lock_stop_button).apply {
            state = StopButton.State.PLAYING
            setOnClickListener { if (!onStopKey()) RemoteCommands.stop(context) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.look != look || Lang.current != language) {
            // Chosen in Settings since this screen was made.
            recreate()
            return
        }
        if (prefs.appLockEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        // Out of the recent apps, if the person wants that; what plays goes on.
        runCatching { getSystemService(ActivityManager::class.java).appTasks.forEach { it.setExcludeFromRecents(prefs.hideFromRecents) } }
        refreshLock()
    }

    /** Keys that work on every screen, for keyboards and TV remotes. Dialogs keep their own keys. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (event.keyCode) {
                // STOP never requires unlocking.
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MEDIA_STOP -> if (onStopKey()) return true
                KeyEvent.KEYCODE_VOLUME_DOWN -> if (prefs.guard.has(Interruption.KEYS) && volumeKeys.press(event.eventTime) && onStopKey()) {
                    if (prefs.guardCloses) RemoteCommands.close(this)
                    return true
                }
                KeyEvent.KEYCODE_SEARCH -> if (openSearch()) return true
                KeyEvent.KEYCODE_F -> if (event.isCtrlPressed && openSearch()) return true
                KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD, KeyEvent.KEYCODE_EQUALS -> if (tuneKey(Tune.STRONGER)) return true
                KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> if (tuneKey(Tune.SOFTER)) return true
                KeyEvent.KEYCODE_MEDIA_PLAY -> if (tuneKey(Tune.RESUME)) return true
                KeyEvent.KEYCODE_MEDIA_PAUSE -> if (tuneKey(Tune.PAUSE)) return true
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (tuneKey(if (SessionStore.state.value.tuned?.paused == true) Tune.RESUME else Tune.PAUSE)) return true
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> if (levelKeyAllowed() && onLevelKey(event.keyCode - KeyEvent.KEYCODE_0)) return true
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> if (levelKeyAllowed() && onLevelKey(event.keyCode - KeyEvent.KEYCODE_NUMPAD_0)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun openSearch(): Boolean {
        if (this is SearchActivity || !::content.isInitialized || content.visibility != View.VISIBLE) return false
        SearchActivity.open(this)
        return true
    }

    private fun tuneKey(what: Tune) = levelKeyAllowed() && RemoteCommands.tune(this, what)

    private fun levelKeyAllowed() = currentFocus !is EditText && ::content.isInitialized && content.visibility == View.VISIBLE

    /** Esc, the stop key, the volume key twice or STOP while locked: STOP, if something is playing. True when it was used. */
    protected open fun onStopKey(): Boolean {
        if (!SessionStore.isActive) return false
        RemoteCommands.stop(this)
        return true
    }

    /** A digit key outside a text field. True when it was used. */
    protected open fun onLevelKey(level: Int): Boolean = false

    private fun refreshLock() {
        if (!::lockOverlay.isInitialized) return
        val locked = AppLock.isLocked(this)
        content.visibility = if (locked) View.INVISIBLE else View.VISIBLE
        lockOverlay.visibility = if (locked) View.VISIBLE else View.GONE
        if (locked && !AppLock.authInProgress && !AppLock.autoPrompted) {
            AppLock.autoPrompted = true
            promptUnlock()
        }
        if (!locked) onUnlocked()
    }

    /** Called when the on-screen keyboard appears or goes away. */
    protected open fun onKeyboard(visible: Boolean) {}

    /** Called whenever the screen is (or becomes) usable. */
    protected open fun onUnlocked() {}

    private fun promptUnlock() {
        if (!AppLock.canAuthenticate(this)) {
            // The phone's screen lock was removed: the app lock cannot work any more.
            prefs.appLockEnabled = false
            AppLock.unlock()
            Toast.makeText(this, R.string.lock_unavailable, Toast.LENGTH_LONG).show()
            refreshLock()
            return
        }
        authenticate(getString(R.string.lock_prompt_title)) {
            AppLock.unlock()
            refreshLock()
        }
    }

    /** Opens [url] in the browser, or shows it where there is none (TVs). */
    protected fun openLink(url: String) = try {
        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        Dialogs.message(this, getString(R.string.about_repo), url)
    }

    /** Shows the system prompt (fingerprint/face or screen lock) and runs [onSuccess]. */
    protected fun authenticate(title: String, onSuccess: () -> Unit) {
        onAuthenticated = onSuccess
        AppLock.authInProgress = true
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(AppLock.AUTHENTICATORS)
            .build()
        biometricPrompt.authenticate(info)
    }

    private val authCallback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            AppLock.authInProgress = false
            onAuthenticated?.invoke()
            onAuthenticated = null
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            AppLock.authInProgress = false
            onAuthenticated = null
        }
    }
}
