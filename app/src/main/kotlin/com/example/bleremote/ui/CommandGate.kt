package com.example.bleremote.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.bleremote.R
import com.example.bleremote.data.Prefs
import com.example.bleremote.remoteController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar

/**
 * Runs an action once the needed runtime permissions are granted (and Bluetooth is on,
 * if asked). Explains why before Android's own permission prompt. Must be created
 * during activity construction.
 */
class CommandGate(private val activity: ComponentActivity) {

    private val prefs by lazy { Prefs(activity) }
    private var pendingAction: (() -> Unit)? = null
    private var pendingNeedsBluetooth = false

    private val launcher =
        activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onResult(it) }

    private val root: View get() = activity.findViewById(android.R.id.content)

    fun run(needsBluetooth: Boolean, action: () -> Unit) {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            ask(missing, needsBluetooth, action)
            return
        }
        if (needsBluetooth && !checkBluetooth()) return
        action()
    }

    /** Asks for the permissions without running anything afterwards (banner button). */
    fun requestAccess() {
        val missing = missingPermissions()
        if (missing.isNotEmpty()) ask(missing, needsBluetooth = false, action = {})
    }

    private fun ask(missing: List<String>, needsBluetooth: Boolean, action: () -> Unit) {
        pendingAction = action
        pendingNeedsBluetooth = needsBluetooth
        val needsAdvertise = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            Manifest.permission.BLUETOOTH_ADVERTISE in missing
        if (!needsAdvertise) {
            launcher.launch(missing.toTypedArray())
            return
        }
        val permanentlyDenied = prefs.askedForAdvertise &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_ADVERTISE)
        if (permanentlyDenied) {
            pendingAction = null
            showPermissionSettingsDialog()
            return
        }
        // Explain first, so Android's "Nearby devices" prompt makes sense.
        MaterialAlertDialogBuilder(activity)
            .setIcon(R.drawable.ic_stat_remote)
            .setTitle(R.string.prime_title)
            .setMessage(R.string.prime_message)
            .setPositiveButton(R.string.prime_continue) { _, _ ->
                prefs.askedForAdvertise = true
                launcher.launch(missing.toTypedArray())
            }
            .setNegativeButton(R.string.not_now) { _, _ -> pendingAction = null }
            .setOnCancelListener { pendingAction = null }
            .show()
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
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private fun onResult(result: Map<String, Boolean>) {
        val action = pendingAction
        pendingAction = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            result.containsKey(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            prefs.askedForNotifications = true
            if (result[Manifest.permission.POST_NOTIFICATIONS] == false) {
                Toast.makeText(activity, R.string.notifications_denied, Toast.LENGTH_LONG).show()
            }
        }

        if (!activity.remoteController.hasPermission()) {
            Snackbar.make(root, R.string.permission_needed, Snackbar.LENGTH_LONG).show()
            return
        }
        if (pendingNeedsBluetooth && !checkBluetooth()) return
        action?.invoke()
    }

    private fun checkBluetooth(): Boolean {
        if (activity.remoteController.isBluetoothOn()) return true
        MaterialAlertDialogBuilder(activity)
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
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.permission_title)
            .setMessage(R.string.permission_settings_message)
            .setPositiveButton(R.string.open_app_settings) { _, _ ->
                safeStart(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.packageName, null),
                    ),
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun safeStart(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.cannot_open_settings, Toast.LENGTH_SHORT).show()
        }
    }
}
