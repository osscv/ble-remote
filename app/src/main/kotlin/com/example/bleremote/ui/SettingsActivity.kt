package com.example.bleremote.ui

import android.os.Bundle
import android.text.InputFilter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.example.bleremote.R
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.Hex
import com.example.bleremote.core.RfPayload
import com.example.bleremote.data.Prefs
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var idLayout: TextInputLayout
    private lateinit var idInput: TextInputEditText
    private lateinit var previewText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)

        applySystemBarInsets(findViewById(R.id.root))
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        idLayout = findViewById(R.id.device_id_layout)
        idInput = findViewById(R.id.device_id_input)
        previewText = findViewById(R.id.preview_text)

        idInput.filters = arrayOf(HEX_ONLY, InputFilter.AllCaps(), InputFilter.LengthFilter(DeviceId.LENGTH * 2))
        if (savedInstanceState == null) idInput.setText(prefs.deviceId.hex)
        idInput.doAfterTextChanged { onIdChanged() }
        onIdChanged()

        findViewById<MaterialButton>(R.id.reset_button).setOnClickListener {
            idInput.setText(DeviceId.DEFAULT_HEX)
        }
        findViewById<MaterialButton>(R.id.save_button).setOnClickListener { save() }
    }

    private fun onIdChanged() {
        val id = DeviceId.parse(idInput.text?.toString())
        idLayout.error = null
        previewText.text = if (id == null) {
            getString(R.string.preview_invalid)
        } else {
            getString(
                R.string.preview_packets,
                Hex.encode(RfPayload.generate(id, Command.mode(1))),
                Hex.encode(RfPayload.generate(id, Command.STOP_ALL)),
            )
        }
    }

    private fun save() {
        val id = DeviceId.parse(idInput.text?.toString())
        if (id == null) {
            idLayout.error = getString(R.string.device_id_error)
            return
        }
        prefs.deviceId = id
        Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    private companion object {
        val HEX_ONLY = InputFilter { source, start, end, _, _, _ ->
            val kept = (start until end).map { source[it] }.filter { Character.digit(it, 16) >= 0 }
            if (kept.size == end - start) null else kept.joinToString("")
        }
    }
}
