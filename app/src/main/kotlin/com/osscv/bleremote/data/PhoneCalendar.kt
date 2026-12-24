package com.osscv.bleremote.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import com.osscv.bleremote.core.BusyTime
import java.time.ZonedDateTime

/**
 * The calendars Android already keeps in step on this phone (Google, Outlook, Exchange, and
 * others that add themselves). Read only, only after the person allowed it, and only the
 * times: titles, places and guests are never asked for.
 */
object PhoneCalendar {
    private var cached: List<BusyTime> = emptyList()
    private var cachedAt = 0L

    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun meetingNow(context: Context): Boolean {
        if (!allowed(context)) return false
        val now = System.currentTimeMillis()
        val t = SystemClock.elapsedRealtime()
        if (cachedAt == 0L || t - cachedAt > 60_000) {
            cached = busy(context, now - 60_000, now + 10 * 60_000)
            cachedAt = t
        }
        return cached.any { it.isMeeting(now) }
    }

    /** Everything between two times. */
    fun busy(context: Context, fromMs: Long, toMs: Long): List<BusyTime> {
        if (!allowed(context)) return emptyList()
        val uri = Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, fromMs)
            ContentUris.appendId(it, toMs)
        }.build()
        val columns = arrayOf(Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.AVAILABILITY, Instances.SELF_ATTENDEE_STATUS)
        return runCatching {
            context.contentResolver.query(uri, columns, "${Instances.VISIBLE} = 1", null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            BusyTime(
                                c.getLong(0), c.getLong(1), c.getInt(2) == 1,
                                busy = c.getInt(3) != CalendarContract.Events.AVAILABILITY_FREE,
                                declined = c.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                            ),
                        )
                    }
                }
            }
        }.getOrNull().orEmpty()
    }

    /** Opens the person's calendar app with a new entry filled in; they choose the calendar and save it. */
    fun newEntry(title: String, start: ZonedDateTime, minutes: Int): Intent = Intent(Intent.ACTION_INSERT)
        .setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, title)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.toInstant().toEpochMilli())
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start.plusMinutes(minutes.toLong()).toInstant().toEpochMilli())
}
