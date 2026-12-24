package com.osscv.bleremote.ui

import android.os.Bundle
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.Channel
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SessionPhase
import java.util.Locale

/**
 * Sends commands outside the 9 modes to find out what the device supports:
 * level commands 0x11–0x20 and per-channel commands 0x3n / 0x4n.
 */
class TestActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var panel: SessionPanel
    private lateinit var levelSlider: Slider
    private lateinit var levelValue: TextView
    private lateinit var channelSlider: Slider
    private lateinit var channelValue: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_test)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        levelSlider = findViewById(R.id.level_slider)
        levelValue = findViewById(R.id.level_value)
        levelSlider.setLabelFormatter { hex(levelCode(it)) }
        levelSlider.addOnChangeListener { _, _, _ -> renderLevel() }
        levelSlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}

            override fun onStopTrackingTouch(slider: Slider) {
                // While a level test is running, sliding switches to the new level.
                if (runningLevel() != null) sendLevel()
            }
        })
        findViewById<MaterialButton>(R.id.send_level).setOnClickListener { sendLevel() }
        renderLevel()

        channelSlider = findViewById(R.id.channel_mode_slider)
        channelValue = findViewById(R.id.channel_mode_value)
        channelSlider.setLabelFormatter { prefs.modeNames.mode(it.toInt()) }
        channelSlider.addOnChangeListener { _, _, _ -> renderChannel() }
        findViewById<MaterialButton>(R.id.send_ch1).setOnClickListener { sendChannel(Channel.CH1) }
        findViewById<MaterialButton>(R.id.send_ch2).setOnClickListener { sendChannel(Channel.CH2) }
        findViewById<MaterialButton>(R.id.send_all).setOnClickListener { sendChannel(Channel.ALL) }
        renderChannel()

        panel = SessionPanel(this, gate)
    }

    override fun onUnlocked() {
        panel.refresh()
        renderChannel()
    }

    private fun levelCode(value: Float) = value.toInt()

    private fun hex(code: Int) = String.format(Locale.ROOT, "0x%02X", code)

    private fun renderLevel() {
        val code = levelCode(levelSlider.value)
        levelValue.text = getString(R.string.test_level_value, code - LEVEL_BASE, hex(code))
    }

    private fun runningLevel(): Int? {
        val code = (SessionStore.phase as? SessionPhase.Active)?.command?.code ?: return null
        return code.takeIf { it in LEVEL_FIRST..LEVEL_LAST }
    }

    private fun sendLevel() {
        val code = levelCode(levelSlider.value)
        send(Command(code))
    }

    private fun renderChannel() {
        val mode = channelSlider.value.toInt()
        val names = prefs.modeNames
        channelValue.text = getString(
            R.string.test_channel_value,
            names.mode(mode),
            hex(Command.mode(mode, Channel.CH1).code),
            hex(Command.mode(mode, Channel.CH2).code),
        )
    }

    private fun sendChannel(channel: Channel) {
        send(Command.mode(channelSlider.value.toInt(), channel))
    }

    /** Runs [command] until STOP (the session limit still applies). */
    private fun send(command: Command) {
        gate.run(needsBluetooth = true) {
            RemoteCommands.start(this, ProgramSpec.Timer(command.code), Origin.OTHER)
        }
        levelSlider.confirmTap()
    }

    private companion object {
        const val LEVEL_BASE = 0x10
        const val LEVEL_FIRST = 0x11
        const val LEVEL_LAST = 0x20
    }
}
