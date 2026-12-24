package com.osscv.bleremote.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.RecordStats
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Timeline
import com.osscv.bleremote.core.TimelineSegment
import com.osscv.bleremote.core.TrainingLabels
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import com.google.android.material.R as M

/** Past sessions: an overview with rings, totals and a calendar, and every session with its shape. */
class RecordsTab(private val activity: MainActivity, private val gate: CommandGate) {

    private val prefs = Prefs(activity)
    private val store = RecordStore.get(activity)
    private val zone = ZoneId.systemDefault()
    private var shown = PAGE
    private var page = 0
    private var day: LocalDate? = null
    private var label: String? = null
    private val content = activity.column().apply { setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(16)) }
    private val calendar = MonthCalendar(activity) {
        day = it
        segments.select(1)
    }
    private val scroll = NestedScrollView(activity).apply {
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
            Triple(minutes(stats.totalMinutes), R.string.records_total, R.drawable.ic_timer to Hue.LILAC),
            Triple(activity.resources.getQuantityString(R.plurals.days, stats.streakDays, stats.streakDays), R.string.records_streak, R.drawable.ic_bolt to Hue.ROSE),
            Triple(minutes(stats.longestMinutes), R.string.records_longest, R.drawable.ic_trophy to Hue.AMBER),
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
                val line = context.column {
                    val words = LinearLayout(context)
                    words.addView(context.column { text(name) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    words.addView(context.column { text(context.getString(R.string.log_times, count), M.attr.textAppearanceTitleSmall) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    add(words)
                    add(ProgressLine(context).apply { color = this@column.color(androidx.appcompat.R.attr.colorPrimary); fraction = count.toFloat() / counts[0].second }, top = 6, height = context.dp(6))
                }
                line.minimumHeight = context.dp(48)
                line.gravity = Gravity.CENTER_VERTICAL
                line.setOnClickListener {
                    label = name
                    segments.select(1)
                }
                add(line, top = 4)
            }
        }
    }

    /** This week against the goal, the days of the week, and the tasks that were given. */
    private fun LinearLayout.rings(stats: RecordStats) {
        val goal = prefs.weeklyGoalMinutes
        val list = listOfNotNull(
            Ring(context.getString(R.string.ring_goal), of(minutes(stats.weekMinutes), minutes(goal.toFloat())), stats.weekMinutes / goal.coerceAtLeast(1), color(androidx.appcompat.R.attr.colorPrimary)).takeIf { goal > 0 },
            Ring(context.getString(R.string.ring_days), of(stats.weekDays.toString(), "7"), stats.weekDays / 7f, context.getColor(R.color.ring_days)),
            Ring(context.getString(R.string.ring_tasks), of(stats.weekTasksDone.toString(), stats.weekTasksGiven.toString()), stats.weekTasksDone.toFloat() / stats.weekTasksGiven.coerceAtLeast(1), context.getColor(R.color.ring_tasks)).takeIf { stats.weekTasksGiven > 0 },
        )
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(RingsView(context, list), LinearLayout.LayoutParams(context.dp(124), context.dp(124)))
        line.addView(
            context.column {
                text(minutes(stats.weekMinutes), M.attr.textAppearanceHeadlineSmall)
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
                content.card(top = 6, padding = 10) { list = this }
            } else {
                list!!.divider()
            }
            list!!.session(r)
        }
        if (records.size > shown) {
            content.button(activity.getString(R.string.show_more), kind = Kind.TEXT) {
                shown += PAGE
                refresh()
            }
        }
        if (picked != null || wanted != null) return
        content.button(activity.getString(R.string.records_clear), R.drawable.ic_delete, Kind.TEXT, top = 16) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.records_clear_title)
                .setMessage(R.string.records_clear_text)
                .setPositiveButton(R.string.delete) { _, _ -> UserStore.get(activity).clear(setOf(DataKind.RECORDS), null, null) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** Small cards side by side: an icon, a number and what it counts. */
    private fun LinearLayout.statLine(vararg items: Triple<String, Int, Pair<Int, Hue>>) {
        val line = LinearLayout(context)
        line.isBaselineAligned = false
        items.forEachIndexed { i, (value, label, look) ->
            val (icon, hue) = look
            val card = context.makeCard(padding = 14) {
                addView(context.badge(icon, size = 36).apply {
                    (background as GradientDrawable).setColor(context.getColor(hue.fill))
                    imageTintList = ColorStateList.valueOf(context.getColor(hue.ink))
                })
                text(value, M.attr.textAppearanceTitleMedium, top = 10, lines = 1)
                text(context.getString(label), M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant, lines = 2)
            }
            line.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = context.dp(10) })
        }
        add(line, top = 12)
    }

    private fun LinearLayout.session(r: SessionRecord) {
        val wave = TimelineView(context).apply { setTimeline(shape(r)) }
        val root = context.column(6) {
            val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(r.startedAt).atZone(zone))
            text(listOf(TrainingLog.face(r.feeling), r.title.ifBlank { context.getString(R.string.records_untitled) }).filter { it.isNotEmpty() }.joinToString("  "), M.attr.textAppearanceTitleSmall, lines = 1)
            soft(listOfNotNull(time.takeIf { !r.byHand }, Durations.short(r.activeSeconds), if (r.byHand) context.getString(R.string.log_by_hand) else context.getString(R.string.records_average, r.averageLevel)).joinToString(" · "), top = 0)
            if (r.labels.isNotEmpty()) text(r.labels.joinToString(" · "), M.attr.textAppearanceLabelMedium, androidx.appcompat.R.attr.colorPrimary, top = 4)
            if (r.note.isNotEmpty()) soft(r.note, top = 2, lines = 2)
            if (r.steps.isNotEmpty()) add(wave, top = 6, height = context.dp(28))
        }
        root.isClickable = true
        root.setOnClickListener { details(r) }
        add(root)
    }

    private fun shape(r: SessionRecord) = Timeline(r.steps.map { TimelineSegment(it.mode, it.seconds) }, Timeline.Ending.STOPS)

    private fun details(r: SessionRecord) {
        val dialog = BottomSheetDialog(activity)
        val program = r.toProgram()
        dialog.setContentView(
            activity.column(24) {
                text(r.title.ifBlank { context.getString(R.string.records_untitled) }, M.attr.textAppearanceHeadlineSmall)
                soft(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(r.startedAt).atZone(zone)))
                if (r.steps.isNotEmpty()) add(TimelineView(context).apply { setTimeline(shape(r)) }, top = 16, height = context.dp(72))
                val lines = listOfNotNull(
                    context.getString(R.string.records_active) to Durations.short(r.activeSeconds),
                    (context.getString(R.string.records_whole) to Durations.short(r.totalSeconds)).takeIf { r.totalSeconds > r.activeSeconds + 5 },
                    (context.getString(R.string.records_average_label) to String.format(Locale.getDefault(), "%.1f", r.averageLevel)).takeIf { !r.byHand },
                    (context.getString(R.string.records_peak) to prefs.modeNames.mode(r.peakLevel)).takeIf { !r.byHand },
                    (context.getString(R.string.records_ended) to r.end.label).takeIf { !r.byHand },
                    (context.getString(R.string.records_tasks) to "${r.tasksDone} / ${r.tasksGiven}").takeIf { r.tasksGiven > 0 },
                )
                for ((label, value) in lines) {
                    val row = LinearLayout(context)
                    row.addView(context.column { soft(label, top = 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(context.column { text(value) })
                    row.getChildAt(1).layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    add(row, top = 10)
                }
                if (r.noted) {
                    text(listOf(TrainingLog.face(r.feeling), r.labels.joinToString(" · ")).filter { it.isNotEmpty() }.joinToString("  "), M.attr.textAppearanceTitleSmall, top = 16)
                    if (r.note.isNotEmpty()) text(r.note, top = 4)
                }
                button(context.getString(if (r.noted) R.string.log_edit else R.string.log_note_it), R.drawable.ic_edit, Kind.TONAL, top = 18) {
                    dialog.dismiss()
                    TrainingLog.edit(activity, r)
                }
                if (program != null) {
                    buttons(
                        context.makeButton(context.getString(R.string.scene_save_program), kind = Kind.TONAL) {
                            ProgramStore(activity).save(null, program)
                            dialog.dismiss()
                            Snackbar.make(view, context.getString(R.string.scene_saved, program.name), Snackbar.LENGTH_SHORT).show()
                        },
                        context.makeButton(context.getString(R.string.records_again), R.drawable.ic_play) {
                            gate.run(needsBluetooth = true) { RemoteCommands.start(activity, program) }
                            dialog.dismiss()
                        },
                        top = 20,
                    )
                }
                button(context.getString(R.string.delete), R.drawable.ic_delete, Kind.TEXT, top = 4) {
                    store.delete(r.id)
                    dialog.dismiss()
                }
            },
        )
        dialog.show()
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

    private fun minutes(value: Float): String = Durations.short((value * 60).roundToInt().let { if (it >= 60) it / 60 * 60 else it })

    private companion object {
        const val PAGE = 30
    }
}
