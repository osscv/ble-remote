package com.osscv.bleremote.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import com.osscv.bleremote.core.AdvertisingFormat
import com.osscv.bleremote.core.tr

/**
 * Broadcasts one payload at a time with BluetoothLeAdvertiser.startAdvertising
 * (legacy advertising). Must be used from the main thread.
 */
class LegacyAdvertiser(context: Context) {

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter

    private var callback: AdvertiseCallback? = null
    private var nextToken = 1L
    private var currentToken = 0L

    val isAdvertising: Boolean get() = callback != null

    fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED

    fun isBluetoothOn(): Boolean = adapter?.isEnabled == true

    /**
     * Replaces whatever is being advertised with [payload].
     * [onResult] receives null on success or an error message.
     * Returns a token for [stop], or 0 if advertising could not be requested.
     */
    @SuppressLint("MissingPermission") // Guarded by hasPermission().
    fun start(payload: ByteArray, onResult: (String?) -> Unit): Long {
        stopCurrent()
        if (!hasPermission()) {
            onResult(ERROR_PERMISSION)
            return 0
        }
        val bt = adapter
        if (bt == null) {
            onResult(ERROR_NO_BLUETOOTH)
            return 0
        }
        if (!bt.isEnabled) {
            onResult(ERROR_BLUETOOTH_OFF)
            return 0
        }
        val advertiser = bt.bluetoothLeAdvertiser
        if (advertiser == null) {
            onResult(ERROR_UNSUPPORTED)
            return 0
        }

        val token = nextToken++
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                if (callback === this) onResult(null)
            }

            override fun onStartFailure(errorCode: Int) {
                if (callback === this) {
                    callback = null
                    currentToken = 0
                    onResult(describeError(errorCode))
                }
            }
        }
        callback = cb
        currentToken = token
        try {
            advertiser.startAdvertising(SETTINGS, buildData(payload), cb)
        } catch (e: SecurityException) {
            clear()
            onResult(ERROR_PERMISSION)
            return 0
        } catch (e: RuntimeException) {
            clear()
            onResult(e.message ?: ERROR_INTERNAL)
            return 0
        }
        return token
    }

    /** Stops advertising if [token] is still the current advertisement. */
    fun stop(token: Long) {
        if (token != 0L && token == currentToken) stopCurrent()
    }

    /** Stops advertising unconditionally. */
    fun stopAll() = stopCurrent()

    @SuppressLint("MissingPermission") // SecurityException is caught.
    private fun stopCurrent() {
        val cb = callback ?: return
        clear()
        try {
            adapter?.bluetoothLeAdvertiser?.stopAdvertising(cb)
        } catch (_: SecurityException) {
        } catch (_: RuntimeException) {
        }
    }

    private fun clear() {
        callback = null
        currentToken = 0
    }

    companion object {
        val ERROR_PERMISSION: String get() = tr("Bluetooth permission not granted")
        val ERROR_NO_BLUETOOTH: String get() = tr("This phone has no Bluetooth")
        val ERROR_BLUETOOTH_OFF: String get() = tr("Bluetooth is off")
        val ERROR_UNSUPPORTED: String get() = tr("This phone cannot send BLE advertisements")
        val ERROR_INTERNAL: String get() = tr("Bluetooth internal error")

        private val SERVICE_UUID: ParcelUuid = ParcelUuid.fromString(AdvertisingFormat.SERVICE_UUID)

        // Connectable so the stack adds a Flags AD; the payload position depends on it.
        private val SETTINGS: AdvertiseSettings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        fun buildData(payload: ByteArray): AdvertiseData = AdvertiseData.Builder()
            .addManufacturerData(AdvertisingFormat.MANUFACTURER_ID, payload)
            .addServiceUuid(SERVICE_UUID)
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .build()

        fun describeError(code: Int): String = when (code) {
            AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> tr("Advertising data too large")
            AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ->
                tr("No free advertising slot (another app may be advertising)")
            AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> tr("Advertising already started")
            AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> ERROR_UNSUPPORTED
            else -> "$ERROR_INTERNAL ($code)"
        }
    }
}
