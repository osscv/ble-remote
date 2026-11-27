package com.example.bleremote.control

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.SessionState
import com.example.bleremote.remoteController
import com.example.bleremote.service.RunService
import kotlinx.coroutines.flow.StateFlow

/**
 * Public entry point for controlling a session. The UI uses only this; a future
 * remote bridge can call the same functions. All work happens in [RunService].
 */
object RemoteCommands {

    val state: StateFlow<SessionState> get() = SessionStore.state

    /**
     * Starts advertising [command] under [plan], replacing any running session.
     * [deviceId] defaults to the one saved in Settings.
     */
    fun start(context: Context, command: Command, plan: RunPlan, deviceId: DeviceId? = null) {
        val intent = Intent(context, RunService::class.java)
            .setAction(RunService.ACTION_START)
            .putExtra(RunService.EXTRA_COMMAND, command.code)
            .putExtra(RunService.EXTRA_RUN_MINUTES, plan.runMinutes)
            .putExtra(RunService.EXTRA_PAUSE_MINUTES, plan.pauseMinutes)
        if (deviceId != null) intent.putExtra(RunService.EXTRA_DEVICE_ID, deviceId.hex)
        launch(context, intent)
    }

    /** Ends any session: STOP is advertised for about 3 seconds, then advertising stops. */
    fun stop(context: Context) {
        launch(context, Intent(context, RunService::class.java).setAction(RunService.ACTION_STOP))
    }

    private fun launch(context: Context, intent: Intent) {
        // Without this permission the connectedDevice foreground service cannot start
        // (Android 14+) and advertising would fail anyway (Android 12+).
        if (!context.remoteController.hasPermission()) {
            SessionStore.setError(LegacyAdvertiser.ERROR_PERMISSION)
            return
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: IllegalStateException) {
            // E.g. ForegroundServiceStartNotAllowedException when called from the background.
            SessionStore.setError("Could not start: ${e.message}")
        } catch (e: SecurityException) {
            SessionStore.setError("Could not start: ${e.message}")
        }
    }
}
