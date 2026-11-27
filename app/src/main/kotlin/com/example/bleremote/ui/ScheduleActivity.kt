package com.example.bleremote.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import com.example.bleremote.R
import com.example.bleremote.control.Targets
import com.example.bleremote.core.StartTarget
import com.example.bleremote.schedule.Scheduler
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Starts a mode or program at a set time, like an alarm. */
class ScheduleActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var enabledSwitch: MaterialSwitch
    private lateinit var repeatSwitch: MaterialSwitch
    private lateinit var timeButton: MaterialButton
    private lateinit var targetDropdown: Dropdown
    private lateinit var nextText: TextView
    private lateinit var noticeText: TextView
    private lateinit var exactWarning: View
    private var targets = emptyList<Pair<StartTarget, String>>()
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_schedule)
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        enabledSwitch = findViewById(R.id.schedule_enabled)
        repeatSwitch = findViewById(R.id.schedule_repeat)
        timeButton = findViewById(R.id.schedule_time)
        nextText = findViewById(R.id.schedule_next)
        noticeText = findViewById(R.id.schedule_notice)
        exactWarning = findViewById(R.id.exact_warning)

        timeButton.setOnClickListener { pickTime() }
        enabledSwitch.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked) {
                // The start happens in the background, so the Bluetooth permission is needed now.
                enabledSwitch.isChecked = false
                gate.run(needsBluetooth = false) { setEnabled(true) }
            } else {
                setEnabled(false)
            }
        }
        repeatSwitch.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            prefs.scheduleRepeatDaily = checked
            Scheduler.apply(this)
            render()
        }
        findViewById<MaterialButton>(R.id.exact_settings).setOnClickListener { openExactAlarmSettings() }
    }

    override fun onUnlocked() {
        targets = Targets.options(this)
        val current = targets.indexOfFirst { it.first == prefs.scheduleTarget }.coerceAtLeast(0)
        targetDropdown = Dropdown(findViewById(R.id.schedule_target), targets.map { it.second }, current) { index ->
            prefs.scheduleTarget = targets[index].first
            render()
        }
        render()
    }

    private fun setEnabled(enabled: Boolean) {
        prefs.scheduleEnabled = enabled
        prefs.scheduleNotice = null
        Scheduler.apply(this)
        render()
    }

    private fun render() {
        binding = true
        enabledSwitch.isChecked = prefs.scheduleEnabled
        repeatSwitch.isChecked = prefs.scheduleRepeatDaily
        binding = false

        timeButton.text = formatTime(prefs.scheduleHour, prefs.scheduleMinute)
        val at = prefs.scheduleAtMs
        nextText.text = if (prefs.scheduleEnabled && at > 0) {
            val whenText = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
            getString(R.string.schedule_next, whenText, Targets.label(this, prefs.scheduleTarget))
        } else {
            getString(R.string.schedule_off)
        }
        val notice = prefs.scheduleNotice
        noticeText.text = notice
        noticeText.visibility = if (notice == null) View.GONE else View.VISIBLE
        exactWarning.visibility = if (prefs.scheduleEnabled && !Scheduler.canScheduleExact(this)) View.VISIBLE else View.GONE
    }

    private fun formatTime(hour: Int, minute: Int): String {
        val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern).format(LocalTime.of(hour, minute))
    }

    private fun pickTime() {
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
            .setHour(prefs.scheduleHour)
            .setMinute(prefs.scheduleMinute)
            .setTitleText(R.string.schedule_pick_time)
            .build()
        picker.addOnPositiveButtonClickListener {
            prefs.scheduleHour = picker.hour
            prefs.scheduleMinute = picker.minute
            prefs.scheduleNotice = null
            Scheduler.apply(this)
            render()
        }
        picker.show(supportFragmentManager, "time")
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)),
            )
        } catch (_: ActivityNotFoundException) {
            // Nothing else to offer.
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning from the exact-alarm settings page: re-arm with the new permission.
        if (prefs.scheduleEnabled) {
            Scheduler.apply(this)
            if (::targetDropdown.isInitialized) render()
        }
    }
}
