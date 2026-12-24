package com.osscv.bleremote.ui

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LanClient
import com.osscv.bleremote.core.LanItem
import com.osscv.bleremote.core.LanState
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.share.NearbyPhone
import com.osscv.bleremote.share.NearbySearch
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import com.google.android.material.R as M

/**
 * Controls another phone on the same Wi-Fi that has Wi-Fi control switched on. Made for a
 * TV, tablet or computer without its own way to reach the device. STOP here stops both.
 */
class JoinActivity : BaseActivity() {

    private lateinit var content: LinearLayout
    private lateinit var stop: StopButton
    private lateinit var search: NearbySearch
    private var phones: LinearLayout? = null
    private var nearby: List<NearbyPhone> = emptyList()

    private var state: LanState? = null
    private var items: List<LanItem> = emptyList()
    private var grid: ModeGrid? = null
    private var titleView: android.widget.TextView? = null
    private var detailView: android.widget.TextView? = null
    private var clockView: android.widget.TextView? = null
    private var problemView: android.widget.TextView? = null
    private var shown: Any? = null

    /** One request at a time, in the order they were tapped. */
    private val line = Mutex()

    /** Counts STOPs: what was still waiting when STOP was pressed is dropped. */
    @Volatile
    private var stops = 0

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
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val c = client
                    if (c?.joined == true) ask(c) {} else delay(300)
                    delay(POLL_MS)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        search.start()
    }

    override fun onStop() {
        search.stop()
        super.onStop()
    }

    // --- Before joining ---

    private fun render() {
        shown = null
        content.removeAllViews()
        if (client?.joined == true) connected() else joinForm()
    }

    private fun joinForm() {
        content.keepScreenOn = false
        stop.state = StopButton.State.IDLE
        content.card(top = 8, padding = 20) {
            addView(badge(R.drawable.ic_phone, size = 56))
            text(getString(R.string.join_intro), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.join_intro_text), top = 6)
        }
        content.header(getString(R.string.join_found), top = 16)
        phones = content.card(top = 2, padding = 12) {}.getChildAt(0) as LinearLayout
        showPhones()
        content.button(getString(R.string.join_address), R.drawable.ic_edit, Kind.TONAL, top = 12) {
            Dialogs.text(this, getString(R.string.join_address), prefs.joinAddress, getString(R.string.join_address_hint)) { typed ->
                val phone = LanClient.parse(typed)
                if (phone == null) {
                    Dialogs.message(this, getString(R.string.join_address), getString(R.string.join_address_wrong))
                } else {
                    prefs.joinAddress = typed.trim()
                    askPin(phone, phone.host)
                }
            }
        }
    }

    private fun showPhones() {
        val list = phones ?: return
        if (client?.joined == true) return
        list.removeAllViews()
        if (nearby.isEmpty()) list.soft(getString(R.string.join_searching), top = 0)
        nearby.forEach { phone -> list.row(R.drawable.ic_phone, phone.name, phone.client.host) { askPin(phone.client, phone.name) } }
    }

    private fun askPin(phone: LanClient, name: String) {
        Dialogs.pin(this, getString(R.string.join_pin, name), getString(R.string.join_connect)) { pin ->
            lifecycleScope.launch {
                val problem = withContext(Dispatchers.IO) { attempt { phone.join(pin, if (Build.MODEL.isNullOrBlank()) getString(R.string.join_me) else Build.MODEL.take(24)) } }
                if (problem != null) {
                    Dialogs.message(this@JoinActivity, name, problem)
                    return@launch
                }
                client = phone
                items = emptyList()
                state = null
                render()
                ask(phone) { items = it.items() }
            }
        }
    }

    // --- Connected ---

    private fun connected() {
        content.keepScreenOn = true
        content.card(top = 8, padding = 18, fill = M.attr.colorPrimaryContainer) {
            titleView = text(getString(R.string.join_connecting), M.attr.textAppearanceHeadlineSmall, M.attr.colorOnPrimaryContainer)
            detailView = text("", tint = M.attr.colorOnPrimaryContainer, top = 2)
            clockView = text("", M.attr.textAppearanceTitleLarge, M.attr.colorOnPrimaryContainer, top = 4)
        }
        problemView = content.text("", tint = androidx.appcompat.R.attr.colorError, top = 8)
        problemView?.visibility = View.GONE
        val modes = GridLayout(this).apply { columnCount = 3 }
        content.add(modes, top = 8)
        grid = ModeGrid(modes, { level(it) }, {})
        content.buttons(
            makeButton(getString(R.string.guide_less), kind = Kind.TONAL) { step(-1) },
            makeButton(getString(R.string.guide_pause), kind = Kind.TONAL) { level(0) },
            makeButton(getString(R.string.guide_more), kind = Kind.TONAL) { step(1) },
            top = 6,
        )
        if (items.isNotEmpty()) {
            content.header(getString(R.string.join_scenes), top = 16)
            content.card(top = 2, padding = 12) {
                items.forEach { item -> row(R.drawable.ic_play, item.title, item.length) { send { it.play(item.id) } } }
            }
        }
        content.button(getString(R.string.join_leave), R.drawable.ic_close, Kind.TEXT, top = 12) {
            client?.leave()
            client = null
            render()
        }
        show()
    }

    private fun show() {
        val s = state ?: return
        val key = listOf(s, items.size)
        if (key == shown) return
        shown = key
        titleView?.text = s.title
        detailView?.text = if (s.held) getString(R.string.join_held) else s.detail.orEmpty()
        clockView?.text = listOfNotNull(s.clock, s.clockLabel).joinToString(" ")
        clockView?.visibility = if (s.clock == null) View.GONE else View.VISIBLE
        grid?.setNames(ModeNames(s.names.mapIndexed { i, n -> i + 1 to n }.toMap()))
        grid?.limit(if (s.held) 0 else s.maxLevel)
        grid?.setActive(s.level?.takeIf { it > 0 })
        stop.state = when (s.kind) {
            "idle" -> StopButton.State.IDLE
            "stopping" -> StopButton.State.STOPPING
            else -> StopButton.State.PLAYING
        }
    }

    private fun step(by: Int) {
        val now = state?.level ?: 0
        level((now + by).coerceIn(if (now == 0) 0 else 1, state?.maxLevel ?: Command.MODE_COUNT))
    }

    private fun level(level: Int) = send { it.level(level) }

    private fun send(action: (LanClient) -> Unit) {
        val c = client ?: return
        val before = stops
        lifecycleScope.launch { ask(c) { if (stops == before) action(it) } }
    }

    /** Runs [action] on the other phone and shows how things are there afterwards. */
    private suspend fun ask(c: LanClient, action: (LanClient) -> Unit) = line.withLock {
        val hadItems = items.size
        val problem = withContext(Dispatchers.IO) {
            val refused = attempt { action(c) }
            attempt { state = c.state() } ?: refused
        }
        if (c !== client) return@withLock
        if (!c.joined) {
            client = null
            render()
            problem?.let { Dialogs.message(this, getString(R.string.join_title), it) }
            return@withLock
        }
        if (items.size != hadItems) render() else show()
        problemView?.text = problem
        problemView?.visibility = if (problem == null) View.GONE else View.VISIBLE
    }

    private fun attempt(action: () -> Unit): String? = try {
        action()
        null
    } catch (e: LanClient.Refused) {
        e.message
    } catch (_: IOException) {
        getString(R.string.join_lost)
    } catch (_: IllegalArgumentException) {
        // Something else answered at that address.
        getString(R.string.join_lost)
    }

    private fun stopBoth() {
        if (SessionStore.isActive) RemoteCommands.stop(this)
        val c = client?.takeIf { it.joined } ?: return
        stops++
        // STOP goes out at once, not behind anything else.
        lifecycleScope.launch {
            val problem = withContext(Dispatchers.IO) { attempt { c.stop() } }
            if (problem != null) Dialogs.message(this@JoinActivity, getString(R.string.stop), getString(R.string.join_stop_failed))
        }
        // A request that was already on its way may arrive after it: check, and stop again if so.
        lifecycleScope.launch { ask(c) { if (it.state().kind in setOf("running", "paused")) it.stop() } }
    }

    override fun onStopKey(): Boolean {
        stopBoth()
        return true
    }

    override fun onLevelKey(level: Int): Boolean {
        if (client?.joined != true) return false
        level(level)
        return true
    }

    companion object {
        private const val POLL_MS = 1_000L

        /** Kept while the app runs, so turning the screen does not ask for the PIN again. */
        private var client: LanClient? = null
    }
}
