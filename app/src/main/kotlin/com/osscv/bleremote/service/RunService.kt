package com.osscv.bleremote.service

import android.app.ActivityManager
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.osscv.bleremote.R
import com.osscv.bleremote.auto.AutoStart
import com.osscv.bleremote.ble.LegacyAdvertiser
import com.osscv.bleremote.control.PointOutput
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.AdvertisingFormat
import com.osscv.bleremote.core.Around
import com.osscv.bleremote.core.AutoTrigger
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.EndReason
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.HoldTrigger
import com.osscv.bleremote.core.Interruption
import com.osscv.bleremote.core.KnownDevice
import com.osscv.bleremote.core.LiveWave
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayNow
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.ProgramCodec
import com.osscv.bleremote.core.ProgramPlayer
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.SessionMeter
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.ShakeDetector
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.core.WaveEvent
import com.osscv.bleremote.core.WaveStep
import com.osscv.bleremote.core.capped
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.AppLanguage
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.remoteController
import com.osscv.bleremote.sense.LocationUse
import com.osscv.bleremote.sense.PlaceFinder
import com.osscv.bleremote.sense.WalkTracker
import com.osscv.bleremote.sense.Whereabouts
import com.osscv.bleremote.share.SharedSession
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foreground service that plays programs step by step, so timers keep working with the
 * screen off. Commands arrive as intents (see RemoteCommands). It also hosts people who join
 * and waits for noise or walking, and stays in the foreground while it does.
 *
 * STOP is sent when a program ends, when the session limit is reached, when STOP is
 * requested, when the service is destroyed with a session still open, and when the app runs
 * again after it was ended in the middle of one. After a STOP only a person can start
 * something again (see SessionGate).
 */
class RunService : Service() {

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller by lazy { remoteController }
    private lateinit var prefs: Prefs
    private lateinit var wakeLock: PowerManager.WakeLock

    private var sessionJob: Job? = null
    private var sessionDeviceId: DeviceId? = null

    /** True from the first command until the session has been closed with STOP. */
    private var sessionOpen = false

    /** Which one it is, see [SessionGate]. */
    private var sessionId = 0L
    private var lastStartId = 0

    /** Monotonic time at which the session limit forces a stop; kept across program switches. */
    private var limitAt: Long? = null

    /** What plays, when the person may change it, and the bell for the loop that plays it. */
    private var player: ProgramPlayer? = null
    private var steered = false
    private var changed = Channel<Unit>(Channel.CONFLATED)
    private var changes = 0

    /** After a STOP by someone who joined: until when a new start still counts towards the same limit, and that limit. */
    private var carriedLimit: Pair<Long, Long>? = null

    private var receiverRegistered = false
    private var lastWakeRefresh = 0L

    private val gate get() = SessionStore.gate
    private val points by lazy { PointOutput(this, prefs, scope) }

    /** Levels for every point, when what plays sets them one by one; the highest level that may play now. */
    private var direct: List<Int>? = null
    private var highest = Command.MODE_COUNT

    /** Measures the open session for its record. */
    private var meter: SessionMeter? = null
    private var origin = Origin.OTHER
    private var spot: GeoPoint? = null
    private var walk: WalkTracker? = null

    /** What the map shows where the session started. */
    private var around: Around? = null
    private val devicesUsed = linkedSetOf<String>()
    private var guard: GuardWatch? = null

    /** Things that keep the service running without a session. */
    private var shared: SharedSession? = null
    private var auto: AutoStart? = null
    private var autoJob: Job? = null
    private var shareJob: Job? = null
    private var autoSession = 0L
    private var foregroundType = 0

