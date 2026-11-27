package com.example.bleremote

import android.app.Application
import android.content.Context
import com.example.bleremote.control.RemoteController
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.security.AppLock
import com.example.bleremote.service.RunNotifications
import com.example.bleremote.surfaces.Surfaces
import com.google.android.material.color.DynamicColors
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class BleRemoteApp : Application() {

    /** App-wide controller; outlives activities and the service so STOP can always finish. */
    val controller: RemoteController by lazy { RemoteController(this) }

    private val appScope = MainScope()

    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        RunNotifications.createChannel(this)
        AppLock.init()

        // Keep the widget and tile in step with the session (only on real changes, not ticks).
        appScope.launch {
            SessionStore.state
                .map { surfaceKey(it.phase) }
                .distinctUntilChanged()
                .drop(1)
                .collect { Surfaces.update(this@BleRemoteApp) }
        }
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
