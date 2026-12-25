package com.osscv.bleremote.control

import android.content.Context
import android.os.SystemClock
import com.osscv.bleremote.ble.LinkedDevice
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.LiveWave
import com.osscv.bleremote.core.Point
import com.osscv.bleremote.core.PointLevel
import com.osscv.bleremote.core.PointMixer
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.PointSetting
import com.osscv.bleremote.core.Points
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.remoteController
import com.osscv.bleremote.sense.PhoneBuzzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Which points there are with the current settings, in the order they are shown. */
fun points(context: Context, prefs: Prefs, output: PlayOn = prefs.playOn): List<Point> = buildList {
    if (output != PlayOn.PHONE) {
        val broadcast = prefs.deviceKind == DeviceKind.BROADCAST
        add(Point.FIRST_A)
        if (prefs.splitFirst && (broadcast || LinkedDevice.get(context).hasSecondPart)) add(Point.FIRST_B)
        if (prefs.secondAddress != null) {
            add(Point.SECOND_A)
            if (prefs.splitSecond && LinkedDevice.second(context).hasSecondPart) add(Point.SECOND_B)
        }
    }
    if (output != PlayOn.DEVICE) add(Point.PHONE)
}

/**
 * Brings the level that plays to every point: the broadcast channels, one or two connected
 * devices and the phone's own motor. With one point it does nothing extra. Main thread only.
 */
class PointOutput(private val context: Context, private val prefs: Prefs, private val scope: CoroutineScope) {
    private val controller = context.remoteController
    private val buzzer = PhoneBuzzer(context)
    private val first get() = LinkedDevice.get(context)
    private val second get() = LinkedDevice.second(context)

    private var mixer: PointMixer? = null
    private var made: Any? = null
    private var job: Job? = null
    private var onAir: List<Command> = emptyList()

    /** Plays the same again; a device tells only after connecting that it has a second part. */
    private var again: (() -> Unit)? = null
    private var watching: Job? = null

    private fun watch() {
        if (watching != null) return
        watching = scope.launch {
            combine(first.state, second.state) { _, _ -> first.hasSecondPart to second.hasSecondPart }
                .distinctUntilChanged().drop(1).collect { again?.invoke() }
        }
    }

    fun play(deviceId: DeviceId, command: Command, output: PlayOn, max: Int, direct: List<Int>?) {
        again = { play(deviceId, command, output, max, direct) }
        watch()
        val points = points(context, prefs, output)
        val settings = prefs.points
        // The mixer remembers what played before, so it is kept until something about the points changes.
        val key = listOf(points, settings, max)
        if (made != key) {
            made = key
            mixer = PointMixer(points, settings, max)
            onAir = emptyList()
        }
        val m = mixer!!
        m.set(LiveWave.levelOf(command), now(), direct)
        job?.cancel()
        job = scope.launch {
            while (true) {
                val levels = m.at(now())
                show(levels, settings)
                val commands = apply(deviceId, command, levels)
                val next = m.nextChangeMs(now())
                if (commands.size < 2 && next == null) return@launch
                // Different levels for the two channels go out in turn; each stays on air long enough to be heard.
                var i = 0
                while (next == null || now() < next) {
                    if (commands.size > 1) controller.send(deviceId, commands[i++ % commands.size])
                    val left = next?.let { it - now() } ?: Long.MAX_VALUE
                    delay(if (commands.size > 1) minOf(CHANNEL_MS, left).coerceAtLeast(1) else left.coerceAtLeast(1))
                }
            }
        }
    }

    /** Sends [levels] on; returns the broadcasts that have to be repeated in turn, if more than one. */
    private fun apply(deviceId: DeviceId, asked: Command, levels: Map<Point, Int>): List<Command> {
        val a = levels[Point.FIRST_A]
        val b = levels[Point.FIRST_B]
        var commands = emptyList<Command>()
        if (a != null) {
            if (prefs.deviceKind == DeviceKind.LINKED) {
                first.resume()
                first.play(a, b)
            } else {
                // One point at the level that was asked for: exactly the command that was asked for.
                commands = if (b == null && a == LiveWave.levelOf(asked)) listOf(asked) else Points.commands(a, b ?: a)
                if (commands.size == 1 && commands != onAir) controller.send(deviceId, commands[0])
                onAir = commands
            }
        }
        levels[Point.SECOND_A]?.let {
            second.resume()
            second.play(it, levels[Point.SECOND_B])
        }
        levels[Point.PHONE]?.let(buzzer::level)
        return commands
    }

    private fun show(levels: Map<Point, Int>, settings: Map<Point, PointSetting>) {
        SessionStore.setPoints(if (levels.size < 2) emptyList() else levels.map { (p, l) -> PointLevel(Points.name(p, settings), l) })
    }

    /** Bluetooth came back: put on air again what should be there. */
    fun resend(deviceId: DeviceId) {
        onAir.singleOrNull()?.let { controller.send(deviceId, it) }
    }

    /** Silences everything except the broadcast, which the caller stops. False if a connected device could not be reached. */
    fun stop(output: PlayOn): Boolean {
        job?.cancel()
        job = null
        again = null
        mixer?.set(0, now())
        onAir = emptyList()
        SessionStore.setPoints(emptyList())
        buzzer.stop()
        val firstReached = first.stop()
        val secondReached = second.stop()
        if (output == PlayOn.PHONE) return true
        // Not connected, for example after the app was ended: connecting brings it to level 0.
        if (!firstReached && prefs.deviceKind == DeviceKind.LINKED) first.resume()
        if (!secondReached && prefs.secondAddress != null) second.resume()
        return (firstReached || prefs.deviceKind != DeviceKind.LINKED || prefs.linkedAddress == null) && (secondReached || prefs.secondAddress == null)
    }

    /** For when the service ends: only the phone's motor belongs to it. */
    fun close() {
        job?.cancel()
        buzzer.stop()
    }

    private fun now() = SystemClock.elapsedRealtime()

    private companion object {
        const val CHANNEL_MS = 700L
    }
}
