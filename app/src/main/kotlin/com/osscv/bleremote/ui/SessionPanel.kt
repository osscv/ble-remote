package com.osscv.bleremote.ui

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.ble.LegacyAdvertiser
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.PilotRunner
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.NowPlaying
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.SessionPhase
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.hasBluetooth
import com.osscv.bleremote.remoteController
import com.osscv.bleremote.ui.Dialogs.setTextOrHide
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Binds the "now playing" card (include_now_playing) and the STOP button, keeps them live
 * while the screen is visible, and shows a banner when Bluetooth access or Bluetooth
 * itself is missing, with a button that fixes it.
 */
class SessionPanel(
    private val activity: BaseActivity,
    private val gate: CommandGate,
    private val onState: (SessionState) -> Unit = {},
) {
    private val card: MaterialCardView = activity.findViewById(R.id.now_playing_card)
    private val stateText: TextView = activity.findViewById(R.id.np_state)
    private val titleText: TextView = activity.findViewById(R.id.np_title)
    private val detailText: TextView = activity.findViewById(R.id.np_detail)
    private val clockText: TextView = activity.findViewById(R.id.np_clock)
    private val clockLabel: TextView = activity.findViewById(R.id.np_clock_label)
    private val progress: ProgressLine = activity.findViewById(R.id.np_progress)
    private val waveView: LiveWaveView = activity.findViewById(R.id.np_wave)
    private val limitText: TextView = activity.findViewById(R.id.np_limit)
    private val foot: View = activity.findViewById(R.id.np_foot)
    private val controls: PlayerControls = PlayerControls(
        activity, activity.findViewById(R.id.np_controls), activity.findViewById(R.id.np_softer), activity.findViewById(R.id.np_pause), activity.findViewById(R.id.np_stronger),
    )
    private val header: View = activity.findViewById(R.id.np_header)
    private val stopButton: StopButton = activity.findViewById(R.id.stop_button)
    private val banner: View = activity.findViewById(R.id.np_banner)
    private val bannerIcon: ImageView = activity.findViewById(R.id.np_banner_icon)
    private val bannerText: TextView = activity.findViewById(R.id.np_banner_text)
    private val bannerAction: MaterialButton = activity.findViewById(R.id.np_banner_action)

    private val prefs = Prefs(activity)
    private var lastKind: NowPlaying.Kind? = null

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = render(SessionStore.state.value)
    }

    init {
        card.setOnClickListener { when {
                !SessionStore.isActive -> Unit
                // The autopilot has a view of its own.
                PilotRunner.state.value != null -> if (activity !is AutopilotActivity) activity.startActivity(Intent(activity, AutopilotActivity::class.java))
                else -> NowSheet(activity).show()
            } }
        stopButton.setOnClickListener {
            it.stopTap()
            // STOP is never blocked by Bluetooth being off: the session still ends.
            gate.run(needsBluetooth = false) { RemoteCommands.stop(activity) }
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                ContextCompat.registerReceiver(
                    activity,
                    bluetoothReceiver,
                    IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                try {
                    RemoteCommands.state.collectLatest { state ->
                        while (true) {
                            render(state)
                            if (state.phase is SessionPhase.Idle) break
                            delay(TICK_MS)
                        }
                    }
                } finally {
                    activity.unregisterReceiver(bluetoothReceiver)
                }
            }
        }
    }

    /** Re-reads settings and permissions that may have changed elsewhere. */
    fun refresh() = render(SessionStore.state.value)

    private fun render(state: SessionState) {
        val np = NowPlaying.from(state, SystemClock.elapsedRealtime(), prefs.modeNames)
        if (np.kind != lastKind) applyColors(np.kind)

        stateText.setText(
            when (np.kind) {
                NowPlaying.Kind.IDLE -> R.string.state_ready
                NowPlaying.Kind.RUNNING -> R.string.state_running
                NowPlaying.Kind.PAUSED -> R.string.state_paused
                NowPlaying.Kind.STOPPING -> R.string.state_stopping
            },
        )
        val idle = np.kind == NowPlaying.Kind.IDLE
        // While nothing plays there is nothing to say, unless something ended on its own.
        val notice = state.notice
        titleText.text = if (idle && notice != null) activity.getString(R.string.state_ended) else np.title
        // With several points, what each of them does says more than the description.
        detailText.setTextOrHide(if (np.kind == NowPlaying.Kind.RUNNING && state.points.isNotEmpty()) state.points.joinToString("  ·  ") { "${it.name} ${it.level}" } else np.detail)
        stateText.visibility = if (idle) View.GONE else View.VISIBLE
        header.visibility = if (idle && notice == null) View.GONE else View.VISIBLE
        clockText.visibility = View.VISIBLE
        clockText.setTextOrHide(np.clock)
        clockLabel.setTextOrHide(np.clockLabel)
        // It keeps its place while the controls are there, so that they do not move.
        limitText.text = np.limit.orEmpty()
        limitText.visibility = if (np.limit == null) View.INVISIBLE else View.VISIBLE
        controls.render(state.tuned.takeIf { np.kind == NowPlaying.Kind.RUNNING || np.kind == NowPlaying.Kind.PAUSED })
        foot.visibility = if (np.limit == null && !controls.shown) View.GONE else View.VISIBLE
        val opens = np.kind == NowPlaying.Kind.RUNNING || np.kind == NowPlaying.Kind.PAUSED
        if (card.isClickable != opens) {
            card.isClickable = opens
            card.isFocusable = opens
        }
        // While something plays, the animated wave replaces the progress line. A small phone
        // only has room for the line; the wave is in the large view.
        val wave = state.wave?.takeIf { np.kind != NowPlaying.Kind.IDLE && !activity.isShort }
        val p = np.progress
        if (wave != null) {
            waveView.playing = np.kind == NowPlaying.Kind.RUNNING
            waveView.setWave(wave)
            waveView.visibility = View.VISIBLE
            waveView.invalidate() // keeps it moving when system animations are off
            progress.visibility = View.GONE
        } else {
            waveView.visibility = View.GONE
            waveView.setWave(null)
            if (p == null) {
                progress.visibility = View.GONE
            } else {
                progress.visibility = View.VISIBLE
                progress.fraction = p
            }
        }
        renderBanner(state)
        card.visibility = if (header.visibility == View.VISIBLE || banner.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        onState(state)
    }

    private fun renderBanner(state: SessionState) {
        val controller = activity.remoteController
        val error = state.error
        val usesDevice = prefs.playOn != PlayOn.PHONE
        (banner.layoutParams as ViewGroup.MarginLayoutParams).topMargin = if (header.visibility == View.VISIBLE) activity.dp(12) else 0
        when {
            // Home says what works without Bluetooth; there is nothing to turn on.
            usesDevice && !activity.hasBluetooth -> banner.visibility = View.GONE
            usesDevice && prefs.deviceKind == DeviceKind.BROADCAST && !controller.hasPermission() -> showBanner(R.string.banner_permission, R.string.banner_allow) {
                gate.requestAccess()
            }
            usesDevice && !controller.isBluetoothOn() -> showBanner(R.string.banner_bluetooth_off, R.string.banner_turn_on) {
                try {
                    activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    // No settings screen to offer.
                }
            }
            error != null && error != LegacyAdvertiser.ERROR_BLUETOOTH_OFF &&
                error != LegacyAdvertiser.ERROR_PERMISSION -> {
                banner.visibility = View.VISIBLE
                bannerText.text = error
                bannerAction.setText(R.string.dismiss)
                bannerAction.setOnClickListener { SessionStore.setError(null) }
            }
            else -> banner.visibility = View.GONE
        }
    }

    private fun showBanner(text: Int, action: Int, onAction: () -> Unit) {
        banner.visibility = View.VISIBLE
        bannerText.setText(text)
        bannerAction.setText(action)
        bannerAction.setOnClickListener { onAction() }
    }

    private fun applyColors(kind: NowPlaying.Kind) {
        lastKind = kind
        stopButton.state = when (kind) {
            NowPlaying.Kind.IDLE -> StopButton.State.IDLE
            NowPlaying.Kind.STOPPING -> StopButton.State.STOPPING
            else -> StopButton.State.PLAYING
        }
        val (container, onContainer) = when (kind) {
            NowPlaying.Kind.IDLE, NowPlaying.Kind.PAUSED -> R.attr.stagePill to R.attr.onStagePill
            NowPlaying.Kind.RUNNING -> R.attr.player to R.attr.onPlayer
            NowPlaying.Kind.STOPPING -> com.google.android.material.R.attr.colorErrorContainer to
                com.google.android.material.R.attr.colorOnErrorContainer
        }
        val fg = MaterialColors.getColor(card, onContainer)
        card.setCardBackgroundColor(MaterialColors.getColor(card, container))
        listOf(stateText, titleText, detailText, clockText, clockLabel, limitText).forEach { it.setTextColor(fg) }
        TextViewCompat.setCompoundDrawableTintList(limitText, ColorStateList.valueOf(fg))
        progress.color = fg
        controls.colours(fg, MaterialColors.getColor(card, container))
        waveView.color = fg
        bannerIcon.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(card, com.google.android.material.R.attr.colorOnErrorContainer))
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
