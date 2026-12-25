package com.osscv.bleremote.control

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.osscv.bleremote.ble.LegacyAdvertiser
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.ProgramCodec
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.remoteController
import com.osscv.bleremote.service.RunService
import com.osscv.bleremote.share.Joined
import com.osscv.bleremote.share.SharedSession
import kotlinx.coroutines.flow.StateFlow

/**
 * Public entry point for controlling a session. The UI, tile, widget and scheduled start
 * use only this; a future remote bridge can call the same functions. All work happens in
 * [RunService].
 */
/** What the controls on the player do. */
enum class Tune { SOFTER, STRONGER, PAUSE, RESUME, LONGER, END_IN, WIND_DOWN }

object RemoteCommands {

    val state: StateFlow<SessionState> get() = SessionStore.state

    /** Where the next session plays, when that differs from the setting (an alarm that also uses the phone). */
    var playOnceOn: PlayOn? = null

    /**
     * Plays [program] because a person asked for it, replacing whatever is running.
     * [deviceId] defaults to the one in Settings. Returns false if the service could not
     * be started. Sources that keep sending by themselves use [open] and [update].
     */
    fun start(context: Context, program: ProgramSpec, origin: Origin = Origin.OTHER, deviceId: DeviceId? = null): Boolean =
        open(context, program, origin, deviceId) != 0L

    /**
     * Like [start], but returns the session id that [update] needs (0 if it failed).
     * [steered]: something else decides what comes next, so the player offers no controls.
     */
    fun open(context: Context, program: ProgramSpec, origin: Origin = Origin.OTHER, deviceId: DeviceId? = null, steered: Boolean = false): Long {
        val problem = program.validate()
        if (problem != null) {
            SessionStore.setError(problem)
            return 0
        }
        val intent = playIntent(context, program).putExtra(RunService.EXTRA_ORIGIN, origin.name)
        if (deviceId != null) intent.putExtra(RunService.EXTRA_DEVICE_ID, deviceId.hex)
        intent.putExtra(RunService.EXTRA_STEERED, steered)
        // It arrives a moment later; if STOP is pressed before that, it no longer counts.
        intent.putExtra(RunService.EXTRA_SESSION, SessionStore.gate.next)
        return if (launch(context, intent)) SessionStore.gate.open() else 0
    }

    /**
     * Changes what session [id] plays. Refused (false) once that session has ended for any
     * reason, so tilting, sound, the guide or a guest can never start it again.
     */
    fun update(context: Context, program: ProgramSpec, id: Long): Boolean {
        if (!SessionStore.gate.mayContinue(id) || program.validate() != null) return false
        return deliver(context, playIntent(context, program).putExtra(RunService.EXTRA_CONTINUES, id))
    }

    private fun playIntent(context: Context, program: ProgramSpec) =
        Intent(context, RunService::class.java)
            .setAction(RunService.ACTION_START)
            .putExtra(RunService.EXTRA_PROGRAM, ProgramCodec.encode(program))

    /** Starts a mode (with the saved timer settings) or a saved program. */
    fun start(context: Context, target: StartTarget, origin: Origin = Origin.OTHER): Boolean {
        val program = Targets.resolve(context, target)
        if (program == null) {
            SessionStore.setError(tr("That program no longer exists"))
            return false
        }
        return start(context, program, origin)
    }

    /**
     * For when it has to be quick: STOP here and on the other phone this one controls,
     * everybody else out, nothing starts by itself for an hour, and the app is closed and
     * gone from the recent apps.
     */
    fun emergency(context: Context) {
        SessionStore.gate.stopping()
        holdOthers()
        Joined.stop {}
        Prefs(context).quietUntil = System.currentTimeMillis() + QUIET_AFTER_EMERGENCY_MS
        deliver(context, Intent(context, RunService::class.java).setAction(RunService.ACTION_EMERGENCY).putExtra(RunService.EXTRA_TOLD, true))
        close(context)
    }

    /**
     * STOP on this phone, in whatever way: from this moment nobody who joined starts
     * anything until they are allowed to again, and this phone no longer plays along.
     */
    fun holdOthers() {
        SharedSession.current?.hold()
        Joined.stoppedHere()
    }

