package com.osscv.bleremote.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.Report
import com.osscv.bleremote.core.ReportCard
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Span
import com.osscv.bleremote.core.colon
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A week, a month, a year or everything, in numbers. Every number opens the sessions behind it. */
class ReportActivity : ScreenActivity(R.string.report_title) {

    private val zone = ZoneId.systemDefault()
    private var span = Span.MONTH
    private var day = LocalDate.now()

    override fun render() {
        content.removeAllViews()
        val all = RecordStore.get(this).value
        content.choice(Span.entries.map { it.label to it }, span, top = 0) {
            span = it
            day = LocalDate.now()
            render()
        }
        if (span != Span.ALL) period(all.minOfOrNull { it.startedAt })
        val r = Report.of(all, span, day, zone)
        if (r.sessions == 0) {
            content.card(top = 10, padding = 24) {
                text(getString(R.string.report_none), M.attr.textAppearanceTitleMedium)
                soft(getString(R.string.report_none_text))
            }
            return
        }
        hero(r)
        content.statLine(
            Triple(r.sessions.toString(), R.string.report_sessions, R.drawable.ic_list to Hue.LILAC),
            Triple(resources.getQuantityString(R.plurals.days, r.activeDays, r.activeDays), R.string.report_active, R.drawable.ic_calendar to Hue.MINT),
            Triple(resources.getQuantityString(R.plurals.days, r.bestStreak, r.bestStreak), R.string.records_streak, R.drawable.ic_bolt to Hue.ROSE),
        )
        content.statLine(
            Triple(minutesText(r.longest), R.string.records_longest, R.drawable.ic_trophy to Hue.AMBER),
            Triple(r.averageLevel?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "–", R.string.report_level, R.drawable.ic_trending_up to Hue.BLUE),
            if (r.meters >= 100) Triple(Geo.metres(r.meters), R.string.records_walked, R.drawable.ic_walk to Hue.SAND)
            else Triple(if (r.peak > 0) r.peak.toString() else "–", R.string.records_peak, R.drawable.ic_bolt to Hue.SAND),
        )
        reportCard(r)
        heat(r)
        where(all)
        levels(r)
        feelings(r)
        shares(R.string.report_origins, r.origins.map { (o, n) -> Triple(o.label, n.toFloat(), filter().copy(origin = o)) }) { count(it.roundToInt()) }
        shares(R.string.report_devices, r.devices.map { (id, m) -> Triple(UserStore.get(this).deviceName(id) ?: getString(R.string.device_removed), m, filter().copy(device = id)) }, ::minutesText)
        shares(R.string.report_places, r.places.map { (name, m) -> Triple(name, m, filter().copy(place = name)) }, ::minutesText)
        shares(R.string.report_labels, r.labels.map { (name, n) -> Triple(name, n.toFloat(), filter().copy(label = name)) }) { count(it.roundToInt()) }
        facts(r)
        content.button(getString(R.string.report_export), R.drawable.ic_share, Kind.TONAL, top = 18) { ShareSheet.exportRecords(this, filter().find(all, zone)) }
    }

    private fun filter(): RecordFilter = if (span == Span.ALL) RecordFilter() else span.around(day).let { (a, b) -> RecordFilter(from = a, to = b) }

    private fun find(filter: RecordFilter) = FindActivity.open(this, filter)

    private fun count(n: Int) = resources.getQuantityString(R.plurals.records_count, n, n)

