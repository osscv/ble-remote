package com.osscv.bleremote.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanAccess
import com.osscv.bleremote.core.PartyChat
import com.osscv.bleremote.core.QrCode
import com.osscv.bleremote.core.QueueLine
import com.osscv.bleremote.core.RelayHost
import com.osscv.bleremote.core.ShareMode
import com.osscv.bleremote.share.Servers
import com.osscv.bleremote.share.SharedSession
import kotlinx.coroutines.launch
import com.google.android.material.R as M

/**
 * Letting others in: people on the same Wi-Fi, people anywhere through the person's own
 * server, or another AI. Shows who is there, whose turn it is, and what they may do.
 */
class ConnectActivity : ScreenActivity(R.string.connect_title) {

    private var shown: Any? = null
    private var line: LineCard? = null

    /** Which address is shown when there are two. */
    private var anywhere = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        anywhere = savedInstanceState?.getBoolean(STATE_ANYWHERE) ?: (prefs.shareServer != null)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { SharedSession.state.collect { draw(it) } }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ANYWHERE, anywhere)
    }

    override fun render() {
        shown = null
        draw(SharedSession.state.value)
    }

    private fun draw(state: SharedSession.State?) {
        // Built again only when something visible changed, not on every tick.
        val now = SystemClock.elapsedRealtime()
        val people = state?.guests?.map { Triple(it.id, it.name, now - it.lastSeenMs < LanAccess.ONLINE_MS) }
        val key = state?.let { listOf(it.url, it.link, it.server, it.pin, it.held, it.mode, it.turns, it.question, it.call, it.lockedMinutes, it.mcp?.first, it.line.isEmpty(), it.aiPlayers, people, anywhere) }
        if (key != shown || key == null && content.childCount == 0) {
            shown = key
            line = null
            content.removeAllViews()
            if (state == null) off() else on(state, people.orEmpty())
        }
        if (state != null) line?.show(state.line)
    }

    private fun changed() {
        SharedSession.current?.apply()
        render()
    }

    // --- Off ---

    private fun off() {
        val way = prefs.shareWifi || prefs.shareServer != null || prefs.mcpOn
        content.card(top = 8, padding = 20) {
            addView(badge(R.drawable.ic_group, size = 56))
            text(getString(R.string.connect_off_title), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.connect_off_text), top = 6)
            button(getString(R.string.connect_on), R.drawable.ic_wifi, top = 18) { gate.run(needsBluetooth = false) { RemoteCommands.share(context, true) } }.isEnabled = way
            if (!way) soft(getString(R.string.connect_no_way), top = 8)
        }
        ways()
        rules()
        content.header(getString(R.string.connect_other_way), top = 16)
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_phone, getString(R.string.join_title), getString(R.string.join_row_text)) { startActivity(Intent(context, JoinActivity::class.java)) }
        }
        content.header(getString(R.string.connect_rules), top = 16)
        content.card(top = 2) { soft(getString(R.string.connect_rules_text), top = 0) }
    }

    /** How others get in. */
    private fun ways() {
        content.header(getString(R.string.connect_ways), top = 16)
        content.card(top = 2, padding = 12) {
            switchRow(R.drawable.ic_wifi, getString(R.string.connect_way_wifi), getString(R.string.connect_way_wifi_text), prefs.shareWifi) {
                prefs.shareWifi = it
                changed()
            }
            val server = prefs.shareServer
            row(R.drawable.ic_server, getString(R.string.connect_way_server), server?.let { getString(R.string.connect_way_server_on, it.name) } ?: getString(R.string.connect_way_server_text)) {
                startActivity(Intent(context, ServersActivity::class.java))
            }
            row(R.drawable.ic_auto_awesome, getString(R.string.mcp_title), getString(if (prefs.mcpOn) R.string.mcp_row_on else R.string.mcp_row_text)) {
                startActivity(Intent(context, McpActivity::class.java))
            }
        }
    }

    /** What the others may do. */
    private fun rules() {
        content.header(getString(R.string.connect_may), top = 16)
        content.card(top = 2) {
            val about = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            choice(ShareMode.entries.map { it.label to it }, prefs.shareMode, top = 0) {
                prefs.shareMode = it
                changed()
            }
            about.soft(prefs.shareMode.about, top = 6)
            add(about)
            if (prefs.shareMode != ShareMode.WATCH) {
                divider()
                switchRow(R.drawable.ic_group, getString(R.string.party_turns), getString(R.string.party_turns_text), prefs.shareTurns) {
                    prefs.shareTurns = it
                    changed()
                }
                if (prefs.shareTurns) {
                    soft(getString(R.string.party_turn_length), top = 6)
                    choice(listOf(30, 60, 120, 300, 600).map { (if (it < 60) getString(R.string.party_seconds, it) else getString(R.string.party_minutes, it / 60)) to it }, prefs.turnSeconds) {
                        prefs.turnSeconds = it
                        SharedSession.current?.apply()
                    }
                }
            }
        }
        if (prefs.shareMode == ShareMode.WATCH) return
        content.header(getString(R.string.connect_limit), top = 16)
        content.card(top = 2) {
            val value = text(prefs.modeNames.mode(prefs.shareMaxLevel), M.attr.textAppearanceTitleMedium)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, prefs.shareMaxLevel.toFloat(), getString(R.string.connect_limit)) {
                prefs.shareMaxLevel = it.toInt()
                value.text = prefs.modeNames.mode(it.toInt())
                SharedSession.current?.apply()
            }
            soft(getString(R.string.connect_limit_text), top = 0)
        }
    }

    // --- On ---

    private fun on(state: SharedSession.State, people: List<Triple<Int, String, Boolean>>) {
        if (state.held) {
            content.card(top = 8, fill = M.attr.colorErrorContainer) {
                text(getString(R.string.connect_held), M.attr.textAppearanceTitleMedium, M.attr.colorOnErrorContainer)
                text(getString(R.string.connect_held_text), tint = M.attr.colorOnErrorContainer, top = 2)
                button(getString(R.string.connect_allow), R.drawable.ic_check) { RemoteCommands.share(context, true) }
            }
        }
        state.question?.let { content.question(it) }
        if (state.lockedMinutes > 0) {
            content.card(top = 8, fill = M.attr.colorErrorContainer) {
                text(getString(R.string.connect_locked), M.attr.textAppearanceTitleMedium, M.attr.colorOnErrorContainer)
                text(
                    resources.getQuantityString(R.plurals.connect_locked_text, state.wrongPins, state.wrongPins, getString(R.string.party_minutes, state.lockedMinutes)),
                    tint = M.attr.colorOnErrorContainer, top = 2,
                )
                button(getString(R.string.connect_unlock), R.drawable.ic_check) { SharedSession.current?.unlock() }
            }
        }
        address(state)
        content.card(top = 10, padding = 14) {
            buttons(
                makeButton(getString(R.string.party_chat), R.drawable.ic_chat, Kind.TONAL) { chat() },
                makeButton(getString(R.string.call_title), R.drawable.ic_camera, Kind.TONAL) { CallActivity.open(context, joined = false) },
                top = 0,
            )
            soft(getString(R.string.call_text), top = 8)
        }
        content.header(getString(R.string.connect_people), top = 16)
        content.card(top = 2, padding = 10) {
            if (people.isEmpty() && state.mcp == null) soft(getString(R.string.connect_nobody), top = 0)
            for ((id, name, online) in people) {
                row(R.drawable.ic_person, name, getString(if (online) R.string.connect_online else R.string.connect_away), makeButton(getString(R.string.remove), kind = Kind.TEXT) {
                    SharedSession.current?.remove(id)
                    android.widget.Toast.makeText(context, getString(R.string.connect_removed, name), android.widget.Toast.LENGTH_LONG).show()
                })
            }
            state.mcp?.let { (name, seen) ->
                row(R.drawable.ic_auto_awesome, name, if (seen == 0L) getString(R.string.mcp_waiting) else getString(R.string.mcp_seen, android.text.format.DateUtils.getRelativeTimeSpanString(seen))) {
                    startActivity(Intent(context, McpActivity::class.java))
                }
            }
        }
        if (state.turns) {
            content.header(getString(R.string.party_line), top = 16)
            val card = content.card(top = 2, padding = 10) {}.getChildAt(0) as LinearLayout
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.add(list)
            line = LineCard(list, onTap = ::wish)
            card.buttons(
                makeButton(getString(R.string.party_skip), kind = Kind.TONAL) { SharedSession.current?.skip() }.also { it.isEnabled = state.line.isNotEmpty() },
                makeButton(getString(R.string.party_ai_add), R.drawable.ic_auto_awesome, Kind.TONAL) { addPlayer(state) },
                top = 8,
            )
        }
        ways()
        rules()
    }

    private fun address(state: SharedSession.State) {
        val both = prefs.shareWifi && state.link != null
        val far = state.link != null && (anywhere || !prefs.shareWifi)
        if (!prefs.shareWifi && state.link == null) return
        content.card(top = 8, padding = 20) {
            if (both) {
                choice(listOf(getString(R.string.connect_way_wifi) to false, getString(R.string.connect_way_server) to true), far, top = 0) {
                    anywhere = it
                    render()
                }
            }
            val url = if (far) state.link else state.url
            when {
                far && state.server != RelayHost.State.ONLINE -> {
                    text(getString(serverText(state.server)), M.attr.textAppearanceTitleMedium, top = if (both) 12 else 0)
                    soft(getString(R.string.server_check))
                    button(getString(R.string.server_title), R.drawable.ic_server, Kind.TONAL) { startActivity(Intent(context, ServersActivity::class.java)) }
                }
                url == null -> {
                    text(getString(R.string.connect_no_wifi), M.attr.textAppearanceTitleLarge, top = if (both) 12 else 0)
                    soft(getString(R.string.connect_no_wifi_text))
                }
                else -> {
                    text(getString(if (far) R.string.connect_steps_far else R.string.connect_steps), M.attr.textAppearanceTitleMedium, top = if (both) 12 else 0)
                    QrCode.encode(url)?.let { code ->
                        val view = QrView(context, code)
                        add(view, top = 12, width = dp(196), height = dp(196))
                        (view.layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
                    }
                    val shown = text(if (far) url.substringBefore('#').substringAfter("://").removeSuffix("/") else url, M.attr.textAppearanceTitleLarge, top = 12)
                    shown.gravity = Gravity.CENTER
                    shown.setTextIsSelectable(!far)
                    soft(getString(R.string.connect_pin), top = 10).gravity = Gravity.CENTER
                    val pin = text(state.pin.chunked(3).joinToString(" "), M.attr.textAppearanceDisplaySmall)
                    pin.gravity = Gravity.CENTER
                    pin.typeface = Typeface.MONOSPACE
                    pin.contentDescription = state.pin.toList().joinToString(" ")
                    if (far) soft(getString(R.string.connect_link_text), top = 8)
                }
            }
            buttons(
                makeButton(getString(R.string.connect_send), R.drawable.ic_share, Kind.TONAL) {
                    if (url != null) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, getString(if (far) R.string.connect_message_far else R.string.connect_message, url)), null))
                }.also { it.isEnabled = url != null },
                makeButton(getString(R.string.connect_off), R.drawable.ic_close, Kind.OUTLINED) { RemoteCommands.share(context, false) },
                top = 16,
            )
            if (far) button(getString(R.string.connect_new_link), R.drawable.ic_refresh, Kind.TEXT, top = 4) {
                MaterialAlertDialogBuilder(context).setTitle(R.string.connect_new_link).setMessage(R.string.connect_new_link_text)
                    .setPositiveButton(R.string.connect_new_link) { _, _ ->
                        prefs.shareServer?.let { Servers.newLink(context, it) }
                        SharedSession.current?.apply()
                    }.setNegativeButton(R.string.not_now, null).show()
            }
        }
    }

    private fun chat() = PartyChatSheet.show(
        this,
        me = { PartyChat.HOST },
        load = { SharedSession.current?.messages(it) },
        send = { text -> SharedSession.current?.say(text) != null },
        stop = { RemoteCommands.stop(this) },
    )

    private fun addPlayer(state: SharedSession.State) = PlayerSheet.show(this, state.aiPlayers.map { it.id }.toSet()) { persona ->
        gate.run(needsBluetooth = true) {
            SharedSession.current?.addPlayer(persona)?.let { Dialogs.message(this, persona.name, it) }
        }
    }

    /** What the person here can do with someone's place in the line. */
    private fun wish(l: QueueLine) {
        val share = SharedSession.current ?: return
        val player = SharedSession.state.value?.aiPlayers?.firstOrNull { l.ai && it.name == l.name }
        val options = buildList {
            if (l.now) add(getString(R.string.party_longer) to { share.extend() }) else add(getString(R.string.party_first) to { share.first(l.id); Unit })
            add(getString(if (l.now) R.string.party_skip else R.string.remove) to { if (l.now) share.skip() else share.removeWish(l.id).let {} })
            if (player != null) add(getString(R.string.party_ai_leave) to { share.removePlayer(player) })
        }
        MaterialAlertDialogBuilder(this).setTitle(l.name).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }.show()
    }

    companion object {
        private const val STATE_ANYWHERE = "anywhere"

        fun serverText(state: RelayHost.State?): Int = when (state) {
            RelayHost.State.ONLINE -> R.string.server_online
            RelayHost.State.NO_ANSWER -> R.string.server_no_answer
            RelayHost.State.WRONG_PASSWORD -> R.string.server_wrong_password
            RelayHost.State.TAKEN -> R.string.server_taken
            RelayHost.State.NOT_OURS -> R.string.server_not_ours
            RelayHost.State.CONNECTING, null -> R.string.join_connecting
        }
    }
}

/** Someone who joined, or another AI, waits for an answer. */
fun LinearLayout.question(q: com.osscv.bleremote.core.PartyQuestion, top: Int = 8) = card(top = top, fill = M.attr.colorTertiaryContainer) {
    text(q.from.ifEmpty { context.getString(R.string.question_title) }, M.attr.textAppearanceLabelLarge, M.attr.colorOnTertiaryContainer)
    text(q.text, M.attr.textAppearanceTitleMedium, M.attr.colorOnTertiaryContainer, top = 2)
    fun answer(text: String) = SharedSession.current?.answer(q.id, text) ?: Unit
    if (q.options.isNotEmpty()) suggestions(q.options.map { it to it }, top = 8) { answer(it) }
    if (q.options.isEmpty() || q.from.isNotEmpty()) button(context.getString(R.string.question_answer), R.drawable.ic_edit, Kind.TONAL, top = 8) { Dialogs.answer(context, q.text) { answer(it) } }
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
