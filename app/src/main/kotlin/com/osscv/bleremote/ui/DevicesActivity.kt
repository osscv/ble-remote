package com.osscv.bleremote.ui

import android.text.format.DateUtils
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.ble.LinkedDevice
import com.osscv.bleremote.core.DeviceBook
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.KnownDevice
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.colon
import com.osscv.bleremote.core.tr
import com.osscv.bleremote.data.RecordStore
import com.osscv.bleremote.data.UserStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The person's devices under their own names, and when each was used. */
class DevicesActivity : ScreenActivity(R.string.devices_title) {

    private val store by lazy { UserStore.get(this) }
    private val records get() = RecordStore.get(this).value

    override fun render() {
        content.removeAllViews()
        noteCurrent()
        content.soft(getString(R.string.devices_text), top = 0)
        val devices = store.devices.value.sortedByDescending { DeviceBook.use(records, it.id).lastAt ?: it.addedAt }
        content.card(top = 10) {
            for (d in devices) device(d)
            val phone = DeviceBook.use(records, KnownDevice.PHONE)
            if (phone.sessions > 0 || prefs.playOn != PlayOn.DEVICE) row(R.drawable.ic_phone, getString(R.string.status_phone), used(KnownDevice.PHONE)) { history(KnownDevice.PHONE, getString(R.string.status_phone)) }
            if (devices.isEmpty()) soft(getString(R.string.devices_none), top = 4)
        }
        content.header(getString(R.string.devices_add))
        content.card(top = 2) {
            row(R.drawable.ic_search, getString(R.string.devices_add_linked), getString(R.string.devices_add_linked_text)) {
                prefs.deviceKind = DeviceKind.LINKED
                DeviceSheet.show(this@DevicesActivity, gate) { render() }
            }
            row(R.drawable.ic_stat_remote, getString(R.string.devices_add_id), getString(R.string.devices_add_id_text)) { addBroadcast() }
            row(R.drawable.ic_points, getString(R.string.points_title), getString(R.string.points_row)) { startActivity(android.content.Intent(context, PointsActivity::class.java)) }
        }
    }

    /** What is set up now is in the list even before its first session. */
    private fun noteCurrent() {
        if (prefs.playOn == PlayOn.PHONE) return
        if (prefs.deviceKind == DeviceKind.BROADCAST) store.sawDevice(KnownDevice.broadcast(prefs.deviceId), getString(R.string.device_usual), DeviceKind.BROADCAST)
        else prefs.linkedAddress?.let { store.sawDevice(KnownDevice.linked(it), prefs.linkedName ?: getString(R.string.linked_unnamed), DeviceKind.LINKED, prefs.linkedName) }
        prefs.secondAddress?.let { store.sawDevice(KnownDevice.linked(it), prefs.secondName ?: getString(R.string.linked_unnamed), DeviceKind.LINKED, prefs.secondName) }
    }

    private fun inUse(d: KnownDevice) = prefs.playOn != PlayOn.PHONE && (
        d.address?.let { it == prefs.secondAddress || prefs.deviceKind == DeviceKind.LINKED && it == prefs.linkedAddress }
            ?: (prefs.deviceKind == DeviceKind.BROADCAST && d.broadcastId == prefs.deviceId)
        )

    private fun used(id: String): String {
        val u = DeviceBook.use(records, id)
        val last = u.lastAt ?: return getString(R.string.devices_unused)
        return getString(
            R.string.devices_used, DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
            resources.getQuantityString(R.plurals.records_count, u.sessions, u.sessions), minutesText(u.minutes),
        )
    }

    private fun LinearLayout.device(d: KnownDevice) {
        val now = inUse(d)
        row(if (now) R.drawable.ic_check else if (d.kind == DeviceKind.LINKED) R.drawable.ic_link else R.drawable.ic_stat_remote, d.name, listOfNotNull(if (now) getString(R.string.devices_now) else null, used(d.id)).joinToString(" · ")) { edit(d) }
    }

