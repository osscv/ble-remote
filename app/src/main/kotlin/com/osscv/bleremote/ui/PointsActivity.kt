package com.osscv.bleremote.ui

import android.widget.LinearLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.R as M
import com.osscv.bleremote.R
import com.osscv.bleremote.ble.LinkedDevice
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.control.points
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.Point
import com.osscv.bleremote.core.PointRule
import com.osscv.bleremote.core.PointSetting
import com.osscv.bleremote.core.Points
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.ui.DeviceSheet.finder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Two devices at once, the parts of each, and what every one of them makes of the level that plays. */
class PointsActivity : ScreenActivity(R.string.points_title) {

    private var showAll = false
    private var adding = false
    private val first by lazy { LinkedDevice.get(this) }
    private val second by lazy { LinkedDevice.second(this) }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(first.state, second.state) { a, b -> a to b }.drop(1).collect { render() }
            }
        }
    }

    override fun onStop() {
        second.stopScan()
        super.onStop()
    }

    override fun render() {
        gate.lookingForSecond = adding
        content.removeAllViews()
        content.apply {
            soft(getString(R.string.points_intro), top = 0)
            if (prefs.playOn == PlayOn.PHONE) {
                card { row(R.drawable.ic_phone, getString(R.string.status_phone), getString(R.string.points_phone_only)) { DeviceSheet.show(this@PointsActivity, gate) { render() } } }
                return
            }
            firstDevice()
            secondDevice()
            pointList(points(context, prefs))
        }
    }

    private fun LinearLayout.firstDevice() {
        header(getString(R.string.points_first), top = 16)
        card(top = 2, padding = 12) {
            val status = DeviceSheet.status(this@PointsActivity)
            row(status.icon, status.title, status.detail) { DeviceSheet.show(this@PointsActivity, gate) { render() } }
            val broadcast = prefs.deviceKind == DeviceKind.BROADCAST
            when {
                broadcast -> switchRow(R.drawable.ic_points, getString(R.string.points_split_channels), getString(R.string.points_split_channels_text), prefs.splitFirst) { split(true, it) }
                first.hasSecondPart -> switchRow(R.drawable.ic_points, getString(R.string.points_split), getString(R.string.points_split_text), prefs.splitFirst) { split(true, it) }
                first.connected -> soft(getString(R.string.points_one_part))
            }
        }
    }

    private fun LinearLayout.secondDevice() {
        header(getString(R.string.points_second), top = 16)
        if (second.address == null && !adding) {
            card(top = 2, padding = 12) {
                row(R.drawable.ic_add, getString(R.string.points_add), getString(R.string.points_add_text)) {
                    adding = true
                    render()
                }
            }
            return
        }
        card(top = 2, padding = 12) {
            finder(this@PointsActivity, gate, second, showAll, { showAll = !showAll; render() }) {
                if (second.address == null) prefs.splitSecond = false
                adding = second.address == null && adding
                render()
            }
            if (second.hasSecondPart) switchRow(R.drawable.ic_points, getString(R.string.points_split), getString(R.string.points_split_text), prefs.splitSecond) { split(false, it) }
        }
    }

    private fun split(ofFirst: Boolean, on: Boolean) {
        // What plays now was sent to other points; start clean.
        if (SessionStore.isActive) RemoteCommands.stop(this)
        if (ofFirst) prefs.splitFirst = on else prefs.splitSecond = on
        content.post { render() }
    }

    private fun LinearLayout.pointList(all: List<Point>) {
        if (all.size < 2) return
        header(getString(R.string.points_together), top = 16)
        soft(getString(R.string.points_together_text), top = 0)
        val settings = prefs.points
        val others = all.drop(1)
        // One tap sets every point but the first; "turns" needs all of them.
        suggestions(listOf(PointRule.SAME, PointRule.OPPOSITE, PointRule.ECHO, PointRule.TURNS).map { it.label to it }, top = 8) { rule ->
            val next = settings.toMutableMap()
            for (p in all) next[p] = (settings[p] ?: PointSetting()).copy(rule = if (p in others || rule == PointRule.TURNS) rule else PointRule.SAME)
            save(next)
        }
        for (p in all) point(p)
        button(getString(R.string.points_live), R.drawable.ic_touch, Kind.TONAL, top = 16) {
            prefs.liveSource = LiveActivity.POINTS
            startActivity(android.content.Intent(context, LiveActivity::class.java))
        }
    }

    private fun LinearLayout.point(p: Point) = card(top = 12) {
        val s = prefs.points[p] ?: PointSetting()
        val name = Points.name(p, prefs.points)
        fun put(change: (PointSetting) -> PointSetting) {
            val now = prefs.points
            prefs.points = now + (p to change(now[p] ?: PointSetting()).safe())
        }
        // The slider is still under the finger, so only its caption changes.
        fun level(caption: Int, about: Int, value: Int, change: (PointSetting, Int) -> PointSetting) {
            val label = text(getString(caption, prefs.modeNames.mode(value)), M.attr.textAppearanceTitleSmall, top = 10)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, value.toFloat(), getString(about)) { v ->
                put { change(it, v.toInt()) }
                label.text = getString(caption, prefs.modeNames.mode(v.toInt()))
            }
        }
        header(name, getString(R.string.points_try), R.drawable.ic_play, top = 0) { tryPoint(p) }
        choice(PointRule.entries.map { it.label to it }, s.rule, top = 4) { rule ->
            put { it.copy(rule = rule) }
            content.post { render() }
        }
        soft(s.rule.about, top = 4)
        if (s.rule == PointRule.OWN) level(R.string.points_own, R.string.points_own_label, s.own) { it, v -> it.copy(own = v) }
        if (s.rule != PointRule.OFF) level(R.string.points_max, R.string.points_max_label, s.max) { it, v -> it.copy(max = v) }
        button(getString(R.string.points_rename), R.drawable.ic_edit, Kind.TEXT, top = 4) {
            Dialogs.text(this@PointsActivity, getString(R.string.points_rename), name, getString(R.string.points_name), PointSetting.MAX_NAME) { new ->
                put { it.copy(name = if (new == p.label) "" else new) }
                render()
            }
        }
    }

    private fun save(next: Map<Point, PointSetting>) {
        prefs.points = next
        content.post { render() }
    }

    /** Plays only this point, softly and briefly, so the person can tell which one it is. */
    private fun tryPoint(p: Point) = gate.run(needsBluetooth = true) {
        val all = points(this, prefs)
        val levels = all.map { if (it == p) TRY_LEVEL else 0 }
        val session = RemoteCommands.open(this, ProgramSpec.Live(Command.mode(TRY_LEVEL).code, Points.name(p, prefs.points), levels), Origin.OTHER)
        content.postDelayed({ if (SessionStore.gate.mayContinue(session)) RemoteCommands.stop(this) }, TRY_MS)
    }

    private companion object {
        const val TRY_LEVEL = 3
        const val TRY_MS = 3_000L
    }
}
