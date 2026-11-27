package com.example.bleremote.surfaces

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService

/** Refreshes the home-screen widget and Quick Settings tile after a state or settings change. */
object Surfaces {
    fun update(context: Context) {
        RemoteWidget.updateAll(context)
        try {
            TileService.requestListeningState(context, ComponentName(context, RemoteTileService::class.java))
        } catch (_: RuntimeException) {
            // The tile is not added or the system refused; it refreshes when shown.
        }
    }
}
