package com.osscv.bleremote.ui

import android.annotation.SuppressLint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import com.google.android.material.R as M
import com.google.android.material.card.MaterialCardView
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.GameKind
import com.osscv.bleremote.core.MovementMeter
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.ReactionGame
import com.osscv.bleremote.core.RhythmGame
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.SteadyGame
import com.osscv.bleremote.sense.PhoneBuzzer
import kotlin.random.Random

/** Small games that work with the phone alone; in Steady hand the device can join in. */
class GamesActivity : ScreenActivity(R.string.games_title) {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var buzzer: PhoneBuzzer
    private var playing: GameKind? = null
    private var big: TextView? = null
    private var small: TextView? = null
    private var onTap: (() -> Unit)? = null
    private var session = 0L
    private var withDevice = false
    private val meter = MovementMeter()
    private var steady: SteadyGame? = null
    private val motion = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val movement = meter.feed(event.values[0], event.values[1], event.values[2])
            steady?.let { onSteady(it, movement) }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            quit()
            menu()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buzzer = PhoneBuzzer(this)
        onBackPressedDispatcher.addCallback(this, back)
    }

    override fun render() {
        if (playing == null) menu()
    }

    override fun onStop() {
        if (playing != null) {
            quit()
            menu()
        }
        super.onStop()
    }

    private fun now() = SystemClock.elapsedRealtime()

    // --- Menu ---

    private fun menu() {
        content.removeAllViews()
        content.soft(getString(if (buzzer.available) R.string.games_intro else R.string.games_no_motor), top = 4)
        for (kind in GameKind.entries) {
            val best = prefs.bestScore(kind.name)
            content.card(top = 10, onClick = { begin(kind) }) {
                row(
                    when (kind) {
                        GameKind.REACTION -> R.drawable.ic_bolt
                        GameKind.RHYTHM -> R.drawable.ic_volume
                        GameKind.STEADY -> R.drawable.ic_trophy
                    },
                    kind.title, kind.howTo,
                )
                soft(if (best == 0) getString(R.string.games_not_played) else getString(R.string.games_best, best), top = 6)
            }
        }
        if (prefs.playOn != PlayOn.PHONE) {
            content.card(top = 10, padding = 12) {
                switchRow(R.drawable.ic_stat_remote, getString(R.string.games_device), getString(R.string.games_device_text), withDevice) { withDevice = it }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun begin(kind: GameKind) {
        quit()
        playing = kind
        back.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        content.removeAllViews()
        content.text(kind.title, M.attr.textAppearanceHeadlineSmall, top = 4)
        content.soft(kind.howTo)
        val pad = MaterialCardView(this, null, M.attr.materialCardViewFilledStyle).apply {
            radius = dp(28).toFloat()
            isClickable = true
            setCardBackgroundColor(color(M.attr.colorPrimaryContainer))
            addView(
                column(24) {
                    gravity = Gravity.CENTER
                    big = text("", M.attr.textAppearanceDisplaySmall, M.attr.colorOnPrimaryContainer).also { it.gravity = Gravity.CENTER }
                    small = text("", M.attr.textAppearanceTitleMedium, M.attr.colorOnPrimaryContainer, top = 8).also { it.gravity = Gravity.CENTER }
                },
            )
            // Counts on touch, not on release, so timing is fair.
            setOnTouchListener { v, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) onTap?.invoke()
                if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                true
            }
        }
        content.add(pad, top = 14, height = dp(320))
        when (kind) {
            GameKind.REACTION -> reaction()
            GameKind.RHYTHM -> rhythm()
            GameKind.STEADY -> steady()
        }
    }

    private fun say(title: String, text: String = "") {
        big?.text = title
        small?.text = text
    }

    // --- Games ---

    private fun reaction() {
        val game = ReactionGame()
        var buzzed = false
        fun round() {
            buzzed = false
            say(getString(R.string.game_wait), getString(R.string.game_round, game.round, ReactionGame.ROUNDS))
            val at = game.arm(now())
            handler.postDelayed({
                buzzed = true
                buzzer.tick(400, 255)
                say(getString(R.string.game_now), "")
            }, (at - now()).coerceAtLeast(0))
            onTap = {
                onTap = null
                handler.removeCallbacksAndMessages(null)
                buzzer.stop()
                val time = game.tap(now())
                if (game.done) {
                    finishGame(GameKind.REACTION, game.score, getString(R.string.game_average, game.times.average().toInt()))
                } else {
                    say(if (time == null) getString(R.string.game_early) else getString(R.string.game_ms, time), "")
                    handler.postDelayed({ round() }, 1_100)
                }
            }
        }
        round()
    }

    private fun rhythm() {
        val beat = RhythmGame.beat(Random.Default)
        val start = now() + 900
        val game = RhythmGame(beat, start)
        say(getString(R.string.game_feel), "")
        for (i in 0 until RhythmGame.LEAD_BEATS) {
            handler.postDelayed({
                buzzer.tick(70, 220)
                small?.text = "•".repeat(i % 4 + 1)
            }, start + i * beat - now())
        }
        handler.postDelayed({ say(getString(R.string.game_keep), "") }, start + RhythmGame.LEAD_BEATS * beat - beat / 2 - now())
        onTap = {
            val off = game.tap(now())
            if (off != null) {
                small?.text = when {
                    kotlin.math.abs(off) < beat / 12 -> getString(R.string.game_perfect)
                    off < 0 -> getString(R.string.game_bit_early)
                    else -> getString(R.string.game_bit_late)
                }
            }
        }
        handler.postDelayed({ finishGame(GameKind.RHYTHM, game.score, getString(R.string.game_tempo, (60_000 / beat).toInt())) }, game.endMs + beat / 2 - now())
    }

    private fun steady() {
        val sensors = getSystemService(SensorManager::class.java)
        val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelerometer == null) {
            say(getString(R.string.live_no_sensor), "")
            return
        }
        val go = {
            steady = SteadyGame(now())
            sensors.registerListener(motion, accelerometer, SensorManager.SENSOR_DELAY_GAME)
        }
        if (withDevice && prefs.playOn != PlayOn.PHONE) {
            gate.run(needsBluetooth = true) {
                session = RemoteCommands.open(this, live(1), Origin.GAME)
                go()
            }
        } else {
            go()
        }
    }

    private fun live(level: Int) = ProgramSpec.Live(Command.mode(level).code, GameKind.STEADY.title)

    private var steadyLevel = 0

    private fun onSteady(game: SteadyGame, movement: Float) {
        game.feed(movement, now())
        if (game.level != steadyLevel) {
            steadyLevel = game.level
            // Its session is over once it was stopped; the game then goes on with the phone alone.
            if (session != 0L && !RemoteCommands.update(this, live(steadyLevel), session)) session = 0
            if (session == 0L) buzzer.level(steadyLevel)
        }
        say(getString(R.string.game_seconds, game.seconds(now())), getString(R.string.game_steady, game.level, SteadyGame.MAX_WOBBLES - game.wobbles))
        if (game.over) finishGame(GameKind.STEADY, game.seconds(now()), getString(R.string.game_reached, game.level))
    }

    private fun finishGame(kind: GameKind, score: Int, detail: String) {
        val best = prefs.bestScore(kind.name)
        quit()
        playing = kind
        back.isEnabled = true
        if (score > best) prefs.setBestScore(kind.name, score)
        content.removeAllViews()
        content.card(top = 12, padding = 24) {
            addView(badge(R.drawable.ic_trophy, size = 56))
            text(getString(if (score > best) R.string.game_new_best else R.string.game_done), M.attr.textAppearanceTitleMedium, top = 14)
            text(if (kind == GameKind.STEADY) getString(R.string.game_seconds, score) else getString(R.string.game_points, score), M.attr.textAppearanceDisplaySmall)
            soft(detail)
            if (best > 0) soft(getString(R.string.games_best, maxOf(best, score)))
            buttons(
                makeButton(getString(R.string.games_all), kind = Kind.OUTLINED) { quit(); menu() },
                makeButton(getString(R.string.game_again), R.drawable.ic_refresh) { begin(kind) },
                top = 18,
            )
        }
    }

    /** Ends whatever is running, including the device's part. */
    private fun quit() {
        handler.removeCallbacksAndMessages(null)
        onTap = null
        steady = null
        steadyLevel = 0
        getSystemService(SensorManager::class.java)?.unregisterListener(motion)
        buzzer.stop()
        if (SessionStore.gate.mayContinue(session)) RemoteCommands.stop(this)
        session = 0
        playing = null
        back.isEnabled = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onSession(state: SessionState) {
        if (session != 0L && !SessionStore.gate.mayContinue(session)) {
            // STOP also ends the game.
            quit()
            menu()
        }
    }
}
