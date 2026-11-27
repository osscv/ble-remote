package com.example.bleremote.data

import android.content.Context
import androidx.core.content.edit
import com.example.bleremote.core.Command
import com.example.bleremote.core.DeviceId
import com.example.bleremote.core.ModeNames
import com.example.bleremote.core.RunPlan
import com.example.bleremote.core.StartTarget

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

    val runPlan: RunPlan get() = RunPlan(runMinutes, pauseMinutes)

    var askedForAdvertise: Boolean
        get() = sp.getBoolean(KEY_ASKED_ADVERTISE, false)
        set(value) = sp.edit { putBoolean(KEY_ASKED_ADVERTISE, value) }

    /** The "how it works" card on the main screen was dismissed. */
    var introDismissed: Boolean
        get() = sp.getBoolean(KEY_INTRO_DISMISSED, false)
        set(value) = sp.edit { putBoolean(KEY_INTRO_DISMISSED, value) }

    var askedForNotifications: Boolean
        get() = sp.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) = sp.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, value) }

    // --- Mode names ---

    fun modeName(mode: Int): String = sp.getString(KEY_MODE_NAME + mode, "").orEmpty()

    fun setModeName(mode: Int, name: String) =
        sp.edit { putString(KEY_MODE_NAME + mode, name.trim().take(ModeNames.MAX_LENGTH)) }

    val modeNames: ModeNames
        get() = ModeNames((1..Command.MODE_COUNT).associateWith { modeName(it) })

    // --- One-tap controls ---

    var favourite: StartTarget
        get() = StartTarget.decode(sp.getString(KEY_FAVOURITE, null)) ?: StartTarget.DEFAULT
        set(value) = sp.edit { putString(KEY_FAVOURITE, value.encode()) }

    // --- Safety and privacy ---

    /** Hard limit for any session in minutes; 0 = off. */
    var maxSessionMinutes: Int
        get() = sp.getInt(KEY_MAX_SESSION, DEFAULT_MAX_SESSION).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_MAX_SESSION, value) }

    var discreetNotifications: Boolean
        get() = sp.getBoolean(KEY_DISCREET, true)
        set(value) = sp.edit { putBoolean(KEY_DISCREET, value) }

    var appLockEnabled: Boolean
        get() = sp.getBoolean(KEY_APP_LOCK, false)
        set(value) = sp.edit { putBoolean(KEY_APP_LOCK, value) }

    // --- Environment ---

    var shakeToStop: Boolean
        get() = sp.getBoolean(KEY_SHAKE, true)
        set(value) = sp.edit { putBoolean(KEY_SHAKE, value) }

    var stopOnScreenOff: Boolean
        get() = sp.getBoolean(KEY_SCREEN_OFF, false)
        set(value) = sp.edit { putBoolean(KEY_SCREEN_OFF, value) }

    // --- Live control ---

    var liveHoldToRun: Boolean
        get() = sp.getBoolean(KEY_HOLD_TO_RUN, true)
        set(value) = sp.edit { putBoolean(KEY_HOLD_TO_RUN, value) }

    /** 0..100 */
    var liveSoundSensitivity: Int
        get() = sp.getInt(KEY_SOUND_SENSITIVITY, 50).coerceIn(0, 100)
        set(value) = sp.edit { putInt(KEY_SOUND_SENSITIVITY, value) }

    var liveSource: String
        get() = sp.getString(KEY_LIVE_SOURCE, "touch").orEmpty()
        set(value) = sp.edit { putString(KEY_LIVE_SOURCE, value) }

    // --- Creating scenes (last choices) ---

    var generateStyle: String
        get() = sp.getString(KEY_GEN_STYLE, "MIXED").orEmpty()
        set(value) = sp.edit { putString(KEY_GEN_STYLE, value) }

    var generateMinutes: Int
        get() = sp.getInt(KEY_GEN_MINUTES, 15).coerceIn(1, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_GEN_MINUTES, value) }

    var generateVariety: Float
        get() = sp.getFloat(KEY_GEN_VARIETY, 0.5f).coerceIn(0f, 1f)
        set(value) = sp.edit { putFloat(KEY_GEN_VARIETY, value) }

    var generateUseAi: Boolean
        get() = sp.getBoolean(KEY_GEN_USE_AI, true)
        set(value) = sp.edit { putBoolean(KEY_GEN_USE_AI, value) }

    /** Guided live sessions: let the on-device model decide (when one is installed). */
    var guideUseAi: Boolean
        get() = sp.getBoolean(KEY_GUIDE_USE_AI, true)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_USE_AI, value) }

    // --- On-device AI ---

    /** Display name of the imported model file, or null when none is set up. */
    var aiModelName: String?
        get() = sp.getString(KEY_AI_MODEL, null)
        set(value) = sp.edit { putString(KEY_AI_MODEL, value) }

    /** Hugging Face access token for licence-gated models (stored only on this phone). */
    var hfToken: String?
        get() = sp.getString(KEY_HF_TOKEN, null)
        set(value) = sp.edit { putString(KEY_HF_TOKEN, value?.trim()) }

    /** Catalog id of a partially downloaded model, so the download can resume. */
    var aiPartialId: String?
        get() = sp.getString(KEY_AI_PARTIAL, null)
        set(value) = sp.edit { putString(KEY_AI_PARTIAL, value) }

    // --- Scheduled start ---

    var scheduleEnabled: Boolean
        get() = sp.getBoolean(KEY_SCHEDULE_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_SCHEDULE_ENABLED, value) }

    var scheduleHour: Int
        get() = sp.getInt(KEY_SCHEDULE_HOUR, 7).coerceIn(0, 23)
        set(value) = sp.edit { putInt(KEY_SCHEDULE_HOUR, value) }

    var scheduleMinute: Int
        get() = sp.getInt(KEY_SCHEDULE_MINUTE, 0).coerceIn(0, 59)
        set(value) = sp.edit { putInt(KEY_SCHEDULE_MINUTE, value) }

    var scheduleRepeatDaily: Boolean
        get() = sp.getBoolean(KEY_SCHEDULE_REPEAT, false)
        set(value) = sp.edit { putBoolean(KEY_SCHEDULE_REPEAT, value) }

    var scheduleTarget: StartTarget
        get() = StartTarget.decode(sp.getString(KEY_SCHEDULE_TARGET, null)) ?: StartTarget.DEFAULT
        set(value) = sp.edit { putString(KEY_SCHEDULE_TARGET, value.encode()) }

    /** Wall-clock time (epoch ms) of the armed alarm, or 0. */
    var scheduleAtMs: Long
        get() = sp.getLong(KEY_SCHEDULE_AT, 0)
        set(value) = sp.edit { putLong(KEY_SCHEDULE_AT, value) }

    /** Message shown on the schedule screen, e.g. a missed start. */
    var scheduleNotice: String?
        get() = sp.getString(KEY_SCHEDULE_NOTICE, null)
        set(value) = sp.edit { putString(KEY_SCHEDULE_NOTICE, value) }

    // --- Presets ---

    var presetsJson: String?
        get() = sp.getString(KEY_PRESETS, null)
        set(value) = sp.edit { putString(KEY_PRESETS, value) }

    companion object {
        const val DEFAULT_MAX_SESSION = 60

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_RUN = "run_minutes"
        private const val KEY_PAUSE = "pause_minutes"
        private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        private const val KEY_ASKED_ADVERTISE = "asked_advertise"
        private const val KEY_INTRO_DISMISSED = "intro_dismissed"
        private const val KEY_MODE_NAME = "mode_name_"
        private const val KEY_FAVOURITE = "favourite"
        private const val KEY_MAX_SESSION = "max_session_minutes"
        private const val KEY_DISCREET = "discreet_notifications"
        private const val KEY_APP_LOCK = "app_lock"
        private const val KEY_SCHEDULE_ENABLED = "schedule_enabled"
        private const val KEY_SCHEDULE_HOUR = "schedule_hour"
        private const val KEY_SCHEDULE_MINUTE = "schedule_minute"
        private const val KEY_SCHEDULE_REPEAT = "schedule_repeat"
        private const val KEY_SCHEDULE_TARGET = "schedule_target"
        private const val KEY_SCHEDULE_AT = "schedule_at"
        private const val KEY_SCHEDULE_NOTICE = "schedule_notice"
        private const val KEY_PRESETS = "presets"
        private const val KEY_SHAKE = "shake_to_stop"
        private const val KEY_SCREEN_OFF = "stop_on_screen_off"
        private const val KEY_HOLD_TO_RUN = "live_hold_to_run"
        private const val KEY_SOUND_SENSITIVITY = "live_sound_sensitivity"
        private const val KEY_LIVE_SOURCE = "live_source"
        private const val KEY_GEN_STYLE = "generate_style"
        private const val KEY_GEN_MINUTES = "generate_minutes"
        private const val KEY_GEN_VARIETY = "generate_variety"
        private const val KEY_GEN_USE_AI = "generate_use_ai"
        private const val KEY_GUIDE_USE_AI = "guide_use_ai"
        private const val KEY_AI_MODEL = "ai_model_name"
        private const val KEY_HF_TOKEN = "hf_token"
        private const val KEY_AI_PARTIAL = "ai_partial_id"
    }
}
