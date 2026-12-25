package com.osscv.bleremote.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanClient
import com.osscv.bleremote.core.LanState
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.core.RelayLink
import com.osscv.bleremote.core.ShareMode
import com.osscv.bleremote.data.SecretStore
import com.osscv.bleremote.share.Joined
import com.osscv.bleremote.share.NearbyPhone
import com.osscv.bleremote.share.NearbySearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.R as M

/**
 * Controls another phone that lets others in: on the same Wi-Fi, or from anywhere with the
 * link from its owner. Also for a TV, tablet or computer without its own way to reach the
 * device. This phone's own device can play along (two-way sync). STOP here stops both.
 */
class JoinActivity : BaseActivity() {

    private val gate = CommandGate(this)
    private lateinit var content: LinearLayout
    private lateinit var stop: StopButton
    private lateinit var search: NearbySearch
    private var phones: LinearLayout? = null
    private var nearby: List<NearbyPhone> = emptyList()

    private var grid: ModeGrid? = null
    private var titleView: TextView? = null
    private var detailView: TextView? = null
    private var clockView: TextView? = null
    private var problemView: TextView? = null
    private var line: LineCard? = null
    private var steps: List<MaterialButton> = emptyList()
    private var parts: List<Slider> = emptyList()
    private var partsTouchedMs = 0L
    private var chatButton: MaterialButton? = null
    private var readUntil = 0
    private var shown: Any? = null

