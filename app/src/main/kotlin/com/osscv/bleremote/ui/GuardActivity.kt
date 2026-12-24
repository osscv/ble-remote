package com.osscv.bleremote.ui

import android.Manifest
import android.text.format.DateFormat
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Interruption
import com.osscv.bleremote.data.PhoneCalendar
import java.util.Date
import com.google.android.material.R as M

/** What stops a session by itself, and how to switch everything off in a hurry. */
class GuardActivity : ScreenActivity(R.string.guard_title) {

    private val calendar = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) set(Interruption.MEETING, true) else Toast.makeText(this, R.string.guard_calendar_denied, Toast.LENGTH_LONG).show()
        render()
    }

    override fun render() {
        content.removeAllViews()
        val until = prefs.quietUntil
        if (until > System.currentTimeMillis()) {
            content.card(top = 4, fill = M.attr.colorPrimaryContainer) {
                text(getString(R.string.guard_quiet_on, DateFormat.getTimeFormat(context).format(Date(until))), M.attr.textAppearanceTitleMedium, M.attr.colorOnPrimaryContainer)
                text(getString(R.string.guard_quiet_text), tint = M.attr.colorOnPrimaryContainer, top = 4)
                button(getString(R.string.guard_quiet_end), R.drawable.ic_check, Kind.TONAL) {
                    prefs.quietUntil = 0
                    render()
                }
            }
        }
        content.card(top = 4, padding = 20) {
            row(R.drawable.ic_power, getString(R.string.emergency_title), getString(R.string.emergency_text))
            button(getString(R.string.emergency_try), kind = Kind.TONAL, top = 10) { RemoteCommands.emergency(context) }
        }
        content.header(getString(R.string.guard_stops))
        content.soft(getString(R.string.guard_stops_text), top = 0)
        content.card(top = 8, padding = 12) {
            item(Interruption.RINGING, R.drawable.ic_phone, R.string.guard_ringing, R.string.guard_ringing_text)
            item(Interruption.CALL, R.drawable.ic_mic, R.string.guard_call, R.string.guard_call_text)
            item(Interruption.MEETING, R.drawable.ic_calendar, R.string.guard_meeting, R.string.guard_meeting_text)
            item(Interruption.HEADPHONES, R.drawable.ic_volume, R.string.guard_headphones, R.string.guard_headphones_text)
            item(Interruption.FACE_DOWN, R.drawable.ic_hide, R.string.guard_face_down, R.string.guard_face_down_text)
            item(Interruption.KEYS, R.drawable.ic_tune, R.string.guard_keys, R.string.guard_keys_text)
            divider()
            switchRow(R.drawable.ic_close, getString(R.string.guard_closes), getString(R.string.guard_closes_text), prefs.guardCloses) { prefs.guardCloses = it }
        }
        content.soft(getString(R.string.guard_help), top = 14)
    }

    private fun LinearLayout.item(what: Interruption, icon: Int, title: Int, text: Int) {
        // A permission taken away in Android's settings: the switch must not claim it works.
        val works = what != Interruption.MEETING || PhoneCalendar.allowed(context)
        switchRow(icon, getString(title), getString(text), prefs.guard.has(what) && works) { on ->
            if (on && !works) calendar.launch(Manifest.permission.READ_CALENDAR) else set(what, on)
        }
    }

    private fun set(what: Interruption, on: Boolean) {
        prefs.guard = prefs.guard.with(what, on)
    }
}
