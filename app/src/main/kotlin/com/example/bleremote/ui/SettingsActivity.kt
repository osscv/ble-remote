package com.example.bleremote.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.bleremote.R
import com.example.bleremote.ai.LocalAi
import com.example.bleremote.control.Targets
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.Durations
import com.example.bleremote.core.Hex
import com.example.bleremote.core.RfPayload
import com.example.bleremote.core.RunPlan
import com.example.bleremote.security.AppLock
import com.example.bleremote.surfaces.Surfaces
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings, grouped as General, Safety, Privacy and Device. Changes save immediately. */
class SettingsActivity : BaseActivity() {

    private lateinit var namesSummary: TextView
    private lateinit var favouriteSummary: TextView
    private lateinit var idLayout: TextInputLayout
    private lateinit var idInput: TextInputEditText
    private lateinit var previewText: TextView
    private lateinit var discreetSwitch: MaterialSwitch
    private lateinit var lockSwitch: MaterialSwitch
    private lateinit var shakeSwitch: MaterialSwitch
    private lateinit var screenOffSwitch: MaterialSwitch
    private lateinit var aiStatus: TextView
    private lateinit var aiRemove: View

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        // General
        namesSummary = findViewById(R.id.mode_names_summary)
        favouriteSummary = findViewById(R.id.favourite_summary)
        findViewById<View>(R.id.row_mode_names).setOnClickListener { chooseModeToRename() }
        findViewById<View>(R.id.row_favourite).setOnClickListener { chooseFavourite() }

        // Safety
        ChipChoice(
            findViewById(R.id.auto_stop_chips),
            presets = listOf(getString(R.string.off) to 0) +
                listOf(15, 30, 60, 120).map { Durations.short(it * 60) to it },
            initial = prefs.maxSessionMinutes,
            format = { Durations.short(it * 60) },
            pickCustom = { current, done ->
                Dialogs.number(
                    this,
                    getString(R.string.auto_stop),
                    current.takeIf { it > 0 } ?: 60,
                    1..RunPlan.MAX_MINUTES,
                    getString(R.string.minutes_suffix),
                    done,
                )
            },
        ) { prefs.maxSessionMinutes = it }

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

        // Environment
        shakeSwitch = findViewById(R.id.shake_switch)
        screenOffSwitch = findViewById(R.id.screen_off_switch)
        shakeSwitch.setOnCheckedChangeListener { _, checked -> if (!binding) prefs.shakeToStop = checked }
        screenOffSwitch.setOnCheckedChangeListener { _, checked -> if (!binding) prefs.stopOnScreenOff = checked }

        // On-device AI
        aiStatus = findViewById(R.id.ai_status)
        aiRemove = findViewById(R.id.ai_remove)
        findViewById<View>(R.id.ai_choose).setOnClickListener { pickModel.launch(arrayOf("*/*")) }
        aiRemove.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.ai_remove_title)
                .setMessage(R.string.ai_remove_message)
                .setPositiveButton(R.string.remove) { _, _ ->
                    LocalAi.remove(this)
                    renderAi()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        // Device
        idLayout = findViewById(R.id.device_id_layout)
        idInput = findViewById(R.id.device_id_input)
        previewText = findViewById(R.id.preview_text)
        idInput.filters = arrayOf(HEX_ONLY, InputFilter.AllCaps(), InputFilter.LengthFilter(DeviceId.LENGTH * 2))
        if (savedInstanceState == null) idInput.setText(prefs.deviceId.hex)
        idInput.doAfterTextChanged { onIdChanged() }
        onIdChanged()
        findViewById<View>(R.id.reset_button).setOnClickListener { idInput.setText(DeviceId.DEFAULT_HEX) }
        findViewById<View>(R.id.row_test).setOnClickListener { startActivity(Intent(this, TestActivity::class.java)) }
        findViewById<TextView>(R.id.test_summary).setText(R.string.test_summary)

        findViewById<TextView>(R.id.version_text).text = getString(
            R.string.version_line,
            packageManager.getPackageInfo(packageName, 0).versionName,
        )
    }

    override fun onUnlocked() {
        binding = true
        discreetSwitch.isChecked = prefs.discreetNotifications
        lockSwitch.isChecked = prefs.appLockEnabled
        shakeSwitch.isChecked = prefs.shakeToStop
        screenOffSwitch.isChecked = prefs.stopOnScreenOff
        binding = false
        renderSummaries()
        renderAi()
    }

    private fun renderSummaries() {
        val custom = (1..Command.MODE_COUNT).map { prefs.modeName(it) }.filter { it.isNotBlank() }
        namesSummary.text = if (custom.isEmpty()) {
            getString(R.string.mode_names_default)
        } else {
            custom.joinToString(", ")
        }
        favouriteSummary.text = Targets.label(this, prefs.favourite)
    }

    private fun renderAi() {
        val name = prefs.aiModelName
        val installed = LocalAi.isInstalled(this)
        aiStatus.text = if (installed && name != null) {
            val mb = LocalAi.modelFile(this).length() / (1024 * 1024)
            getString(R.string.ai_status_ready, name, mb)
        } else {
            getString(R.string.ai_status_none)
        }
        aiRemove.visibility = if (installed) View.VISIBLE else View.GONE
    }

    /** Copies the picked model into private storage and checks that it loads. */
    private fun importModel(uri: Uri) {
        val view = layoutInflater.inflate(R.layout.dialog_progress, null)
        val bar = view.findViewById<LinearProgressIndicator>(R.id.progress_bar)
        val text = view.findViewById<TextView>(R.id.progress_text)
        text.setText(R.string.ai_copying)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.ai_import_title)
            .setView(view)
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val name = LocalAi.import(applicationContext, uri) { copied, total ->
                        if (total > 0) {
                            val percent = (copied * 100 / total).toInt()
                            lifecycleScope.launch { bar.setProgressCompat(percent, true) }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        bar.isIndeterminate = true
                        text.setText(R.string.ai_checking)
                    }
                    LocalAi(applicationContext).use { it.verify() }
                    name
                }
            }
            dialog.dismiss()
            outcome
                .onSuccess { name ->
                    prefs.aiModelName = name
                    Toast.makeText(this@SettingsActivity, R.string.ai_ready, Toast.LENGTH_LONG).show()
                }
                .onFailure { e ->
                    LocalAi.remove(this@SettingsActivity)
                    MaterialAlertDialogBuilder(this@SettingsActivity)
                        .setTitle(R.string.ai_failed_title)
                        .setMessage(getString(R.string.ai_failed_message, e.message ?: e.javaClass.simpleName))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            renderAi()
        }
    }

    private fun chooseModeToRename() {
        val names = prefs.modeNames
        val items = (1..Command.MODE_COUNT).map { n ->
            val custom = prefs.modeName(n)
            if (custom.isBlank()) getString(R.string.mode_label, n) else getString(R.string.mode_named, n, names.mode(n))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.mode_names)
            .setItems(items.toTypedArray()) { _, which ->
                val n = which + 1
                Dialogs.renameMode(this, n, prefs.modeName(n)) { name ->
                    prefs.setModeName(n, name)
                    renderSummaries()
                    Surfaces.update(this)
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun chooseFavourite() {
        val options = Targets.options(this)
        val current = options.indexOfFirst { it.first == prefs.favourite }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.favourite)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), current) { dialog, which ->
                prefs.favourite = options[which].first
                renderSummaries()
                Surfaces.update(this)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
