package com.example.bleremote.ui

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
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.bleremote.R
import com.example.bleremote.ble.LegacyAdvertiser
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.control.SessionStore
import com.example.bleremote.core.NowPlaying
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import com.example.bleremote.ui.Dialogs.setTextOrHide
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
        activity.findViewById<MaterialButton>(R.id.stop_button).setOnClickListener {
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
        titleText.text = np.title
        detailText.setTextOrHide(np.detail)
        clockText.setTextOrHide(np.clock)
        clockLabel.setTextOrHide(np.clockLabel)
        limitText.setTextOrHide(np.limit)
        // While something plays, the animated wave replaces the progress line.
        val wave = state.wave?.takeIf { np.kind != NowPlaying.Kind.IDLE }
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
        onState(state)
    }

    private fun renderBanner(state: SessionState) {
        val controller = activity.remoteController
        val error = state.error
        when {
            !controller.hasPermission() -> showBanner(R.string.banner_permission, R.string.banner_allow) {
                gate.requestAccess()
            }
            !controller.isBluetoothOn() -> showBanner(R.string.banner_bluetooth_off, R.string.banner_turn_on) {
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
        val (container, onContainer) = when (kind) {
            NowPlaying.Kind.IDLE -> com.google.android.material.R.attr.colorSurfaceContainerHighest to
                com.google.android.material.R.attr.colorOnSurface
            NowPlaying.Kind.RUNNING -> com.google.android.material.R.attr.colorPrimaryContainer to
                com.google.android.material.R.attr.colorOnPrimaryContainer
            NowPlaying.Kind.PAUSED -> com.google.android.material.R.attr.colorTertiaryContainer to
                com.google.android.material.R.attr.colorOnTertiaryContainer
            NowPlaying.Kind.STOPPING -> com.google.android.material.R.attr.colorErrorContainer to
                com.google.android.material.R.attr.colorOnErrorContainer
        }
        val fg = MaterialColors.getColor(card, onContainer)
        card.setCardBackgroundColor(MaterialColors.getColor(card, container))
        listOf(stateText, titleText, detailText, clockText, clockLabel, limitText).forEach { it.setTextColor(fg) }
        TextViewCompat.setCompoundDrawableTintList(limitText, ColorStateList.valueOf(fg))
        progress.color = fg
        waveView.color = fg
        bannerIcon.imageTintList = ColorStateList.valueOf(MaterialColors.getColor(card, com.google.android.material.R.attr.colorOnErrorContainer))
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
