package com.osscv.bleremote.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Setting
import com.osscv.bleremote.core.Timeline
import com.osscv.bleremote.core.TimelineSegment
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Small cards side by side: an icon, a number and what it counts. */
fun LinearLayout.statLine(vararg items: Triple<String, Int, Pair<Int, Hue>>) {
    val line = LinearLayout(context)
    line.isBaselineAligned = false
    items.forEachIndexed { i, (value, label, look) ->
        val (icon, hue) = look
        val card = context.makeCard() {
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

/** A name, a number and how much that is compared with the most; opens what is behind it. */
fun LinearLayout.barRow(name: String, value: String, fraction: Float, top: Int = 4, onClick: (() -> Unit)? = null) {
    val line = context.column {
        val words = LinearLayout(context)
        words.addView(context.column { text(name, lines = 1) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        words.addView(context.column { text(value, M.attr.textAppearanceTitleSmall) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        add(words)
        add(ProgressLine(context).apply { this.fraction = fraction }, top = 6, height = context.dp(6))
    }
    line.minimumHeight = context.dp(48)
    line.gravity = android.view.Gravity.CENTER_VERTICAL
    if (onClick != null) {
        line.isFocusable = true
        line.setBackgroundResource(context.resolve(android.R.attr.selectableItemBackground))
        line.setOnClickListener { onClick() }
    }
    add(line, top)
}

/** One session in a list, with its shape. */
fun LinearLayout.sessionRow(r: SessionRecord, zone: ZoneId, onClick: () -> Unit) {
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
    root.setOnClickListener { onClick() }
    root.isFocusable = true
    add(root)
}

private fun shape(r: SessionRecord) = Timeline(r.steps.map { TimelineSegment(it.mode, it.seconds) }, Timeline.Ending.STOPS)

/** From twenty hours on nobody asks for the minutes. */
fun minutesText(value: Float): String = if (value >= 1_200) tr("{0} h", (value / 60).roundToInt()) else Durations.short((value * 60).roundToInt().let { if (it >= 60) it / 60 * 60 else it })


/** Everything about one session. */
class SessionSheet(private val activity: BaseActivity, private val gate: CommandGate, private val onChanged: () -> Unit = {}) {
    private val prefs = Prefs(activity)
    private val zone = ZoneId.systemDefault()

    fun show(r: SessionRecord) {
        val dialog = BottomSheetDialog(activity)
        val program = r.toProgram()
        val book = WhereLook.book(activity)
        val where = book.of(r)
        val way = book.way(r)
        dialog.setContentView(
            NestedScrollView(activity).apply { addView(activity.column(24) {
                text(r.title.ifBlank { context.getString(R.string.records_untitled) }, M.attr.textAppearanceHeadlineSmall)
                soft(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(r.startedAt).atZone(zone)))
                if (r.steps.isNotEmpty()) add(TimelineView(context).apply { setTimeline(shape(r)) }, top = 16, height = context.dp(72))
                val lines = listOfNotNull(
                    context.getString(R.string.records_active) to Durations.short(r.activeSeconds),
                    (context.getString(R.string.records_whole) to Durations.short(r.totalSeconds)).takeIf { r.totalSeconds > r.activeSeconds + 5 },
                    (context.getString(R.string.records_average_label) to String.format(Locale.getDefault(), "%.1f", r.averageLevel)).takeIf { !r.byHand },
                    (context.getString(R.string.records_peak) to prefs.modeNames.mode(r.peakLevel)).takeIf { !r.byHand },
                    (context.getString(R.string.records_ended) to r.end.label).takeIf { !r.byHand },
                    (context.getString(R.string.records_origin) to r.origin.label).takeIf { r.origin != Origin.OTHER },
                    (context.getString(R.string.records_devices) to r.devices.mapNotNull { UserStore.get(context).deviceName(it) }.joinToString(comma)).takeIf { r.devices.isNotEmpty() },
                    (context.getString(R.string.records_place) to r.place).takeIf { r.place.isNotBlank() },
                    (context.getString(R.string.records_kind) to (where.spot?.name?.let { "$it · " }.orEmpty() + where.kind?.label)).takeIf { where.kind?.label.let { it != null && it != r.place } },
                    (context.getString(R.string.records_setting) to where.setting.label).takeIf { where.setting != Setting.UNKNOWN },
                    way?.let { context.getString(R.string.records_way) to "${WhereLook.name(context, it)} · ${it.move.label}" },
                    (context.getString(R.string.records_walked) to Geo.metres(r.meters)).takeIf { r.meters >= 50 },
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
                if (r.located) {
                    button(context.getString(R.string.map_show), R.drawable.ic_place, Kind.TONAL, top = 18) {
                        dialog.dismiss()
                        MapActivity.open(activity, r.id)
                    }
                }
                button(context.getString(if (r.noted) R.string.log_edit else R.string.log_note_it), R.drawable.ic_edit, Kind.TONAL, top = 18) {
                    dialog.dismiss()
                    TrainingLog.edit(activity, r, onChanged)
                }
                if (program != null) {
                    buttons(
                        context.makeButton(context.getString(R.string.scene_save_program), kind = Kind.TONAL) {
                            ProgramStore(activity).save(null, program)
                            dialog.dismiss()
                            Snackbar.make(activity.findViewById(android.R.id.content), context.getString(R.string.scene_saved, program.name), Snackbar.LENGTH_SHORT).show()
                        },
                        context.makeButton(context.getString(R.string.records_again), R.drawable.ic_play) {
                            gate.run(needsBluetooth = true) { RemoteCommands.start(activity, program, Origin.PROGRAM) }
                            dialog.dismiss()
                        },
                        top = 20,
                    )
                }
                button(context.getString(R.string.delete), R.drawable.ic_delete, Kind.DELETE, top = 4) {
                    RecordStore.get(activity).delete(r.id)
                    dialog.dismiss()
                    onChanged()
                }
            }) },
        )
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }
}
