package com.osscv.bleremote.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives the scheduled-start alarm, and re-arms it after reboots and clock changes. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Scheduler.ACTION_FIRE -> Scheduler.onFire(context, intent)
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> Scheduler.onSystemChange(context)
        }
    }
}