    private class LimitReached : Exception()

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_ON -> {
                    val phase = SessionStore.phase
                    val id = sessionDeviceId
                    if (phase is SessionPhase.Active && id != null && broadcasts()) {
                        points.resend(id) // Resume the packet.
                    } else {
                        SessionStore.setError(null)
                    }
                }
                BluetoothAdapter.STATE_OFF -> if (usesDevice()) SessionStore.setError(LegacyAdvertiser.ERROR_BLUETOOTH_OFF)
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
        lastStartId = startId
        when (intent?.action) {
            ACTION_START -> if (intent.hasExtra(EXTRA_CONTINUES)) handleUpdate(intent) else handleStart(intent)
            ACTION_SHARE -> handleShare()
            ACTION_UNSHARE -> stopSharing()
            ACTION_ANSWER -> {
                intent.getStringExtra(EXTRA_TEXT)?.let { shared?.answer(intent.getIntExtra(EXTRA_QUESTION, 0), it) }
                leaveIfUnused()
            }
            ACTION_EMERGENCY -> {
                // Everybody out, nothing waiting, and STOP.
                shared?.close()
                shared = null
                disarm()
                handleStop(EndReason.EMERGENCY, told = intent.getBooleanExtra(EXTRA_TOLD, false))
            }
            ACTION_TUNE -> handleTune(intent)
            ACTION_ARM -> handleArm()
            ACTION_DISARM -> {
                disarm()
                leaveIfUnused()
            }
            else -> {
                // Also from the notification, and without an intent when Android had ended the app in the middle of a session.
                val byGuest = intent?.getBooleanExtra(EXTRA_BY_GUEST, false) == true
                val told = intent?.getBooleanExtra(EXTRA_TOLD, false) == true
                if (!byGuest && !told) RemoteCommands.holdOthers()
                disarm()
                handleStop(EndReason.STOPPED, told, byGuest)
            }
        }
        // Should the app be ended with a session open, Android starts this again: then STOP is sent.
        return if (sessionOpen) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        scope.cancel()
        unregisterBluetoothReceiver()
        unregisterEnvironment()
        releaseWakeLock()
        disarm()
        shared?.close()
        shared = null
        points.close()
        isForeground = false
        closeRecord(EndReason.STOPPED)
        stopLocating()
        gate.ended(sessionId)
        gate.closed()
        SessionStore.setLimit(null)
        if (sessionOpen) {
            // Destroyed with a session open: still send STOP. Runs in the app-wide
            // controller scope, so it is not cancelled with this service.
            sessionOpen = false
            val job = sendStop(sessionDeviceId ?: prefs.deviceId)
            SessionStore.setPhase(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
            job.invokeOnCompletion {
                prefs.openDevice = null
                if (SessionStore.phase is SessionPhase.Stopping) SessionStore.setPhase(SessionPhase.Idle)
            }
        } else if (SessionStore.phase !is SessionPhase.Stopping) {
            SessionStore.setPhase(SessionPhase.Idle)
        }
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val id = intent.getLongExtra(EXTRA_SESSION, 0)
        if (!gate.mayContinue(id)) {
            // STOP was pressed, or something else started, before this arrived.
            RemoteCommands.playOnceOn = null
            leaveIfUnused()
            return
        }
        val program = readProgram(intent)
        if (program == null) {
            handleStop(EndReason.STOPPED)
            return
        }
        val deviceId = DeviceId.parse(intent.getStringExtra(EXTRA_DEVICE_ID)) ?: prefs.deviceId
        if (meter == null) {
            origin = Origin.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ORIGIN) } ?: Origin.OTHER
            locating = prefs.locationUse != LocationUse.OFF && Whereabouts.allowed(this) && isAppOpen()
        }
        sessionId = id
        steered = intent.getBooleanExtra(EXTRA_STEERED, false)
        // The notification is replaced by the first step right away.
        if (!goForeground(SessionPhase.Idle)) {
            stopSelf()
            return
        }
        startSession(program, deviceId)
    }

    private fun readProgram(intent: Intent): ProgramSpec? =
        ProgramCodec.decode(intent.getStringExtra(EXTRA_PROGRAM))?.takeIf { it.validate() == null }

    /** A change from a source that keeps sending (live control, guide, guest): only while its session is open. */
    private fun handleUpdate(intent: Intent) {
        val program = readProgram(intent)
        if (program == null || !sessionOpen || !gate.mayContinue(intent.getLongExtra(EXTRA_CONTINUES, 0))) {
            leaveIfUnused()
            return
        }
        startSession(program, sessionDeviceId ?: prefs.deviceId)
    }

    /** The controls on the player and in the notification: only for the session they were shown for. */
    private fun handleTune(intent: Intent) {
        val p = player
        val what = Tune.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_TUNE) }
        if (p == null || what == null || !sessionOpen || steered || !gate.mayContinue(intent.getLongExtra(EXTRA_SESSION, 0))) {
            leaveIfUnused()
            return
        }
        val ms = intent.getLongExtra(EXTRA_MS, 0)
        when (what) {
            Tune.SOFTER -> p.softer()
            Tune.STRONGER -> p.stronger()
            Tune.PAUSE -> p.pause(now())
            Tune.RESUME -> p.resume(now())
            Tune.LONGER -> p.longer(ms, now())
            Tune.END_IN -> p.endIn(ms, now())
            Tune.WIND_DOWN -> p.windDown(now())
        }
        changes++
        changed.trySend(Unit)
    }

    // --- Wi-Fi guests ---

    private fun handleShare() {
        val share = shared
        if (share != null) {
            share.allowAgain()
            share.apply()
            return
        }
        val next = SharedSession(this, onIdle = ::stopSharing)
        shared = next
        if (!goForeground(SessionStore.phase)) {
            shared = null
            leaveIfUnused()
            return
        }
        next.start()
        shareJob = scope.launch {
            // Asleep, the phone would not answer those who joined, nor hear their STOP.
            while (shared != null) {
                keepAwake()
                delay(WAKE_REFRESH_MS)
            }
        }
    }

    private fun stopSharing() {
        // What plays because of someone who joined ends with them.
        val theirs = shared?.playsForOthers == true
        shareJob?.cancel()
        shared?.close()
        shared = null
        if (theirs) handleStop(EndReason.STOPPED) else leaveIfUnused()
    }

    // --- Waiting for noise or walking ---

    private fun handleArm() {
        disarm()
        val kind = prefs.autoTrigger
        val watcher = AutoStart(this, scope, ::onAutoChange, ::onAutoPace) {
            SessionStore.setNotice(getString(if (kind == AutoTrigger.NOISE) R.string.live_no_mic else R.string.live_no_sensor))
            disarm()
            leaveIfUnused()
        }
        auto = watcher
        if (!goForeground(SessionStore.phase)) {
            auto = null
            leaveIfUnused()
            return
        }
        val until = now() + prefs.autoMinutes * 60_000L
        watcher.start(kind, until)
        autoJob = scope.launch {
            // The sensors need the processor awake while waiting.
            while (now() < until) {
                keepAwake()
                delay((until - now()).coerceIn(1, WAKE_REFRESH_MS))
            }
            SessionStore.setNotice(getString(R.string.auto_ended))
            disarm()
            if (gate.mayContinue(autoSession)) handleStop(EndReason.FINISHED) else leaveIfUnused()
        }
    }

    private fun disarm() {
        autoJob?.cancel()
        autoJob = null
        auto?.stop()
        auto = null
    }

    private fun onAutoChange(change: HoldTrigger.Change) {
        if (change == HoldTrigger.Change.ON) {
            // Someone is already using it, or has just started something: leave that alone.
            if (sessionOpen || gate.state == SessionGate.State.OPEN) return
            Situation.blocks(this, Starter.AUTOMATIC)?.let {
                SessionStore.setNotice(it)
                return
            }
            origin = Origin.AUTOMATIC
            val program = if (prefs.autoTrigger == AutoTrigger.WALKING && prefs.autoFollowPace) {
                ProgramSpec.Live(Command.mode(1).code, getString(R.string.auto_walk_title))
            } else {
                Targets.resolve(this, prefs.autoTarget) ?: return
            }
            autoSession = gate.open()
            sessionId = autoSession
            startSession(program, prefs.deviceId)
        } else if (gate.mayContinue(autoSession)) {
            handleStop(EndReason.FINISHED)
        }
    }

    private fun onAutoPace(level: Int) {
        if (sessionOpen && gate.mayContinue(autoSession)) {
            startSession(ProgramSpec.Live(Command.mode(level).code, getString(R.string.auto_walk_title)), sessionDeviceId ?: prefs.deviceId)
        }
    }

    /** Leaves the foreground when there is no session, no guest and nothing to wait for. */
    private fun leaveIfUnused() {
        if (sessionOpen) return
        // Android insists that a service comes to the foreground first, also when there is nothing to do.
        if (shared != null || auto != null || !isForeground) goForeground(SessionPhase.Idle)
        if (shared != null || auto != null) return
        releaseWakeLock()
        isForeground = false
        foregroundType = 0
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Not when something was started a moment ago that has not arrived yet.
        stopSelf(lastStartId)
    }

    // --- Where it plays ---

    /** Set for one session by an alarm that also uses the phone. */
    private var playHere: PlayOn? = null
    private val output: PlayOn get() = playHere ?: prefs.playOn

    private fun usesDevice() = output != PlayOn.PHONE
    private fun broadcasts() = usesDevice() && prefs.deviceKind == DeviceKind.BROADCAST

    private fun send(deviceId: DeviceId, command: Command) {
        points.play(deviceId, command, output, highest, direct)
    }

    /**
     * STOP goes to the phone's motor, to every connected device, and, whenever Bluetooth
     * allows, always out as a broadcast too, whatever the settings are now.
     */
    private fun sendStop(deviceId: DeviceId): Job {
        if (!points.stop(output)) {
            // It is stopped as soon as it is connected again.
            SessionStore.setNotice(getString(R.string.notice_linked_stop))
        }
        if (!broadcasts() && !(controller.hasPermission() && controller.isBluetoothOn())) return scope.launch { delay(600) }
        return controller.sendStop(deviceId)
    }

    // --- Records ---

    private fun closeRecord(reason: EndReason) {
        val m = meter ?: return
        meter = null
        if (!prefs.keepRecords) return
        val (done, given) = SessionStore.tasks
        m.finish(now(), reason, UUID.randomUUID().toString(), done, given)?.let {
            RecordStore.get(this).add(
                it.copy(
                    place = UserStore.get(this).place.name, origin = origin, devices = devicesUsed.toList(),
                    spot = spot, track = walk?.track.orEmpty(), meters = walk?.metres ?: 0, moving = walk?.seconds ?: 0,
                    kind = around?.best?.key.orEmpty(), inside = around?.inside,
                ),
            )
        }
    }

    /** What it plays on now, for the history of every device. */
    private fun noteDevices(deviceId: DeviceId) {
        val store = UserStore.get(this)
        fun note(id: String, name: String?, kind: DeviceKind) {
            if (!devicesUsed.add(id)) return
            store.sawDevice(id, name ?: getString(R.string.device_usual), kind, name)
        }
        if (output != PlayOn.DEVICE) devicesUsed += KnownDevice.PHONE
        if (!usesDevice()) return
        if (prefs.deviceKind == DeviceKind.BROADCAST) note(KnownDevice.broadcast(deviceId), null, DeviceKind.BROADCAST)
        else prefs.linkedAddress?.let { note(KnownDevice.linked(it), prefs.linkedName, DeviceKind.LINKED) }
        prefs.secondAddress?.let { note(KnownDevice.linked(it), prefs.secondName, DeviceKind.LINKED) }
    }

    // --- Where it is used, only if the person switched that on ---

    /** Decided when a session starts: Android only allows it for sessions started with the app open. */
    private var locating = false

    private fun isAppOpen() = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    private fun startLocating() {
        spot = null
        around = null
        walk?.stop()
        walk = null
        if (!locating) return
        // Saved as roughly where (about 100 m) from the start on.
        val session = meter
        Whereabouts.once(this) { at ->
            if (at == null || session == null || meter !== session) return@once
            spot = at.rounded(3)
            // Looked up with the exact position, of which only "a café, indoors" is kept.
            PlaceFinder.get(this).look(at) { if (meter === session) around = it }
        }
        if (prefs.locationUse == LocationUse.WALKS) walk = WalkTracker(this).also { it.start() }
    }

    private fun stopLocating() {
        walk?.stop()
        walk = null
        locating = false
    }

    /** [told]: the gate knows already, and a start that came after the STOP is on its way and may go on. */
    private fun handleStop(reason: EndReason, told: Boolean = false, byGuest: Boolean = false) {
        if (!told) gate.stopping()
        closeRecord(reason)
        stopLocating()
        val foreground = goForeground(SessionPhase.Stopping(now() + AdvertisingFormat.STOP_DURATION_MS))
        sessionJob?.cancel()
        carriedLimit = limitAt?.takeIf { byGuest }?.let { now() + CARRY_LIMIT_MS to it }
        limitAt = null
        SessionStore.setLimit(null)
        val deviceId = sessionDeviceId ?: DeviceId.parse(prefs.openDevice) ?: prefs.deviceId
        if (!foreground) {
            // Without foreground status there is no point keeping the service alive.
            sessionOpen = false
            sendStop(deviceId)
            finishSession()
            return
        }
        sessionOpen = true
        sessionJob = scope.launch {
            runStopSequence(deviceId)
            finishSession()
        }
    }

    private fun startSession(asked: ProgramSpec, deviceId: DeviceId) {
        sessionJob?.cancel()
        // Whatever started it, the place the person chose sets the highest level.
        val place = UserStore.get(this).place
        val program = asked.capped(place.maxLevel)
        highest = place.maxLevel
        direct = (program as? ProgramSpec.Live)?.points
        sessionDeviceId = deviceId
        // The wave keeps its history while switching programs within one session.
        if (!sessionOpen) waveHistory.clear()
        sessionOpen = true
        if (prefs.openDevice != deviceId.hex) prefs.openDevice = deviceId.hex
        SessionStore.setError(null)
        SessionStore.setNotice(null)
        registerBluetoothReceiver()
        registerEnvironment()

        // The limit starts with the first command and survives switching modes or programs,
        // so it cannot be extended by tapping another button.
        val currentLimit = limitAt ?: carriedLimit?.takeIf { now() < it.first }?.second
        limitAt = currentLimit
        carriedLimit = null
        if (currentLimit == null || currentLimit <= now()) {
            val maxMinutes = place.limit(prefs.maxSessionMinutes)
            limitAt = if (maxMinutes > 0) now() + maxMinutes * 60_000L else null
        }
        SessionStore.setLimit(limitAt)

        val title = program.title
        val programStart = now()
        val playing = ProgramPlayer(program, highest, programStart)
        // Live control and the guide decide themselves what comes next.
        val tunable = !steered && program !is ProgramSpec.Live
        player = playing.takeIf { tunable }
        changed = Channel(Channel.CONFLATED)
        if (meter == null) {
            playHere = RemoteCommands.playOnceOn
            RemoteCommands.playOnceOn = null
        }
        val freshSession = meter == null
        val measured = meter ?: SessionMeter(programStart, System.currentTimeMillis()).also {
            meter = it
            SessionStore.tasks = 0 to 0
        }
        if (freshSession) {
            devicesUsed.clear()
            startLocating()
        }
        noteDevices(deviceId)
        measured.title(programStart, title ?: (program as? ProgramSpec.Timer)?.let { prefs.modeNames.label(Command(it.command)) }.orEmpty())
        sessionJob = scope.launch {
            try {
                var sent: Command? = null
                var again = false
                while (true) {
                    val start = now()
                    val seen = changes
                    val what = playing.next(start)
                    SessionStore.setProgramTimes(playing.startedAtMs, playing.endsAtMs)
                    SessionStore.setTuned(if (tunable) playing.tuned(start) else null)
                    when (what) {
                        is PlayNow.Send -> {
                            // More time or a press that changed nothing: it is on its way already.
                            if (!again || sent != what.command) send(deviceId, what.command)
                            sent = what.command
                            measured.level(start, LiveWave.levelOf(what.command))
                            publish(SessionPhase.Active(what.command, start, what.endsAtMs, title, what.progress), waveAt(start, LiveWave.levelOf(what.command), what.endsAtMs, playing))
                        }
                        is PlayNow.Rest -> {
                            // In live control it is silent until the next command.
                            if (!again || sent != null) sendStop(deviceId)
                            sent = null
                            measured.level(start, 0)
                            publish(SessionPhase.Paused(what.endsAtMs, title, what.progress, startedAtMs = start), waveAt(start, 0, what.endsAtMs, playing))
                        }
                        PlayNow.Held -> {
                            if (!again || sent != null) sendStop(deviceId)
                            sent = null
                            measured.level(start, 0)
                            publish(SessionPhase.Paused(null, title, null, startedAtMs = start), waveAt(start, 0, null, playing))
                        }
                        PlayNow.Done -> break
                    }
                    again = waitUntil(what.endsAtMs ?: if (what == PlayNow.Held) start + HELD_MAX_MS else Long.MAX_VALUE, seen)
                    if (!again && what == PlayNow.Held) {
                        // Forgotten: better over than waiting for ever.
                        SessionStore.setNotice(getString(R.string.notice_paused_long))
                        break
                    }
                }
            } catch (_: LimitReached) {
                // Auto-stop is final too: whoever joined is on hold, and nothing waits for noise or walking any more.
                closeRecord(EndReason.LIMIT)
                RemoteCommands.holdOthers()
                disarm()
                limitAt = null
                SessionStore.setLimit(null)
                val minutes = place.limit(prefs.maxSessionMinutes)
                SessionStore.setNotice(tr("Stopped automatically at the {0}-minute session limit", minutes))
            }
            closeRecord(EndReason.FINISHED)
            runStopSequence(deviceId)
            finishSession()
        }
    }

    /** Advertises STOP for about 3 seconds, then stops advertising. */
    private suspend fun runStopSequence(deviceId: DeviceId) {
        gate.ended(sessionId)
        keepAwake()
        val job = sendStop(deviceId)
        val start = now()
        val end = start + AdvertisingFormat.STOP_DURATION_MS
        player = null
        SessionStore.setTuned(null)
        SessionStore.setProgramTimes(null, null)
        recordLevel(start, 0)
        publish(SessionPhase.Stopping(end, startedAtMs = start), LiveWave(waveHistory.toList(), end, emptyList(), endsAfterUpcoming = true))
        job.join()
    }

    private fun finishSession() {
        stopLocating()
        sessionJob = null
        sessionOpen = false
        player = null
        steered = false
        waveHistory.clear()
        limitAt = null
        prefs.openDevice = null
        gate.closed()
        SessionStore.setLimit(null)
        SessionStore.setPhase(SessionPhase.Idle)
        unregisterBluetoothReceiver()
        unregisterEnvironment()
        leaveIfUnused()
    }

    /**
     * Suspends until the monotonic clock reaches [deadline] (false) or the person changed
     * something since [seen] (true), holding a wake lock: asleep, the phone would miss shaking, a call, the
     * time limit and the STOP of whoever joined. Throws [LimitReached] if the session limit
     * comes first.
     */
    private suspend fun waitUntil(deadline: Long, seen: Int): Boolean {
        while (true) {
            if (changes != seen) return true
            val t = now()
            val cap = limitAt
            if (cap != null && t >= cap) throw LimitReached()
            if (t >= deadline) return false
            keepAwake()
            val next = if (cap != null) min(deadline, cap) else deadline
            // The bell only makes it quicker: a press that comes in the same moment as the time is up is seen above.
            withTimeoutOrNull((next - t).coerceIn(1, TICK_MS)) { changed.receive() }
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

    // --- The animated wave: what was played, what plays now, and what comes next ---

    private val waveHistory = ArrayDeque<WaveEvent>()

    private fun recordLevel(at: Long, level: Int) {
        if (waveHistory.lastOrNull()?.level != level) waveHistory.addLast(WaveEvent(at, level))
        // Keep the last event before the window so the wave starts at the right level.
        while (waveHistory.size > 2 && waveHistory[1].atMs < at - WAVE_HISTORY_MS) waveHistory.removeFirst()
        while (waveHistory.size > WAVE_MAX_EVENTS) waveHistory.removeFirst()
    }

    private fun waveAt(start: Long, level: Int, end: Long?, from: ProgramPlayer): LiveWave {
        recordLevel(start, level)
        val (upcoming, over) = if (end == null) emptyList<WaveStep>() to false else from.upcoming(WAVE_PEEK_STEPS, WAVE_PEEK_MS)
        return LiveWave(waveHistory.toList(), currentEndsAtMs = end, upcoming = upcoming, endsAfterUpcoming = over)
    }

    private fun publish(phase: SessionPhase, wave: LiveWave? = null) {
        SessionStore.setPhase(phase, wave)
        try {
            getSystemService(NotificationManager::class.java)
                .notify(RunNotifications.ID, RunNotifications.build(this, phase, SessionStore.state.value.programEndsAtMs, tuned = SessionStore.state.value.tuned, session = sessionId))
        } catch (_: SecurityException) {
            // Notifications not allowed; the in-app status still updates.
        }
    }

    private fun goForeground(phase: SessionPhase): Boolean {
        var type = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        // Listening in the background needs its own type (and was started with the app open).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && auto != null && prefs.autoTrigger == AutoTrigger.NOISE) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && locating) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        val notification = RunNotifications.build(this, phase, waiting = waitingText())
        if (isForeground && type == foregroundType) {
            // Already there: asking again from the background could be refused.
            runCatching { getSystemService(NotificationManager::class.java).notify(RunNotifications.ID, notification) }
            return true
        }
        return try {
            ServiceCompat.startForeground(this, RunNotifications.ID, notification, type)
            isForeground = true
            foregroundType = type
            true
        } catch (e: Exception) {
            if (locating) {
                // Remembering the place is never worth not playing (or not stopping).
                locating = false
                return goForeground(phase)
            }
            SessionStore.setError(getString(R.string.error_service, e.message.orEmpty()))
            false
        }
    }

    /** What the notification says while no session runs. */
    private fun waitingText(): String? = when {
        auto != null -> getString(if (prefs.autoTrigger == AutoTrigger.NOISE) R.string.waiting_noise else R.string.waiting_walking)
        shared != null -> getString(R.string.waiting_wifi)
        else -> null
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

    // --- Environment: shake to STOP, STOP when the screen turns off ---

    private val shakeDetector = ShakeDetector()
    private var shakeRegistered = false
    private var screenOffRegistered = false

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val v = event.values
            if (shakeDetector.feed(v[0], v[1], v[2], now())) stopBecause(R.string.notice_shake)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stopBecause(R.string.notice_screen_off)
    }

    private fun stopBecause(reason: Int) =
        stopBecause(getString(reason), if (reason == R.string.notice_shake) EndReason.SHAKE else EndReason.SCREEN_OFF)

    private fun stopBecause(notice: String, end: EndReason) {
        if (!sessionOpen || SessionStore.phase is SessionPhase.Stopping) return
        RemoteCommands.holdOthers()
        disarm()
        handleStop(end)
        vibrate()
        SessionStore.setNotice(notice)
    }

    private fun onInterrupted(what: Interruption) {
        stopBecause(getString(R.string.notice_guard, what.reason), EndReason.PREVENTED)
        if (prefs.guardCloses) RemoteCommands.close(this)
    }

    private fun registerEnvironment() {
        if (guard == null) guard = GuardWatch(this, scope, prefs.guard, ::onInterrupted).also { it.start() }
        if (prefs.shakeToStop && !shakeRegistered) {
            val sensors = getSystemService(SensorManager::class.java)
            val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accelerometer != null) {
                shakeRegistered = sensors.registerListener(shakeListener, accelerometer, SensorManager.SENSOR_DELAY_UI)
            }
        }
        if (prefs.stopOnScreenOff && !screenOffRegistered) {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenOffRegistered = true
        }
    }

    private fun unregisterEnvironment() {
        guard?.stop()
        guard = null
        if (shakeRegistered) {
            getSystemService(SensorManager::class.java)?.unregisterListener(shakeListener)
            shakeRegistered = false
        }
        if (screenOffRegistered) {
            unregisterReceiver(screenOffReceiver)
            screenOffRegistered = false
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        const val ACTION_START = "com.osscv.bleremote.action.START"
        const val ACTION_STOP = "com.osscv.bleremote.action.STOP"
        const val ACTION_SHARE = "com.osscv.bleremote.action.SHARE"
        const val ACTION_UNSHARE = "com.osscv.bleremote.action.UNSHARE"
        const val ACTION_ARM = "com.osscv.bleremote.action.ARM"
        const val ACTION_DISARM = "com.osscv.bleremote.action.DISARM"
        const val ACTION_EMERGENCY = "com.osscv.bleremote.action.EMERGENCY"
        const val ACTION_ANSWER = "com.osscv.bleremote.action.ANSWER"
        const val ACTION_TUNE = "com.osscv.bleremote.action.TUNE"
        const val EXTRA_TUNE = "tune"
        const val EXTRA_MS = "ms"

        /** Something else decides what comes next: no controls on the player. */
        const val EXTRA_STEERED = "steered"
        const val EXTRA_QUESTION = "question"
        const val EXTRA_TEXT = "text"
        const val EXTRA_ORIGIN = "origin"
        const val EXTRA_PROGRAM = "program"
        const val EXTRA_DEVICE_ID = "device_id"

        /** Session id an update belongs to; without it a start opens a new session. */
        const val EXTRA_CONTINUES = "continues"

        /** Session id a start opened. */
        const val EXTRA_SESSION = "session"
        const val EXTRA_BY_GUEST = "by_guest"

        /** Whoever sent the STOP has told [SessionGate] and everyone who joined at once. */
        const val EXTRA_TOLD = "told"

        /** The service is in the foreground, so plain starts reach it from anywhere. */
        @Volatile
        var isForeground = false
            private set

        private const val TICK_MS = 1_000L
        private const val WAVE_HISTORY_MS = 15 * 60_000L
        private const val WAVE_MAX_EVENTS = 400
        private const val WAVE_PEEK_STEPS = 80
        private const val WAVE_PEEK_MS = 10 * 60_000L
        private const val WAKE_REFRESH_MS = 30_000L
        private const val HELD_MAX_MS = 30 * 60_000L
        private const val CARRY_LIMIT_MS = 60_000L
        private const val WAKE_TIMEOUT_MS = 120_000L
    }
}