    private fun edit(d: KnownDevice) {
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            val name = field(getString(R.string.devices_name), d.name, KnownDevice.MAX_NAME)
            val note = field(getString(R.string.devices_note), d.note, 120)
            soft(getString(if (d.kind == DeviceKind.LINKED) R.string.devices_linked else R.string.devices_broadcast, d.address ?: d.broadcastId?.hex.orEmpty()), top = 10)
            history(this, d.id)
            buttons(
                makeButton(getString(R.string.map_sessions), R.drawable.ic_list, Kind.OUTLINED) { FindActivity.open(context, RecordFilter(device = d.id)) },
                makeButton(getString(R.string.devices_use), R.drawable.ic_check, Kind.TONAL) {
                    store.saveDevice(d.copy(name = name.text.toString(), note = note.text.toString()))
                    use(d)
                    dialog.dismiss()
                }.also { it.isEnabled = !inUse(d) },
                top = 16,
            )
            button(getString(R.string.save), R.drawable.ic_check) {
                store.saveDevice(d.copy(name = name.text.toString(), note = note.text.toString().trim()))
                dialog.dismiss()
                render()
            }
            button(getString(R.string.devices_delete), R.drawable.ic_delete, Kind.DELETE, top = 4) {
                MaterialAlertDialogBuilder(context)
                    .setTitle(getString(R.string.devices_delete_sure, d.name))
                    .setMessage(R.string.devices_delete_text)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        if (d.address != null && inUse(d)) (if (d.address == prefs.secondAddress) LinkedDevice.second(context) else LinkedDevice.get(context)).forget()
                        store.deleteDevice(d.id)
                        dialog.dismiss()
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun history(id: String, title: String) {
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(title, M.attr.textAppearanceHeadlineSmall)
            history(this, id)
            button(getString(R.string.map_sessions), R.drawable.ic_list, Kind.TONAL) { FindActivity.open(context, RecordFilter(device = id)) }
        }
    }

    /** How much and when: totals and the last 30 days. */
    private fun history(into: LinearLayout, id: String) = into.run {
        val u = DeviceBook.use(records, id)
        if (u.sessions == 0) {
            soft(getString(R.string.devices_unused), top = 12)
            return@run
        }
        val zone = ZoneId.systemDefault()
        val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        fun at(ms: Long) = format.format(Instant.ofEpochMilli(ms).atZone(zone))
        val today = LocalDate.now()
        val perDay = records.filter { id in it.devices }.groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.mapValues { (_, r) -> r.sumOf { it.activeSeconds } / 60f }
        val days = (29L downTo 0L).map { today.minusDays(it) }
        val line = soft(getString(R.string.devices_30), top = 14)
        add(
            DayBars(
                context, days.map { perDay[it] ?: 0f }, days.mapIndexed { i, d -> if ((29 - i) % 7 == 0) DateTimeFormatter.ofPattern(tr("d MMM")).format(d) else "" },
                days.map { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(it) + colon + minutesText(perDay[it] ?: 0f) }, ::minutesText,
            ) { line.text = it },
            top = 4, height = dp(130),
        )
        soft(getString(R.string.devices_totals, resources.getQuantityString(R.plurals.records_count, u.sessions, u.sessions), minutesText(u.minutes), u.averageLevel?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "–"), top = 10)
        soft(getString(R.string.devices_first_last, at(u.firstAt!!), at(u.lastAt!!)))
    }

    private fun use(d: KnownDevice) {
        if (prefs.playOn == PlayOn.PHONE) prefs.playOn = PlayOn.DEVICE
        val address = d.address
        if (address != null) {
            prefs.deviceKind = DeviceKind.LINKED
            gate.run(needsBluetooth = true) {
                LinkedDevice.get(this).connect(address, d.sent)
                render()
            }
        } else {
            prefs.deviceKind = DeviceKind.BROADCAST
            d.broadcastId?.let {
                if (it != prefs.deviceId) prefs.deviceConfirmedAt = 0
                prefs.deviceId = it
            }
        }
        Toast.makeText(this, getString(R.string.devices_using, d.name), Toast.LENGTH_SHORT).show()
        render()
    }

    private fun addBroadcast() {
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(R.string.devices_add_id), M.attr.textAppearanceHeadlineSmall)
            val name = field(getString(R.string.devices_name), "", KnownDevice.MAX_NAME)
            val id = field(getString(R.string.device_id), "", DeviceId.LENGTH * 2)
            soft(getString(R.string.device_id_helper))
            button(getString(R.string.save), R.drawable.ic_check, top = 14) {
                val parsed = DeviceId.parse(id.text.toString().trim())
                if (parsed == null) {
                    id.error = getString(R.string.device_id_error)
                    return@button
                }
                val now = System.currentTimeMillis()
                store.saveDevice(KnownDevice(KnownDevice.broadcast(parsed), name.text.toString().ifBlank { getString(R.string.device_usual) }, DeviceKind.BROADCAST, now))
                dialog.dismiss()
                render()
            }
        }
    }
}
