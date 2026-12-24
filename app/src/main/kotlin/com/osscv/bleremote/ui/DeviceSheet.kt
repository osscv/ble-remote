package com.osscv.bleremote.ui

import android.content.Intent
import android.text.format.DateUtils
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.ble.LinkedDevice
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.hasBluetooth
import com.osscv.bleremote.remoteController
import kotlinx.coroutines.launch

/**
 * Where it plays, and what can honestly be said about the device. A connectable device
 * answers, so its state is known. A broadcast device only listens and never sends
 * anything, so no app can see whether it is there; asking the person once and
 * remembering the answer is the only real check.
 */
object DeviceSheet {

    class Status(val title: String, val detail: String, val icon: Int)

    fun status(activity: BaseActivity): Status {
        val prefs = Prefs(activity)
        val controller = activity.remoteController
        fun s(id: Int, vararg args: Any) = activity.getString(id, *args)
        if (prefs.playOn == PlayOn.PHONE) return Status(s(R.string.status_phone), s(R.string.status_phone_text), R.drawable.ic_phone)
        if (!activity.hasBluetooth) return Status(s(R.string.no_bluetooth), s(R.string.no_bluetooth_short), R.drawable.ic_warning)
        if (prefs.deviceKind == DeviceKind.LINKED) return linkedStatus(activity, LinkedDevice.get(activity))
        val confirmed = prefs.deviceConfirmedAt
        return when {
            !controller.hasPermission() -> Status(s(R.string.status_access), s(R.string.status_access_text), R.drawable.ic_warning)
            !controller.isBluetoothOn() -> Status(s(R.string.status_off), s(R.string.status_off_text), R.drawable.ic_warning)
            confirmed > 0 -> Status(
                s(if (prefs.playOn == PlayOn.BOTH) R.string.status_both else R.string.status_ready),
                s(R.string.status_confirmed, DateUtils.getRelativeTimeSpanString(confirmed, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)),
                R.drawable.ic_check,
            )
            else -> Status(
                s(if (prefs.playOn == PlayOn.BOTH) R.string.status_both else R.string.status_ready),
                s(R.string.status_unchecked),
                R.drawable.ic_stat_remote,
            )
        }
    }

    fun linkedStatus(activity: BaseActivity, device: LinkedDevice): Status {
        val state = device.state.value
        fun s(id: Int, vararg args: Any) = activity.getString(id, *args)
        val name = state.name ?: device.name ?: s(R.string.linked_unnamed)
        return when {
            device.address == null -> Status(s(R.string.linked_none), s(R.string.linked_none_text), R.drawable.ic_warning)
            !activity.remoteController.isBluetoothOn() -> Status(s(R.string.status_off), s(R.string.status_off_text), R.drawable.ic_warning)
            state.link == LinkedDevice.Link.CONNECTED -> Status(
                name,
                state.battery?.let { s(R.string.linked_connected_battery, it) } ?: s(R.string.linked_connected),
                R.drawable.ic_check,
            )
            state.link == LinkedDevice.Link.CONNECTING -> Status(name, s(R.string.linked_connecting), R.drawable.ic_stat_remote)
            state.link == LinkedDevice.Link.LOST -> Status(name, s(R.string.linked_lost), R.drawable.ic_warning)
            else -> Status(name, s(R.string.linked_idle), R.drawable.ic_stat_remote)
        }
    }

