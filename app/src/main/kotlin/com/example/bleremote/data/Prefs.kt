package com.example.bleremote.data

import android.content.Context
import androidx.core.content.edit
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.RunPlan

class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var deviceId: DeviceId
        get() = DeviceId.parse(sp.getString(KEY_DEVICE_ID, null)) ?: DeviceId.DEFAULT
        set(value) = sp.edit { putString(KEY_DEVICE_ID, value.hex) }

    var runMinutes: Int
        get() = sp.getInt(KEY_RUN, 0).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_RUN, value) }

    var pauseMinutes: Int
        get() = sp.getInt(KEY_PAUSE, 0).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_PAUSE, value) }

    var askedForNotifications: Boolean
        get() = sp.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) = sp.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, value) }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_RUN = "run_minutes"
        const val KEY_PAUSE = "pause_minutes"
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
