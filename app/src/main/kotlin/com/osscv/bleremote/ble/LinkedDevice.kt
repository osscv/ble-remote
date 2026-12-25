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
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A device that connects over Bluetooth (see [LinkedDrivers]). Unlike the broadcast kind
 * it answers, so whether it is connected and how full its battery is are really known.
 * Main thread only. There are two of these: the device, and a second one that plays along.
 */
@SuppressLint("MissingPermission") // Every entry point checks allowed().
class LinkedDevice private constructor(context: Context, private val isSecond: Boolean) {

    /** [known]: the app recognises the name; others may still turn out to work once connected. */
    data class Found(val address: String, val name: String?, val signal: Int, val known: Boolean)

    data class State(
        val link: Link = Link.NONE,
        val name: String? = null,
        val battery: Int? = null,
        /** The model the device says it is, for the kind that answers. */
        val model: String? = null,
        val scanning: Boolean = false,
        val found: List<Found> = emptyList(),
        val problem: String? = null,
    )

    enum class Link { NONE, CONNECTING, CONNECTED, LOST }

    private val app = context.applicationContext
    private val prefs = Prefs(app)
    var address: String?
        private set(value) { if (isSecond) prefs.secondAddress = value else prefs.linkedAddress = value }
        get() = if (isSecond) prefs.secondAddress else prefs.linkedAddress
    var name: String?
        get() = if (isSecond) prefs.secondName else prefs.linkedName
        private set(value) { if (isSecond) prefs.secondName = value else prefs.linkedName = value }
    private val other: String? get() = if (isSecond) prefs.linkedAddress else prefs.secondAddress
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
    private var secondLevel: Int? = null

    val connected: Boolean get() = mutable.value.link == Link.CONNECTED

    /** Known once it has been connected; it has a second part that takes its own level. */
    val hasSecondPart: Boolean get() = driver?.hasSecond(mutable.value.model) == true

    fun allowed(): Boolean = permissions().all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    // --- Finding ---

    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = (result.scanRecord?.deviceName ?: result.device.name)?.takeIf { it.isNotBlank() }
            main.post {
                if (result.device.address == other) return@post
                val found = Found(result.device.address, name, result.rssi, LinkedDrivers.knows(name))
                val others = mutable.value.found.filterNot { it.address == found.address }
                mutable.value = mutable.value.copy(found = (others + found).sortedWith(compareByDescending<Found> { it.known }.thenByDescending { it.signal }).take(40))
            }
        }

        override fun onScanFailed(errorCode: Int) = main.post { stopScan(tr("Android could not search ({0})", errorCode)) }.let {}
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
        if (address != this.address) secondLevel = null
        this.address = address
        this.name = name
        retries = 0
        open()
    }

    /** Connects to the remembered device, if there is one and it is not connected yet. */
    fun resume() {
        if (address == null || wanted && gatt != null) return
        retries = 0
        open()
    }

    private fun open() {
        val address = address ?: return
        if (!allowed() || adapter?.isEnabled != true) return
        wanted = true
        close()
        mutable.value = mutable.value.copy(link = Link.CONNECTING, name = name, battery = null, model = null, problem = null)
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
        address = null
        name = null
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
                if (g === gatt) reader.feed(text).forEach {
                    when (it) {
                        is LinkedReplies.Reply.Battery -> mutable.value = mutable.value.copy(battery = it.percent)
                        is LinkedReplies.Reply.Identity -> mutable.value = mutable.value.copy(model = it.model)
                        else -> Unit
                    }
                }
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
        val found = LinkedDrivers.find(name, g.services.map { it.uuid.toString() })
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
        put(packets(d))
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
    fun play(value: Int, second: Int? = null) {
        // Written only when something changes; the same level again would just fill the queue.
        if (value == level && second == secondLevel && connected) return
        level = value
        secondLevel = second
        driver?.let { put(packets(it)) }
    }

    private fun packets(d: LinkedDriver) = secondLevel?.let { d.play(level, it, mutable.value.model) } ?: d.play(level)

    /** Stops it, twice, in case one write is lost. Returns false if it cannot be reached right now. */
    fun stop(): Boolean {
        level = 0
        secondLevel = secondLevel?.let { 0 }
        val d = driver ?: return false
        queue.clear()
        put(d.stopPackets(mutable.value.model))
        main.postDelayed({ if (level == 0 && (secondLevel ?: 0) == 0) driver?.let { put(it.stopPackets(mutable.value.model)) } }, 400)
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

        private val instances = arrayOfNulls<LinkedDevice>(2)

        fun get(context: Context): LinkedDevice = of(context, false)

        /** The one that plays along. */
        fun second(context: Context): LinkedDevice = of(context, true)

        private fun of(context: Context, second: Boolean): LinkedDevice = synchronized(this) {
            val i = if (second) 1 else 0
            instances[i] ?: LinkedDevice(context, second).also { instances[i] = it }
        }
    }
}