    fun show(activity: BaseActivity, gate: CommandGate, onChange: () -> Unit) {
        val dialog = BottomSheetDialog(activity)
        val page = activity.column(24)
        val linked = LinkedDevice.get(activity)
        var showAll = false
        fun build() {
            page.removeAllViews()
            page.fill(activity, gate, dialog, showAll, onChange, { showAll = !showAll; build() }) { build() }
        }
        build()
        val watching = activity.lifecycleScope.launch { linked.state.collect { build(); onChange() } }
        dialog.setOnDismissListener {
            watching.cancel()
            linked.stopScan()
        }
        dialog.setContentView(androidx.core.widget.NestedScrollView(activity).apply { addView(page) })
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun LinearLayout.fill(
        activity: BaseActivity,
        gate: CommandGate,
        dialog: BottomSheetDialog,
        showAll: Boolean,
        onChange: () -> Unit,
        onShowAll: () -> Unit,
        rebuild: () -> Unit,
    ) {
        val prefs = Prefs(activity)
        text(context.getString(R.string.device_title), M.attr.textAppearanceHeadlineSmall)
        text(context.getString(R.string.play_on), M.attr.textAppearanceTitleMedium, top = 16)
        choice(PlayOn.entries.map { it.label to it }, prefs.playOn) {
            if (it != prefs.playOn) {
                // Whatever was playing must not be left running on the other one.
                if (SessionStore.isActive) RemoteCommands.stop(activity)
                prefs.playOn = it
                onChange()
                rebuild()
            }
        }
        soft(context.getString(R.string.play_on_help))
        if (prefs.playOn == PlayOn.PHONE) return
        text(context.getString(R.string.device_kind), M.attr.textAppearanceTitleMedium, top = 16)
        choice(DeviceKind.entries.map { it.label to it }, prefs.deviceKind) {
            if (it != prefs.deviceKind) {
                if (SessionStore.isActive) RemoteCommands.stop(activity)
                if (it == DeviceKind.BROADCAST) LinkedDevice.get(activity).disconnect()
                prefs.deviceKind = it
                onChange()
                rebuild()
            }
        }
        soft(context.getString(if (prefs.deviceKind == DeviceKind.LINKED) R.string.device_linked_help else R.string.device_broadcast_help))
        if (prefs.deviceKind == DeviceKind.LINKED) {
            finder(activity, gate, LinkedDevice.get(activity), showAll, onShowAll, onChange)
            more(activity, dialog)
            return
        }
        card(top = 16, fill = M.attr.colorSurfaceContainer) {
            text(context.getString(R.string.check_title), M.attr.textAppearanceTitleMedium)
            soft(context.getString(R.string.check_text))
            button(context.getString(R.string.check_start), R.drawable.ic_stat_remote) {
                gate.run(needsBluetooth = true) { check(activity) { onChange(); dialog.dismiss() } }
            }
        }
        row(R.drawable.ic_tune, context.getString(R.string.device_id), prefs.deviceId.hex, top = 12) {
            dialog.dismiss()
            activity.startActivity(Intent(activity, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_DEVICE))
        }
        more(activity, dialog)
    }

    private fun LinearLayout.more(activity: BaseActivity, dialog: BottomSheetDialog) {
        row(R.drawable.ic_points, context.getString(R.string.points_title), context.getString(R.string.points_row), top = 4) {
            dialog.dismiss()
            activity.startActivity(Intent(activity, PointsActivity::class.java))
        }
    }

    /** Finding, connecting and the state of a connectable device. */
    fun LinearLayout.finder(activity: BaseActivity, gate: CommandGate, device: LinkedDevice, showAll: Boolean, onShowAll: () -> Unit, onChange: () -> Unit) {
        val state = device.state.value
        if (device.address != null) {
            val status = linkedStatus(activity, device)
            card(top = 16, padding = 12, fill = if (state.link == LinkedDevice.Link.CONNECTED) M.attr.colorPrimaryContainer else M.attr.colorSurfaceContainer) {
                row(status.icon, status.title, status.detail)
                buttons(
                    context.makeButton(context.getString(R.string.linked_forget), kind = Kind.TEXT) {
                        if (SessionStore.isActive) RemoteCommands.stop(activity)
                        device.forget()
                        onChange()
                    },
                    if (state.link == LinkedDevice.Link.CONNECTED) {
                        context.makeButton(context.getString(R.string.check_short), R.drawable.ic_play, Kind.TONAL) { gate.run(needsBluetooth = true) { RemoteCommands.start(activity, pattern(activity), Origin.OTHER) } }
                    } else {
                        context.makeButton(context.getString(R.string.linked_connect), R.drawable.ic_refresh, Kind.TONAL) { gate.run(needsBluetooth = true) { device.address?.let { device.connect(it, device.name) } } }
                    },
                    top = 4,
                )
            }
        }
        state.problem?.let { text(it, tint = androidx.appcompat.R.attr.colorError, top = 10) }
        button(
            context.getString(if (state.scanning) R.string.linked_searching else R.string.linked_search),
            R.drawable.ic_stat_remote, if (device.address == null) Kind.FILLED else Kind.TONAL, top = 12,
        ) { if (state.scanning) device.stopScan() else gate.run(needsBluetooth = true) { device.startScan() } }
        val shown = if (showAll) state.found else state.found.filter { it.known }
        for (f in shown) {
            row(R.drawable.ic_stat_remote, f.name ?: context.getString(R.string.linked_unnamed), context.getString(if (f.signal > -65) R.string.linked_near else R.string.linked_far)) {
                device.connect(f.address, f.name)
            }
        }
        val hidden = state.found.count { !it.known }
        if (hidden > 0) button(context.getString(if (showAll) R.string.linked_show_known else R.string.linked_show_all, hidden), kind = Kind.TEXT, top = 0) { onShowAll() }
        if (state.scanning || state.found.isNotEmpty() || device.address == null) soft(context.getString(R.string.linked_tip))
    }

    private fun pattern(activity: BaseActivity) =
        ProgramSpec.Custom(activity.getString(R.string.check_title), listOf(SeqStep(2, 2), SeqStep(4, 2), SeqStep(2, 2)))

    /** Plays a short, recognisable pattern and asks whether anything happened. */
    private fun check(activity: BaseActivity, onDone: () -> Unit) {
        val prefs = Prefs(activity)
        if (!RemoteCommands.start(activity, pattern(activity), Origin.OTHER)) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.check_question)
            .setMessage(R.string.check_question_text)
            .setPositiveButton(R.string.check_yes) { _, _ ->
                prefs.deviceConfirmedAt = System.currentTimeMillis()
                RemoteCommands.stop(activity)
                onDone()
            }
            .setNegativeButton(R.string.check_no) { _, _ ->
                prefs.deviceConfirmedAt = 0
                RemoteCommands.stop(activity)
                onDone()
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.check_help_title)
                    .setMessage(R.string.check_help)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.check_phone) { _, _ ->
                        prefs.playOn = PlayOn.PHONE
                        onDone()
                    }
                    .show()
            }
            .setCancelable(false)
            .show()
    }
}
