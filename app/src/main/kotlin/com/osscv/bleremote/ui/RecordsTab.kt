package com.osscv.bleremote.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.RecordStats
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Timeline
import com.osscv.bleremote.core.TimelineSegment
import com.osscv.bleremote.core.TrainingLabels
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Past sessions: an overview with rings, totals and a calendar, and every session with its shape. */
class RecordsTab(private val activity: MainActivity, private val gate: CommandGate) {

    private val prefs = Prefs(activity)
    private val store = RecordStore.get(activity)
    private val zone = ZoneId.systemDefault()
    private var shown = PAGE
    private var page = 0
    private var day: LocalDate? = null
    private var label: String? = null
    private val sheet = SessionSheet(activity, gate)
    private val content = activity.column().apply { setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(16)) }
    private val calendar = MonthCalendar(activity) {
        day = it
        segments.select(1)
    }
    private val scroll = NestedScrollView(activity).fade().apply {
        clipToPadding = false
        addView(content)
    }
    private val segments: Segments = Segments(activity, listOf(activity.getString(R.string.activity_overview), activity.getString(R.string.records_sessions))) {
        page = it
        // The calendar opens one day; going back shows everything again.
        if (it == 0) {
            day = null
            label = null
        }
        shown = PAGE
        refresh()
        scroll.scrollTo(0, 0)
    }

    val view: View = activity.column {
        add(segments, top = 16)
        (segments.layoutParams as LinearLayout.LayoutParams).apply { marginStart = context.dp(16); marginEnd = context.dp(16) }
        add(scroll, height = 0, weight = 1f)
    }

    init {
        segments.select(0)
    }

    fun refresh() = render(store.records.value)

    fun render(records: List<SessionRecord>) {
        (calendar.parent as? android.view.ViewGroup)?.removeView(calendar)
        content.removeAllViews()
        segments.visibility = if (records.isEmpty()) View.GONE else View.VISIBLE
        when {
            records.isEmpty() -> empty()
            page == 0 -> overview(records)
            else -> sessions(records)
        }
    }

    private fun empty() {
        content.card(top = 20, padding = 28) {
            addView(context.badge(R.drawable.ic_chart, size = 64).apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL })
            text(context.getString(R.string.records_none), M.attr.textAppearanceTitleMedium, top = 14).gravity = Gravity.CENTER
            soft(context.getString(if (prefs.keepRecords) R.string.records_none_text else R.string.records_off_text)).gravity = Gravity.CENTER
            button(context.getString(R.string.log_add), R.drawable.ic_add, Kind.TONAL, top = 18) { TrainingLog.edit(activity, null) }
        }
    }

    private fun overview(records: List<SessionRecord>) {
        val today = LocalDate.now(zone)
        val stats = RecordStats.of(records, today, zone)
        content.card(top = 16) { rings(stats) }
        content.statLine(
            Triple(minutesText(stats.totalMinutes), R.string.records_total, R.drawable.ic_timer to Hue.LILAC),
            Triple(activity.resources.getQuantityString(R.plurals.days, stats.streakDays, stats.streakDays), R.string.records_streak, R.drawable.ic_bolt to Hue.ROSE),
            Triple(minutesText(stats.longestMinutes), R.string.records_longest, R.drawable.ic_trophy to Hue.AMBER),
        )
        content.tiles(
            Tile(R.drawable.ic_chart, activity.getString(R.string.report_title), activity.getString(R.string.tile_report), Hue.LILAC) { activity.startActivity(Intent(activity, ReportActivity::class.java)) },
            Tile(R.drawable.ic_search, activity.getString(R.string.find_title), activity.getString(R.string.tile_find), Hue.MINT) { FindActivity.open(activity, RecordFilter()) },
            Tile(R.drawable.ic_place, activity.getString(R.string.map_title), activity.getString(R.string.tile_map), Hue.SAND) { MapActivity.open(activity, null as String?) },
            Tile(R.drawable.ic_calendar, activity.getString(R.string.planner_title), activity.getString(R.string.tile_planner), Hue.ROSE) { activity.startActivity(Intent(activity, PlannerActivity::class.java)) },
            top = 14,
        )
        val chart = content.card(top = 12) {
            text(context.getString(R.string.activity_this_week), M.attr.textAppearanceTitleMedium, R.attr.onStage)
            text(context.resources.getQuantityString(R.plurals.records_week, stats.weekSessions, stats.weekSessions), tint = R.attr.onStageSoft)
            add(WeekChart(context, stats), top = 8, height = context.dp(140))
        }
        chart.getChildAt(0).background = StageDrawable.of(activity, corner = 24, reach = 260)
        calendar.show(RecordStats.perDay(records, zone), today)
        content.card(top = 12) { add(calendar) }
        notes(records)
    }

    /** What was noted, most used first; tapping one shows those sessions. */
    private fun notes(records: List<SessionRecord>) {
        val counts = TrainingLabels.counts(records).take(6)
        val felt = records.filter { it.feeling > 0 }
        if (counts.isEmpty() && felt.isEmpty()) return
        content.card(top = 12) {
            val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(context.column { text(context.getString(R.string.log_noted), M.attr.textAppearanceTitleMedium) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (felt.isNotEmpty()) {
                val average = felt.map { it.feeling }.average()
                top.addView(context.column { text(context.getString(R.string.log_average, TrainingLog.face(average.roundToInt()), average), M.attr.textAppearanceTitleSmall) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            add(top)
            for ((name, count) in counts) {
                barRow(name, context.getString(R.string.log_times, count), count.toFloat() / counts[0].second) {
                    label = name
                    segments.select(1)
                }
            }
        }
    }

    /** This week against the goal, the days of the week, and the tasks that were given. */
    private fun LinearLayout.rings(stats: RecordStats) {
        val goal = prefs.weeklyGoalMinutes
        val list = listOfNotNull(
            Ring(context.getString(R.string.ring_goal), of(minutesText(stats.weekMinutes), minutesText(goal.toFloat())), stats.weekMinutes / goal.coerceAtLeast(1), color(androidx.appcompat.R.attr.colorPrimary)).takeIf { goal > 0 },
            Ring(context.getString(R.string.ring_days), of(stats.weekDays.toString(), "7"), stats.weekDays / 7f, context.getColor(R.color.ring_days)),
            Ring(context.getString(R.string.ring_tasks), of(stats.weekTasksDone.toString(), stats.weekTasksGiven.toString()), stats.weekTasksDone.toFloat() / stats.weekTasksGiven.coerceAtLeast(1), context.getColor(R.color.ring_tasks)).takeIf { stats.weekTasksGiven > 0 },
        )
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(RingsView(context, list), LinearLayout.LayoutParams(context.dp(124), context.dp(124)))
        line.addView(
            context.column {
                text(minutesText(stats.weekMinutes), M.attr.textAppearanceHeadlineSmall)
                soft(context.getString(R.string.activity_this_week), top = 0)
                for ((i, ring) in list.withIndex()) {
                    val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    row.addView(
                        View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ring.colour) } },
                        LinearLayout.LayoutParams(context.dp(10), context.dp(10)).apply { marginEnd = context.dp(8) },
                    )
                    row.addView(context.column {
                        text(ring.value, M.attr.textAppearanceTitleSmall)
                        text(ring.label, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    add(row, top = if (i == 0) 10 else 6)
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(20) },
        )
        add(line)
        button(context.getString(if (goal > 0) R.string.records_goal_change else R.string.records_goal_set), R.drawable.ic_trophy, Kind.TONAL, top = 14) { askGoal() }
    }

    private fun of(value: String, whole: String) = activity.getString(R.string.ring_of, value, whole)

    private fun sessions(all: List<SessionRecord>) {
        val picked = day
        val wanted = label
        val records = all.filter { (picked == null || date(it) == picked) && (wanted == null || it.labels.any { l -> l.equals(wanted, ignoreCase = true) }) }
        content.buttons(
            content.context.makeButton(activity.getString(R.string.log_add), R.drawable.ic_add) { TrainingLog.edit(activity, null) },
            content.context.makeButton(activity.getString(R.string.export), R.drawable.ic_share, Kind.TONAL) { ShareSheet.exportRecords(activity, all) },
            top = 14,
        )
        val counts = TrainingLabels.counts(all)
        if (counts.isNotEmpty()) {
            val options = listOf<Pair<String, String?>>(activity.getString(R.string.scenes_all) to null) + counts.map { (name, count) -> "$name  $count" to name }
            content.choice(options, counts.firstOrNull { it.first.equals(wanted, ignoreCase = true) }?.first, top = 10) {
                label = it
                refresh()
            }
        }
        if (picked != null) {
            content.header(activity.getString(R.string.calendar_only, dayName(picked)), activity.getString(R.string.calendar_all), top = 8) {
                day = null
                refresh()
            }
        }
        if (records.isEmpty()) content.soft(activity.getString(R.string.log_nothing), top = 16)
        var current: LocalDate? = null
        var list: LinearLayout? = null
        for (r in records.take(shown)) {
            val d = date(r)
            if (d != current) {
                current = d
                if (picked == null) content.soft(dayName(d), top = 12)
                content.card(top = 6) { list = this }
            } else {
                list!!.divider()
            }
            list!!.sessionRow(r, zone) { sheet.show(r) }
        }
        if (records.size > shown) {
            content.button(activity.getString(R.string.show_more), kind = Kind.TEXT) {
                shown += PAGE
                refresh()
            }
        }
        if (picked != null || wanted != null) return
        content.button(activity.getString(R.string.records_clear), R.drawable.ic_delete, Kind.DELETE, top = 16) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.records_clear_title)
                .setMessage(R.string.records_clear_text)
                .setPositiveButton(R.string.delete) { _, _ -> UserStore.get(activity).clear(setOf(DataKind.RECORDS), null, null) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun askGoal() = Dialogs.number(
        activity,
        activity.getString(R.string.records_goal_title),
        prefs.weeklyGoalMinutes.takeIf { it > 0 } ?: 60,
        0..5_000,
        activity.getString(R.string.minutes_suffix),
    ) {
        prefs.weeklyGoalMinutes = it
        refresh()
    }

    private fun date(r: SessionRecord): LocalDate = Instant.ofEpochMilli(r.startedAt).atZone(zone).toLocalDate()

    private fun dayName(d: LocalDate): String = when (d) {
        LocalDate.now(zone) -> activity.getString(R.string.today)
        LocalDate.now(zone).minusDays(1) -> activity.getString(R.string.yesterday)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(d)
    }

    private companion object {
        const val PAGE = 30
    }
}
