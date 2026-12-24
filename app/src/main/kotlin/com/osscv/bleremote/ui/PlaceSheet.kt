package com.osscv.bleremote.ui

import android.content.Context
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.ui.PersonaSheet.field
import com.osscv.bleremote.ui.PersonaSheet.show
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.UUID
import com.google.android.material.R as M

/** Where the person is, and what that means for everything the app plays. */
object PlaceSheet {

    fun describe(context: Context, p: PlaceMode): String {
        val parts = listOfNotNull(
            p.maxLevel.takeIf { it < Command.MODE_COUNT }?.let { context.getString(R.string.place_max, Prefs(context).modeNames.mode(it)) },
            p.stopAfterMinutes.takeIf { it > 0 }?.let { context.getString(R.string.place_stops, Durations.short(it * 60)) },
            if (p.quiet) context.getString(R.string.place_quiet) else null,
        )
        return parts.joinToString(" · ").ifEmpty { context.getString(R.string.place_free) }
    }

    fun pick(activity: BaseActivity, onChanged: () -> Unit) {
        val store = UserStore.get(activity)
        val prefs = Prefs(activity)
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(R.string.place_title), M.attr.textAppearanceHeadlineSmall)
            soft(context.getString(R.string.place_text))
            for (place in store.places.value) {
                val edit = context.iconButton(R.drawable.ic_edit, context.getString(R.string.persona_edit, place.name)) {
                    dialog.dismiss()
                    edit(activity, place, onChanged)
                }
                row(if (place.id == prefs.placeId) R.drawable.ic_check else R.drawable.ic_home, place.name, describe(context, place), edit, top = 6) {
                    prefs.placeId = place.id
                    dialog.dismiss()
                    onChanged()
                }
            }
            button(context.getString(R.string.place_new), R.drawable.ic_add, Kind.TONAL, top = 14) {
                dialog.dismiss()
                edit(activity, null, onChanged)
            }
        }
    }

    private fun edit(activity: BaseActivity, place: PlaceMode?, onChanged: () -> Unit) {
        val store = UserStore.get(activity)
        var draft = place ?: PlaceMode(UUID.randomUUID().toString(), "", maxLevel = 5)
        val dialog = BottomSheetDialog(activity)
        dialog.show(activity) {
            text(context.getString(if (place == null) R.string.place_new else R.string.place_change), M.attr.textAppearanceHeadlineSmall)
            val name = field(context.getString(R.string.place_name), draft.name, PlaceMode.MAX_NAME)
            text(context.getString(R.string.place_highest), M.attr.textAppearanceTitleMedium, top = 14)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, draft.maxLevel.toFloat(), context.getString(R.string.place_highest)) { draft = draft.copy(maxLevel = it.toInt()) }
            text(context.getString(R.string.place_stop_after), M.attr.textAppearanceTitleMedium, top = 10)
            choice(
                listOf(context.getString(R.string.place_as_set) to 0) + listOf(10, 20, 30, 60).map { context.getString(R.string.n_min, it) to it },
                draft.stopAfterMinutes,
            ) { draft = draft.copy(stopAfterMinutes = it) }
            switchRow(R.drawable.ic_volume, context.getString(R.string.place_quiet_title), context.getString(R.string.place_quiet_text), draft.quiet, top = 8) { draft = draft.copy(quiet = it) }
            button(context.getString(R.string.save), R.drawable.ic_check, top = 14) {
                val done = draft.copy(name = name.text.toString()).tidy()
                store.savePlace(done)
                Prefs(activity).placeId = done.id
                dialog.dismiss()
                onChanged()
            }
            if (place != null && !place.builtIn) {
                button(context.getString(R.string.delete), R.drawable.ic_delete, Kind.TEXT, top = 4) {
                    store.deletePlace(place.id)
                    dialog.dismiss()
                    onChanged()
                }
            }
        }
    }
}
