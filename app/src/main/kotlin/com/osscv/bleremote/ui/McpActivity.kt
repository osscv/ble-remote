package com.osscv.bleremote.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.share.Servers
import com.osscv.bleremote.share.SharedSession
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.google.android.material.R as M

/** Another AI (Model Context Protocol) may control this phone: off until switched on, within limits the person sets. */
class McpActivity : ScreenActivity(R.string.mcp_title) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SharedSession.state.map { listOf(it?.url, it?.link, it?.server, it?.mcp?.first, it?.question) }.distinctUntilChanged().collect { render() }
            }
        }
    }

    override fun render() {
        val state = SharedSession.state.value
        content.removeAllViews()
        state?.question?.let { content.question(it) }
        content.card(top = 8, padding = 20) {
            addView(badge(R.drawable.ic_auto_awesome, size = 56))
            text(getString(R.string.mcp_intro), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.mcp_intro_text), top = 6)
            switchRow(0, getString(R.string.mcp_switch), if (prefs.mcpOn && state?.mcp != null) getString(R.string.mcp_waiting) else null, prefs.mcpOn, top = 8) { on ->
                prefs.mcpOn = on
                if (on && SharedSession.current == null) gate.run(needsBluetooth = false) { RemoteCommands.share(context, true) } else SharedSession.current?.apply()
                render()
            }
        }
        if (prefs.mcpOn) connection(state)
        limits()
        content.header(getString(R.string.mcp_can), top = 16)
        content.card(top = 2) { soft(getString(R.string.mcp_can_text), top = 0) }
    }

    private fun connection(state: SharedSession.State?) {
        content.header(getString(R.string.mcp_connect), top = 16)
        content.card(top = 2) {
            if (state == null) {
                soft(getString(R.string.mcp_not_shared), top = 0)
                button(getString(R.string.connect_on), R.drawable.ic_wifi) { gate.run(needsBluetooth = false) { RemoteCommands.share(context, true) } }
                return@card
            }
            val token = Servers.mcpToken(context)
            val url = state.url
            if (url != null) {
                step(getString(R.string.mcp_same_wifi), "${url.removeSuffix("/")}/mcp") { copy(it) }
                step(getString(R.string.mcp_token), "•".repeat(12) + token.takeLast(4)) { copy(token) }
                button(getString(R.string.mcp_copy_config), R.drawable.ic_link, Kind.TONAL) { copy(config(url.removeSuffix("/") + "/mcp", token)) }
                soft(getString(R.string.mcp_config_text), top = 6)
            } else {
                soft(getString(R.string.mcp_no_wifi), top = 0)
            }
            if (state.link != null) {
                divider()
                text(getString(R.string.mcp_far), M.attr.textAppearanceTitleMedium, top = 8)
                soft(getString(R.string.mcp_far_text))
                button(getString(R.string.mcp_copy_bridge), R.drawable.ic_link, Kind.TONAL) { copy("node mcp-bridge.mjs --link '${state.link}' --token $token") }
            }
            button(getString(R.string.mcp_new_token), R.drawable.ic_refresh, Kind.TEXT, top = 6) {
                MaterialAlertDialogBuilder(context).setTitle(R.string.mcp_new_token).setMessage(R.string.mcp_new_token_text)
                    .setPositiveButton(R.string.mcp_new_token) { _, _ ->
                        Servers.newMcpToken(context)
                        SharedSession.current?.renewMcp()
                        render()
                    }.setNegativeButton(R.string.not_now, null).show()
            }
        }
    }

    private fun LinearLayout.step(title: String, value: String, onCopy: (String) -> Unit) {
        soft(title, top = 6)
        val line = LinearLayout(context).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        line.addView(android.widget.TextView(context).apply {
            setTextAppearance(context.style(M.attr.textAppearanceTitleMedium))
            typeface = android.graphics.Typeface.MONOSPACE
            text = value
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(context.makeButton(getString(R.string.copy), kind = Kind.TEXT) { onCopy(value) })
        add(line)
    }

    private fun limits() {
        content.header(getString(R.string.mcp_limits), top = 16)
        content.card(top = 2) {
            val level = text(getString(R.string.mcp_max_level, prefs.modeNames.mode(prefs.mcpMaxLevel)), M.attr.textAppearanceTitleMedium)
            slider(1f, Command.MODE_COUNT.toFloat(), 1f, prefs.mcpMaxLevel.toFloat(), getString(R.string.mcp_limits)) {
                prefs.mcpMaxLevel = it.toInt()
                level.text = getString(R.string.mcp_max_level, prefs.modeNames.mode(it.toInt()))
            }
            soft(getString(R.string.mcp_max_minutes), top = 6)
            choice(listOf(5, 15, 30, 60).map { getString(R.string.party_minutes, it) to it }, prefs.mcpMaxMinutes) { prefs.mcpMaxMinutes = it }
            divider()
            switchRow(0, getString(R.string.mcp_ask), getString(R.string.mcp_ask_text), prefs.mcpAskFirst) { prefs.mcpAskFirst = it }
            switchRow(0, getString(R.string.mcp_history), getString(R.string.mcp_history_text), prefs.mcpHistory) { prefs.mcpHistory = it }
        }
    }

    private fun config(url: String, token: String) = """
        {
          "mcpServers": {
            "ble-remote": {
              "type": "http",
              "url": "$url",
              "headers": { "Authorization": "Bearer $token" }
            }
          }
        }
    """.trimIndent()

    private fun copy(text: String) {
        val clip = ClipData.newPlainText(getString(R.string.app_name), text)
        // Not shown in the preview Android makes: it holds the token.
        clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}
