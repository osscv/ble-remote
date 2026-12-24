package com.osscv.bleremote.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.osscv.bleremote.R
import com.osscv.bleremote.core.LinkedDriver
import com.osscv.bleremote.core.LinkedDrivers
import com.osscv.bleremote.core.LinkedPacket
import com.osscv.bleremote.core.LinkedReplies
import com.osscv.bleremote.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * A device that connects over Bluetooth (see [LinkedDrivers]). Unlike the broadcast kind
 * it answers, so whether it is connected and how full its battery is are really known.
 * Main thread only; one device at a time.
 */
@SuppressLint("MissingPermission") // Every entry point checks allowed().
class LinkedDevice private constructor(context: Context) {

    /** [known]: the app recognises the name; others may still turn out to work once connected. */
    data class Found(val address: String, val name: String?, val signal: Int, val known: Boolean)

    data class State(
        val link: Link = Link.NONE,
        val name: String? = null,
        val battery: Int? = null,
        val scanning: Boolean = false,
        val found: List<Found> = emptyList(),
        val problem: String? = null,
    )

    enum class Link { NONE, CONNECTING, CONNECTED, LOST }

    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    private var gatt: BluetoothGatt? = null
    private var driver: LinkedDriver? = null
    private var reader = LinkedReplies()
    private var writing = false
    private var wanted = false
    private var retries = 0

    /** Waiting to be written. Only the newest level matters, so the queue stays short. */
    private class Job(val packet: LinkedPacket, val isLevel: Boolean)
    private val queue = ArrayDeque<Job>()
    private var level = 0

    val connected: Boolean get() = mutable.value.link == Link.CONNECTED

