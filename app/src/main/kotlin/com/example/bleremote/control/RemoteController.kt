package com.example.bleremote.control

import android.content.Context
import android.os.PowerManager
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.core.AdvertisingFormat
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.RfPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Low-level command layer: turns (device ID, command) into advertising.
 * Has no knowledge of timers or UI. Main thread only.
 */
class RemoteController(context: Context) {

    private val advertiser = LegacyAdvertiser(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stopWakeLock: PowerManager.WakeLock =
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BleRemote:stop")
            .apply { setReferenceCounted(false) }

    private var stopJob: Job? = null

    /** Recent command codes passed to the advertiser, newest last (diagnostics and tests). */
    val history: List<Int> get() = recent.toList()
    private val recent = ArrayDeque<Int>()

    val isStopping: Boolean get() = stopJob?.isActive == true

    val isAdvertising: Boolean get() = advertiser.isAdvertising

    fun hasPermission(): Boolean = advertiser.hasPermission()

    fun isBluetoothOn(): Boolean = advertiser.isBluetoothOn()

    /** Starts advertising [command] continuously, replacing anything in progress. */
    fun send(deviceId: DeviceId, command: Command) {
        stopJob?.cancel()
        stopJob = null
        record(command)
        advertiser.start(RfPayload.generate(deviceId, command), ::report)
    }

    /**
     * Advertises STOP for [AdvertisingFormat.STOP_DURATION_MS], then stops advertising.
     * Runs in the controller's own scope, so it completes even if the caller is cancelled
     * or destroyed. Returns the running job (an existing one if a STOP is already in progress).
     */
    fun sendStop(deviceId: DeviceId): Job {
        stopJob?.takeIf { it.isActive }?.let { return it }
        val job = scope.launch {
            stopWakeLock.acquire(AdvertisingFormat.STOP_DURATION_MS + 2_000)
            record(Command.STOP_ALL)
            val token = advertiser.start(RfPayload.generate(deviceId, Command.STOP_ALL), ::report)
            try {
                delay(AdvertisingFormat.STOP_DURATION_MS)
            } finally {
                // Only stop our own advertisement; a new command may have replaced it.
                advertiser.stop(token)
                if (stopWakeLock.isHeld) stopWakeLock.release()
            }
        }
        stopJob = job
        return job
    }

    private fun record(command: Command) {
        recent.addLast(command.code)
        while (recent.size > HISTORY_SIZE) recent.removeFirst()
    }

    private fun report(error: String?) = SessionStore.setError(error)

    private companion object {
        const val HISTORY_SIZE = 50
    }
}
