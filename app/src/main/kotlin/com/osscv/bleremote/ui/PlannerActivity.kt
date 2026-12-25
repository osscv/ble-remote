package com.osscv.bleremote.ui

import android.Manifest
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.osscv.bleremote.R
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Alarms
import com.osscv.bleremote.core.BusyTime
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Moment
import com.osscv.bleremote.core.Planner
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.Suggestions
import com.osscv.bleremote.data.PhoneCalendar
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.schedule.Scheduler
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import com.google.android.material.R as M

/** The next two weeks: what is planned, when there is time, and what would fit. */
class PlannerActivity : ScreenActivity(R.string.planner_title) {

    private val zone = ZoneId.systemDefault()
    private val store by lazy { UserStore.get(this) }
    private var day = LocalDate.now()

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.useCalendar = granted
        if (!granted) Toast.makeText(this, R.string.guard_calendar_denied, Toast.LENGTH_LONG).show()
        render()
    }

    private val usesCalendar get() = prefs.useCalendar && PhoneCalendar.allowed(this)

    override fun render() {
        content.removeAllViews()
        val today = LocalDate.now()
        if (day < today) day = today
        val now = ZonedDateTime.now(zone)
        val alarms = Scheduler.all(this)
        val planned = alarms.filter { it.date != null && !it.isOver(now) }
        strip(today, planned)
        content.header(AlarmSheet.day(this, day), getString(R.string.plan_new), R.drawable.ic_add, top = 16) { edit(plan(day.atTime(20, 0).atZone(zone), StartTarget.DEFAULT, 0)) }

        val busy = if (usesCalendar) busy(day) else emptyList()
        val here = (planned.filter { it.day == day } + alarms.filter { it.date == null && it.enabled && (it.repeats && (it.days.isEmpty() || day.dayOfWeek.value in it.days) || !it.repeats && it.next(now).toLocalDate() == day) }
            // What was over before now is no plan any more.
            .filter { day > today || it.hour * 60 + it.minute >= now.hour * 60 + now.minute }).sortedBy { it.hour * 60 + it.minute }
        content.card(top = 2) {
            val lines = here.map { it.hour * 60 + it.minute to it } + busy.filter { !it.allDay && it.busy }.map { b -> Instant.ofEpochMilli(b.startMs).atZone(zone).let { if (it.toLocalDate() < day) 0 else it.hour * 60 + it.minute } to b }
            if (lines.isEmpty()) soft(getString(R.string.plan_nothing), top = 0)
            for ((_, item) in lines.sortedBy { it.first }) when (item) {
                is Alarm -> row(
                    if (item.remind) R.drawable.ic_alarm else R.drawable.ic_play,
                    "${AlarmSheet.time(context, item.hour, item.minute)} · ${item.label.ifBlank { StartTarget.decode(item.target)?.let { Targets.label(context, it) }.orEmpty() }}",
                    listOfNotNull(
                        getString(if (item.date == null) R.string.plan_alarm else if (item.remind) R.string.plan_reminds else R.string.plan_starts),
                        item.minutes.takeIf { it > 0 }?.let { Durations.short(it * 60) },
                    ).joinToString(" · "),
                ) { AlarmSheet.edit(this@PlannerActivity, gate, item, isNew = false, ::render) }
                is BusyTime -> row(R.drawable.ic_calendar, "${clock(item.startMs)} – ${clock(item.endMs)}", getString(R.string.plan_busy))
            }
        }
        ideas(busy, now)
        calendar()
        content.header(getString(R.string.plan_repeating))
        content.card(top = 2) {
            val repeating = alarms.count { it.repeats && it.enabled }
            row(R.drawable.ic_alarm, getString(R.string.alarm_title), if (repeating == 0) getString(R.string.plan_alarms_none) else resources.getQuantityString(R.plurals.plan_alarms, repeating, repeating)) {
                startActivity(Intent(context, AutomaticActivity::class.java))
            }
        }
        val past = alarms.filter { it.date != null && it.isOver(now) }
        if (past.isNotEmpty()) content.button(resources.getQuantityString(R.plurals.plan_past, past.size, past.size), R.drawable.ic_delete, Kind.DELETE, top = 6) {
            past.forEach { Scheduler.remove(this, it.id) }
            render()
        }
    }

    private fun clock(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).let { AlarmSheet.time(this, it.hour, it.minute) }

    private fun busy(d: LocalDate): List<BusyTime> =
        PhoneCalendar.busy(this, d.atStartOfDay(zone).toInstant().toEpochMilli(), d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())

    /** Two weeks side by side; a dot marks days with something planned. */
    private fun strip(today: LocalDate, planned: List<Alarm>) {
        val line = LinearLayout(this)
        for (i in 0L..13L) {
            val d = today.plusDays(i)
            val chosen = d == day
            val ink = if (chosen) M.attr.colorOnPrimary else M.attr.colorOnSurface
            val dot = planned.any { it.day == d }
            val card = makeCard(padding = 0, fill = if (chosen) androidx.appcompat.R.attr.colorPrimary else M.attr.colorSurfaceContainerLowest, onClick = {
                day = d
                render()
            }) {
                gravity = Gravity.CENTER
                minimumHeight = context.dp(72)
                setPadding(0, context.dp(10), 0, context.dp(8))
                text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), M.attr.textAppearanceLabelMedium, ink).gravity = Gravity.CENTER
                text(d.dayOfMonth.toString(), M.attr.textAppearanceTitleMedium, ink).gravity = Gravity.CENTER
                add(
                    View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dot) color(ink) else 0) } },
                    top = 4, width = context.dp(5), height = context.dp(5),
                )
            }
            card.contentDescription = AlarmSheet.day(this, d) + if (dot) ", " + getString(R.string.plan_something) else ""
            card.isSelected = chosen
            line.addView(card, LinearLayout.LayoutParams(dp(56), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        val scroll = HorizontalScrollView(this).fade(sideways = true).apply {
            isHorizontalScrollBarEnabled = false
            addView(line)
        }
        content.add(scroll, top = 4)
        val x = dp(64) * java.time.temporal.ChronoUnit.DAYS.between(today, day).toInt() - dp(96)
        scroll.post { scroll.scrollTo(x, 0) }
    }

    /** Good times and what would fit then. One tap fills in a plan. */
    private fun ideas(busy: List<BusyTime>, now: ZonedDateTime) {
        val habits = store.habits()
        val times = Planner.suggest(busy, day, zone, habits, now)
        if (times.isEmpty()) return
        content.header(getString(R.string.plan_ideas))
        content.card(top = 2) {
            soft(getString(if (habits.partOfDay != null) R.string.plan_ideas_habit else if (usesCalendar) R.string.plan_ideas_free else R.string.plan_ideas_text), top = 0)
            val used = mutableSetOf<String>()
            for (at in times) {
                val fits = Suggestions.now(Moment(at, RecordStore.get(this@PlannerActivity).value, habits, store.place), most = 5)
                val idea = fits.firstOrNull { used.add(it.title) } ?: fits.firstOrNull()
                row(
                    R.drawable.ic_auto_awesome,
                    listOfNotNull(AlarmSheet.time(context, at.hour, at.minute), idea?.title).joinToString(" · "),
                    listOfNotNull(idea?.why, Durations.short((idea?.minutes ?: habits.minutes ?: 15) * 60)).joinToString(" · "),
                    top = 4,
                ) { edit(plan(at, idea?.target ?: StartTarget.DEFAULT, idea?.minutes ?: habits.minutes ?: 15)) }
            }
        }
    }

    private fun calendar() {
        content.header(getString(R.string.plan_phone))
        content.card(top = 2) {
            switchRow(R.drawable.ic_sync, getString(R.string.plan_use), getString(R.string.plan_use_text), usesCalendar) { on ->
                when {
                    !on -> prefs.useCalendar = false
                    PhoneCalendar.allowed(context) -> prefs.useCalendar = true
                    else -> return@switchRow permission.launch(Manifest.permission.READ_CALENDAR)
                }
                render()
            }
            soft(getString(R.string.plan_use_how), top = 6)
        }
    }

    private fun plan(at: ZonedDateTime, target: StartTarget, minutes: Int): Alarm {
        // The usual hour may already be over today.
        val time = if (at.isAfter(ZonedDateTime.now())) at else ZonedDateTime.now().plusHours(1).withMinute(0)
        return Alarm(Alarms.newId(Scheduler.all(this)), time.hour, time.minute, date = time.toLocalDate().toString(), target = target.encode(), minutes = minutes, remind = true)
    }

    private fun edit(alarm: Alarm) {
        if (!Scheduler.checkRoom(this)) return
        AlarmSheet.edit(this, gate, alarm, isNew = true, ::render)
    }
}
