package com.example.bleremote.surfaces

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.control.SessionStore
import com.example.bleremote.control.Targets
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile: tap to STOP while something runs, otherwise tap to start the
 * favourite. STOP works on the lock screen; starting asks to unlock the phone first.
 */
class RemoteTileService : TileService() {

    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        scope?.cancel()
        scope = MainScope().also { s -> s.launch { SessionStore.state.collect { render(it) } } }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (SessionStore.isActive) {
            act(ActionActivity.ACTION_STOP) { RemoteCommands.stop(this) }
        } else if (isLocked) {
            unlockAndRun { startFavourite() }
        } else {
            startFavourite()
        }
    }

    private fun startFavourite() {
        val controller = remoteController
        if (!controller.hasPermission() || !controller.isBluetoothOn()) {
            openFallback(ActionActivity.ACTION_FAVOURITE)
            return
        }
        act(ActionActivity.ACTION_FAVOURITE) { RemoteCommands.start(this, Prefs(this).favourite) }
    }

    /** Tries [direct]; if the system refuses a background start, goes through [ActionActivity]. */
    private fun act(action: String, direct: () -> Boolean) {
        if (!direct()) openFallback(action)
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openFallback(action: String) {
        val intent = ActionActivity.intent(this, action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 20, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun render(state: SessionState) {
        val tile = qsTile ?: return
        val prefs = Prefs(this)
        val active = state.phase !is SessionPhase.Idle
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active -> StatusFormatter.headline(state.phase, prefs.modeNames, prefs.discreetNotifications)
                prefs.discreetNotifications -> getString(R.string.tile_ready)
                else -> Targets.label(this, prefs.favourite)
            }
        }
        tile.contentDescription = if (active) getString(R.string.tile_tap_stop) else getString(R.string.tile_tap_start)
        tile.updateTile()
    }
}
