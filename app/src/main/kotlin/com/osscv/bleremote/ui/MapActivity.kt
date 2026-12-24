package com.osscv.bleremote.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Spot
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import com.osscv.bleremote.sense.LocationUse
import com.osscv.bleremote.sense.Whereabouts
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import com.google.android.material.R as M

/** Where it was used, the ways walked, and where home, work and other places are. */
class MapActivity : ScreenActivity(R.string.map_title) {

    private val store by lazy { UserStore.get(this) }
    private var days = 0
    private var picked: Spot? = null
    private var afterPermission: (() -> Unit)? = null

    private val permission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val then = afterPermission
        afterPermission = null
        if (Whereabouts.allowed(this)) then?.invoke() else Toast.makeText(this, R.string.map_denied, Toast.LENGTH_LONG).show()
        render()
    }

    private fun withLocation(then: () -> Unit) {
        if (Whereabouts.allowed(this)) return then()
        afterPermission = then
        permission.launch(Whereabouts.permissions)
    }

    override fun render() {
        content.removeAllViews()
        val all = RecordStore.get(this).value
        val one = intent?.getStringExtra(EXTRA_RECORD)?.let { id -> all.firstOrNull { it.id == id } }
        if (one != null) return single(one)
        val since = if (days == 0) 0L else LocalDate.now().minusDays(days - 1L).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val located = all.filter { it.located && it.startedAt >= since }
        if (all.any { it.located }) {
            content.choice(listOf(getString(R.string.map_all) to 0, getString(R.string.map_year) to 365, getString(R.string.map_month) to 30), days, top = 0) {
                days = it
                picked = null
                render()
            }
        }
        if (located.isNotEmpty()) map(located) else if (prefs.locationUse != LocationUse.OFF) {
            content.card(top = 4, padding = 20) {
                text(getString(R.string.map_empty), M.attr.textAppearanceTitleMedium)
                soft(getString(R.string.map_empty_text))
            }
        }
        remembering()
        places()
        if (all.any { it.located }) {
            content.button(getString(R.string.map_forget), R.drawable.ic_delete, Kind.TEXT, top = 14) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.map_forget)
                    .setMessage(R.string.map_forget_text)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        // Only what the sessions know; the person's own places stay.
                        val kept = store.places.value
                        store.clear(setOf(DataKind.LOCATIONS), null, null)
                        store.places.value = kept
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        content.soft(getString(R.string.map_privacy), top = 12)
    }

    private fun canvas(map: MapView, height: Int) {
        content.card(top = 8, padding = 0) {
            val box = FrameLayout(context)
            box.addView(map, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, context.dp(height)))
            val zoom = LinearLayout(context)
            zoom.addView(context.iconButton(R.drawable.ic_add, getString(R.string.map_closer)) { map.zoomBy(2f) }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            zoom.addView(context.iconButton(R.drawable.ic_remove, getString(R.string.map_farther)) { map.zoomBy(0.5f) }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            box.addView(zoom, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, context.dp(6), context.dp(6), 0) })
            add(box)
        }
    }

    private fun map(records: List<SessionRecord>) {
        val spots = Spot.of(records, store.places.value)
        lateinit var details: LinearLayout
        fun show(s: Spot?) {
            picked = s
            details.removeAllViews()
            if (s == null) details.soft(getString(R.string.map_touch), top = 10) else details.spot(s)
        }
        canvas(MapView(this, spots, records.map { Geo.decode(it.track) }.filter { it.size > 1 }, ::show), 320)
        details = column()
        content.add(details)
        show(null)
        val walks = records.filter { it.meters >= 100 }
        if (walks.isNotEmpty()) content.statLine(
            Triple(Geo.metres(walks.sumOf { it.meters }), R.string.map_walked, R.drawable.ic_walk to Hue.MINT),
            Triple(Geo.metres(walks.maxOf { it.meters }), R.string.map_longest, R.drawable.ic_trophy to Hue.AMBER),
            Triple(walks.size.toString(), R.string.map_walks, R.drawable.ic_place to Hue.LILAC),
        )
        content.header(getString(R.string.map_spots))
        content.card(top = 2) {
            spots.take(8).forEachIndexed { i, s -> barRow(name(s), resources.getQuantityString(R.plurals.records_count, s.sessions, s.sessions), s.sessions / spots[0].sessions.toFloat(), top = if (i == 0) 0 else 2) { find(s) } }
        }
    }

    private fun name(s: Spot) = s.name ?: getString(R.string.map_spot_at, String.format(Locale.ROOT, "%.3f, %.3f", s.center.lat, s.center.lon))

    private fun find(s: Spot) = FindActivity.open(this, RecordFilter(near = s.center))

    private fun LinearLayout.spot(s: Spot) = card(top = 10) {
        text(name(s), M.attr.textAppearanceTitleMedium)
        soft(
            listOfNotNull(
                resources.getQuantityString(R.plurals.records_count, s.sessions, s.sessions), minutesText(s.minutes),
                s.feeling?.let { "${TrainingLog.face(Math.round(it))} ${String.format(Locale.getDefault(), "%.1f", it)}" },
                s.meters.takeIf { it >= 100 }?.let(Geo::metres),
            ).joinToString(" · "),
        )
        buttons(
            makeButton(getString(R.string.map_sessions), R.drawable.ic_list, Kind.TONAL) { find(s) },
            makeButton(getString(R.string.map_open), R.drawable.ic_place, Kind.OUTLINED) { openElsewhere(s.center) },
            top = 12,
        )
        if (s.name == null) button(getString(R.string.map_name_it), R.drawable.ic_home, Kind.TEXT, top = 4) { nameIt(s.center) }
    }

    /** Only on a tap: the phone's map app then gets this one spot. */
    private fun openElsewhere(p: GeoPoint) {
        val at = String.format(Locale.ROOT, "%.4f,%.4f", p.lat, p.lon)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.map_no_app, Toast.LENGTH_LONG).show()
        }
    }

    private fun nameIt(p: GeoPoint) {
        val places = store.places.value
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.map_name_it)
            .setItems((places.map { it.name } + getString(R.string.place_new)).toTypedArray()) { _, i ->
                val place = places.getOrNull(i)
                if (place != null) setSpot(place, p)
                else Dialogs.text(this, getString(R.string.place_new), "", getString(R.string.place_name), PlaceMode.MAX_NAME) { name ->
                    if (name.isNotBlank()) setSpot(PlaceMode(java.util.UUID.randomUUID().toString(), name.trim()), p)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun setSpot(place: PlaceMode, p: GeoPoint) {
        store.savePlace(place.copy(spot = p))
        picked = null
        Toast.makeText(this, getString(R.string.map_place_set, place.name), Toast.LENGTH_SHORT).show()
        render()
    }

    private fun remembering() {
        content.header(getString(R.string.map_remember))
        content.card(top = 2) {
            soft(getString(R.string.map_remember_text), top = 0)
            val now = prefs.locationUse.takeIf { Whereabouts.allowed(context) } ?: LocationUse.OFF
            choice(listOf(getString(R.string.off) to LocationUse.OFF, getString(R.string.map_spot_only) to LocationUse.SPOT, getString(R.string.map_walks_too) to LocationUse.WALKS), now, top = 10) { use ->
                if (use == LocationUse.OFF) {
                    prefs.locationUse = use
                    return@choice
                }
                withLocation {
                    prefs.locationUse = use
                    if (!Whereabouts.switchedOn(context)) Toast.makeText(context, R.string.map_location_off, Toast.LENGTH_LONG).show()
                    render()
                }
                // If it was refused, the chips must not claim otherwise.
                if (!Whereabouts.allowed(context)) render()
            }
            if (now == LocationUse.WALKS && !Whereabouts.precise(context)) {
                soft(getString(R.string.map_needs_precise), top = 6)
                button(getString(R.string.open_app_settings), kind = Kind.TEXT, top = 0) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
            }
        }
    }

    private fun places() {
        content.header(getString(R.string.map_places), getString(R.string.place_new), R.drawable.ic_add) { PlaceSheet.edit(this, null) { render() } }
        content.card(top = 2, padding = 12) {
            switchRow(R.drawable.ic_place, getString(R.string.map_auto), getString(R.string.map_auto_text), prefs.placeByLocation && Whereabouts.allowed(context)) { on ->
                if (!on) prefs.placeByLocation = false else withLocation { prefs.placeByLocation = true }
                if (on && !Whereabouts.allowed(context)) render()
            }
            divider()
            for (p in store.places.value) {
                row(if (p.id == "home") R.drawable.ic_home else R.drawable.ic_place, p.name, if (p.spot == null) getString(R.string.map_not_set) else getString(R.string.map_set, Geo.metres(p.radius))) { placeMenu(p) }
            }
        }
    }

    private fun placeMenu(p: PlaceMode) {
        val options = listOfNotNull(
            getString(R.string.map_here) to { here(p) },
            (getString(R.string.map_radius) to {
                Dialogs.number(this, getString(R.string.map_radius), p.radius, 50..5_000, "m") { store.savePlace(p.copy(radius = it)); render() }
            }).takeIf { p.spot != null },
            (getString(R.string.map_open) to { openElsewhere(p.spot!!) }).takeIf { p.spot != null },
            (getString(R.string.map_unset) to { store.savePlace(p.copy(spot = null)); render() }).takeIf { p.spot != null },
            getString(R.string.map_place_rules) to { PlaceSheet.edit(this, p) { render() } },
        )
        MaterialAlertDialogBuilder(this).setTitle(p.name).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }.show()
    }

    private fun here(p: PlaceMode) = withLocation {
        Toast.makeText(this, R.string.map_looking, Toast.LENGTH_SHORT).show()
        Whereabouts.once(this) { at ->
            if (isDestroyed) return@once
            if (at == null) Toast.makeText(this, R.string.map_not_found, Toast.LENGTH_LONG).show() else setSpot(p, at.rounded(4))
        }
    }

    private fun single(r: SessionRecord) {
        val track = Geo.decode(r.track)
        val spots = Spot.of(listOf(r), store.places.value)
        content.text(r.title.ifBlank { getString(R.string.records_untitled) }, M.attr.textAppearanceHeadlineSmall)
        content.soft(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(java.time.Instant.ofEpochMilli(r.startedAt).atZone(ZoneId.systemDefault())))
        canvas(MapView(this, spots, listOfNotNull(track.takeIf { it.size > 1 })), 380)
        content.statLine(
            Triple(Durations.short(r.activeSeconds), R.string.records_active, R.drawable.ic_timer to Hue.LILAC),
            Triple(if (r.meters >= 50) Geo.metres(r.meters) else "–", R.string.records_walked, R.drawable.ic_walk to Hue.MINT),
            Triple(r.place.ifBlank { "–" }, R.string.records_place, R.drawable.ic_place to Hue.SAND),
        )
        (r.spot ?: track.firstOrNull())?.let { p -> content.button(getString(R.string.map_open), R.drawable.ic_place, Kind.TONAL) { openElsewhere(p) } }
    }

    companion object {
        private const val EXTRA_RECORD = "record"
        fun open(context: Context, recordId: String?) = context.startActivity(Intent(context, MapActivity::class.java).putExtra(EXTRA_RECORD, recordId))
    }
}
