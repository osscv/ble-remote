package com.example.bleremote.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.bleremote.control.RemoteCommands
import com.example.bleremote.core.ScheduleCalc
import com.example.bleremote.data.Prefs
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Arms an exact alarm for the scheduled start. Exact alarms may start the foreground
 * service from the background; inexact ones may not, so they are only a fallback.
 */
object Scheduler {

    const val ACTION_FIRE = "com.example.bleremote.action.SCHEDULED_START"

    /** Arms or cancels the alarm to match the saved schedule. */
    fun apply(context: Context) {
        val prefs = Prefs(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val operation = pendingIntent(context)
        alarms.cancel(operation)
        if (!prefs.scheduleEnabled) {
            prefs.scheduleAtMs = 0
            return
        }
        val next = ScheduleCalc.next(ZonedDateTime.now(), prefs.scheduleHour, prefs.scheduleMinute)
        val at = next.toInstant().toEpochMilli()
        prefs.scheduleAtMs = at
        if (canScheduleExact(context)) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
    }

    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** The alarm went off: start the target and re-arm (daily) or switch off (one-time). */
    fun onFire(context: Context) {
        val prefs = Prefs(context)
        if (!prefs.scheduleEnabled) return
        if (prefs.scheduleRepeatDaily) apply(context) else {
            prefs.scheduleEnabled = false
            prefs.scheduleAtMs = 0
        }
        if (!RemoteCommands.start(context, prefs.scheduleTarget)) {
            prefs.scheduleNotice = "The scheduled start at ${timeText(System.currentTimeMillis())} could not run"
        }
    }

    /** After a reboot or clock change: re-arm, or report a one-time start that was missed. */
    fun onSystemChange(context: Context) {
        val prefs = Prefs(context)
        if (!prefs.scheduleEnabled) return
        val at = prefs.scheduleAtMs
        if (!prefs.scheduleRepeatDaily && at > 0 && at < System.currentTimeMillis() - MISSED_GRACE_MS) {
            prefs.scheduleEnabled = false
            prefs.scheduleAtMs = 0
            prefs.scheduleNotice = "The scheduled start at ${timeText(at)} was missed (the phone was off)"
            return
        }
        apply(context)
    }

    private fun timeText(epochMs: Long): String =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ScheduleReceiver::class.java).setAction(ACTION_FIRE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private const val MISSED_GRACE_MS = 60_000L
}
