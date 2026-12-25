package com.osscv.bleremote.control

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.text.format.DateFormat
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Guard
import com.osscv.bleremote.core.GuardSettings
import com.osscv.bleremote.core.Interruption
import com.osscv.bleremote.core.Starter
import com.osscv.bleremote.data.PhoneCalendar
import com.osscv.bleremote.data.Prefs
import java.util.Date

/** What is going on around the phone right now, and whether something may start. */
object Situation {
    /** A call inside this app is on: that one belongs to the session and does not end it. */
    @Volatile
    var ownCall = false
        set(value) {
            if (field && !value) ownUntil = SystemClock.elapsedRealtime() + CALL_CLOSES_MS
            field = value
        }

    /** The phone still says "in a call" for a moment after the app's own one was closed. */
    @Volatile
    private var ownUntil = 0L

    /** The phone tells its audio state without any permission; nobody's number or name is involved. */
    fun now(context: Context, settings: GuardSettings = Prefs(context).guard): Set<Interruption> = buildSet {
        when (context.getSystemService(AudioManager::class.java)?.mode) {
            AudioManager.MODE_RINGTONE -> add(Interruption.RINGING)
            AudioManager.MODE_IN_CALL, AudioManager.MODE_CALL_SCREENING -> add(Interruption.CALL)
            AudioManager.MODE_IN_COMMUNICATION -> if (!ownCall && SystemClock.elapsedRealtime() >= ownUntil) add(Interruption.CALL)
        }
        if (settings.has(Interruption.MEETING) && PhoneCalendar.meetingNow(context)) add(Interruption.MEETING)
    }

    /** Why something that no person on this phone started may not play now, or null. */
    fun blocks(context: Context, starter: Starter): String? {
        val prefs = Prefs(context)
        if (starter != Starter.PERSON && prefs.quietUntil > System.currentTimeMillis()) {
            return context.getString(R.string.guard_quiet_until, DateFormat.getTimeFormat(context).format(Date(prefs.quietUntil)))
        }
        return Guard.blocks(prefs.guard, now(context, prefs.guard), starter)?.let { context.getString(R.string.guard_blocked, it.label.replaceFirstChar(Char::lowercase)) }
    }

    /** What to ask the person about before they start something, or null. */
    fun question(context: Context): Interruption? = Prefs(context).guard.let { Guard.question(it, now(context, it)) }

    private const val CALL_CLOSES_MS = 3_000L
}
