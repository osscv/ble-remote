package com.example.bleremote.ui

import android.os.Bundle
import android.text.InputFilter
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import com.example.bleremote.R
import com.example.bleremote.control.Targets
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.Hex
import com.example.bleremote.core.ModeNames
import com.example.bleremote.core.RfPayload
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.StartTarget
import com.example.bleremote.security.AppLock
import com.example.bleremote.surfaces.Surfaces
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Device ID, mode names, favourite, safety and privacy settings. Changes save as you type. */
class SettingsActivity : BaseActivity() {

    private lateinit var idLayout: TextInputLayout
    private lateinit var idInput: TextInputEditText
    private lateinit var previewText: TextView
    private lateinit var maxLayout: TextInputLayout
    private lateinit var maxInput: TextInputEditText
    private lateinit var discreetSwitch: MaterialSwitch
    private lateinit var lockSwitch: MaterialSwitch
    private var targets = emptyList<Pair<StartTarget, String>>()
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        // Device ID
        idLayout = findViewById(R.id.device_id_layout)
        idInput = findViewById(R.id.device_id_input)
        previewText = findViewById(R.id.preview_text)
        idInput.filters = arrayOf(HEX_ONLY, InputFilter.AllCaps(), InputFilter.LengthFilter(DeviceId.LENGTH * 2))
        if (savedInstanceState == null) idInput.setText(prefs.deviceId.hex)
        idInput.doAfterTextChanged { onIdChanged() }
        onIdChanged()
        findViewById<MaterialButton>(R.id.reset_button).setOnClickListener { idInput.setText(DeviceId.DEFAULT_HEX) }

        buildModeNameFields(findViewById(R.id.mode_names_grid))

        // Safety
        maxLayout = findViewById(R.id.max_session_layout)
        maxInput = findViewById(R.id.max_session_input)
        maxInput.setText(prefs.maxSessionMinutes.toString())
        maxInput.doAfterTextChanged {
            val value = RunPlan.parseMinutes(it?.toString())
            maxLayout.error = if (value == null) getString(R.string.minutes_error, RunPlan.MAX_MINUTES) else null
            if (value != null) prefs.maxSessionMinutes = value
        }

        // Privacy
        discreetSwitch = findViewById(R.id.discreet_switch)
        lockSwitch = findViewById(R.id.lock_switch)
        discreetSwitch.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            prefs.discreetNotifications = checked
            Surfaces.update(this)
        }
        lockSwitch.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            onLockToggled(checked)
        }
    }

    override fun onUnlocked() {
        binding = true
        discreetSwitch.isChecked = prefs.discreetNotifications
        lockSwitch.isChecked = prefs.appLockEnabled
        binding = false

        targets = Targets.options(this)
        val current = targets.indexOfFirst { it.first == prefs.favourite }.coerceAtLeast(0)
        Dropdown(findViewById(R.id.favourite_input), targets.map { it.second }, current) { index ->
            prefs.favourite = targets[index].first
            Surfaces.update(this)
        }
    }

    private fun onIdChanged() {
        val id = DeviceId.parse(idInput.text?.toString())
        if (id == null) {
            idLayout.error = if ((idInput.text?.length ?: 0) == DeviceId.LENGTH * 2) getString(R.string.device_id_error) else null
            previewText.text = getString(R.string.preview_invalid)
            return
        }
        idLayout.error = null
        if (id != prefs.deviceId) prefs.deviceId = id
        previewText.text = getString(
            R.string.preview_packets,
            Hex.encode(RfPayload.generate(id, Command.mode(1))),
            Hex.encode(RfPayload.generate(id, Command.STOP_ALL)),
        )
    }

    private fun buildModeNameFields(grid: GridLayout) {
        for (n in 1..Command.MODE_COUNT) {
            val layout = layoutInflater.inflate(R.layout.item_mode_name, grid, false) as TextInputLayout
            layout.hint = getString(R.string.mode_label, n)
            val input = layout.editText as TextInputEditText
            input.filters = arrayOf(InputFilter.LengthFilter(ModeNames.MAX_LENGTH))
            input.setText(prefs.modeName(n))
            input.doAfterTextChanged {
                prefs.setModeName(n, it?.toString().orEmpty())
                Surfaces.update(this)
            }
            val params = GridLayout.LayoutParams(
                GridLayout.spec((n - 1) / 3, 1f),
                GridLayout.spec((n - 1) % 3, 1f),
            ).apply {
                width = 0
                val m = resources.getDimensionPixelSize(R.dimen.mode_button_margin)
                setMargins(m, m, m, m)
            }
            grid.addView(layout, params)
        }
    }

    private fun onLockToggled(enable: Boolean) {
        if (!enable) {
            prefs.appLockEnabled = false
            onUnlocked()
            return
        }
        if (!AppLock.canAuthenticate(this)) {
            Toast.makeText(this, R.string.lock_needs_screen_lock, Toast.LENGTH_LONG).show()
            onUnlocked()
            return
        }
        // Confirm once so the user knows the unlock method works.
        binding = true
        lockSwitch.isChecked = false
        binding = false
        authenticate(getString(R.string.lock_confirm_title)) {
            prefs.appLockEnabled = true
            AppLock.unlock()
            onUnlocked()
            Toast.makeText(this, R.string.lock_enabled, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        val HEX_ONLY = InputFilter { source, start, end, _, _, _ ->
            val kept = (start until end).map { source[it] }.filter { Character.digit(it, 16) >= 0 }
            if (kept.size == end - start) null else kept.joinToString("")
        }
    }
}
