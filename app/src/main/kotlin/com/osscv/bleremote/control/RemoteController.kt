package com.osscv.bleremote.control

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.osscv.bleremote.R
import com.osscv.bleremote.ble.LegacyAdvertiser
import com.osscv.bleremote.core.AdvertisingFormat
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.RfPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Low-level command layer: turns (device ID, command) into advertising.
 * Has no knowledge of timers or UI. Main thread only.
 */
class RemoteController(context: Context) {

    private val appContext = context.applicationContext
    private val advertiser = LegacyAdvertiser(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stopWakeLock: PowerManager.WakeLock =
        appContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BleRemote:stop")
            .apply { setReferenceCounted(false) }

    private var stopJob: Job? = null

    /** A STOP that could not be sent because Bluetooth went off; sent as soon as it is back. */
    private var owedStop: DeviceId? = null
    private val bluetoothBack = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) return
            val id = owedStop
            settleOwedStop()
            if (id != null) sendStop(id)
        }
    }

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
        settleOwedStop()
        record(command)
        advertiser.start(RfPayload.generate(deviceId, command), ::report)
    }

    /**
     * Advertises STOP for [AdvertisingFormat.STOP_DURATION_MS], then stops advertising. The
     * time counts from when STOP is really on air: if Android refuses to start it, it is
     * tried again for a few seconds. Runs in the controller's own scope, so it completes
     * even if the caller is cancelled or destroyed. Returns the running job (an existing
     * one if a STOP is already in progress).
     */
    fun sendStop(deviceId: DeviceId): Job {
        stopJob?.takeIf { it.isActive }?.let { return it }
        val job = scope.launch {
            stopWakeLock.acquire(AdvertisingFormat.STOP_DURATION_MS + STOP_RETRY_MS + 2_000)
            record(Command.STOP_ALL)
            var token = 0L
            try {
                if (putStopOnAir(deviceId) { token = it }) {
                    delay(AdvertisingFormat.STOP_DURATION_MS)
                } else {
                    oweStop(deviceId)
                }
            } finally {
                // Only stop our own advertisement; a new command may have replaced it.
                advertiser.stop(token)
                if (stopWakeLock.isHeld) stopWakeLock.release()
            }
        }
        stopJob = job
        return job
    }

    private suspend fun putStopOnAir(deviceId: DeviceId, onToken: (Long) -> Unit): Boolean {
        val deadline = SystemClock.elapsedRealtime() + STOP_RETRY_MS
        while (true) {
            val started = CompletableDeferred<String?>()
            onToken(
                advertiser.start(RfPayload.generate(deviceId, Command.STOP_ALL)) { error ->
                    report(error)
                    started.complete(error)
                },
            )
            // No answer within the timeout means Android accepted it and is just slow to confirm.
            val failed = withTimeoutOrNull(START_TIMEOUT_MS) { started.await() } != null
            if (!failed) return true
            if (!isBluetoothOn() || !hasPermission() || SystemClock.elapsedRealtime() >= deadline) return false
            delay(STOP_RETRY_GAP_MS)
        }
    }

    private fun oweStop(deviceId: DeviceId) {
        SessionStore.setNotice(
            appContext.getString(if (isBluetoothOn()) R.string.notice_stop_failed else R.string.notice_stop_owed),
        )
        if (owedStop == null) {
            ContextCompat.registerReceiver(
                appContext,
                bluetoothBack,
                IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        owedStop = deviceId
    }

    private fun settleOwedStop() {
        if (owedStop == null) return
        owedStop = null
        appContext.unregisterReceiver(bluetoothBack)
    }

    private fun record(command: Command) {
        recent.addLast(command.code)
        while (recent.size > HISTORY_SIZE) recent.removeFirst()
    }

    private fun report(error: String?) = SessionStore.setError(error)

    private companion object {
        const val HISTORY_SIZE = 50
        const val STOP_RETRY_MS = 8_000L
        const val STOP_RETRY_GAP_MS = 400L
        const val START_TIMEOUT_MS = 1_500L
    }
}
