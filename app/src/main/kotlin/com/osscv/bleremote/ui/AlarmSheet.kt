package com.osscv.bleremote.ui

import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import com.osscv.bleremote.R
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.PhoneCalendar
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.schedule.Scheduler
import com.osscv.bleremote.surfaces.Disguise
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Everything about one alarm or plan: when, which days, what plays, for how long and how it starts. */
object AlarmSheet {

    fun time(context: Context, hour: Int, minute: Int): String =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else tr("h:mm a")).format(LocalTime.of(hour, minute))

    fun day(context: Context, d: LocalDate): String = when (d) {
        LocalDate.now() -> context.getString(R.string.today)
        LocalDate.now().plusDays(1) -> context.getString(R.string.tomorrow)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(d)
    }

    fun edit(activity: BaseActivity, gate: CommandGate, start: Alarm, isNew: Boolean, onChanged: () -> Unit) {
        val prefs = Prefs(activity)
        fun getString(id: Int, vararg args: Any) = activity.getString(id, *args)
        fun change(alarm: Alarm) {
            prefs.scheduleNotice = null
            Scheduler.put(activity, alarm)
            onChanged()
        }
        var alarm = start
        val dialog = BottomSheetDialog(activity)
        val page = activity.column(24)
        fun build() {
            page.removeAllViews()
            val clock = page.text(time(activity, alarm.hour, alarm.minute), M.attr.textAppearanceDisplaySmall)
            clock.isClickable = true
            clock.contentDescription = getString(R.string.schedule_pick_time)
            clock.setOnClickListener {
                val picker = MaterialTimePicker.Builder()
                    .setTimeFormat(if (DateFormat.is24HourFormat(activity)) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
                    .setHour(alarm.hour).setMinute(alarm.minute)
                    .setTitleText(R.string.schedule_pick_time)
                    .build()
                picker.addOnPositiveButtonClickListener {
                    alarm = alarm.copy(hour = picker.hour, minute = picker.minute)
                    build()
                }
                picker.show(activity.supportFragmentManager, "time")
            }
            page.soft(getString(R.string.alarm_tap_time), top = 0)

            val on = alarm.day
            if (on == null) {
                page.text(getString(R.string.alarm_days), M.attr.textAppearanceTitleMedium, top = 16)
                val days = page.chips()
                for (d in DayOfWeek.entries) {
                    val chip = activity.layoutInflater.inflate(R.layout.item_choice_chip, days, false) as com.google.android.material.chip.Chip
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
            } else {
                page.card(top = 14) {
                    row(R.drawable.ic_calendar, day(activity, on), getString(R.string.plan_change_day)) {
                        val picker = MaterialDatePicker.Builder.datePicker().setTitleText(R.string.plan_day)
                            .setSelection(on.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
                            .setCalendarConstraints(CalendarConstraints.Builder().setValidator(DateValidatorPointForward.now()).build())
                            .build()
                        picker.addOnPositiveButtonClickListener { alarm = alarm.copy(date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()); build() }
                        picker.show(activity.supportFragmentManager, "day")
                    }
                }
                page.text(getString(R.string.plan_then), M.attr.textAppearanceTitleMedium, top = 16)
                page.choice(listOf(getString(R.string.plan_remind) to true, getString(R.string.plan_start) to false), alarm.remind) { alarm = alarm.copy(remind = it); build() }
            }

            val target = StartTarget.decode(alarm.target) ?: StartTarget.DEFAULT
            page.card(top = 14) {
                row(R.drawable.ic_play, getString(R.string.alarm_plays), Targets.label(context, target)) {
                    pickTarget(activity, target) { alarm = alarm.copy(target = it.encode()); build() }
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
            if (!alarm.remind) page.switchRow(R.drawable.ic_phone, getString(R.string.alarm_phone), getString(R.string.alarm_phone_text), alarm.phoneToo) { alarm = alarm.copy(phoneToo = it) }
            val save = activity.makeButton(getString(R.string.save), R.drawable.ic_check) {
                // The start happens in the background, so the Bluetooth permission is needed now.
                if (alarm.isOver(ZonedDateTime.now())) {
                    Toast.makeText(activity, R.string.plan_over, Toast.LENGTH_LONG).show()
                    return@makeButton
                }
                gate.run(needsBluetooth = false) { change(alarm.copy(enabled = true)) }
                dialog.dismiss()
            }
            val other = activity.makeButton(getString(if (isNew) android.R.string.cancel else R.string.delete), kind = if (isNew) Kind.OUTLINED else Kind.DELETE) {
                if (!isNew) {
                    Scheduler.remove(activity, alarm.id)
                    onChanged()
                }
                dialog.dismiss()
            }
            page.buttons(other, save, top = 16)
            if (on != null) page.button(getString(R.string.plan_calendar), R.drawable.ic_calendar, Kind.TEXT, top = 4) {
                val at = alarm.next(ZonedDateTime.now())
                val title = alarm.label.ifBlank { Disguise.name(activity) }
                runCatching { activity.startActivity(PhoneCalendar.newEntry(title, at, alarm.minutes.takeIf { it > 0 } ?: 30)) }.onFailure { Toast.makeText(activity, R.string.plan_no_calendar, Toast.LENGTH_LONG).show() }
            }
        }
        build()
        dialog.setContentView(androidx.core.widget.NestedScrollView(activity).apply { addView(page) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    fun pickTarget(activity: BaseActivity, current: StartTarget, onPick: (StartTarget) -> Unit) = pickTarget(activity, current, null) { it?.let(onPick) }

    /** With [none], the first line picks nothing at all. */
    fun pickTarget(activity: BaseActivity, current: StartTarget?, none: String?, onPick: (StartTarget?) -> Unit) {
        val options = listOfNotNull(none?.let { null to it }) + Targets.options(activity)
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.alarm_plays)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == current }) { dialog, which ->
                onPick(options[which].first)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
