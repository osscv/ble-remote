package com.example.bleremote.service

import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.AdvertisingFormat
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the run/pause timer, so it keeps working with the
 * screen off. Commands arrive as intents (see RemoteCommands).
 *
 * STOP is sent when the run time ends, when STOP is requested, and when the service
 * is destroyed with a session still open.
 */
class RunService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { remoteController }
    private lateinit var prefs: Prefs
    private lateinit var wakeLock: PowerManager.WakeLock

    private var sessionJob: Job? = null
    private var sessionDeviceId: DeviceId? = null

    /** True from the first command until the session has been closed with STOP. */
    private var sessionOpen = false
    private var receiverRegistered = false
    private var lastWakeRefresh = 0L

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    val phase = SessionStore.phase
                    val id = sessionDeviceId
                    if (phase is SessionPhase.Active && id != null) {
                        controller.send(id, phase.command) // Resume the packet.
                    } else {
                        SessionStore.setError(null)
                    }
                }
                BluetoothAdapter.STATE_OFF -> SessionStore.setError(LegacyAdvertiser.ERROR_BLUETOOTH_OFF)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BleRemote:timer")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) handleStart(intent) else handleStop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        scope.cancel()
        unregisterBluetoothReceiver()
        releaseWakeLock()
        if (sessionOpen) {
            // Destroyed with a session open: still send STOP. Runs in the app-wide
            // controller scope, so it is not cancelled with this service.
            sessionOpen = false
            val job = controller.sendStop(sessionDeviceId ?: prefs.deviceId)
            SessionStore.setPhase(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
            job.invokeOnCompletion {
                if (SessionStore.phase is SessionPhase.Stopping) SessionStore.setPhase(SessionPhase.Idle)
            }
        } else if (SessionStore.phase !is SessionPhase.Stopping) {
            SessionStore.setPhase(SessionPhase.Idle)
        }
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_COMMAND, -1)
        val command = if (code in 0..0xFF) Command(code) else null
        val plan = runCatching {
            RunPlan(intent.getIntExtra(EXTRA_RUN_MINUTES, 0), intent.getIntExtra(EXTRA_PAUSE_MINUTES, 0))
        }.getOrNull()
        if (command == null || command.isStop || plan == null) {
            handleStop()
            return
        }
        val deviceId = DeviceId.parse(intent.getStringExtra(EXTRA_DEVICE_ID)) ?: prefs.deviceId

        val now = now()
        val first = SessionPhase.Active(command, plan, 1, now, if (plan.isUnlimited) null else now + plan.runMillis)
        if (!goForeground(first)) {
            stopSelf()
            return
        }
        startSession(command, plan, deviceId)
    }

    private fun handleStop() {
        val foreground = goForeground(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
        sessionJob?.cancel()
        if (!foreground) {
            // Without foreground status there is no point keeping the service alive.
            sessionOpen = false
            controller.sendStop(sessionDeviceId ?: prefs.deviceId)
            finishSession()
            return
        }
        val deviceId = sessionDeviceId ?: prefs.deviceId
        sessionOpen = true
        sessionJob = scope.launch {
            runStopSequence(deviceId)
            finishSession()
        }
    }

    private fun startSession(command: Command, plan: RunPlan, deviceId: DeviceId) {
        sessionJob?.cancel()
        sessionDeviceId = deviceId
        sessionOpen = true
        SessionStore.setError(null)
        registerBluetoothReceiver()

        sessionJob = scope.launch {
            var cycle = 1
            while (true) {
                controller.send(deviceId, command)
                val start = now()
                if (plan.isUnlimited) {
                    publish(SessionPhase.Active(command, plan, cycle, start, null))
                    releaseWakeLock() // Nothing time-based happens; advertising runs in the radio.
                    awaitCancellation()
                }
                val end = start + plan.runMillis
                publish(SessionPhase.Active(command, plan, cycle, start, end))
                waitUntil(end)

                runStopSequence(deviceId)
                if (!plan.repeats) break

                val resume = now() + plan.pauseMillis
                publish(SessionPhase.Paused(command, plan, cycle, resume))
                waitUntil(resume)
                cycle++
            }
            finishSession()
        }
    }

    /** Advertises STOP for about 3 seconds, then stops advertising. */
    private suspend fun runStopSequence(deviceId: DeviceId) {
        keepAwake()
        val job = controller.sendStop(deviceId)
        publish(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
        job.join()
    }

    private fun finishSession() {
        sessionJob = null
        sessionOpen = false
        SessionStore.setPhase(SessionPhase.Idle)
        unregisterBluetoothReceiver()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Suspends until the monotonic clock reaches [deadline], holding a wake lock. */
    private suspend fun waitUntil(deadline: Long) {
        while (true) {
            val remaining = deadline - now()
            if (remaining <= 0) return
            keepAwake()
            delay(remaining.coerceAtMost(TICK_MS))
        }
    }

    private fun keepAwake() {
        val t = now()
        if (!wakeLock.isHeld || t - lastWakeRefresh > WAKE_REFRESH_MS) {
            wakeLock.acquire(WAKE_TIMEOUT_MS)
            lastWakeRefresh = t
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock.isHeld) wakeLock.release()
    }

    private fun publish(phase: SessionPhase) {
        SessionStore.setPhase(phase)
        try {
            getSystemService(NotificationManager::class.java)
                .notify(RunNotifications.ID, RunNotifications.build(this, phase))
        } catch (_: SecurityException) {
            // Notifications not allowed; the in-app status still updates.
        }
    }

    private fun goForeground(phase: SessionPhase): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, RunNotifications.ID, RunNotifications.build(this, phase), type)
        true
    } catch (e: Exception) {
        SessionStore.setError("Could not start the run service: ${e.message}")
        false
    }

    private fun registerBluetoothReceiver() {
        if (receiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            bluetoothReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun unregisterBluetoothReceiver() {
        if (!receiverRegistered) return
        unregisterReceiver(bluetoothReceiver)
        receiverRegistered = false
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        const val ACTION_START = "com.example.bleremote.action.START"
        const val ACTION_STOP = "com.example.bleremote.action.STOP"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_RUN_MINUTES = "run_minutes"
        const val EXTRA_PAUSE_MINUTES = "pause_minutes"
        const val EXTRA_DEVICE_ID = "device_id"

        private const val TICK_MS = 1_000L
        private const val WAKE_REFRESH_MS = 30_000L
        private const val WAKE_TIMEOUT_MS = 120_000L
    }
}