    /** What the layout depends on; anything else is only filled in. */
    private var layout: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_screen)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setTitle(R.string.join_title)
            setNavigationOnClickListener { finish() }
        }
        findViewById<View>(R.id.now_playing_card).visibility = View.GONE
        content = findViewById(R.id.screen_content)
        stop = findViewById(R.id.stop_button)
        stop.setOnClickListener {
            it.stopTap()
            stopBoth()
        }
        search = NearbySearch(this) {
            nearby = it
            showPhones()
        }
        render()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { Joined.view.collect { show(it) } }
        }
    }

    override fun onStart() {
        super.onStart()
        search.start()
        Joined.watchers++
    }

    override fun onStop() {
        Joined.watchers--
        search.stop()
        super.onStop()
    }

    // --- Before joining ---

    private fun render() {
        shown = null
        content.removeAllViews()
        if (Joined.client?.joined == true) connected() else joinForm()
    }

    private fun joinForm() {
        layout = null
        content.keepScreenOn = false
        stop.state = StopButton.State.IDLE
        content.card(top = 8) {
            addView(badge(R.drawable.ic_phone, size = 56))
            text(getString(R.string.join_intro), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.join_intro_text), top = 6)
        }
        content.header(getString(R.string.join_found), top = 16)
        phones = content.card(top = 2) {}.getChildAt(0) as LinearLayout
        showPhones()
        content.header(getString(R.string.join_far), top = 16)
        content.card(top = 2) {
            val last = SecretStore(context).read(SecretStore.JOIN_LINK)?.let(RelayLink::parse)
            if (last != null) row(R.drawable.ic_link, getString(R.string.join_last), last.server.substringAfter("://")) { join(last.text) }
            row(R.drawable.ic_edit, getString(R.string.join_link), getString(R.string.join_link_text)) {
                Dialogs.paste(context, getString(R.string.join_link)) { join(it) }
            }
        }
        content.button(getString(R.string.join_address), R.drawable.ic_wifi, Kind.TONAL, top = 12) {
            Dialogs.text(this, getString(R.string.join_address), prefs.joinAddress, getString(R.string.join_address_hint), max = 200) { join(it) }
        }
    }

    /** [typed]: an address on the same Wi-Fi, or the link for joining from anywhere. */
    private fun join(typed: String) {
        val link = RelayLink.parse(typed)
        val phone = if (link != null) LanClient(link) else LanClient.parse(typed)
        if (phone == null) {
            Dialogs.message(this, getString(R.string.join_title), getString(if ('#' in typed || typed.startsWith("https")) R.string.join_link_wrong else R.string.join_address_wrong))
            return
        }
        if (link != null) SecretStore(this).write(SecretStore.JOIN_LINK, link.text) else prefs.joinAddress = typed.trim()
        askPin(phone, phone.host)
    }

    private fun showPhones() {
        val list = phones ?: return
        if (Joined.client?.joined == true) return
        list.removeAllViews()
        if (nearby.isEmpty()) list.soft(getString(R.string.join_searching), top = 0)
        nearby.forEach { phone -> list.row(R.drawable.ic_phone, phone.name, phone.client.host) { askPin(phone.client, phone.name) } }
    }

    private fun askPin(phone: LanClient, name: String) {
        Dialogs.pin(this, getString(R.string.join_pin, name), getString(R.string.join_connect)) { pin ->
            lifecycleScope.launch {
                val problem = withContext(Dispatchers.IO) { Joined.attempt { phone.join(pin, if (Build.MODEL.isNullOrBlank()) getString(R.string.join_me) else Build.MODEL.take(24)) } }
                if (problem != null) {
                    Dialogs.message(this@JoinActivity, name, problem)
                    return@launch
                }
                readUntil = 0
                Joined.connected(this@JoinActivity, phone)
                render()
            }
        }
    }

    // --- Connected ---

    private fun connected() {
        val view = Joined.view.value
        val s = view.state
        layout = layoutOf(view)
        content.keepScreenOn = true
        content.card(top = 8, fill = M.attr.colorPrimaryContainer) {
            titleView = text(getString(R.string.join_connecting), M.attr.textAppearanceHeadlineSmall, M.attr.colorOnPrimaryContainer)
            detailView = text("", tint = M.attr.colorOnPrimaryContainer, top = 2)
            clockView = text("", M.attr.textAppearanceTitleLarge, M.attr.colorOnPrimaryContainer, top = 4)
        }
        content.buttons(
            makeButton(getString(R.string.party_chat), R.drawable.ic_chat, Kind.TONAL) { chat() }.also { chatButton = it },
            makeButton(getString(if (s?.call == true) R.string.call_join else R.string.call_title), R.drawable.ic_camera, Kind.TONAL) {
                if (Joined.view.value.state?.call == true) CallActivity.open(this, joined = true) else Dialogs.message(this, getString(R.string.call_title), getString(R.string.call_not_yet))
            },
            top = 8,
        )
        problemView = content.text("", tint = androidx.appcompat.R.attr.colorError, top = 8)
        problemView?.visibility = View.GONE
        if (s?.mode == ShareMode.WATCH) content.card(top = 8, fill = M.attr.colorSecondaryContainer) { text(getString(R.string.join_watch), tint = M.attr.colorOnSecondaryContainer) }
        if (s?.mode == ShareMode.SYNC) follow(view.following)
        line = null
        if (s?.turns == true) {
            content.header(getString(R.string.party_line), top = 16)
            val card = content.card(top = 2) {}.getChildAt(0) as LinearLayout
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            card.add(list)
            line = LineCard(list, onEnd = { l -> Joined.send { it.leaveTurn(l.id) } })
            if (s.line.none { it.mine }) card.button(getString(if (s.line.isEmpty()) R.string.party_take else R.string.party_get_in_line), R.drawable.ic_group, Kind.TONAL, top = 8) { Joined.send { it.turn() } }
        }
        content.header(getString(R.string.join_modes), top = 16)
        val modes = GridLayout(this).apply { columnCount = 3 }
        content.add(modes, top = 2)
        // The space around each button must not push the outer ones in.
        val gap = resources.getDimensionPixelSize(R.dimen.mode_button_margin)
        (modes.layoutParams as LinearLayout.LayoutParams).run {
            marginStart = -gap
            marginEnd = -gap
        }
        grid = ModeGrid(modes, { level(it) }, {})
        steps = listOf(
            makeButton(getString(R.string.guide_less), kind = Kind.TONAL) { step(-1) },
            makeButton(getString(R.string.guide_pause), kind = Kind.TONAL) { level(0) },
            makeButton(getString(R.string.guide_more), kind = Kind.TONAL) { step(1) },
        )
        content.buttons(*steps.toTypedArray(), top = 6)
        parts = emptyList()
        if (s != null && s.points.size > 1) {
            content.header(getString(R.string.join_parts), top = 16)
            content.card(top = 2) {
                parts = s.points.map { p ->
                    text(p.name, M.attr.textAppearanceTitleMedium, top = 4)
                    slider(0f, s.maxLevel.toFloat(), 1f, p.level.toFloat().coerceAtMost(s.maxLevel.toFloat()), p.name) {
                        partsTouchedMs = System.currentTimeMillis()
                        val levels = parts.map { it.value.toInt() }
                        Joined.send { it.levels(levels) }
                    }
                }
            }
        }
        if (view.items.isNotEmpty()) {
            content.header(getString(R.string.join_scenes), top = 16)
            content.card(top = 2) {
                view.items.forEach { item -> row(R.drawable.ic_play, item.title, item.length) { Joined.send { it.play(item.id) } } }
            }
        }
        content.button(getString(R.string.join_leave), R.drawable.ic_close, Kind.TEXT, top = 12) {
            Joined.leave()
            Joined.seen()
            render()
        }
        fill(view)
    }

    /** Two-way: this phone's own device does what the other one does, up to a level chosen here. */
    private fun follow(on: Boolean) = content.card(top = 8) {
        switchRow(R.drawable.ic_sync, getString(R.string.join_along), getString(R.string.join_along_text), on) { want ->
            if (want) gate.run(needsBluetooth = true) { Joined.follow(true) } else Joined.follow(false)
        }
        val value = soft(getString(R.string.join_along_max, prefs.modeNames.mode(prefs.followMaxLevel)), top = 6)
        slider(1f, Command.MODE_COUNT.toFloat(), 1f, prefs.followMaxLevel.toFloat(), getString(R.string.join_along)) {
            prefs.followMaxLevel = it.toInt()
            value.text = getString(R.string.join_along_max, prefs.modeNames.mode(it.toInt()))
        }
    }

    private fun layoutOf(v: Joined.View) = v.state?.let { s -> listOf(v.items.size, s.mode, s.turns, s.points.size, s.maxLevel, s.call, v.following, s.line.isEmpty(), s.line.any { it.mine }) }

    private fun show(v: Joined.View) {
        if (v.ended) {
            Joined.seen()
            render()
            v.problem?.let { Dialogs.message(this, getString(R.string.join_title), it) }
            return
        }
        if (Joined.client?.joined != true) return
        if (layoutOf(v) != layout) return render()
        fill(v)
    }

    private fun fill(v: Joined.View) {
        problemView?.text = v.problem
        problemView?.visibility = if (v.problem == null) View.GONE else View.VISIBLE
        val s: LanState = v.state ?: return
        line?.show(s.line)
        val unread = (s.said - readUntil).coerceAtLeast(0)
        chatButton?.text = if (unread > 0) getString(R.string.party_chat_new, unread) else getString(R.string.party_chat)
        if (s == shown) return
        shown = s
        titleView?.text = s.title
        detailView?.text = if (s.held) getString(R.string.join_held) else s.detail.orEmpty()
        clockView?.text = listOfNotNull(s.clock, s.clockLabel).joinToString(" ")
        clockView?.visibility = if (s.clock == null) View.GONE else View.VISIBLE
        grid?.setNames(ModeNames(s.names.mapIndexed { i, n -> i + 1 to n }.toMap()))
        grid?.limit(if (s.canControl) s.maxLevel else 0)
        grid?.setActive(s.level?.takeIf { it > 0 })
        steps.forEach { it.isEnabled = s.canControl }
        parts.forEachIndexed { i, slider ->
            slider.isEnabled = s.canControl
            // The finger wins over what is still on its way.
            if (System.currentTimeMillis() - partsTouchedMs > 1_500) slider.value = s.points[i].level.toFloat().coerceIn(slider.valueFrom, slider.valueTo)
        }
        stop.state = when (s.kind) {
            "idle" -> StopButton.State.IDLE
            "stopping" -> StopButton.State.STOPPING
            else -> StopButton.State.PLAYING
        }
    }

    private fun chat() = PartyChatSheet.show(
        this,
        me = { Joined.view.value.state?.you ?: -99 },
        load = { after -> withContext(Dispatchers.IO) { runCatching { Joined.client?.messages(after) }.getOrNull() }.also { readUntil = Joined.view.value.state?.said ?: readUntil } },
        send = { text -> withContext(Dispatchers.IO) { runCatching { Joined.client?.say(text) }.getOrNull() } != null },
        stop = ::stopBoth,
    )

    private fun step(by: Int) {
        val s = Joined.view.value.state
        val now = s?.level ?: 0
        level((now + by).coerceIn(if (now == 0) 0 else 1, s?.maxLevel ?: Command.MODE_COUNT))
    }

    private fun level(level: Int) = Joined.send { it.level(level) }

    private fun stopBoth() {
        if (SessionStore.isActive) RemoteCommands.stop(this)
        Joined.follow(false)
        Joined.stop { if (!isFinishing) Dialogs.message(this, getString(R.string.stop), getString(R.string.join_stop_failed)) }
    }

    override fun onStopKey(): Boolean {
        stopBoth()
        return true
    }

    override fun onLevelKey(level: Int): Boolean {
        if (Joined.client?.joined != true) return false
        level(level)
        return true
    }
}
