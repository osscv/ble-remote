package com.osscv.bleremote.ui

import android.content.Context
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.Guess
import com.osscv.bleremote.core.Move
import com.osscv.bleremote.core.PlaceKind
import com.osscv.bleremote.core.PlaceKinds
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.SpotInfo
import com.osscv.bleremote.core.SpotLabel
import com.osscv.bleremote.core.Way
import com.osscv.bleremote.core.WayLabel
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.sense.PlaceFinder
import java.util.UUID
import com.google.android.material.R as M

/** Saying what a spot or a way is. Every answer also teaches the app for other spots. */
object WhereSheets {

    /** Keeps the answer, together with what the map had said, so that the app learns how far to trust it. */
    fun answer(context: Context, s: SpotInfo, kind: PlaceKind, name: String = s.name.orEmpty(), inside: Boolean? = s.label?.inside) {
        val said = s.records.mapNotNull { PlaceKind.of(it.kind) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: PlaceFinder.get(context).known(s.center)?.best
        UserStore.get(context).saveLabel(
            SpotLabel(s.label?.id ?: UUID.randomUUID().toString(), s.center, kind.key, name.trim(), inside, guess = s.label?.guess?.ifBlank { null } ?: said?.key.orEmpty()),
        )
    }

    fun spot(activity: BaseActivity, s: SpotInfo, onChanged: () -> Unit) {
        var kind = s.kind
        var inside = s.label?.inside
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(s.name ?: context.getString(R.string.where_what), M.attr.textAppearanceHeadlineSmall)
            soft(WhereLook.reasonFirst(context, s, full = true))
            val kinds = (s.options + PlaceKind.entries).distinct()
            choice(kinds.map { it.label to it }, kind ?: PlaceKind.OTHER, top = 14) { kind = it }
            val name = field(context.getString(R.string.where_name), s.name.orEmpty(), PlaceKinds.MAX_NAME)
            text(context.getString(R.string.where_inside), M.attr.textAppearanceTitleMedium, top = 16)
            choice(listOf(context.getString(R.string.where_usual) to null, context.getString(R.string.where_in) to true, context.getString(R.string.where_out) to false), inside) { inside = it }
            button(context.getString(R.string.save), R.drawable.ic_check, top = 14) {
                answer(context, s, kind ?: PlaceKind.OTHER, name.text.toString(), inside)
                dialog.dismiss()
                onChanged()
            }
            buttons(
                context.makeButton(context.getString(R.string.map_sessions), R.drawable.ic_list, Kind.TONAL) { sessions(context, s.records, WhereLook.name(context, s)) },
                context.makeButton(context.getString(R.string.map_title), R.drawable.ic_place, Kind.TONAL) { MapActivity.open(context, s.center) },
                top = 10,
            )
            s.label?.let { label ->
                button(context.getString(R.string.where_forget), R.drawable.ic_delete, Kind.DELETE, top = 4) {
                    UserStore.get(context).deleteLabel(label.id)
                    dialog.dismiss()
                    onChanged()
                }
            }
        }
    }

    fun way(activity: BaseActivity, w: Way, onChanged: () -> Unit) {
        var move = w.move
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(WhereLook.name(context, w), M.attr.textAppearanceHeadlineSmall)
            soft(WhereLook.times(context, w))
            val name = field(context.getString(R.string.way_name), w.label?.name.orEmpty(), PlaceKinds.MAX_NAME, top = 14)
            text(context.getString(R.string.way_how), M.attr.textAppearanceTitleMedium, top = 16)
            choice(Move.entries.map { it.label to it }, move) { move = it }
            soft(context.getString(R.string.way_learns), top = 4)
            button(context.getString(R.string.save), R.drawable.ic_check, top = 14) {
                val said = if (move != w.move) move.name else w.label?.move.orEmpty()
                UserStore.get(context).saveLabel(WayLabel(w.label?.id ?: UUID.randomUUID().toString(), Geo.encode(w.track), name.text.toString().trim(), said, w.speed))
                dialog.dismiss()
                onChanged()
            }
            buttons(
                context.makeButton(context.getString(R.string.map_sessions), R.drawable.ic_list, Kind.TONAL) { sessions(context, w.records, WhereLook.name(context, w)) },
                context.makeButton(context.getString(R.string.map_title), R.drawable.ic_place, Kind.TONAL) { MapActivity.open(context, w.records.maxBy { it.startedAt }.id) },
                top = 10,
            )
            w.label?.let { label ->
                button(context.getString(R.string.where_forget), R.drawable.ic_delete, Kind.DELETE, top = 4) {
                    UserStore.get(context).deleteLabel(label.id)
                    dialog.dismiss()
                    onChanged()
                }
            }
        }
    }

    fun sessions(context: Context, records: List<SessionRecord>, title: String) =
        FindActivity.open(context, RecordFilter(ids = records.sortedByDescending { it.startedAt }.take(MOST).map { it.id }.toSet(), idsLabel = title))

    /** A question without a form: tap what it is. */
    fun isSaid(s: SpotInfo) = s.guess?.why == Guess.Why.SAID

    /** What fits from one screen to the next. */
    private const val MOST = 1_500
}
