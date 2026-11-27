package com.example.bleremote.ui

import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.Prefs
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Binds the shared status card (include_status) and STOP button of a screen and keeps
 * them live while the screen is visible.
 */
class SessionBar(
    private val activity: BaseActivity,
    private val gate: CommandGate,
    private val onState: (SessionState) -> Unit = {},
) {
    private val prefs = Prefs(activity)
    private val statusText: TextView = activity.findViewById(R.id.status_text)
    private val limitText: TextView = activity.findViewById(R.id.limit_text)
    private val errorText: TextView = activity.findViewById(R.id.error_text)
    private val noticeText: TextView = activity.findViewById(R.id.notice_text)
    private val deviceText: TextView = activity.findViewById(R.id.device_text)

    init {
        activity.findViewById<MaterialButton>(R.id.stop_button).setOnClickListener {
            // STOP is never blocked by Bluetooth being off: the session still ends.
            gate.run(needsBluetooth = false) { RemoteCommands.stop(activity) }
        }
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RemoteCommands.state.collectLatest { state ->
                    while (true) {
                        render(state)
                        if (state.phase is SessionPhase.Idle) break
                        delay(TICK_MS)
                    }
                }
            }
        }
    }

    /** Re-reads settings that may have changed on another screen. */
    fun refresh() {
        deviceText.text = activity.getString(R.string.device_id_line, prefs.deviceId.hex)
        render(RemoteCommands.state.value)
    }

    private fun render(state: SessionState) {
        val now = SystemClock.elapsedRealtime()
        statusText.text = StatusFormatter.status(state.phase, now, prefs.modeNames)
        show(limitText, state.limitAtMs?.takeIf { state.phase !is SessionPhase.Idle }?.let {
            StatusFormatter.limit(it, now)
        })
        show(errorText, state.error)
        show(noticeText, state.notice?.takeIf { state.phase is SessionPhase.Idle })
        onState(state)
    }

    private fun show(view: TextView, text: String?) {
        view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
