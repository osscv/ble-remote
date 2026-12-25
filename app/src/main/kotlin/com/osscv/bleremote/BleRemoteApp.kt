package com.osscv.bleremote

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.RemoteController
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.data.AppLanguage
import com.osscv.bleremote.data.Look
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.Sync
import com.osscv.bleremote.security.AppLock
import com.osscv.bleremote.service.RunNotifications
import com.osscv.bleremote.surfaces.Surfaces
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class BleRemoteApp : Application() {

    /** App-wide controller; outlives activities and the service so STOP can always finish. */
    val controller: RemoteController by lazy { RemoteController(this) }

    private val appScope = MainScope()

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.follow(this)
    }

    override fun onCreate() {
        super.onCreate()
        AppLanguage.follow(this)
        AppCompatDelegate.setDefaultNightMode(Prefs(this).brightness.mode)
        // The app has its own colours; wallpaper colours are a choice in Settings.
        DynamicColors.applyToActivitiesIfAvailable(
            this,
            DynamicColorsOptions.Builder().setPrecondition { _, _ -> Prefs(this).look == Look.WALLPAPER }.build(),
        )
        RunNotifications.createChannel(this)
        AppLock.init()

        // The person's own devices stay in step: when the app opens, and with what changed when it is left.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = sync()
            override fun onStop(owner: LifecycleOwner) = sync()
        })

        appScope.launch { RemoteCommands.recover(this@BleRemoteApp) }

        // Keep the widget and tile in step with the session (only on real changes, not ticks).
        appScope.launch {
            SessionStore.state
                .map { surfaceKey(it.phase) }
                .distinctUntilChanged()
                .drop(1)
                .collect { Surfaces.update(this@BleRemoteApp) }
        }
    }

    private fun sync() {
        if (Sync.isOn(this)) appScope.launch { Sync.run(this@BleRemoteApp) }
    }

    private fun surfaceKey(phase: SessionPhase): Any = when (phase) {
        is SessionPhase.Active -> Triple("active", phase.command, phase.title)
        is SessionPhase.Paused -> "paused"
        is SessionPhase.Stopping -> "stopping"
        SessionPhase.Idle -> "idle"
    }
}

val Context.remoteController: RemoteController
    get() = (applicationContext as BleRemoteApp).controller
