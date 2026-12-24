package com.osscv.bleremote.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.auto.AutoStart
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Alarms
import com.osscv.bleremote.core.AutoTrigger
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.NoiseLevel
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.schedule.Scheduler
import com.osscv.bleremote.sense.LoudnessMeter
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import com.google.android.material.R as M

/** Starting by itself: alarms, noise, or walking. */
class AutomaticActivity : ScreenActivity(R.string.auto_title) {

    private var meter: ProgressLine? = null
    private var meterText: TextView? = null
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) arm() else Toast.makeText(this, R.string.live_mic_denied, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var waiting: Boolean? = null
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AutoStart.state.collect { state ->
                    if (waiting != (state != null)) {
                        waiting = state != null
                        render()
                    }
                    state?.let(::showReading)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Returning from Android's exact-alarm page: arm again with the new permission.
        Scheduler.onSystemChange(this)
    }

    override fun render() {
        content.removeAllViews()
        alarms()
        waitFor()
    }

    // --- Alarms ---

    private fun alarms() {
        val list = Scheduler.all(this).sortedWith(compareBy({ it.hour }, { it.minute }))
        content.header(getString(R.string.alarms), getString(R.string.alarm_add), R.drawable.ic_add, top = 4) {
            if (list.size >= Alarms.MAX) return@header
            edit(Alarm(Alarms.newId(list), 7, 0, target = StartTarget.Mode(3).encode(), gentle = true, minutes = 15), isNew = true)
        }
        prefs.scheduleNotice?.let { notice ->
            content.card(top = 4, fill = M.attr.colorErrorContainer, onClick = { prefs.scheduleNotice = null; render() }) {
                text(notice, tint = M.attr.colorOnErrorContainer)
            }
        }
        if (list.any { it.enabled } && !Scheduler.canScheduleExact(this)) {
            content.card(top = 4, fill = M.attr.colorErrorContainer) {
                text(getString(R.string.exact_warning), tint = M.attr.colorOnErrorContainer)
                button(getString(R.string.exact_allow), kind = Kind.TEXT, top = 4) { openExactAlarmSettings() }
            }
        }
        if (list.isEmpty()) {
            content.card(top = 4) { row(R.drawable.ic_alarm, getString(R.string.alarms_none), getString(R.string.alarms_none_text)) }
            return
        }
        content.card(top = 4, padding = 12) {
            list.forEachIndexed { i, alarm ->
                if (i > 0) divider()
                val toggle = MaterialSwitch(context)
                toggle.isChecked = alarm.enabled
                toggle.contentDescription = time(alarm.hour, alarm.minute)
                toggle.setOnCheckedChangeListener { _, on ->
                    if (on) gate.run(needsBluetooth = false) { change(alarm.copy(enabled = true)) } else change(alarm.copy(enabled = false))
                    // If a permission was refused the switch must not lie.
                    toggle.post { if (Scheduler.all(context).firstOrNull { it.id == alarm.id }?.enabled != on) render() }
                }
                val row = row(0, time(alarm.hour, alarm.minute), "${dayText(alarm)} · ${label(alarm)}", toggle)
                row.title.setTextAppearance(M.style.TextAppearance_Material3_HeadlineSmall)
                row.title.alpha = if (alarm.enabled) 1f else 0.5f
                row.root.isClickable = true
                row.root.setOnClickListener { edit(alarm, isNew = false) }
            }
        }
        Alarms.next(list, ZonedDateTime.now())?.let { (_, at) ->
            content.soft(getString(R.string.alarm_next, span(Duration.between(ZonedDateTime.now(), at))), top = 6)
        }
    }

    private fun change(alarm: Alarm) {
        prefs.scheduleNotice = null
        Scheduler.put(this, alarm)
        render()
    }

    private fun label(alarm: Alarm): String = listOfNotNull(
        alarm.label.ifBlank { null },
        StartTarget.decode(alarm.target)?.let { Targets.label(this, it) },
        alarm.minutes.takeIf { it > 0 }?.let { Durations.short(it * 60) },
    ).joinToString(" · ")

    private fun dayText(alarm: Alarm): String = when {
        !alarm.repeats -> getString(R.string.alarm_once)
        alarm.days.isEmpty() || alarm.days.size == 7 -> getString(R.string.every_day)
        alarm.days == setOf(1, 2, 3, 4, 5) -> getString(R.string.weekdays)
        alarm.days == setOf(6, 7) -> getString(R.string.weekend)
        else -> alarm.weekdays.sorted().joinToString(" ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    }

    private fun span(d: Duration): String = Durations.short((d.toMinutes().toInt() + 1) * 60)

    private fun time(hour: Int, minute: Int): String =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a").format(LocalTime.of(hour, minute))

    /** Everything about one alarm: when, which days, what plays, for how long and how it starts. */
    private fun edit(start: Alarm, isNew: Boolean) {
        var alarm = start
        val dialog = BottomSheetDialog(this)
        val page = column(24)
        fun build() {
            page.removeAllViews()
            val clock = page.text(time(alarm.hour, alarm.minute), M.attr.textAppearanceDisplaySmall)
            clock.isClickable = true
            clock.contentDescription = getString(R.string.schedule_pick_time)
            clock.setOnClickListener {
                val picker = MaterialTimePicker.Builder()
                    .setTimeFormat(if (DateFormat.is24HourFormat(this)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
                    .setHour(alarm.hour).setMinute(alarm.minute)
                    .setTitleText(R.string.schedule_pick_time)
                    .build()
                picker.addOnPositiveButtonClickListener {
                    alarm = alarm.copy(hour = picker.hour, minute = picker.minute)
                    build()
                }
                picker.show(supportFragmentManager, "time")
            }
            page.soft(getString(R.string.alarm_tap_time), top = 0)

            page.text(getString(R.string.alarm_days), M.attr.textAppearanceTitleMedium, top = 16)
            val days = page.chips()
            for (d in DayOfWeek.entries) {
                val chip = layoutInflater.inflate(R.layout.item_choice_chip, days, false) as com.google.android.material.chip.Chip
                chip.text = d.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                chip.isChecked = alarm.repeats && (alarm.days.isEmpty() || d.value in alarm.days)
                chip.setOnClickListener {
                    val now = if (alarm.repeats && alarm.days.isEmpty()) (1..7).toSet() else if (alarm.repeats) alarm.days else emptySet()
                    val next = if (d.value in now) now - d.value else now + d.value
                    alarm = alarm.copy(days = next, repeats = next.isNotEmpty())
                }
                days.addView(chip)
            }
            page.soft(getString(R.string.alarm_days_help), top = 0)

            val target = StartTarget.decode(alarm.target) ?: StartTarget.DEFAULT
            page.card(top = 14, padding = 10) {
                row(R.drawable.ic_play, getString(R.string.alarm_plays), Targets.label(context, target)) {
                    pickTarget(target) { alarm = alarm.copy(target = it.encode()); build() }
                }
                divider()
                row(R.drawable.ic_timer, getString(R.string.length_title), if (alarm.minutes == 0) getString(R.string.length_as_designed) else Durations.short(alarm.minutes * 60)) {
                    Dialogs.number(context, getString(R.string.length_play_for), alarm.minutes, 0..240, getString(R.string.minutes_suffix)) { alarm = alarm.copy(minutes = it); build() }
                }
                divider()
                row(R.drawable.ic_edit, getString(R.string.alarm_label), alarm.label.ifBlank { getString(R.string.alarm_label_none) }) {
                    Dialogs.text(context, getString(R.string.alarm_label), alarm.label, getString(R.string.alarm_label)) { alarm = alarm.copy(label = it); build() }
                }
            }
            if (target is StartTarget.Mode) {
                page.switchRow(R.drawable.ic_trending_up, getString(R.string.alarm_gentle), getString(R.string.alarm_gentle_text), alarm.gentle, top = 8) { alarm = alarm.copy(gentle = it) }
            }
            page.switchRow(R.drawable.ic_phone, getString(R.string.alarm_phone), getString(R.string.alarm_phone_text), alarm.phoneToo) { alarm = alarm.copy(phoneToo = it) }
            val save = makeButton(getString(R.string.save), R.drawable.ic_check) {
                // The start happens in the background, so the Bluetooth permission is needed now.
                gate.run(needsBluetooth = false) { change(alarm.copy(enabled = true)) }
                dialog.dismiss()
            }
            val other = makeButton(getString(if (isNew) android.R.string.cancel else R.string.delete), kind = Kind.OUTLINED) {
                if (!isNew) {
                    Scheduler.remove(this, alarm.id)
                    render()
                }
                dialog.dismiss()
            }
            page.buttons(other, save, top = 16)
        }
        build()
        dialog.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(page) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun pickTarget(current: StartTarget, onPick: (StartTarget) -> Unit) {
        val options = Targets.options(this)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.alarm_plays)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == current }) { dialog, which ->
                onPick(options[which].first)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            // Nothing else to offer.
        }
    }

    // --- Noise and walking ---

    private fun waitFor() {
        content.header(getString(R.string.auto_wait), top = 24)
        val state = AutoStart.state.value
        meter = null
        meterText = null
        if (state != null) {
            content.card(top = 4, fill = M.attr.colorPrimaryContainer) {
                row(
                    if (state.trigger == AutoTrigger.NOISE) R.drawable.ic_volume else R.drawable.ic_walk,
                    getString(if (state.trigger == AutoTrigger.NOISE) R.string.waiting_noise else R.string.waiting_walking),
                    getString(R.string.auto_until, Durations.short((((state.untilMs - SystemClock.elapsedRealtime()) / 60_000) + 1).toInt().coerceAtLeast(1) * 60)),
                )
                val line = ProgressLine(context).apply { color = this@card.color(androidx.appcompat.R.attr.colorPrimary) }
                add(line, top = 8, height = dp(8))
                meter = line
                meterText = text("", M.attr.textAppearanceBodySmall, M.attr.colorOnPrimaryContainer, top = 4)
                button(getString(R.string.auto_off), R.drawable.ic_close, Kind.TONAL) { RemoteCommands.arm(context, false) }
            }
            showReading(state)
            return
        }
        val kind = prefs.autoTrigger
        content.card(top = 4) {
            choice(listOf(getString(R.string.auto_noise) to AutoTrigger.NOISE, getString(R.string.auto_walking) to AutoTrigger.WALKING), kind, top = 0) {
                prefs.autoTrigger = it
                render()
            }
            soft(getString(if (kind == AutoTrigger.NOISE) R.string.auto_noise_text else R.string.auto_walking_text), top = 4)
            if (kind == AutoTrigger.NOISE) {
                text(getString(R.string.live_sensitivity), M.attr.textAppearanceTitleMedium, top = 14)
                slider(0f, 100f, 5f, prefs.autoNoiseSensitivity.toFloat(), getString(R.string.live_sensitivity)) { prefs.autoNoiseSensitivity = it.toInt() }
                ends(R.string.auto_whisper, R.string.auto_shout, reversed = true)
            } else {
                switchRow(R.drawable.ic_walk, getString(R.string.auto_pace), getString(R.string.auto_pace_text), prefs.autoFollowPace, top = 8) {
                    prefs.autoFollowPace = it
                    render()
                }
            }
            if (kind == AutoTrigger.NOISE || !prefs.autoFollowPace) {
                row(R.drawable.ic_play, getString(R.string.alarm_plays), Targets.label(context, prefs.autoTarget), top = 4) {
                    pickTarget(prefs.autoTarget) { prefs.autoTarget = it; render() }
                }
            }
            text(getString(if (kind == AutoTrigger.NOISE) R.string.auto_quiet else R.string.auto_still), M.attr.textAppearanceTitleMedium, top = 14)
            choice(listOf(5, 15, 30, 60, 120).map { Durations.short(it) to it }, prefs.autoQuietSeconds) { prefs.autoQuietSeconds = it }
            text(getString(R.string.auto_how_long), M.attr.textAppearanceTitleMedium, top = 10)
            choice(listOf(30, 60, 120, 240, 480).map { Durations.short(it * 60) to it }, prefs.autoMinutes) { prefs.autoMinutes = it }
            button(getString(R.string.auto_on), R.drawable.ic_bolt) {
                if (kind == AutoTrigger.NOISE && !LoudnessMeter.allowed(context)) microphone.launch(Manifest.permission.RECORD_AUDIO) else arm()
            }
        }
        content.soft(getString(R.string.auto_safety), top = 8)
    }

    private fun LinearLayout.ends(left: Int, right: Int, reversed: Boolean) {
        val line = LinearLayout(context)
        val texts = if (reversed) listOf(right, left) else listOf(left, right)
        texts.forEachIndexed { i, id ->
            val t = TextView(context)
            t.setText(id)
            t.setTextAppearance(M.style.TextAppearance_Material3_LabelMedium)
            t.setTextColor(color(M.attr.colorOnSurfaceVariant))
            t.gravity = if (i == 0) android.view.Gravity.START else android.view.Gravity.END
            line.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        add(line)
    }

    private fun arm() = gate.run(needsBluetooth = true) { RemoteCommands.arm(this, true) }

    private fun showReading(state: AutoStart.State) {
        if (state.trigger == AutoTrigger.NOISE) {
            val needed = NoiseLevel.percent(NoiseLevel.thresholdDb(prefs.autoNoiseSensitivity))
            meter?.fraction = state.reading / 100f
            meterText?.text = getString(if (state.active) R.string.auto_hears else R.string.auto_quiet_now, state.reading, needed)
        } else {
            meter?.fraction = (state.reading / 180f).coerceAtMost(1f)
            meterText?.text = if (state.reading == 0) getString(R.string.auto_standing) else getString(R.string.auto_steps, state.reading)
        }
    }
}
