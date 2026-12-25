package com.osscv.bleremote.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.Situation
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Alarms
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.SessionGate
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.service.RunNotifications
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Arms one exact system alarm for each alarm that is on. Exact alarms may start the
 * foreground service from the background; inexact ones may not, so they are only a fallback.
 */
object Scheduler {

    const val ACTION_FIRE = "com.osscv.bleremote.action.SCHEDULED_START"
    private const val EXTRA_ID = "alarm"

    fun all(context: Context): List<Alarm> = Prefs(context).alarms

    /** Adds or replaces an alarm and arms it; false when there is no room for another one. */
    fun put(context: Context, alarm: Alarm): Boolean {
        val prefs = Prefs(context)
        prefs.alarms = Alarms.with(prefs.alarms, alarm, ZonedDateTime.now()) ?: return false
        arm(context, alarm)
        return true
    }

    fun hasRoom(context: Context): Boolean = Alarms.hasRoom(all(context), ZonedDateTime.now())

    /** Says so when there is no room for another alarm. */
    fun checkRoom(context: Context): Boolean = hasRoom(context).also {
        if (!it) Toast.makeText(context, context.getString(R.string.plan_full, Alarms.MAX), Toast.LENGTH_LONG).show()
    }

    fun remove(context: Context, id: Int) {
        val prefs = Prefs(context)
        manager(context).cancel(pendingIntent(context, id))
        prefs.alarms = prefs.alarms.filterNot { it.id == id }
    }

    /** Arms or cancels every system alarm to match the list. */
    fun apply(context: Context) = all(context).forEach { arm(context, it) }

    private fun arm(context: Context, alarm: Alarm) {
        val operation = pendingIntent(context, alarm.id)
        manager(context).cancel(operation)
        if (!alarm.enabled || alarm.isOver(ZonedDateTime.now())) return
        val at = alarm.next(ZonedDateTime.now()).toInstant().toEpochMilli()
        Prefs(context).setAlarmDue(alarm.id, at)
        if (canScheduleExact(context)) {
            manager(context).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        } else {
            manager(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
    }

    private fun manager(context: Context) = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager(context).canScheduleExactAlarms()

    /** An alarm went off: start what it plays and re-arm it, or switch it off if it was for once. */
    fun onFire(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        val alarm = prefs.alarms.firstOrNull { it.id == intent.getIntExtra(EXTRA_ID, 0) }?.takeIf { it.enabled } ?: return
        put(context, if (alarm.repeats) alarm else alarm.copy(enabled = false))
        val name = alarm.label.ifBlank { context.getString(R.string.alarm_title) }
        if (alarm.remind) {
            RunNotifications.remind(context, alarm, name)
            return
        }
        Situation.blocks(context, Starter.AUTOMATIC)?.let {
            prefs.scheduleNotice = context.getString(R.string.alarm_prevented, timeText(System.currentTimeMillis()), it)
            return
        }
        if (SessionStore.gate.state == SessionGate.State.OPEN) {
            // Never in the place of what somebody plays right now.
            prefs.scheduleNotice = context.getString(R.string.alarm_prevented, timeText(System.currentTimeMillis()), context.getString(R.string.alarm_busy))
            return
        }
        // Wakes with the phone's own vibration as well when asked, without changing the setting for good.
        RemoteCommands.playOnceOn = if (alarm.phoneToo && prefs.playOn == PlayOn.DEVICE) PlayOn.BOTH else null
        val target = StartTarget.decode(alarm.target)?.let { Targets.resolve(context, it) }
        if (target == null || !RemoteCommands.start(context, alarm.program(target, name), Origin.AUTOMATIC)) {
            RemoteCommands.playOnceOn = null
            prefs.scheduleNotice = context.getString(R.string.alarm_failed, timeText(System.currentTimeMillis()))
        }
    }

    /** After a reboot or clock change: re-arm everything, and report one-time alarms that were missed. */
    fun onSystemChange(context: Context) {
        val prefs = Prefs(context)
        val now = System.currentTimeMillis()
        val missed = prefs.alarms.filter { it.enabled && !it.repeats && prefs.alarmDue(it.id) in 1 until now - MISSED_GRACE_MS }
        if (missed.isNotEmpty()) {
            prefs.alarms = prefs.alarms.map { a -> if (missed.any { it.id == a.id }) a.copy(enabled = false) else a }
            prefs.scheduleNotice = context.getString(R.string.alarm_missed, missed.joinToString(comma) { timeText(prefs.alarmDue(it.id)) })
        }
        apply(context)
    }

    private fun timeText(epochMs: Long): String =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    private fun pendingIntent(context: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, ScheduleReceiver::class.java).setAction(ACTION_FIRE).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private const val MISSED_GRACE_MS = 60_000L
}
