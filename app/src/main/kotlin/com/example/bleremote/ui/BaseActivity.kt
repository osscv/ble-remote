package com.example.bleremote.ui

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.data.Prefs
import com.example.bleremote.security.AppLock
import com.google.android.material.button.MaterialButton

/**
 * Base for all screens: edge-to-edge insets, the app lock overlay (with a STOP button
 * that works while locked) and FLAG_SECURE while the lock is on.
 */
abstract class BaseActivity : AppCompatActivity() {

    protected lateinit var prefs: Prefs
    private lateinit var content: View
    private lateinit var lockOverlay: View
    private lateinit var biometricPrompt: BiometricPrompt
    private var onAuthenticated: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        biometricPrompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), authCallback)
    }

    override fun setContentView(layoutResID: Int) {
        val frame = FrameLayout(this)
        content = layoutInflater.inflate(layoutResID, frame, false)
        lockOverlay = layoutInflater.inflate(R.layout.view_lock, frame, false)
        frame.addView(content)
        frame.addView(lockOverlay)
        super.setContentView(frame)
        // Pad the shared container: before Android 11, insets consumed by one child never
        // reach its siblings, so padding each child separately would miss the overlay.
        applySystemBarInsets(frame)

        lockOverlay.findViewById<MaterialButton>(R.id.unlock_button).setOnClickListener { promptUnlock() }
        // STOP never requires unlocking.
        lockOverlay.findViewById<MaterialButton>(R.id.lock_stop_button).setOnClickListener {
            RemoteCommands.stop(this)
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.appLockEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        refreshLock()
    }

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
