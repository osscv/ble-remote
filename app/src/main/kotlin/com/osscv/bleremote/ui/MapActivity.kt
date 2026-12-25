package com.osscv.bleremote.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.core.DataKind
import com.osscv.bleremote.core.Durations
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.MapSource
import com.osscv.bleremote.core.PlaceKinds
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.Spot
import com.osscv.bleremote.core.SpotInfo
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
    private var infos: Map<Spot, SpotInfo> = emptyMap()
    private var afterPermission: (() -> Unit)? = null
    private var tiles: StreetTiles? = null
    private var map: MapView? = null

    /** The place whose spot the next tap on the map sets. */
    private var choosing: PlaceMode? = null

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

    private fun streets(): StreetTiles? {
        if (!prefs.streets) return null.also { closeStreets() }
        tiles?.let { if (it.source == prefs.mapServer) return it }
        closeStreets()
        return StreetTiles(this, prefs.mapServer).also { tiles = it }
    }

    private fun closeStreets() {
        tiles?.close()
        tiles = null
    }

    override fun onDestroy() {
        closeStreets()
        super.onDestroy()
    }

    override fun render() {
        val asked = intent?.getDoubleArrayExtra(EXTRA_AT)?.let { GeoPoint(it[0], it[1]) to 16.0 }
        intent?.removeExtra(EXTRA_AT)
        val look = asked ?: map?.look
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
                map = null
                render()
            }
        }
        if (located.isNotEmpty() || prefs.streets || store.places.value.any { it.spot != null }) map(all, located, look.takeIf { map != null || asked != null })
        remembering()
        places()
        behind()
        if (all.any { it.located }) {
            content.button(getString(R.string.map_forget), R.drawable.ic_delete, Kind.DELETE, top = 14) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.map_forget)
                    .setMessage(R.string.map_forget_text)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        // Only what the sessions know and the kept pictures; the person's own places stay.
                        val kept = store.places.value
                        store.clear(setOf(DataKind.LOCATIONS), null, null)
                        store.places.value = kept
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        content.soft(getString(if (prefs.streets) R.string.map_privacy else R.string.map_privacy_plain), top = 12)
    }

    private fun canvas(view: MapView, share: Float) {
        map = view
        val height = (resources.displayMetrics.heightPixels * share).toInt().coerceIn(dp(240), dp(560))
        content.card(top = 8, padding = 0) {
            val box = FrameLayout(context)
            box.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, height))
            val tools = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            tools.background = pane(24, box)
            fun tool(icon: Int, label: Int, onClick: () -> Unit) = tools.addView(context.iconButton(icon, getString(label), onClick), LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            tool(R.drawable.ic_add, R.string.map_closer) { view.zoomBy(2f) }
            tool(R.drawable.ic_remove, R.string.map_farther) { view.zoomBy(0.5f) }
            tool(R.drawable.ic_fit, R.string.map_fit) { view.fit() }
            if (intent?.getStringExtra(EXTRA_RECORD) == null) tool(R.drawable.ic_locate, R.string.map_where) { whereAmI() }
            box.addView(tools, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, context.dp(10), context.dp(10), 0) })
            if (prefs.streets) {
                val missing = note(getString(R.string.map_trouble), box)
                missing.visibility = View.GONE
                view.onTrouble = { missing.visibility = if (it) View.VISIBLE else View.GONE }
                box.addView(missing, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { setMargins(context.dp(64), 0, context.dp(64), 0) })
                // Who made the map must always be readable on it.
                val credit = note(if (prefs.mapServer == MapSource.OPEN_STREET_MAP) getString(R.string.map_credit) else "${getString(R.string.map_credit)} · ${MapSource.name(prefs.mapServer)}", box)
                credit.setOnClickListener { browse(MapSource.COPYRIGHT) }
                box.addView(credit, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(context.dp(10), 0, context.dp(10), context.dp(10)) })
            }
            add(box)
        }
    }

    /** A see-through plate that keeps what is on it readable on any map. */
    private fun pane(corner: Int, view: View) = GradientDrawable().apply {
        cornerRadius = dp(corner).toFloat()
        setColor(ColorUtils.setAlphaComponent(view.color(M.attr.colorSurfaceContainerLowest), 225))
    }

    private fun note(text: String, box: View) = TextView(this).apply {
        this.text = text
        setTextAppearance(context.resolve(M.attr.textAppearanceLabelSmall))
        setTextColor(box.color(M.attr.colorOnSurface))
        setPadding(dp(8), dp(4), dp(8), dp(4))
        background = pane(10, box)
    }

    private fun map(all: List<SessionRecord>, records: List<SessionRecord>, look: Pair<GeoPoint, Double>?) {
        val book = WhereLook.book(this, all)
        val shown = records.map { it.id }.toSet()
        // On the map a spot carries its name, or at least what it is.
        infos = book.spots { it.id in shown }.associateBy { it.spot.copy(name = it.name ?: it.kind?.label) }
        val spots = infos.keys.toList()
        WhereLook.find(this, book) { if (!isDestroyed && choosing == null) render() }
        choosing?.let { place ->
            content.card(top = 8, fill = M.attr.colorPrimaryContainer) {
                val cancel = context.iconButton(R.drawable.ic_close, getString(android.R.string.cancel)) {
                    choosing = null
                    render()
                }
                row(R.drawable.ic_touch, getString(R.string.map_choose, place.name), getString(R.string.map_choose_text), cancel).onTint()
            }
        }
        lateinit var details: LinearLayout
        fun show(s: Spot?) {
            picked = s
            details.removeAllViews()
            if (s == null) details.soft(getString(if (spots.isEmpty()) R.string.map_hold else R.string.map_touch), top = 10) else details.spot(s)
        }
        val view = MapView(this, spots, records.map { Geo.decode(it.track) }.filter { it.size > 1 }, store.places.value, streets(), look, icon = { WhereLook.icon(infos[it]?.kind) })
        view.onTap = { spot, ground -> choosing?.let { setSpot(it, ground.rounded(5)) } ?: show(spot) }
        view.onHold = { ground -> if (choosing == null) nameIt(ground.rounded(5)) }
        canvas(view, 0.48f)
        details = column()
        content.add(details)
        show(null)
        if (spots.isEmpty()) return
        val walks = records.filter { it.meters >= 100 }
        content.card(top = 12) { row(R.drawable.ic_chart, getString(R.string.where_title), getString(R.string.where_row)) { WhereActivity.open(context) } }
        if (walks.isNotEmpty()) content.statLine(
            Triple(Geo.metres(walks.sumOf { it.meters }), R.string.map_walked, R.drawable.ic_walk to Hue.MINT),
            Triple(Geo.metres(walks.maxOf { it.meters }), R.string.map_longest, R.drawable.ic_trophy to Hue.AMBER),
            Triple(walks.size.toString(), R.string.map_walks, R.drawable.ic_place to Hue.LILAC),
        )
        content.header(getString(R.string.map_spots))
        content.card(top = 2) {
            spots.take(8).forEachIndexed { i, s -> barRow(infos[s]?.let { WhereLook.name(context, it) } ?: name(s), resources.getQuantityString(R.plurals.records_count, s.sessions, s.sessions), s.sessions / spots[0].sessions.toFloat(), top = if (i == 0) 0 else 2) { find(s) } }
        }
    }

    private fun name(s: Spot) = s.name ?: getString(R.string.map_spot_at, String.format(Locale.ROOT, "%.3f, %.3f", s.center.lat, s.center.lon))

    private fun find(s: Spot) = infos[s]?.let { WhereSheets.sessions(this, it.records, WhereLook.name(this, it)) } ?: FindActivity.open(this, RecordFilter(near = s.center))

    private fun LinearLayout.spot(s: Spot) = card(top = 10) {
        val info = infos[s]
        val change = context.iconButton(R.drawable.ic_edit, getString(R.string.where_change)) { info?.let { WhereSheets.spot(this@MapActivity, it) { render() } } }
        val own = info == null || WhereSheets.isSaid(info) && info.label == null
        row(WhereLook.icon(info?.kind), info?.let { WhereLook.name(context, it) } ?: name(s), info?.let { WhereLook.reasonFirst(context, it) }, if (own) null else change)
        if (info?.kind != null && !WhereSheets.isSaid(info)) button(getString(R.string.where_right), R.drawable.ic_check, Kind.TEXT, top = 0) {
            WhereSheets.answer(context, info, info.kind!!)
            Toast.makeText(context, R.string.where_thanks, Toast.LENGTH_SHORT).show()
            render()
        }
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
        if (info != null && !WhereSheets.isSaid(info)) button(getString(R.string.map_name_it), R.drawable.ic_home, Kind.TEXT, top = 4) { nameIt(s.center) }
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
        choosing = null
        Toast.makeText(this, getString(R.string.map_place_set, place.name), Toast.LENGTH_SHORT).show()
        render()
    }

    private fun whereAmI() = withLocation {
        Toast.makeText(this, R.string.map_looking, Toast.LENGTH_SHORT).show()
        Whereabouts.once(this) { at ->
            if (isDestroyed) return@once
            if (at == null) Toast.makeText(this, R.string.map_not_found, Toast.LENGTH_LONG).show() else map?.run {
                here = at
                go(at)
            }
        }
    }

    private fun browse(address: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, address, Toast.LENGTH_LONG).show()
        }
    }

    /** What is behind the spots: streets from a server, or nothing. */
    private fun behind() {
        content.header(getString(R.string.map_streets_header))
        content.card(top = 2) {
            switchRow(R.drawable.ic_place, getString(R.string.map_streets), getString(R.string.map_streets_text), prefs.streets) {
                prefs.streets = it
                render()
            }
            if (!prefs.streets) return@card
            switchRow(R.drawable.ic_cafe, getString(R.string.where_switch), getString(R.string.where_switch_text), prefs.placeKinds) {
                prefs.placeKinds = it
                render()
            }
            row(R.drawable.ic_server, getString(R.string.map_server), MapSource.name(prefs.mapServer)) { server(R.string.map_server, R.string.map_server_hint, prefs.mapServer, MapSource.OPEN_STREET_MAP) { prefs.mapServer = it } }
            if (prefs.placeKinds) row(R.drawable.ic_server, getString(R.string.where_server), MapSource.name(prefs.placeServer)) { server(R.string.where_server, R.string.where_server_hint, prefs.placeServer, PlaceKinds.OPEN_STREET_MAP) { prefs.placeServer = it } }
            row(R.drawable.ic_edit, getString(R.string.map_mistake), getString(R.string.map_mistake_text)) { browse(MapSource.REPORT) }
        }
    }

    private fun server(title: Int, hint: Int, now: String, usual: String, use: (String) -> Unit) {
        Dialogs.text(this, getString(title), now.takeIf { it != usual }.orEmpty(), getString(hint), 500) { typed ->
            val source = if (typed.isBlank()) usual else MapSource.parse(typed)
            if (source == null) Toast.makeText(this, R.string.map_server_wrong, Toast.LENGTH_LONG).show() else {
                use(source)
                render()
            }
        }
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
        content.card(top = 2) {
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
            (getString(R.string.map_on_map) to {
                choosing = p
                render()
                findViewById<View>(R.id.screen_scroll)?.scrollTo(0, 0)
            }).takeIf { prefs.streets },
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
        val book = WhereLook.book(this)
        val where = book.of(r)
        val way = book.way(r)
        val spots = Spot.of(listOf(r), store.places.value)
        content.text(r.title.ifBlank { getString(R.string.records_untitled) }, M.attr.textAppearanceHeadlineSmall)
        content.soft(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(java.time.Instant.ofEpochMilli(r.startedAt).atZone(ZoneId.systemDefault())))
        canvas(MapView(this, spots, listOfNotNull(track.takeIf { it.size > 1 }), streets = streets(), start = map?.look, icon = { WhereLook.icon(where.kind) }), 0.55f)
        if (way != null) content.card(top = 12) {
            row(WhereLook.icon(way.move), WhereLook.name(context, way), WhereLook.times(context, way)) { WhereSheets.way(this@MapActivity, way) { render() } }
        }
        content.statLine(
            Triple(Durations.short(r.activeSeconds), R.string.records_active, R.drawable.ic_timer to Hue.LILAC),
            Triple(if (r.meters >= 50) Geo.metres(r.meters) else "–", R.string.records_walked, R.drawable.ic_walk to Hue.MINT),
            Triple(where.spot?.let { WhereLook.name(this, it) }?.takeIf { where.kind != null || where.spot?.name != null } ?: r.place.ifBlank { "–" }, R.string.records_place, WhereLook.icon(where.kind) to Hue.SAND),
        )
        (r.spot ?: track.firstOrNull())?.let { p -> content.button(getString(R.string.map_open), R.drawable.ic_place, Kind.TONAL) { openElsewhere(p) } }
    }

    companion object {
        private const val EXTRA_RECORD = "record"
        private const val EXTRA_AT = "at"

        /** Close up, at one spot. */
        fun open(context: Context, at: GeoPoint) = context.startActivity(Intent(context, MapActivity::class.java).putExtra(EXTRA_AT, doubleArrayOf(at.lat, at.lon)))
        fun open(context: Context, recordId: String?) = context.startActivity(Intent(context, MapActivity::class.java).putExtra(EXTRA_RECORD, recordId))
    }
}