    private fun period(firstMs: Long?) {
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun arrow(back: Boolean): MaterialButton = iconButton(R.drawable.ic_chevron_right, getString(if (back) R.string.report_before else R.string.report_after)) {
            day = span.move(day, if (back) -1 else 1)
            render()
        }.apply { if (back) scaleX = -1f }
        val first = firstMs?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: LocalDate.now()
        line.addView(arrow(true).apply { allow(first < span.around(day).first) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        line.addView(column { text(span.title(day), M.attr.textAppearanceTitleMedium).gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(arrow(false).apply { allow(span.around(day).second < LocalDate.now()) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.add(line, top = 4)
    }

    private fun View.allow(on: Boolean) {
        isEnabled = on
        alpha = if (on) 1f else 0.3f
    }

    private fun hero(r: Report) {
        content.card(top = 8) {
            text(minutesText(r.minutes), M.attr.textAppearanceDisplaySmall)
            soft(
                r.change?.let { c -> getString(if (c >= 0) R.string.report_more else R.string.report_less, (kotlin.math.abs(c) * 100).roundToInt(), span.label.lowercase()) }
                    ?: getString(R.string.report_active_time),
            )
            val names = when (r.span) {
                Span.WEEK, Span.ALL -> r.bars.map { it.label }
                Span.MONTH -> r.bars.mapIndexed { i, b -> if (i % 7 == 0) b.label else "" }
                // J F M…; in Chinese "10月" has to stay different from "1月".
                Span.YEAR -> r.bars.map { if (Lang.chinese) it.label.trimEnd('月') else it.label.take(1) }
            }
            lateinit var line: android.widget.TextView
            lateinit var open: MaterialButton
            var picked = -1
            val chart = DayBars(
                context, r.bars.map { it.value }, names, r.bars.mapIndexed { i, b -> barName(r, i) + colon + minutesText(b.value) }, ::minutesText,
                onIndex = {
                    picked = it
                    open.isEnabled = r.bars[it].value > 0
                },
            ) { line.text = it }
            add(chart, top = 14, height = dp(160))
            line = soft(getString(R.string.report_touch), top = 6)
            open = button(getString(R.string.report_open), kind = Kind.TEXT, top = 0) { if (picked >= 0) find(barFilter(r, picked)) }
            open.isEnabled = false
        }
    }

    private fun barMonth(r: Report, i: Int): YearMonth? = when {
        r.span == Span.YEAR -> YearMonth.of(day.year, i + 1)
        r.span == Span.ALL && r.bars[i].label.toIntOrNull() == null -> {
            val first = RecordStore.get(this).value.minOf { it.startedAt }
            YearMonth.from(java.time.Instant.ofEpochMilli(first).atZone(zone)).plusMonths(i.toLong())
        }
        else -> null
    }

    private fun barName(r: Report, i: Int): String = barMonth(r, i)?.let { DateTimeFormatter.ofPattern(tr("LLLL yyyy")).format(it) }
        ?: if (r.span == Span.ALL) r.bars[i].label else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(span.around(day).first.plusDays(i.toLong()))

    private fun barFilter(r: Report, i: Int): RecordFilter {
        barMonth(r, i)?.let { return RecordFilter(from = it.atDay(1), to = it.atEndOfMonth()) }
        if (r.span == Span.ALL) return r.bars[i].label.toInt().let { y -> RecordFilter(from = LocalDate.of(y, 1, 1), to = LocalDate.of(y, 12, 31)) }
        return span.around(day).first.plusDays(i.toLong()).let { RecordFilter(from = it, to = it) }
    }

    private fun reportCard(r: Report) {
        val who = UserStore.get(this).persona
        val card = ReportCard.of(r, who, LocalDate.now()) ?: return
        content.header(getString(R.string.card_title))
        val page = cardView(r, card, who.name)
        content.card(top = 2, padding = 0) { add(page) }
        content.button(getString(R.string.card_share), R.drawable.ic_share, Kind.TONAL, top = 10) {
            // Drawn anew at a fixed width, so the picture looks the same from every phone.
            ShareSheet.sharePicture(this, picture(cardView(r, card, who.name)), "report-card.png")
        }
    }

    private fun cardView(r: Report, card: ReportCard, who: String): LinearLayout = column {
        val top = context.column(20) {
            text(getString(R.string.card_heading, span.title(day)), M.attr.textAppearanceLabelLarge, R.attr.onStageSoft)
            text(card.title, M.attr.textAppearanceHeadlineMedium, R.attr.onStage, top = 2)
            text("${count(r.sessions)} · ${minutesText(r.minutes)}", tint = R.attr.onStageSoft, top = 2)
        }
        top.background = StageDrawable.of(context, corner = 24, reach = 200)
        add(top)
        add(
            context.column(20) {
                for (g in card.grades) {
                    val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    line.addView(
                        context.column {
                            text(g.subject, M.attr.textAppearanceTitleSmall)
                            soft(g.remark, top = 0)
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    line.addView(context.column { text(g.mark, M.attr.textAppearanceHeadlineSmall, androidx.appcompat.R.attr.colorPrimary) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(12) })
                    add(line, top = if (g === card.grades.first()) 0 else 12)
                }
                divider()
                text("“${card.remark}”", M.attr.textAppearanceBodyLarge, top = 8)
                soft("— $who")
                if (card.badges.isNotEmpty()) text(card.badges.joinToString("  ·  "), M.attr.textAppearanceLabelLarge, androidx.appcompat.R.attr.colorPrimary, top = 12)
            },
        )
    }

    private fun picture(view: View): Bitmap {
        view.setBackgroundColor(view.color(M.attr.colorSurfaceContainerLowest))
        val width = dp(380)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    private fun heat(r: Report) {
        content.header(getString(R.string.report_when))
        content.card(top = 2) {
            lateinit var line: android.widget.TextView
            lateinit var open: MaterialButton
            var filter: RecordFilter? = null
            add(
                HeatView(context, r.heat) { d, block, n ->
                    line.text = getString(R.string.report_cell, d.getDisplayName(TextStyle.FULL, Locale.getDefault()), RecordFilter.blockLabel(block), count(n))
                    filter = filter().copy(weekday = d, block = block)
                    open.isEnabled = n > 0
                },
                height = dp(220),
            )
            line = soft(getString(R.string.report_touch_cell), top = 8)
            open = button(getString(R.string.report_open), kind = Kind.TEXT, top = 0) { filter?.let(::find) }
            open.isEnabled = false
        }
    }

    /** Indoors or out and in what kinds of place, as far as that is known. */
    private fun where(all: List<SessionRecord>) {
        val mine = filter().find(all, zone).map { it.id }.toSet()
        val stats = WhereLook.book(this, all).stats { it.id in mine }
        if (!stats.known) return
        content.header(getString(R.string.report_where), getString(R.string.where_title), R.drawable.ic_place) { WhereActivity.open(this) }
        content.card(top = 2) {
            settings(stats)
            if (stats.kinds.isEmpty()) return@card
            divider()
            for (k in stats.kinds.take(3)) row(WhereLook.icon(k.kind), k.kind.label, listOfNotNull(minutesText(k.minutes), k.part?.label, k.feeling?.let(WhereLook::face)).joinToString(" · ")) { WhereSheets.sessions(context, k.records, k.kind.label) }
        }
    }

    private fun levels(r: Report) {
        val most = r.levels.max()
        if (most <= 0) return
        content.header(getString(R.string.report_levels))
        content.card(top = 2) {
            r.levels.forEachIndexed { i, m ->
                if (m > 0) barRow(prefs.modeNames.mode(i + 1), minutesText(m), m / most, top = if (i == 0) 0 else 2) { find(filter().copy(level = i + 1)) }
            }
        }
    }

    private fun feelings(r: Report) {
        val average = r.averageFeeling ?: return
        content.header(getString(R.string.report_felt))
        content.card(top = 2) {
            val line = LinearLayout(context)
            r.feelings.forEachIndexed { i, n ->
                val cell = context.column {
                    gravity = Gravity.CENTER
                    text(TrainingLog.face(i + 1), M.attr.textAppearanceHeadlineSmall).gravity = Gravity.CENTER
                    text(n.toString(), M.attr.textAppearanceTitleSmall, top = 2).gravity = Gravity.CENTER
                    minimumHeight = context.dp(64)
                    alpha = if (n == 0) 0.4f else 1f
                }
                cell.isFocusable = n > 0
                cell.contentDescription = getString(R.string.report_feeling, i + 1, n)
                if (n > 0) cell.setOnClickListener { find(filter().copy(feeling = i + 1)) }
                line.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            add(line)
            soft(getString(R.string.report_felt_average, String.format(Locale.getDefault(), "%.1f", average)), top = 6)
        }
    }

    private fun shares(title: Int, items: List<Triple<String, Float, RecordFilter>>, format: (Float) -> String) {
        val most = items.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: return
        content.header(getString(title))
        content.card(top = 2) { items.take(8).forEachIndexed { i, (name, value, filter) -> barRow(name, format(value), value / most, top = if (i == 0) 0 else 2) { find(filter) } } }
    }

    private fun facts(r: Report) {
        content.header(getString(R.string.report_facts))
        content.card(top = 2) {
            r.favourite?.let { row(R.drawable.ic_star, it, getString(R.string.report_favourite)) { find(filter().copy(text = it)) } }
            r.feltBest?.let { row(R.drawable.ic_trophy, it, getString(R.string.report_best)) { find(filter().copy(text = it)) } }
            r.fullestDay?.let { (d, m) -> row(R.drawable.ic_calendar, DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(d), getString(R.string.report_fullest, minutesText(m))) { find(RecordFilter(from = d, to = d)) } }
            if (r.tasksGiven > 0) row(R.drawable.ic_check, "${r.tasksDone} / ${r.tasksGiven}", getString(R.string.records_tasks))
            row(R.drawable.ic_timer, "${r.finishedOwnWay} / ${r.sessions}", getString(R.string.report_finished))
            row(R.drawable.ic_library, resources.getQuantityString(R.plurals.report_titles, r.titles, r.titles), getString(R.string.report_variety))
        }
    }
}
