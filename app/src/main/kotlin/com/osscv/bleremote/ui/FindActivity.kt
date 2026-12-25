package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.osscv.bleremote.R
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.SessionRecord
import com.osscv.bleremote.core.TrainingLabels
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import com.google.android.material.R as M

/** Finds sessions by words, days, device, place, level, feeling, label, what started them, or where. */
class FindActivity : ScreenActivity(R.string.find_title) {

    private val zone = ZoneId.systemDefault()
    private val sheet by lazy { SessionSheet(this, gate) { results() } }
    private var filter = RecordFilter()
    private var shown = PAGE
    private lateinit var chips: LinearLayout
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        filter = read(savedInstanceState ?: intent?.extras ?: Bundle())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putAll(write(filter))
    }

    override fun render() {
        content.removeAllViews()
        val layout = TextInputLayout(this, null, M.attr.textInputOutlinedStyle)
        layout.hint = getString(R.string.find_hint)
        layout.endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
        val input = TextInputEditText(layout.context)
        input.setSingleLine()
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH
        input.setText(filter.text)
        layout.addView(input)
        content.add(layout, top = 4)
        input.doAfterTextChanged {
            filter = filter.copy(text = it?.toString().orEmpty())
            shown = PAGE
            results()
        }
        chips = column()
        list = column()
        content.add(chips, top = 6)
        content.add(list, top = 4)
        filters()
        results()
    }

    private fun change(next: RecordFilter) {
        filter = next
        shown = PAGE
        filters()
        results()
    }

    /** What is set can be tapped away; the rest offers its choices. */
    private fun filters() {
        chips.removeAllViews()
        val group = chips.chips(top = 0)
        fun chip(label: String, on: Boolean, clear: RecordFilter?, onClick: () -> Unit) {
            val chip = layoutInflater.inflate(R.layout.item_suggestion_chip, group, false) as Chip
            chip.text = label
            if (on && clear != null) {
                chip.isCloseIconVisible = true
                chip.closeIconContentDescription = getString(R.string.find_remove, label)
                chip.setOnCloseIconClickListener { change(clear) }
                chip.setChipBackgroundColor(android.content.res.ColorStateList.valueOf(chip.color(M.attr.colorPrimaryContainer)))
            }
            chip.setOnClickListener { onClick() }
            group.addView(chip)
        }
        val all = RecordStore.get(this).value
        val store = UserStore.get(this)
        val f = filter
        chip(days(f) ?: getString(R.string.find_when), days(f) != null, f.copy(from = null, to = null)) { pickDays() }
        val devices = all.flatMap { it.devices }.distinct().map { (store.deviceName(it) ?: getString(R.string.device_removed)) to it }
        if (devices.isNotEmpty()) chip(devices.firstOrNull { it.second == f.device }?.first ?: getString(R.string.find_device), f.device != null, f.copy(device = null)) { pick(R.string.find_device, devices) { change(f.copy(device = it)) } }
        val places = all.map { it.place }.filter { it.isNotBlank() }.distinct().map { it to it }
        if (places.isNotEmpty()) chip(f.place ?: getString(R.string.find_place), f.place != null, f.copy(place = null)) { pick(R.string.find_place, places) { change(f.copy(place = it)) } }
        chip(f.level?.let { prefs.modeNames.mode(it) } ?: getString(R.string.find_level), f.level != null, f.copy(level = null)) { pick(R.string.find_level, (1..Command.MODE_COUNT).map { prefs.modeNames.mode(it) to it }) { change(f.copy(level = it)) } }
        chip(f.feeling?.let(TrainingLog::face) ?: getString(R.string.find_feeling), f.feeling != null, f.copy(feeling = null)) { pick(R.string.find_feeling, (5 downTo 1).map { TrainingLog.face(it) to it }) { change(f.copy(feeling = it)) } }
        chip(f.origin?.label ?: getString(R.string.find_origin), f.origin != null, f.copy(origin = null)) { pick(R.string.find_origin, Origin.entries.map { it.label to it }) { change(f.copy(origin = it)) } }
        val labels = TrainingLabels.counts(all).map { it.first to it.first }
        if (labels.isNotEmpty()) chip(f.label ?: getString(R.string.find_label), f.label != null, f.copy(label = null)) { pick(R.string.find_label, labels) { change(f.copy(label = it)) } }
        chip(f.weekday?.getDisplayName(TextStyle.FULL, Locale.getDefault()) ?: getString(R.string.find_weekday), f.weekday != null, f.copy(weekday = null)) { pick(R.string.find_weekday, DayOfWeek.entries.map { it.getDisplayName(TextStyle.FULL, Locale.getDefault()) to it }) { change(f.copy(weekday = it)) } }
        chip(f.block?.let(RecordFilter::blockLabel) ?: getString(R.string.find_time), f.block != null, f.copy(block = null)) { pick(R.string.find_time, (0..7).map { RecordFilter.blockLabel(it) to it }) { change(f.copy(block = it)) } }
        if (f.ids != null) chip(f.idsLabel, true, f.copy(ids = null, idsLabel = "")) { WhereActivity.open(this) }
        if (f.near != null) chip(getString(R.string.find_near), true, f.copy(near = null)) { MapActivity.open(this, null as String?) }
        if (f.copy(text = "") != RecordFilter()) chips.button(getString(R.string.find_reset), R.drawable.ic_close, Kind.TEXT, top = 0) { change(RecordFilter(text = f.text)) }
    }

    private fun days(f: RecordFilter): String? {
        val from = f.from ?: return null
        val to = f.to ?: from
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        return if (from == to) format.format(from) else "${format.format(from)} – ${format.format(to)}"
    }

    private fun pickDays() {
        val now = LocalDate.now()
        val options = listOf(
            getString(R.string.today) to (now to now),
            getString(R.string.find_7) to (now.minusDays(6) to now),
            getString(R.string.find_30) to (now.minusDays(29) to now),
            getString(R.string.find_year) to (LocalDate.of(now.year, 1, 1) to now),
            getString(R.string.find_range) to null,
        )
        pick(R.string.find_when, options) { days ->
            if (days != null) return@pick change(filter.copy(from = days.first, to = days.second))
            val picker = MaterialDatePicker.Builder.dateRangePicker().setTitleText(R.string.find_when).build()
            picker.addOnPositiveButtonClickListener { r ->
                fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                change(filter.copy(from = day(r.first), to = day(r.second)))
            }
            picker.show(supportFragmentManager, "days")
        }
    }

    private fun <T> pick(title: Int, options: List<Pair<String, T>>, then: (T) -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setItems(options.map { it.first }.toTypedArray()) { _, i -> then(options[i].second) }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun results() {
        list.removeAllViews()
        val found = filter.find(RecordStore.get(this).value, zone, UserStore.get(this).devices.value)
        if (found.isEmpty()) {
            list.card(top = 12) {
                text(getString(R.string.find_none), M.attr.textAppearanceTitleMedium)
                soft(getString(R.string.find_none_text))
            }
            return
        }
        val minutes = found.sumOf { it.activeSeconds } / 60f
        list.soft(getString(R.string.find_found, resources.getQuantityString(R.plurals.records_count, found.size, found.size), minutesText(minutes)), top = 8)
        var current: LocalDate? = null
        var card: LinearLayout? = null
        for (r in found.take(shown)) {
            val d = date(r)
            if (d != current) {
                current = d
                list.soft(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(d), top = 12)
                list.card(top = 6) { card = this }
            } else {
                card!!.divider()
            }
            card!!.sessionRow(r, zone) { sheet.show(r) }
        }
        if (found.size > shown) list.button(getString(R.string.show_more), kind = Kind.TEXT) {
            shown += PAGE
            results()
        }
        list.button(getString(R.string.find_export), R.drawable.ic_share, Kind.TEXT, top = 8) { ShareSheet.exportRecords(this, found) }
    }

    private fun date(r: SessionRecord) = Instant.ofEpochMilli(r.startedAt).atZone(zone).toLocalDate()

    companion object {
        private const val PAGE = 30

        fun open(context: Context, filter: RecordFilter) = context.startActivity(Intent(context, FindActivity::class.java).putExtras(write(filter)))

        private fun write(f: RecordFilter) = Bundle().apply {
            putString("text", f.text)
            putString("from", f.from?.toString())
            putString("to", f.to?.toString())
            putString("device", f.device)
            putString("place", f.place)
            putString("origin", f.origin?.name)
            putInt("level", f.level ?: 0)
            putInt("feeling", f.feeling ?: 0)
            putString("label", f.label)
            putInt("weekday", f.weekday?.value ?: 0)
            putInt("block", f.block ?: -1)
            f.ids?.let { putStringArray("ids", it.toTypedArray()) }
            putString("idsLabel", f.idsLabel)
            f.near?.let { putDoubleArray("near", doubleArrayOf(it.lat, it.lon)) }
        }

        private fun read(b: Bundle) = RecordFilter(
            text = b.getString("text").orEmpty(),
            from = b.getString("from")?.let(LocalDate::parse),
            to = b.getString("to")?.let(LocalDate::parse),
            device = b.getString("device"),
            place = b.getString("place"),
            origin = b.getString("origin")?.let { name -> Origin.entries.firstOrNull { it.name == name } },
            level = b.getInt("level").takeIf { it > 0 },
            feeling = b.getInt("feeling").takeIf { it > 0 },
            label = b.getString("label"),
            weekday = b.getInt("weekday").takeIf { it > 0 }?.let(DayOfWeek::of),
            block = b.getInt("block", -1).takeIf { it >= 0 },
            ids = b.getStringArray("ids")?.toSet(),
            idsLabel = b.getString("idsLabel").orEmpty(),
            near = b.getDoubleArray("near")?.let { GeoPoint(it[0], it[1]) },
        )
    }
}
