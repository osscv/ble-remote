package com.osscv.bleremote.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.Guess
import com.osscv.bleremote.core.Move
import com.osscv.bleremote.core.PlaceKind
import com.osscv.bleremote.core.PlaceStat
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Setting
import com.osscv.bleremote.core.SpotInfo
import com.osscv.bleremote.core.Way
import com.osscv.bleremote.core.WhereBook
import com.osscv.bleremote.core.WhereStats
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.sense.PlaceFinder
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import com.google.android.material.R as M

/** Names, pictures and colours for places and ways, the same on every screen. */
object WhereLook {

    /** Always made from all sessions: what a place is does not depend on the days that are shown. */
    fun book(context: Context, records: List<SessionRecord> = RecordStore.get(context).value): WhereBook {
        val user = UserStore.get(context)
        return WhereBook(records, user.places.value, user.spotLabels.value, user.wayLabels.value, PlaceFinder.get(context)::known)
    }

    /** Looks up on the map what is not known yet, and says when there is something new. */
    fun find(context: Context, book: WhereBook, then: () -> Unit) =
        PlaceFinder.get(context).lookAll(book.spots.filter { it.guess?.why != Guess.Why.SAID }.map { it.center }, then)

    @DrawableRes
    fun icon(kind: PlaceKind?): Int = when (kind) {
        PlaceKind.HOME -> R.drawable.ic_home
        PlaceKind.FRIENDS -> R.drawable.ic_group
        PlaceKind.WORK -> R.drawable.ic_work
        PlaceKind.HOTEL -> R.drawable.ic_bed
        PlaceKind.MALL -> R.drawable.ic_mall
        PlaceKind.SHOP -> R.drawable.ic_shop
        PlaceKind.RESTAURANT -> R.drawable.ic_food
        PlaceKind.CAFE -> R.drawable.ic_cafe
        PlaceKind.BAR -> R.drawable.ic_bar
        PlaceKind.CULTURE -> R.drawable.ic_movie
        PlaceKind.SPORT -> R.drawable.ic_sport
        PlaceKind.SCHOOL -> R.drawable.ic_school
        PlaceKind.HEALTH -> R.drawable.ic_health
        PlaceKind.STATION -> R.drawable.ic_train
        PlaceKind.PARK -> R.drawable.ic_park
        PlaceKind.NATURE -> R.drawable.ic_nature
        PlaceKind.OTHER, null -> R.drawable.ic_place
    }

    @DrawableRes
    fun icon(move: Move): Int = when (move) {
        Move.WALK -> R.drawable.ic_walk
        Move.RUN -> R.drawable.ic_run
        Move.RIDE -> R.drawable.ic_bike
        Move.DRIVE -> R.drawable.ic_car
    }

    fun color(context: Context, setting: Setting): Int = when (setting) {
        Setting.INDOORS -> context.getColor(R.color.where_in)
        Setting.OUTDOORS -> context.getColor(R.color.where_out)
        Setting.MOVING -> context.getColor(R.color.where_way)
        Setting.UNKNOWN -> context.getColor(R.color.m_outline)
    }

    /** Its own name, else what it is, else where it is. */
    fun name(context: Context, s: SpotInfo): String =
        s.name ?: s.kind?.label ?: context.getString(R.string.map_spot_at, String.format(Locale.ROOT, "%.3f, %.3f", s.center.lat, s.center.lon))

    /** How the app knows, and what it is unless [name] already says that. */
    fun reason(context: Context, s: SpotInfo, full: Boolean = s.name != null): String {
        val g = s.guess ?: return context.getString(R.string.where_unknown)
        val kind = g.kind.label
        val (long, short) = when (g.why) {
            Guess.Why.SAID -> return if (full) kind else context.getString(R.string.where_said)
            Guess.Why.MAP -> R.string.where_by_map to R.string.where_by_map_short
            Guess.Why.TIMES -> R.string.where_by_times to R.string.where_by_times_short
            Guess.Why.LEARNED -> R.string.where_by_answers to R.string.where_by_answers_short
        }
        return if (full) context.getString(long, kind) else context.getString(short)
    }

    /** The same at the start of a line. */
    fun reasonFirst(context: Context, s: SpotInfo, full: Boolean = s.name != null) = reason(context, s, full).replaceFirstChar { it.uppercase() }

    fun name(context: Context, w: Way): String {
        w.label?.name?.takeIf { it.isNotBlank() }?.let { return it }
        val from = w.from?.let { name(context, it) }
        val to = w.to?.let { name(context, it) }
        return when {
            w.round || from != null && from == to -> from?.let { context.getString(R.string.way_round_from, it) } ?: byTime(context, w) ?: context.getString(R.string.way_round)
            from != null && to != null -> context.getString(R.string.way_from_to, from, to)
            from != null -> context.getString(R.string.way_from, from)
            to != null -> context.getString(R.string.way_to, to)
            else -> byTime(context, w) ?: context.getString(R.string.way_plain, Geo.metres(w.metres))
        }
    }

    /** "Walk in the afternoon", when it mostly was. */
    private fun byTime(context: Context, w: Way) = PlaceStat(PlaceKind.OTHER, w.records, ZoneId.systemDefault()).part?.let { context.getString(R.string.way_by_time, w.move.label, it.label) }

    fun times(context: Context, w: Way) = listOf(
        context.resources.getQuantityString(R.plurals.times, w.times, w.times), Geo.metres(w.metres), speed(w.speed),
    ).joinToString(" · ")

    fun speed(kmh: Float) = String.format(Locale.getDefault(), if (kmh < 10) "%.1f km/h" else "%.0f km/h", kmh)
    fun face(feeling: Float) = "${TrainingLog.face(feeling.roundToInt())} ${String.format(Locale.getDefault(), "%.1f", feeling)}"
}

/** Indoors, outdoors and on the way as one bar, with names and times below. */
fun LinearLayout.settings(stats: WhereStats, top: Int = 0) {
    val known = stats.settings.filter { it.first != Setting.UNKNOWN }
    add(ShareBar(context, known.map { (s, m) -> m to WhereLook.color(context, s) }), top = top, height = context.dp(14))
    for ((i, part) in stats.settings.withIndex()) {
        val (setting, minutes) = part
        val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(dot(setting), LinearLayout.LayoutParams(context.dp(10), context.dp(10)))
        line.addView(context.column { text(setting.label) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(10) })
        val value = if (setting == Setting.UNKNOWN) minutesText(minutes) else "${(stats.share(setting) * 100).roundToInt()} % · ${minutesText(minutes)}"
        line.addView(context.column { text(value, M.attr.textAppearanceTitleSmall) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        add(line, top = if (i == 0) 14 else 8)
    }
}

private fun View.dot(setting: Setting) = View(context).apply {
    background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(WhereLook.color(context, setting))
    }
    backgroundTintList = null as ColorStateList?
}
