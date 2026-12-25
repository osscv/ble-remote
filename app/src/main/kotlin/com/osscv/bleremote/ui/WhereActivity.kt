package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.R as M
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.Lang
import com.osscv.bleremote.core.PlaceKind
import com.osscv.bleremote.core.PlaceStat
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Setting
import com.osscv.bleremote.core.SpotInfo
import com.osscv.bleremote.core.WhereBook
import com.osscv.bleremote.core.WhereStats
import com.osscv.bleremote.core.comma
import com.osscv.bleremote.core.stopMark
import com.osscv.bleremote.data.UserStore
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** Indoors or out, in what kinds of place, on which ways, and what that did: worked out by the phone, corrected by the person. */
class WhereActivity : ScreenActivity(R.string.where_title) {

    private var days = 0

    /** Asked once and left open; it comes back the next time. */
    private val later = mutableSetOf<SpotInfo>()

    override fun render() {
        content.removeAllViews()
        val book = WhereLook.book(this)
        val since = if (days == 0) 0L else LocalDate.now().minusDays(days - 1L).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val chosen = { r: SessionRecord -> r.startedAt >= since }
        content.choice(listOf(getString(R.string.map_all) to 0, getString(R.string.map_year) to 365, getString(R.string.map_month) to 30), days, top = 0) {
            days = it
            render()
        }
        val stats = book.stats(chosen)
        if (!stats.known) empty() else hero(stats)
        question(book)
        kinds(stats)
        standsOut(stats)
        spots(book.spots(chosen))
        ways(book, stats, chosen)
        val answers = UserStore.get(this).run { spotLabels.value.size + wayLabels.value.size }
        content.soft(if (answers > 0) "${resources.getQuantityString(R.plurals.where_learned, answers, answers)} ${getString(R.string.where_private)}" else getString(R.string.where_private), top = 16)
        WhereLook.find(this, book) { if (!isDestroyed) render() }
    }

    private fun empty() = content.card(top = 10, padding = 24) {
        text(getString(R.string.where_none), M.attr.textAppearanceTitleMedium)
        soft(getString(R.string.where_none_text))
        button(getString(R.string.map_title), R.drawable.ic_place, Kind.TONAL, top = 14) { MapActivity.open(context, null as String?) }
    }

