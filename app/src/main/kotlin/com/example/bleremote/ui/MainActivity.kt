package com.example.bleremote.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.bleremote.R
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.Channel
import com.example.bleremote.core.Command
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.SessionPhase
import com.example.bleremote.core.SessionState
import com.example.bleremote.core.StatusFormatter
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var root: View
    private lateinit var statusText: TextView
    private lateinit var errorText: TextView
    private lateinit var deviceText: TextView
    private lateinit var planText: TextView
    private lateinit var runLayout: TextInputLayout
    private lateinit var pauseLayout: TextInputLayout
    private lateinit var runInput: TextInputEditText
    private lateinit var pauseInput: TextInputEditText
    private val modeButtons = mutableListOf<MaterialButton>()
    private var styledMode: Int? = -1

    private var pendingAction: (() -> Unit)? = null
    private var pendingNeedsBluetooth = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermissionsResult(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        root = findViewById(R.id.root)
        applySystemBarInsets(root)
        statusText = findViewById(R.id.status_text)
        errorText = findViewById(R.id.error_text)
        deviceText = findViewById(R.id.device_text)
        planText = findViewById(R.id.plan_text)
        runLayout = findViewById(R.id.run_layout)
        pauseLayout = findViewById(R.id.pause_layout)
        runInput = findViewById(R.id.run_input)
        pauseInput = findViewById(R.id.pause_input)

        findViewById<MaterialToolbar>(R.id.toolbar).setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_settings) {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            } else {
                false
            }
        }

        runInput.setText(prefs.runMinutes.toString())
        pauseInput.setText(prefs.pauseMinutes.toString())
        runInput.doAfterTextChanged { onTimerChanged() }
        pauseInput.doAfterTextChanged { onTimerChanged() }
        onTimerChanged()

        buildModeButtons(findViewById(R.id.mode_grid))
        findViewById<MaterialButton>(R.id.stop_button).setOnClickListener { onStopTapped() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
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

    override fun onResume() {
        super.onResume()
        deviceText.text = getString(R.string.device_id_line, prefs.deviceId.hex)
    }

    private fun buildModeButtons(grid: GridLayout) {
        val height = resources.getDimensionPixelSize(R.dimen.mode_button_height)
        val margin = resources.getDimensionPixelSize(R.dimen.mode_button_margin)
        for (n in 1..Command.MODE_COUNT) {
            val button = layoutInflater.inflate(R.layout.item_mode_button, grid, false) as MaterialButton
            button.text = getString(R.string.mode_label, n)
            button.gravity = Gravity.CENTER
            button.setOnClickListener { onModeTapped(n) }
            val params = GridLayout.LayoutParams(
                GridLayout.spec((n - 1) / 3, 1f),
                GridLayout.spec((n - 1) % 3, 1f),
            ).apply {
                width = 0
                this.height = height
                setMargins(margin, margin, margin, margin)
            }
            grid.addView(button, params)
            modeButtons += button
        }
    }

    private fun render(state: SessionState) {
        val phase = state.phase
        statusText.text = StatusFormatter.status(phase, SystemClock.elapsedRealtime())
        errorText.text = state.error
        errorText.visibility = if (state.error == null) View.GONE else View.VISIBLE

        val activeMode = when (phase) {
            is SessionPhase.Active -> phase.command
            is SessionPhase.Paused -> phase.command
            else -> null
        }?.takeIf { it.channel == Channel.ALL }?.mode
        if (activeMode != styledMode) {
            styledMode = activeMode
            modeButtons.forEachIndexed { i, b -> styleModeButton(b, activeMode == i + 1) }
        }
    }

    private fun styleModeButton(button: MaterialButton, active: Boolean) {
        val bg = if (active) androidx.appcompat.R.attr.colorPrimary
        else com.google.android.material.R.attr.colorSecondaryContainer
        val fg = if (active) com.google.android.material.R.attr.colorOnPrimary
        else com.google.android.material.R.attr.colorOnSecondaryContainer
        button.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(button, bg))
        button.setTextColor(MaterialColors.getColor(button, fg))
    }

    // --- Timer fields ---

    private fun onTimerChanged() {
        val run = RunPlan.parseMinutes(runInput.text?.toString())
        val pause = RunPlan.parseMinutes(pauseInput.text?.toString())
        runLayout.error = if (run == null) getString(R.string.minutes_error, RunPlan.MAX_MINUTES) else null
        pauseLayout.error = if (pause == null) getString(R.string.minutes_error, RunPlan.MAX_MINUTES) else null
        if (run != null) prefs.runMinutes = run
        if (pause != null) prefs.pauseMinutes = pause
        planText.text = if (run != null && pause != null) StatusFormatter.planSummary(RunPlan(run, pause)) else ""
    }

    private fun currentPlan(): RunPlan? {
        val run = RunPlan.parseMinutes(runInput.text?.toString()) ?: return null
        val pause = RunPlan.parseMinutes(pauseInput.text?.toString()) ?: return null
        return RunPlan(run, pause)
    }

    // --- Commands ---

    private fun onModeTapped(mode: Int) {
        val plan = currentPlan()
        if (plan == null) {
            Snackbar.make(root, R.string.fix_timer, Snackbar.LENGTH_SHORT).show()
            return
        }
        whenReady(needsBluetooth = true) { RemoteCommands.start(this, Command.mode(mode), plan) }
    }

    private fun onStopTapped() {
        // STOP is never blocked by Bluetooth being off: the session still ends.
        whenReady(needsBluetooth = false) { RemoteCommands.stop(this) }
    }

    private fun whenReady(needsBluetooth: Boolean, action: () -> Unit) {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            pendingAction = action
            pendingNeedsBluetooth = needsBluetooth
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        if (needsBluetooth && !checkBluetooth()) return
        action()
    }

    private fun missingPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !granted(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        // Ask for notifications once; the app works without them.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !granted(Manifest.permission.POST_NOTIFICATIONS) &&
            !prefs.askedForNotifications
        ) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun onPermissionsResult(result: Map<String, Boolean>) {
        val action = pendingAction
        pendingAction = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            result.containsKey(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            prefs.askedForNotifications = true
            if (result[Manifest.permission.POST_NOTIFICATIONS] == false) {
                Toast.makeText(this, R.string.notifications_denied, Toast.LENGTH_LONG).show()
            }
        }

        if (!remoteController.hasPermission()) {
            // No rationale after a denial means "don't ask again": only Settings can fix it.
            if (!shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_ADVERTISE)) {
                showPermissionSettingsDialog()
            } else {
                Snackbar.make(root, R.string.permission_needed, Snackbar.LENGTH_LONG).show()
            }
            return
        }
        if (pendingNeedsBluetooth && !checkBluetooth()) return
        action?.invoke()
    }

    private fun checkBluetooth(): Boolean {
        if (remoteController.isBluetoothOn()) return true
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bt_off_title)
            .setMessage(R.string.bt_off_message)
            .setPositiveButton(R.string.open_bt_settings) { _, _ ->
                safeStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return false
    }

    private fun showPermissionSettingsDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_title)
            .setMessage(R.string.permission_settings_message)
            .setPositiveButton(R.string.open_app_settings) { _, _ ->
                safeStart(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun safeStart(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cannot_open_settings, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
