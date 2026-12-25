package com.osscv.bleremote

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Tune
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.ProgramCodec
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.service.RunService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration

/** Drives the run engine with a simulated clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
open class RunServiceTest {

    private lateinit var app: Application
    private lateinit var prefs: Prefs
    private var service: ServiceController<RunService>? = null
    private var startId = 0

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.POST_NOTIFICATIONS)
        val adapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(adapter).setEnabled(true)
        shadowOf(adapter).setIsMultipleAdvertisementSupported(true)
        prefs = Prefs(app)
        prefs.maxSessionMinutes = 0
        SessionStore.setPhase(SessionPhase.Idle)
        SessionStore.setError(null)
        SessionStore.setNotice(null)
        SessionStore.setLimit(null)
    }

    private val history: List<Int> get() = app.remoteController.history

    private fun advance(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    private fun deliver(intent: Intent) {
        val controller = service ?: Robolectric.buildService(RunService::class.java, intent).create().also { service = it }
        controller.withIntent(intent).startCommand(0, ++startId)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A person's start, as RemoteCommands does it. Returns the session id. */
    private fun start(spec: ProgramSpec): Long {
        val id = SessionStore.gate.open()
        deliver(startIntent(spec, id))
        return id
    }

    private fun startIntent(spec: ProgramSpec, id: Long) = Intent(app, RunService::class.java)
        .setAction(RunService.ACTION_START)
        .putExtra(RunService.EXTRA_PROGRAM, ProgramCodec.encode(spec))
        .putExtra(RunService.EXTRA_SESSION, id)

    /** STOP as RemoteCommands sends it: the gate hears it at once, the service a moment later. */
    private fun toldStop(byGuest: Boolean = false): Intent {
        SessionStore.gate.stopping()
        return Intent(app, RunService::class.java).setAction(RunService.ACTION_STOP)
            .putExtra(RunService.EXTRA_TOLD, true).putExtra(RunService.EXTRA_BY_GUEST, byGuest)
    }

    /** What a sensor, the guide or a guest sends: it may only continue the session it belongs to. */
    private fun update(spec: ProgramSpec, id: Long) = deliver(
        Intent(app, RunService::class.java)
            .setAction(RunService.ACTION_START)
            .putExtra(RunService.EXTRA_PROGRAM, ProgramCodec.encode(spec))
            .putExtra(RunService.EXTRA_CONTINUES, id),
    )

    private fun stop() = deliver(Intent(app, RunService::class.java).setAction(RunService.ACTION_STOP))

    private fun activeCode(): Int? = (SessionStore.phase as? SessionPhase.Active)?.command?.code

    @Test
    fun customProgram_runsEachStepThenStops() {
        start(ProgramSpec.Custom("Chain", listOf(SeqStep(1, 120), SeqStep(3, 60), SeqStep(0, 10), SeqStep(6, 30))))
        assertEquals(1, activeCode())
        assertEquals("Chain", (SessionStore.phase as SessionPhase.Active).title)

        advance(121)
        assertEquals(3, activeCode())

        advance(60)
        assertTrue(SessionStore.phase is SessionPhase.Paused)
        assertEquals(0, history.last()) // A pause sends STOP.

        advance(10)
        assertEquals(6, activeCode())

        advance(30)
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        assertTrue(app.remoteController.isAdvertising)

        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(listOf(1, 3, 0, 6, 0), history)
        assertFalse(app.remoteController.isAdvertising)
        assertTrue(shadowOf(service!!.get()).isStoppedBySelf)
    }

    @Test
    fun timer_runOnceThenStop() {
        start(ProgramSpec.Timer(Command.mode(2).code, runMinutes = 1))
        val phase = SessionStore.phase as SessionPhase.Active
        assertEquals(2, phase.command.code)
        assertNotNull(phase.endsAtMs)

        advance(59)
        assertEquals(2, activeCode())
        advance(2)
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(listOf(2, 0), history)
    }

    @Test
    fun stopRequest_sendsStopForThreeSecondsThenGoesIdle() {
        start(ProgramSpec.Timer(Command.mode(5).code))
        assertEquals(5, activeCode())

        stop()
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        assertEquals(0, history.last())

        advance(2)
        assertTrue(app.remoteController.isAdvertising)
        advance(2)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertFalse(app.remoteController.isAdvertising)
    }

    @Test
    fun sessionLimit_stopsUnlimitedRun() {
        prefs.maxSessionMinutes = 1
        start(ProgramSpec.Timer(Command.mode(4).code))
        assertNotNull(SessionStore.state.value.limitAtMs)

        advance(59)
        assertEquals(4, activeCode())
        advance(2)
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(com.osscv.bleremote.core.tr("Stopped automatically at the {0}-minute session limit", 1), SessionStore.state.value.notice)
        assertNull(SessionStore.state.value.limitAtMs)
        assertEquals(listOf(4, 0), history)
    }

    @Test
    fun sessionLimit_isNotResetBySwitchingModes() {
        prefs.maxSessionMinutes = 2
        start(ProgramSpec.Timer(Command.mode(1).code))
        advance(90)
        start(ProgramSpec.Timer(Command.mode(2).code))
        assertEquals(2, activeCode())

        advance(29)
        assertEquals(2, activeCode())
        advance(2) // 121 s since the first command.
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
    }

    @Test
    fun destroyingTheService_stillSendsStop() {
        start(ProgramSpec.Timer(Command.mode(7).code))
        assertEquals(7, activeCode())

        service!!.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        assertEquals(0, history.last())

        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertFalse(app.remoteController.isAdvertising)
    }

    @Test
    fun invalidProgram_isTreatedAsStop() {
        deliver(
            Intent(app, RunService::class.java)
                .setAction(RunService.ACTION_START)
                .putExtra(RunService.EXTRA_SESSION, SessionStore.gate.open())
                .putExtra(RunService.EXTRA_PROGRAM, """{"type":"custom","name":"","steps":[]}"""),
        )
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(listOf(0), history)
    }

    @Test
    fun live_pausesUntilTheNextCommand_andKeepsTheLimit() {
        prefs.maxSessionMinutes = 5
        start(ProgramSpec.Live(Command.mode(3).code))
        assertEquals(3, activeCode())
        val limit = SessionStore.state.value.limitAtMs

        start(ProgramSpec.Live(0))
        val paused = SessionStore.phase as SessionPhase.Paused
        assertNull(paused.resumesAtMs)
        assertEquals(0, history.last())

        advance(120)
        assertTrue(SessionStore.phase is SessionPhase.Paused) // no timeout of its own

        start(ProgramSpec.Live(Command.mode(5).code))
        assertEquals(5, activeCode())
        assertEquals(limit, SessionStore.state.value.limitAtMs)
    }

    @Test
    fun afterStop_updatesCannotStartItAgain() {
        val id = start(ProgramSpec.Live(Command.mode(4).code))
        update(ProgramSpec.Live(Command.mode(6).code), id)
        assertEquals(6, activeCode())

        SessionStore.gate.stopping()
        stop()
        // A sensor keeps sending during and after the STOP sequence.
        repeat(20) {
            update(ProgramSpec.Live(Command.mode(7).code), id)
            advance(1)
        }
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(listOf(4, 6, 0), history)
        assertFalse(app.remoteController.isAdvertising)
    }

    @Test
    fun afterAutoStop_updatesCannotStartItAgain() {
        prefs.maxSessionMinutes = 1
        val id = start(ProgramSpec.Live(Command.mode(3).code))
        repeat(90) {
            update(ProgramSpec.Live(Command.mode(if (it % 2 == 0) 3 else 5).code), id)
            advance(1)
        }
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(0, history.last())
        assertFalse(app.remoteController.isAdvertising)
    }

    @Test
    fun aStartThatArrivesAfterStop_isIgnored() {
        val late = startIntent(ProgramSpec.Live(Command.mode(4).code), SessionStore.gate.open())
        val stop = toldStop()
        deliver(late)
        deliver(stop)
        assertNull(activeCode())
        advance(4)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(listOf(0), history)
    }

    @Test
    fun aStartRightAfterStop_playsAndCanBeContinued() {
        start(ProgramSpec.Live(Command.mode(4).code))
        val stop = toldStop()
        val id = SessionStore.gate.open()
        deliver(stop)
        deliver(startIntent(ProgramSpec.Live(Command.mode(2).code), id))
        assertEquals(2, activeCode())
        assertTrue(SessionStore.gate.mayContinue(id))
        update(ProgramSpec.Live(Command.mode(5).code), id)
        advance(10)
        assertEquals(5, activeCode())
    }

    @Test
    fun sessionLimit_isNotResetByAGuestWhoStopsAndStartsAgain() {
        prefs.maxSessionMinutes = 2
        start(ProgramSpec.Live(Command.mode(4).code))
        val limit = SessionStore.state.value.limitAtMs
        advance(60)
        deliver(toldStop(byGuest = true))
        advance(10)
        start(ProgramSpec.Live(Command.mode(4).code))
        assertEquals(limit, SessionStore.state.value.limitAtMs)
        deliver(toldStop())
        advance(10)
        start(ProgramSpec.Live(Command.mode(4).code))
        assertTrue(SessionStore.state.value.limitAtMs!! > limit!!)
    }

    @Test
    fun anOpenSession_isRememberedUntilStopWasSent() {
        start(ProgramSpec.Live(Command.mode(4).code))
        assertNotNull(prefs.openDevice)
        stop()
        advance(4)
        assertNull(prefs.openDevice)
        // Android starts the service again without an intent when it had ended the app in between.
        prefs.openDevice = prefs.deviceId.hex
        service = null
        val again = Robolectric.buildService(RunService::class.java).create()
        again.get().onStartCommand(null, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(SessionStore.phase is SessionPhase.Stopping)
        advance(4)
        assertNull(prefs.openDevice)
    }

    @Test
    fun updatesFromAnEarlierSession_doNotTouchTheNewOne() {
        val old = start(ProgramSpec.Live(Command.mode(3).code))
        start(ProgramSpec.Timer(Command.mode(1).code))
        update(ProgramSpec.Live(Command.mode(9).code), old)
        assertEquals(1, activeCode())
    }

    private val chain = ProgramSpec.Custom("Chain", listOf(SeqStep(3, 60), SeqStep(5, 60)))

    /** What a press on the player sends. */
    private fun tune(what: Tune, id: Long, ms: Long = 0) =
        deliver(RemoteCommands.tuneIntent(app, what, id).putExtra(RunService.EXTRA_MS, ms))

    @Test
    fun strongerAndSofter_moveTheWholeProgram() {
        val id = start(chain)
        tune(Tune.STRONGER, id)
        assertEquals(4, activeCode())
        assertEquals(1, SessionStore.state.value.tuned?.shift)
        advance(61)
        assertEquals(6, activeCode())
        tune(Tune.SOFTER, id)
        tune(Tune.SOFTER, id)
        assertEquals(4, activeCode())
        advance(64)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertNull(SessionStore.state.value.tuned)
        assertEquals(listOf(3, 4, 6, 5, 4, 0), history)
    }

    @Test
    fun pause_isSilentAndKeepsTheRestOfTheProgram() {
        val id = start(chain)
        advance(20)
        tune(Tune.PAUSE, id)
        assertTrue(SessionStore.phase is SessionPhase.Paused)
        assertEquals(0, history.last())
        advance(300)
        assertTrue(SessionStore.phase is SessionPhase.Paused)
        tune(Tune.RESUME, id)
        assertEquals(3, activeCode())
        advance(38)
        assertEquals(3, activeCode())
        advance(3)
        assertEquals(5, activeCode())
    }

    @Test
    fun aForgottenPause_endsByItself() {
        val id = start(chain)
        tune(Tune.PAUSE, id)
        advance(31 * 60)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(0, history.last())
        assertNotNull(SessionStore.state.value.notice)
    }

    @Test
    fun moreTime_neverMovesTheLimit() {
        prefs.maxSessionMinutes = 1
        val id = start(ProgramSpec.Timer(Command.mode(2).code, runMinutes = 1))
        val limit = SessionStore.state.value.limitAtMs
        tune(Tune.LONGER, id, 10 * 60_000L)
        assertEquals(limit, SessionStore.state.value.limitAtMs)
        assertEquals(listOf(2), history) // Nothing changed for the device: nothing is sent again.
        advance(66)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
    }

    @Test
    fun aRunWithoutAnEnd_canBeGivenOne() {
        val id = start(ProgramSpec.Timer(Command.mode(2).code))
        advance(100)
        tune(Tune.END_IN, id, 5 * 60_000L)
        advance(299)
        assertEquals(2, activeCode())
        advance(6)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
    }

    @Test
    fun windDown_goesDownAndStops() {
        val id = start(ProgramSpec.Timer(Command.mode(4).code))
        tune(Tune.WIND_DOWN, id)
        advance(70)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        val sent = history.drop(1)
        assertEquals(sent.sortedDescending(), sent)
        assertEquals(0, sent.last())
    }

    @Test
    fun afterStop_thePlayerCannotStartItAgain() {
        val id = start(chain)
        tune(Tune.PAUSE, id)
        deliver(toldStop())
        for (what in Tune.entries) tune(what, id, 60_000)
        advance(10)
        for (what in Tune.entries) tune(what, id, 60_000)
        advance(10)
        assertEquals(SessionPhase.Idle, SessionStore.phase)
        assertEquals(0, history.last())
        assertFalse(app.remoteController.isAdvertising)
    }

    @Test
    fun aLateTap_doesNotTouchTheNextSession() {
        val old = start(chain)
        val new = start(chain)
        assertTrue(old != new)
        tune(Tune.STRONGER, old)
        assertEquals(3, activeCode())
        tune(Tune.STRONGER, new)
        assertEquals(4, activeCode())
    }

    @Test
    fun liveControl_isNotTunedFromThePlayer() {
        val id = start(ProgramSpec.Live(Command.mode(4).code))
        assertNull(SessionStore.state.value.tuned)
        tune(Tune.STRONGER, id)
        assertEquals(4, activeCode())
    }

    @Test
    fun strongerStaysUnderTheLimitOfThePlace() {
        val id = start(ProgramSpec.Timer(Command.mode(9).code))
        assertFalse(SessionStore.state.value.tuned!!.canStrengthen)
        tune(Tune.STRONGER, id)
        assertEquals(9, activeCode())
    }
}
