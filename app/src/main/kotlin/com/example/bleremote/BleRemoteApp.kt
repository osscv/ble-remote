package com.example.bleremote

import android.app.Application
import android.content.Context
import com.example.bleremote.control.RemoteController
import com.example.bleremote.service.RunNotifications
import com.google.android.material.color.DynamicColors

class BleRemoteApp : Application() {

    /** App-wide controller; outlives activities and the service so STOP can always finish. */
    val controller: RemoteController by lazy { RemoteController(this) }

    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        RunNotifications.createChannel(this)
    }
}

val Context.remoteController: RemoteController
    get() = (applicationContext as BleRemoteApp).controller
