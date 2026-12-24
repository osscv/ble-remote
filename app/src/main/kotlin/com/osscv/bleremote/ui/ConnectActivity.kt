package com.osscv.bleremote.ui

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanAccess
import com.osscv.bleremote.core.QrCode
import com.osscv.bleremote.share.WifiShare
import kotlinx.coroutines.launch
import com.google.android.material.R as M

/** Letting people on the same Wi-Fi control this phone from their browser. */
class ConnectActivity : ScreenActivity(R.string.connect_title) {

    private var shown: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { WifiShare.state.collect { draw(it) } }
        }
    }

    override fun render() {
        shown = null
        draw(WifiShare.state.value)
    }

    private fun draw(state: WifiShare.State?) {
        // Built again only when something visible changed, not on every tick.
        val now = SystemClock.elapsedRealtime()
        val people = state?.guests?.map { Triple(it.id, it.name, now - it.lastSeenMs < LanAccess.ONLINE_MS) }
        val key = listOf(state?.url, state?.pin, state?.held, people)
        if (key == shown) return
        shown = key
        content.removeAllViews()
        if (state == null) off() else on(state, people.orEmpty())
    }

    private fun off() {
        content.card(top = 8, padding = 20) {
            addView(badge(R.drawable.ic_wifi, size = 56))
            text(getString(R.string.connect_off_title), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.connect_off_text), top = 6)
            button(getString(R.string.connect_on), R.drawable.ic_wifi, top = 18) { gate.run(needsBluetooth = false) { RemoteCommands.share(context, true) } }
        }
        content.card(top = 10, padding = 12) {
            row(R.drawable.ic_phone, getString(R.string.join_title), getString(R.string.join_row_text)) { startActivity(Intent(context, JoinActivity::class.java)) }
        }
        limit()
        content.header(getString(R.string.connect_rules), top = 16)
        content.card(top = 2) {
            soft(getString(R.string.connect_rules_text), top = 0)
        }
    }

    private fun on(state: WifiShare.State, people: List<Triple<Int, String, Boolean>>) {
        val url = state.url
        if (state.held) {
            content.card(top = 8, fill = M.attr.colorErrorContainer) {
                text(getString(R.string.connect_held), M.attr.textAppearanceTitleMedium, M.attr.colorOnErrorContainer)
                text(getString(R.string.connect_held_text), tint = M.attr.colorOnErrorContainer, top = 2)
                button(getString(R.string.connect_allow), R.drawable.ic_check) { RemoteCommands.share(context, true) }
            }
        }
        content.card(top = 8, padding = 20) {
            if (url == null) {
                text(getString(R.string.connect_no_wifi), M.attr.textAppearanceTitleLarge)
                soft(getString(R.string.connect_no_wifi_text))
            } else {
                text(getString(R.string.connect_steps), M.attr.textAppearanceTitleMedium)
                QrCode.encode(url)?.let { code ->
                    val view = QrView(context, code)
                    add(view, top = 12, width = dp(196), height = dp(196))
                    (view.layoutParams as android.widget.LinearLayout.LayoutParams).gravity = android.view.Gravity.CENTER_HORIZONTAL
                }
                val address = text(url, M.attr.textAppearanceTitleLarge, top = 12)
                address.gravity = android.view.Gravity.CENTER
                address.setTextIsSelectable(true)
                soft(getString(R.string.connect_pin), top = 10).gravity = android.view.Gravity.CENTER
                val pin = text(state.pin.chunked(3).joinToString(" "), M.attr.textAppearanceDisplaySmall)
                pin.gravity = android.view.Gravity.CENTER
                pin.typeface = android.graphics.Typeface.MONOSPACE
                pin.contentDescription = state.pin.toList().joinToString(" ")
            }
            buttons(
                makeButton(getString(R.string.connect_send), R.drawable.ic_share, Kind.TONAL) {
                    if (url != null) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, getString(R.string.connect_message, url)), null))
                }.also { it.isEnabled = url != null },
                makeButton(getString(R.string.connect_off), R.drawable.ic_close, Kind.OUTLINED) { RemoteCommands.share(context, false) },
                top = 16,
            )
        }
        content.header(getString(R.string.connect_people), top = 16)
        content.card(top = 2, padding = 10) {
            if (people.isEmpty()) soft(getString(R.string.connect_nobody), top = 0)
            for ((id, name, online) in people) {
                row(R.drawable.ic_person, name, getString(if (online) R.string.connect_online else R.string.connect_away), makeButton(getString(R.string.remove), kind = Kind.TEXT) { remove(id) })
            }
        }
        limit()
    }

    private fun remove(id: Int) = WifiShare.current?.remove(id) ?: Unit

    private fun limit() {
        content.header(getString(R.string.connect_limit), top = 16)
        content.card(top = 2) {
            val value = text(prefs.modeNames.mode(prefs.shareMaxLevel), M.attr.textAppearanceTitleMedium)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, prefs.shareMaxLevel.toFloat(), getString(R.string.connect_limit)) {
                prefs.shareMaxLevel = it.toInt()
                value.text = prefs.modeNames.mode(it.toInt())
            }
            soft(getString(R.string.connect_limit_text), top = 0)
        }
    }
}

/** Draws a QR code, always dark on light so cameras read it in dark mode too. */
class QrView(context: android.content.Context, private val code: Array<BooleanArray>) : android.view.View(context) {
    private val paint = android.graphics.Paint()

    init {
        contentDescription = context.getString(R.string.connect_qr)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val cells = code.size + 8
        val cell = minOf(width, height) / cells
        val offset = (minOf(width, height) - cell * cells) / 2 + cell * 4
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), context.dp(12).toFloat(), context.dp(12).toFloat(), paint)
        paint.color = 0xFF101217.toInt()
        for (y in code.indices) for (x in code.indices) {
            if (code[y][x]) canvas.drawRect((offset + x * cell).toFloat(), (offset + y * cell).toFloat(), (offset + (x + 1) * cell).toFloat(), (offset + (y + 1) * cell).toFloat(), paint)
        }
    }
}
