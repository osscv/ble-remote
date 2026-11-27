package com.example.bleremote.security

import android.content.Context
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.bleremote.data.Prefs

/**
 * App lock state. The app locks when the process starts and whenever it has been in the
 * background for longer than [GRACE_MS]. Unlocking uses fingerprint/face or the phone's
 * PIN, pattern or password.
 */
object AppLock : DefaultLifecycleObserver {

    const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    private const val GRACE_MS = 10_000L

    private var unlocked = false
    private var backgroundAt = 0L

    /** Set while a prompt is showing, so returning from it doesn't trigger another one. */
    var authInProgress = false

    /** True once the lock screen has prompted by itself; later prompts need a tap. */
    var autoPrompted = false

    fun init() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundAt = SystemClock.elapsedRealtime()
    }

    override fun onStart(owner: LifecycleOwner) {
        if (backgroundAt != 0L && SystemClock.elapsedRealtime() - backgroundAt > GRACE_MS) lock()
    }

    fun isLocked(context: Context): Boolean = Prefs(context).appLockEnabled && !unlocked

    fun unlock() {
        unlocked = true
        authInProgress = false
    }

    fun lock() {
        unlocked = false
        autoPrompted = false
    }

    /** True if the phone has a screen lock or biometrics the prompt can use. */
    fun canAuthenticate(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
}
