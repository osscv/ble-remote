package com.osscv.bleremote.ui

import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.appcompat.app.AppCompatDelegate
import com.osscv.bleremote.R
import com.osscv.bleremote.data.Brightness
import com.osscv.bleremote.data.Look
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.ai.AiSetup
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Hex
import com.osscv.bleremote.core.RfPayload
import com.osscv.bleremote.core.RunPlan
import com.osscv.bleremote.security.AppLock
import com.osscv.bleremote.surfaces.Surfaces
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.color.DynamicColors
import com.google.android.material.R as M

/** Everything that is set once: stopping, looks, privacy, sharing and the device. Changes save at once. */
class SettingsActivity : ScreenActivity(R.string.settings_title) {

    private var deviceSection: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && intent.getStringExtra(EXTRA_SECTION) == SECTION_DEVICE) {
            content.post { deviceSection?.let { findViewById<NestedScrollView>(R.id.screen_scroll).smoothScrollTo(0, it.top) } }
        }
    }

    override fun render() {
        content.removeAllViews()
        stopping()
        looks()
        general()
        privacy()
        sharing()
        device()
        about()
    }

    private fun about() {
        content.header(getString(R.string.about_title))
        content.card(top = 2) {
            text(getString(R.string.about_text))
            soft(getString(R.string.about_use), top = 6)
            row(R.drawable.ic_link, getString(R.string.about_repo), getString(R.string.about_repo_text), top = 8) { openLink(REPO) }
            row(R.drawable.ic_check, getString(R.string.terms_title)) { LegalActivity.show(context, terms = true) }
            row(R.drawable.ic_lock, getString(R.string.privacy_title)) { LegalActivity.show(context, terms = false) }
        }
        content.soft(getString(R.string.version_line, packageManager.getPackageInfo(packageName, 0).versionName), top = 12)
    }

    private fun openLink(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    } catch (_: android.content.ActivityNotFoundException) {
        Dialogs.message(this, getString(R.string.about_repo), url)
    }

    private fun stopping() {
        content.header(getString(R.string.section_safety), top = 4)
        content.card(top = 2) {
            row(R.drawable.ic_timer, getString(R.string.auto_stop), getString(R.string.auto_stop_help))
            val current = prefs.maxSessionMinutes
            val presets = listOf(0, 15, 30, 60, 120)
            val options = (if (current in presets) presets else presets + current).map { (if (it == 0) getString(R.string.off) else Durations.short(it * 60)) to it }
            choice(options + (getString(R.string.custom) to CUSTOM), current) { picked ->
                if (picked != CUSTOM) {
                    prefs.maxSessionMinutes = picked
                } else {
                    render()
                    Dialogs.number(context, getString(R.string.auto_stop), current.takeIf { it > 0 } ?: 60, 1..RunPlan.MAX_MINUTES, getString(R.string.minutes_suffix)) {
                        prefs.maxSessionMinutes = it
                        render()
                    }
                }
            }
            divider()
            switchRow(R.drawable.ic_phone, getString(R.string.shake_to_stop), getString(R.string.shake_to_stop_help), prefs.shakeToStop) { prefs.shakeToStop = it }
            switchRow(R.drawable.ic_lock, getString(R.string.stop_on_screen_off), getString(R.string.stop_on_screen_off_help), prefs.stopOnScreenOff) { prefs.stopOnScreenOff = it }
            row(R.drawable.ic_shield, getString(R.string.guard_title), getString(R.string.guard_row)) { startActivity(Intent(context, GuardActivity::class.java)) }
        }
    }

    private fun looks() {
        content.header(getString(R.string.section_look))
        content.card(top = 2) {
            text(getString(R.string.look_colours), M.attr.textAppearanceTitleSmall)
            val looks = listOf(getString(R.string.look_violet) to Look.VIOLET, getString(R.string.look_ink) to Look.INK) +
                if (DynamicColors.isDynamicColorAvailable()) listOf(getString(R.string.look_wallpaper) to Look.WALLPAPER) else emptyList()
            choice(looks, prefs.look, top = 4) {
                if (it != prefs.look) {
                    prefs.look = it
                    recreate()
                }
            }
            text(getString(R.string.look_brightness), M.attr.textAppearanceTitleSmall, top = 10)
            choice(
                listOf(getString(R.string.look_system) to Brightness.SYSTEM, getString(R.string.look_light) to Brightness.LIGHT, getString(R.string.look_dark) to Brightness.DARK),
                prefs.brightness, top = 4,
            ) {
                prefs.brightness = it
                AppCompatDelegate.setDefaultNightMode(it.mode)
            }
        }
    }

    private fun general() {
        content.header(getString(R.string.section_general))
        content.card(top = 2, padding = 12) {
            val custom = (1..Command.MODE_COUNT).map { prefs.modeName(it) }.filter { it.isNotBlank() }
            row(R.drawable.ic_edit, getString(R.string.mode_names), if (custom.isEmpty()) getString(R.string.mode_names_default) else custom.joinToString(", ")) { chooseModeToRename() }
            row(R.drawable.ic_star, getString(R.string.favourite), Targets.label(context, prefs.favourite)) { chooseFavourite() }
            row(R.drawable.ic_auto_awesome, getString(R.string.ai_title), AiSetup.label(context) ?: getString(R.string.ai_none_title)) { startActivity(Intent(context, AiActivity::class.java)) }
            row(R.drawable.ic_person, getString(R.string.persona_title), UserStore.get(context).persona.name) {
                PersonaSheet.pick(this@SettingsActivity, prefs.personaId) {
                    prefs.personaId = it.id
                    render()
                }
            }
            row(R.drawable.ic_skill, getString(R.string.skills_rules), getString(R.string.skills_row)) { startActivity(SkillsActivity.intent(context)) }
            row(R.drawable.ic_home, getString(R.string.place_title), UserStore.get(context).place.let { "${it.name} · ${PlaceSheet.describe(context, it)}" }) { PlaceSheet.pick(this@SettingsActivity) { render() } }
            row(R.drawable.ic_place, getString(R.string.map_title), getString(R.string.map_row)) { MapActivity.open(context, null) }
            row(R.drawable.ic_voice, getString(R.string.voice_own), resources.getQuantityString(R.plurals.keywords, prefs.voiceKeywords.size, prefs.voiceKeywords.size)) {
                prefs.liveSource = "voice"
                startActivity(Intent(context, LiveActivity::class.java))
            }
        }
    }

    private fun privacy() {
        content.header(getString(R.string.section_privacy))
        content.card(top = 2, padding = 12) {
            switchRow(R.drawable.ic_lock, getString(R.string.app_lock), getString(R.string.app_lock_help), prefs.appLockEnabled) { onLockToggled(it) }
            switchRow(R.drawable.ic_stat_remote, getString(R.string.discreet), getString(R.string.discreet_help), prefs.discreetNotifications) {
                prefs.discreetNotifications = it
                Surfaces.update(context)
            }
            switchRow(R.drawable.ic_chart, getString(R.string.keep_records), getString(R.string.keep_records_text), prefs.keepRecords) { prefs.keepRecords = it }
            divider()
            row(R.drawable.ic_hide, getString(R.string.disguise_title), getString(R.string.disguise_row)) { startActivity(Intent(context, DisguiseActivity::class.java)) }
            row(R.drawable.ic_library, getString(R.string.data_title), getString(R.string.data_row)) { startActivity(Intent(context, DataActivity::class.java)) }
        }
    }

    private fun sharing() {
        content.header(getString(R.string.section_sharing))
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_share, getString(R.string.share_title), getString(R.string.share_row_text)) {
                startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_SHARE))
            }
            row(R.drawable.ic_wifi, getString(R.string.connect_title), getString(R.string.connect_row_text)) { startActivity(Intent(context, ConnectActivity::class.java)) }
        }
    }

    private fun device() {
        deviceSection = content.header(getString(R.string.section_device))?.parent as? View ?: content.getChildAt(content.childCount - 1)
        content.card(top = 2) {
            val status = DeviceSheet.status(this@SettingsActivity)
            row(status.icon, status.title, status.detail) { DeviceSheet.show(this@SettingsActivity, gate) { render() } }
            row(R.drawable.ic_list, getString(R.string.devices_title), getString(R.string.devices_row)) { startActivity(Intent(context, DevicesActivity::class.java)) }
            row(R.drawable.ic_points, getString(R.string.points_title), getString(R.string.points_row)) { startActivity(Intent(context, PointsActivity::class.java)) }
            val layout = TextInputLayout(context, null, M.attr.textInputOutlinedStyle)
            layout.hint = getString(R.string.device_id)
            layout.helperText = getString(R.string.device_id_helper)
            val input = TextInputEditText(layout.context)
            input.filters = arrayOf(HEX_ONLY, InputFilter.AllCaps(), InputFilter.LengthFilter(DeviceId.LENGTH * 2))
            input.setSingleLine()
            input.setText(prefs.deviceId.hex)
            layout.addView(input)
            add(layout, top = 14)
            val packets = soft("", top = 6)
            fun check() {
                val id = DeviceId.parse(input.text?.toString())
                layout.error = if (id == null && (input.text?.length ?: 0) == DeviceId.LENGTH * 2) getString(R.string.device_id_error) else null
                if (id != null && id != prefs.deviceId) {
                    prefs.deviceId = id
                    // A different device has not been checked yet.
                    prefs.deviceConfirmedAt = 0
                }
                packets.text = if (id == null) getString(R.string.preview_invalid) else getString(
                    R.string.preview_packets,
                    Hex.encode(RfPayload.generate(id, Command.mode(1))),
                    Hex.encode(RfPayload.generate(id, Command.STOP_ALL)),
                )
            }
            input.doAfterTextChanged { check() }
            check()
            button(getString(R.string.reset_default), R.drawable.ic_refresh, Kind.TEXT, top = 4) { input.setText(DeviceId.DEFAULT_HEX) }
            row(R.drawable.ic_tune, getString(R.string.test_title), getString(R.string.test_summary)) { startActivity(Intent(context, TestActivity::class.java)) }
        }
    }

    private fun chooseModeToRename() {
        val names = prefs.modeNames
        val items = (1..Command.MODE_COUNT).map { n ->
            if (prefs.modeName(n).isBlank()) getString(R.string.mode_label, n) else getString(R.string.mode_named, n, names.mode(n))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.mode_names)
            .setItems(items.toTypedArray()) { _, which ->
                Dialogs.renameMode(this, which + 1, prefs.modeName(which + 1)) { name ->
                    prefs.setModeName(which + 1, name)
                    Surfaces.update(this)
                    render()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun chooseFavourite() {
        val options = Targets.options(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.favourite)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == prefs.favourite }) { dialog, which ->
                prefs.favourite = options[which].first
                Surfaces.update(this)
                dialog.dismiss()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun onLockToggled(enable: Boolean) {
        if (!enable) {
            prefs.appLockEnabled = false
            return
        }
        if (!AppLock.canAuthenticate(this)) {
            Toast.makeText(this, R.string.lock_needs_screen_lock, Toast.LENGTH_LONG).show()
            render()
            return
        }
        // Confirm once so the person knows the unlock method works; until then it stays off.
        render()
        authenticate(getString(R.string.lock_confirm_title)) {
            prefs.appLockEnabled = true
            AppLock.unlock()
            render()
            Toast.makeText(this, R.string.lock_enabled, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_SECTION = "section"
        const val SECTION_DEVICE = "device"
        const val REPO = "https://github.com/osscv/ble-remote"
        private const val CUSTOM = -1
        private val HEX_ONLY = InputFilter { source, start, end, _, _, _ ->
            val kept = (start until end).map { source[it] }.filter { Character.digit(it, 16) >= 0 }
            if (kept.size == end - start) null else kept.joinToString("")
        }
    }
}