    fun allowed(): Boolean = permissions().all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    // --- Finding ---

    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = (result.scanRecord?.deviceName ?: result.device.name)?.takeIf { it.isNotBlank() }
            main.post {
                val found = Found(result.device.address, name, result.rssi, LinkedDrivers.knows(name))
                val others = mutable.value.found.filterNot { it.address == found.address }
                mutable.value = mutable.value.copy(found = (others + found).sortedWith(compareByDescending<Found> { it.known }.thenByDescending { it.signal }).take(40))
            }
        }

        override fun onScanFailed(errorCode: Int) = main.post { stopScan("Android could not search ($errorCode)") }.let {}
    }
    private val scanTimeout = Runnable { stopScan() }

    fun startScan() {
        if (!allowed() || adapter?.isEnabled != true || mutable.value.scanning) return
        mutable.value = mutable.value.copy(scanning = true, found = emptyList(), problem = null)
        adapter?.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan)
        main.postDelayed(scanTimeout, SCAN_MS)
    }

    fun stopScan(problem: String? = null) {
        main.removeCallbacks(scanTimeout)
        if (!mutable.value.scanning) return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scan) }
        mutable.value = mutable.value.copy(scanning = false, problem = problem)
    }

    // --- Connecting ---

    fun connect(address: String, name: String?) {
        stopScan()
        prefs.linkedAddress = address
        prefs.linkedName = name
        retries = 0
        open()
    }

    /** Connects to the remembered device, if there is one and it is not connected yet. */
    fun resume() {
        if (prefs.linkedAddress == null || wanted && gatt != null) return
        retries = 0
        open()
    }

    private fun open() {
        val address = prefs.linkedAddress ?: return
        if (!allowed() || adapter?.isEnabled != true) return
        wanted = true
        close()
        mutable.value = mutable.value.copy(link = Link.CONNECTING, name = prefs.linkedName, battery = null, problem = null)
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull() ?: return
        gatt = device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        stopScan()
        wanted = false
        main.removeCallbacksAndMessages(null)
        close()
        mutable.value = State()
    }

    fun forget() {
        disconnect()
        prefs.linkedAddress = null
        prefs.linkedName = null
    }

    private fun close() {
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        driver = null
        writing = false
        queue.clear()
        reader = LinkedReplies()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) = main.post {
            if (g !== gatt) return@post
            if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices() else lost()
        }.let {}

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = main.post { if (g === gatt) ready(g) }.let {}

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = main.post { if (g === gatt) announce() }.let {}

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = main.post {
            if (g !== gatt) return@post
            writing = false
            next()
        }.let {}

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val text = String(c.value ?: return, Charsets.US_ASCII)
            main.post {
                if (g === gatt) reader.feed(text).forEach { if (it is LinkedReplies.Reply.Battery) mutable.value = mutable.value.copy(battery = it.percent) }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            val percent = c.value?.firstOrNull()?.toInt()?.takeIf { status == BluetoothGatt.GATT_SUCCESS && it in 0..100 }
            main.post {
                if (g !== gatt) return@post
                writing = false
                if (c.uuid == BATTERY_LEVEL && percent != null) mutable.value = mutable.value.copy(battery = percent)
                next()
            }
        }
    }

    private fun ready(g: BluetoothGatt) {
        val found = LinkedDrivers.find(prefs.linkedName, g.services.map { it.uuid.toString() })
            ?.takeIf { d -> d.stopPackets().all { characteristic(g, d.service, it.characteristic) != null } }
        if (found == null) {
            wanted = false
            close()
            mutable.value = mutable.value.copy(link = Link.NONE, problem = app.getString(R.string.linked_unknown))
            return
        }
        driver = found
        val notify = found.notify?.let { characteristic(g, found.service, it) }
        val descriptor = notify?.getDescriptor(NOTIFY_CONFIG)
        if (notify != null && descriptor != null && g.setCharacteristicNotification(notify, true)) {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            if (g.writeDescriptor(descriptor)) return
        }
        announce()
    }

    private fun characteristic(g: BluetoothGatt, service: String, id: String): BluetoothGattCharacteristic? =
        g.getService(UUID.fromString(service))?.getCharacteristic(UUID.fromString(id))

    private fun announce() {
        val d = driver ?: return
        retries = 0
        mutable.value = mutable.value.copy(link = Link.CONNECTED, problem = null)
        d.hello.forEach { queue.addLast(Job(it, false)) }
        // It may still be running from before the connection dropped: bring it to what is wanted now.
        put(d.play(level))
        main.post(battery)
    }

    private val battery = object : Runnable {
        override fun run() {
            if (!connected) return
            driver?.askBattery?.let { queue.addLast(Job(it, false)); next() } ?: readBattery()
            main.postDelayed(this, BATTERY_MS)
        }
    }

    /** Most devices without a battery command have the standard battery service. */
    private fun readBattery() {
        val g = gatt ?: return
        val c = characteristic(g, BATTERY_SERVICE, BATTERY_LEVEL.toString()) ?: return
        if (writing) main.postDelayed({ if (connected) readBattery() }, 500) else writing = g.readCharacteristic(c)
    }

    private fun lost() {
        main.removeCallbacks(battery)
        close()
        if (!wanted) return
        mutable.value = mutable.value.copy(link = Link.LOST, battery = null)
        // Try again for a while: walking out of range and back is normal.
        if (retries++ < MAX_RETRIES) main.postDelayed({ if (wanted && gatt == null) open() }, RETRY_MS * retries.coerceAtMost(5))
    }

    // --- Playing ---

    /** Plays [value] (0..9). Remembered while disconnected, so a reconnect continues with what is right then. */
    fun play(value: Int) {
        level = value
        driver?.let { put(it.play(value)) }
    }

    /** Stops it, twice, in case one write is lost. Returns false if it cannot be reached right now. */
    fun stop(): Boolean {
        level = 0
        val d = driver ?: return false
        queue.clear()
        put(d.stopPackets())
        main.postDelayed({ if (level == 0) driver?.let { put(it.stopPackets()) } }, 400)
        return true
    }

    private fun put(packets: List<LinkedPacket>) {
        // A newer level replaces one that has not been sent yet.
        queue.removeAll { it.isLevel }
        packets.forEach { queue.addLast(Job(it, true)) }
        next()
    }

    private fun next() {
        val g = gatt ?: return
        val service = driver?.service ?: return
        if (writing) return
        val job = queue.removeFirstOrNull() ?: return
        val c = characteristic(g, service, job.packet.characteristic) ?: return next()
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        writing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(c, job.packet.bytes, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            c.value = job.packet.bytes
            c.writeType = type
            @Suppress("DEPRECATION")
            g.writeCharacteristic(c)
        }
        // Busy with something else: try this one again shortly, unless a newer level has come.
        if (!writing) {
            if (!job.isLevel || queue.none { it.isLevel }) queue.addFirst(job)
            main.postDelayed({ next() }, 60)
        }
    }

    companion object {
        private val NOTIFY_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val BATTERY_SERVICE = "0000180f-0000-1000-8000-00805f9b34fb"
        private val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
        private const val SCAN_MS = 15_000L
        private const val BATTERY_MS = 60_000L
        private const val RETRY_MS = 2_000L
        private const val MAX_RETRIES = 30

        fun permissions(): List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            // Before Android 12 the system treats looking for Bluetooth devices as location.
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        @Volatile
        private var instance: LinkedDevice? = null

        fun get(context: Context): LinkedDevice =
            instance ?: synchronized(this) { instance ?: LinkedDevice(context).also { instance = it } }
    }
}
