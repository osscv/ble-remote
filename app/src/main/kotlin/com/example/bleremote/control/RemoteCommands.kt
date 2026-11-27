package com.example.bleremote.control

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.ProgramCodec
import com.example.bleremote.core.ProgramSpec
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StartTarget
import com.example.bleremote.remoteController
import com.example.bleremote.service.RunService
import kotlinx.coroutines.flow.StateFlow

/**
 * Public entry point for controlling a session. The UI, tile, widget and scheduled start
 * use only this; a future remote bridge can call the same functions. All work happens in
 * [RunService].
 */
object RemoteCommands {

    val state: StateFlow<SessionState> get() = SessionStore.state

    /**
     * Plays [program], replacing whatever is running. [deviceId] defaults to the one in
     * Settings. Returns false if the service could not be started.
     */
    fun start(context: Context, program: ProgramSpec, deviceId: DeviceId? = null): Boolean {
        val problem = program.validate()
        if (problem != null) {
            SessionStore.setError(problem)
            return false
        }
        val intent = Intent(context, RunService::class.java)
            .setAction(RunService.ACTION_START)
            .putExtra(RunService.EXTRA_PROGRAM, ProgramCodec.encode(program))
        if (deviceId != null) intent.putExtra(RunService.EXTRA_DEVICE_ID, deviceId.hex)
        return launch(context, intent)
    }

    /** Starts a mode (with the saved timer settings) or a saved program. */
    fun start(context: Context, target: StartTarget): Boolean {
        val program = Targets.resolve(context, target)
        if (program == null) {
            SessionStore.setError("That program no longer exists")
            return false
        }
        return start(context, program)
    }

    /** Ends any session: STOP is advertised for about 3 seconds, then advertising stops. */
    fun stop(context: Context): Boolean {
        val intent = Intent(context, RunService::class.java).setAction(RunService.ACTION_STOP)
        // While a session runs the service is already in the foreground, so a plain start
        // reaches it even from the background (tile, widget, lock screen), where starting
        // a new foreground service may be refused.
        if (SessionStore.isActive && context.remoteController.hasPermission()) {
            try {
                context.startService(intent)
                return true
            } catch (_: IllegalStateException) {
                // Fall through to a foreground start.
            }
        }
        return launch(context, intent)
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        // Without this permission the connectedDevice foreground service cannot start
        // (Android 14+) and advertising would fail anyway (Android 12+).
        if (!context.remoteController.hasPermission()) {
            SessionStore.setError(LegacyAdvertiser.ERROR_PERMISSION)
            return false
        }
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: IllegalStateException) {
            // E.g. ForegroundServiceStartNotAllowedException when called from the background.
            SessionStore.setError("Could not start: ${e.message}")
            false
        } catch (e: SecurityException) {
            SessionStore.setError("Could not start: ${e.message}")
            false
        }
    }
}