    private fun hero(stats: WhereStats) {
        content.card(top = 10) {
            val (most, _) = stats.settings.filter { it.first != Setting.UNKNOWN }.maxBy { it.second }
            text(getString(R.string.where_mostly, most.label, (stats.share(most) * 100).roundToInt()), M.attr.textAppearanceHeadlineSmall)
            soft(getString(R.string.where_time))
            settings(stats, top = 14)
        }
        val whole = stats.parts.maxOf { it.second.sum() }
        if (whole <= 0) return
        content.header(getString(R.string.where_when))
        content.card(top = 2) {
            stats.parts.forEachIndexed { i, (part, minutes) ->
                val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                val bar = ShareBar(context, minutes.mapIndexed { n, m -> m to WhereLook.color(context, Setting.entries[n]) }, whole)
                val time = if (minutes.sum() > 0) minutesText(minutes.sum()) else "–"
                if (resources.configuration.fontScale > 1.2f) {
                    val named = context.column { text(getString(DAY_PARTS[part.ordinal])) }
                    line.addView(named, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    line.addView(context.column { text(time, M.attr.textAppearanceTitleSmall) })
                    add(line, top = if (i == 0) 0 else 12)
                    add(bar, top = 4, height = dp(14))
                    return@forEachIndexed
                }
                line.addView(context.column { text(getString(DAY_PARTS[part.ordinal])) }, LinearLayout.LayoutParams(dp(if (Lang.chinese) 60 else 92), LinearLayout.LayoutParams.WRAP_CONTENT))
                line.addView(bar, LinearLayout.LayoutParams(0, dp(14), 1f))
                line.addView(
                    context.column { text(time, M.attr.textAppearanceTitleSmall).gravity = Gravity.END },
                    LinearLayout.LayoutParams(dp(if (Lang.chinese) 116 else 84), LinearLayout.LayoutParams.WRAP_CONTENT),
                )
                add(line, top = if (i == 0) 0 else 12)
            }
        }
    }

    /** One at a time, and never a must. */
    private fun question(book: WhereBook) {
        val s = book.questions.firstOrNull { q -> later.none { it.center == q.center } } ?: return
        content.card(top = 12, fill = M.attr.colorPrimaryContainer) {
            val skip = context.iconButton(R.drawable.ic_close, getString(R.string.where_later)) {
                later += s
                render()
            }
            val part = PlaceStat(s.kind ?: PlaceKind.OTHER, s.records, ZoneId.systemDefault()).part
            val used = listOfNotNull(resources.getQuantityString(R.plurals.records_count, s.records.size, s.records.size), part?.label).joinToString(comma)
            row(
                WhereLook.icon(s.kind), s.kind?.let { getString(R.string.where_is_it, WhereLook.name(context, s), it.label).takeIf { _ -> s.name != null } ?: getString(R.string.where_is_kind, it.label) } ?: getString(R.string.where_what),
                used + stopMark + WhereLook.reasonFirst(context, s) + stopMark.trim(), skip,
            ).onTint()
            fun said(kind: PlaceKind) {
                WhereSheets.answer(context, s, kind)
                Toast.makeText(context, R.string.where_thanks, Toast.LENGTH_SHORT).show()
                render()
            }
            val likely = (listOfNotNull(s.kind) + s.options).distinct().take(4)
            suggestions(likely.map { it.label to { said(it) } } + (getString(R.string.where_other) to { WhereSheets.spot(this@WhereActivity, s) { render() } }) + (getString(R.string.map_title) to { MapActivity.open(context, s.center) }), top = 8) { it() }
        }
    }

    private fun kinds(stats: WhereStats) {
        if (stats.kinds.isEmpty()) return
        content.header(getString(R.string.where_kinds))
        content.card(top = 2) {
            val most = stats.kinds.maxOf { it.minutes }.coerceAtLeast(0.1f)
            stats.kinds.forEachIndexed { i, k -> kind(k, most, if (i == 0) 0 else 6) }
        }
    }

    private fun LinearLayout.kind(k: PlaceStat, most: Float, top: Int) {
        val details = listOfNotNull(
            resources.getQuantityString(R.plurals.records_count, k.sessions, k.sessions), k.part?.label, k.feeling?.let(WhereLook::face),
        ).joinToString(" · ")
        val value = context.column { text(minutesText(k.minutes), M.attr.textAppearanceTitleSmall) }
        row(WhereLook.icon(k.kind), k.kind.label, details, value, top) { WhereSheets.sessions(context, k.records, k.kind.label) }
        add(ProgressLine(context).apply { fraction = k.minutes / most }, top = 2, height = dp(6))
        listOfNotNull(k.title?.let { getString(R.string.where_plays, it) }, k.level?.let { getString(R.string.where_level, String.format(Locale.getDefault(), "%.1f", it)) }).takeIf { it.isNotEmpty() }
            ?.let { soft(it.joinToString(" · "), top = 6, lines = 1) }
    }

    private fun standsOut(stats: WhereStats) {
        val rows = listOfNotNull(
            stats.feltBest?.let { Triple(WhereLook.icon(it.kind), it.kind.label, getString(R.string.where_felt_best, WhereLook.face(it.feeling!!))) },
            stats.strongest?.let { Triple(R.drawable.ic_trending_up, it.kind.label, getString(R.string.where_strongest, String.format(Locale.getDefault(), "%.1f", it.level))) },
            stats.gentlest?.let { Triple(R.drawable.ic_trending_down, it.kind.label, getString(R.string.where_gentlest, String.format(Locale.getDefault(), "%.1f", it.level))) },
            if (stats.inside != null && stats.outside != null) Triple(R.drawable.ic_star, getString(if (stats.inside!! >= stats.outside!!) R.string.where_better_in else R.string.where_better_out), getString(R.string.where_in_and_out, WhereLook.face(stats.inside!!), WhereLook.face(stats.outside!!))) else null,
        )
        if (rows.isEmpty()) return
        content.header(getString(R.string.where_stands_out))
        content.card(top = 2) { for ((icon, title, text) in rows) row(icon, title, text) }
    }

    private fun spots(spots: List<SpotInfo>) {
        if (spots.isEmpty()) return
        content.header(getString(R.string.map_spots), getString(R.string.map_title), R.drawable.ic_place) { MapActivity.open(this, null as String?) }
        content.card(top = 2) {
            for (s in spots.take(MOST)) {
                val used = resources.getQuantityString(R.plurals.records_count, s.records.size, s.records.size)
                row(WhereLook.icon(s.kind), WhereLook.name(context, s), "$used · ${WhereLook.reason(context, s)}") {
                    if (WhereSheets.isSaid(s) && s.label == null) WhereSheets.sessions(context, s.records, WhereLook.name(context, s)) else WhereSheets.spot(this@WhereActivity, s) { render() }
                }
            }
        }
    }

    private fun ways(book: WhereBook, stats: WhereStats, chosen: (SessionRecord) -> Boolean) {
        val ways = book.ways(chosen)
        if (ways.isEmpty()) return
        content.header(getString(R.string.way_title))
        content.card(top = 2) {
            for (w in ways.take(MOST)) row(WhereLook.icon(w.move), WhereLook.name(context, w), WhereLook.times(context, w)) { WhereSheets.way(this@WhereActivity, w) { render() } }
        }
        if (stats.moves.size > 1) content.card(top = 10) {
            stats.moves.forEachIndexed { i, m -> barRow(m.move.label, "${Geo.metres(m.metres)} · ${WhereLook.speed(m.speed)}", m.metres / stats.moves.maxOf { it.metres }.toFloat(), top = if (i == 0) 0 else 2) }
        }
    }

    companion object {
        private const val MOST = 8
        private val DAY_PARTS = listOf(R.string.part_night, R.string.part_morning, R.string.part_afternoon, R.string.part_evening)

        fun open(context: Context) = context.startActivity(Intent(context, WhereActivity::class.java))
    }
}