    /**
     * The app ended in the middle of a session (a crash, or closed by the system), so nobody
     * sent STOP. Called when it runs again.
     */
    fun recover(context: Context) {
        val left = DeviceId.parse(Prefs(context).openDevice) ?: return
        if (SessionStore.isActive || SessionStore.gate.state == SessionGate.State.OPEN) return
        try {
            ContextCompat.startForegroundService(context, Intent(context, RunService::class.java).setAction(RunService.ACTION_STOP).putExtra(RunService.EXTRA_TOLD, true))
        } catch (_: RuntimeException) {
            // Not allowed from the background: without the service then, for as long as the app lives.
            Prefs(context).openDevice = null
            if (context.remoteController.hasPermission()) context.remoteController.sendStop(left)
        }
    }

    /** Closes every screen of the app; what the service does goes on. */
    fun close(context: Context) {
        runCatching { context.getSystemService(ActivityManager::class.java).appTasks.forEach { it.finishAndRemoveTask() } }
    }

    private const val QUIET_AFTER_EMERGENCY_MS = 60 * 60_000L

    /**
     * Ends any session: STOP is advertised for about 3 seconds, then advertising stops. It
     * also ends waiting for noise or walking, and [byGuest] false (this phone) puts everyone
     * who joined on hold.
     */
    fun stop(context: Context, byGuest: Boolean = false): Boolean = stop(context, byGuest, hold = !byGuest)

    /** Ends session [id] if it is still the one that plays. Unlike STOP this puts nobody on hold. */
    fun end(context: Context, id: Long): Boolean = SessionStore.gate.mayContinue(id) && stop(context, byGuest = false, hold = false)

    private fun stop(context: Context, byGuest: Boolean, hold: Boolean): Boolean {
        // From this moment nothing already on its way may continue the session.
        SessionStore.gate.stopping()
        if (hold) holdOthers()
        val intent = Intent(context, RunService::class.java)
            .setAction(RunService.ACTION_STOP)
            .putExtra(RunService.EXTRA_BY_GUEST, byGuest)
            .putExtra(RunService.EXTRA_TOLD, true)
        return deliver(context, intent)
    }

    /** Changes the program that plays, if it can be changed ([SessionState.tuned]). */
    fun tune(context: Context, what: Tune, ms: Long = 0): Boolean {
        val id = SessionStore.gate.current
        if (SessionStore.state.value.tuned == null || !SessionStore.gate.mayContinue(id)) return false
        return deliver(context, tuneIntent(context, what, id).putExtra(RunService.EXTRA_MS, ms))
    }

    /** [id] makes sure that a late tap never reaches another session. */
    fun tuneIntent(context: Context, what: Tune, id: Long): Intent = Intent(context, RunService::class.java)
        .setAction(RunService.ACTION_TUNE)
        .putExtra(RunService.EXTRA_TUNE, what.name)
        .putExtra(RunService.EXTRA_SESSION, id)

    /** Lets people on the same Wi-Fi join (see WifiShare). Must be called with the app open. */
    fun share(context: Context, on: Boolean): Boolean {
        val intent = Intent(context, RunService::class.java)
            .setAction(if (on) RunService.ACTION_SHARE else RunService.ACTION_UNSHARE)
        return if (on) launch(context, intent) else deliver(context, intent)
    }

    /** Waits for noise or walking (see AutoStart). Must be called with the app open. */
    fun arm(context: Context, on: Boolean): Boolean {
        val intent = Intent(context, RunService::class.java)
            .setAction(if (on) RunService.ACTION_ARM else RunService.ACTION_DISARM)
        return if (on) launch(context, intent) else deliver(context, intent)
    }

    /**
     * While the service is in the foreground a plain start reaches it even from the
     * background (tile, widget, lock screen, a guest), where starting a new foreground
     * service may be refused.
     */
    private fun deliver(context: Context, intent: Intent): Boolean {
        if (RunService.isForeground) {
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
        val prefs = Prefs(context)
        val broadcasts = prefs.playOn != PlayOn.PHONE && prefs.deviceKind == DeviceKind.BROADCAST
        if (broadcasts && !context.remoteController.hasPermission()) {
            SessionStore.setError(LegacyAdvertiser.ERROR_PERMISSION)
            return false
        }
        return try {
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (e: IllegalStateException) {
            // E.g. ForegroundServiceStartNotAllowedException when called from the background.
            // A service that is in the foreground already can still be reached.
            if (RunService.isForeground && runCatching { context.startService(intent) }.isSuccess) return true
            SessionStore.setError(tr("Could not start: {0}", e.message))
            false
        } catch (e: SecurityException) {
            SessionStore.setError(tr("Could not start: {0}", e.message))
            false
        }
    }
}
