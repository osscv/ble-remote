package com.osscv.bleremote.ui

import android.text.InputType
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.osscv.bleremote.R
import com.osscv.bleremote.core.OwnServer
import com.osscv.bleremote.core.RelayInfo
import com.osscv.bleremote.core.RelayLink
import com.osscv.bleremote.share.Servers
import com.osscv.bleremote.share.SharedSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import com.google.android.material.R as M

/** The person's own servers for control from anywhere: add, try, switch between them, remove. */
class ServersActivity : ScreenActivity(R.string.server_title) {

    override fun render() {
        content.removeAllViews()
        val servers = prefs.servers
        val active = prefs.shareServerId?.takeIf { prefs.shareServer != null }
        content.card(top = 8, padding = 20) {
            addView(badge(R.drawable.ic_server, size = 56))
            text(getString(R.string.server_intro), M.attr.textAppearanceHeadlineSmall, top = 14)
            soft(getString(R.string.server_intro_text), top = 6)
        }
        content.header(getString(R.string.server_mine), top = 16)
        content.card(top = 2, padding = 12) {
            row(R.drawable.ic_wifi, getString(R.string.server_none), getString(R.string.server_none_text), if (active == null) mark() else null) { use(null) }
            servers.forEach { s ->
                row(R.drawable.ic_server, s.name, s.address, if (s.id == active) mark() else null) { use(s) }.root.apply {
                    setOnLongClickListener {
                        edit(s)
                        true
                    }
                }
            }
        }
        if (servers.isNotEmpty()) {
            content.header(getString(R.string.server_change), top = 16)
            content.card(top = 2, padding = 12) { servers.forEach { s -> row(R.drawable.ic_edit, s.name, getString(R.string.server_change_text)) { edit(s) } } }
        }
        content.button(getString(R.string.server_add), R.drawable.ic_add, top = 12) { edit(null) }.isEnabled = servers.size < OwnServer.MAX
        content.header(getString(R.string.server_how), top = 20)
        content.card(top = 2) {
            soft(getString(R.string.server_how_text), top = 0)
            val command = text(getString(R.string.server_how_command), M.attr.textAppearanceBodyMedium, top = 10)
            command.typeface = android.graphics.Typeface.MONOSPACE
            command.setTextIsSelectable(true)
            button(getString(R.string.server_guide), R.drawable.ic_link, Kind.TONAL, top = 12) { openLink(SettingsActivity.REPO + "/tree/main/server") }
        }
        content.header(getString(R.string.server_trust), top = 16)
        content.card(top = 2) { soft(getString(R.string.server_trust_text), top = 0) }
    }

    private fun mark() = android.widget.ImageView(this).apply {
        setImageResource(R.drawable.ic_check)
        contentDescription = getString(R.string.server_in_use)
        imageTintList = android.content.res.ColorStateList.valueOf(color(androidx.appcompat.R.attr.colorPrimary))
    }

    private fun use(server: OwnServer?) {
        prefs.shareServerId = server?.id
        SharedSession.current?.apply()
        render()
    }

    private fun edit(server: OwnServer?) {
        val dialog = BottomSheetDialog(this)
        dialog.show(this) {
            text(getString(if (server == null) R.string.server_add else R.string.server_change), M.attr.textAppearanceHeadlineSmall)
            val address = field(getString(R.string.server_address), server?.address.orEmpty(), 200, voice = false)
            address.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            val name = field(getString(R.string.server_name), server?.name.orEmpty(), 24)
            val password = field(getString(R.string.server_password), server?.let { Servers.password(context, it) }.orEmpty(), 200, voice = false)
            password.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            soft(getString(R.string.server_password_text), top = 4)
            val result = text("", tint = androidx.appcompat.R.attr.colorPrimary, top = 10)
            result.visibility = android.view.View.GONE
            fun tell(text: String) {
                result.text = text
                result.visibility = android.view.View.VISIBLE
            }
            fun typed(): OwnServer? {
                val clean = RelayLink.server(address.text.toString())
                if (clean == null) tell(getString(R.string.server_address_wrong))
                return clean?.let { OwnServer(server?.id ?: UUID.randomUUID().toString(), name.text.toString().trim().ifEmpty { it.substringAfter("://") }.take(24), it) }
            }
            buttons(
                makeButton(getString(R.string.server_try), R.drawable.ic_refresh, Kind.TONAL) {
                    val s = typed() ?: return@makeButton
                    tell(getString(R.string.join_connecting))
                    lifecycleScope.launch { tell(tryIt(s, password.text.toString())) }
                },
                makeButton(getString(R.string.server_save), R.drawable.ic_check) {
                    val s = typed() ?: return@makeButton
                    Servers.save(context, s, password.text.toString().trim().ifEmpty { null })
                    if (server == null) prefs.shareServerId = s.id
                    SharedSession.current?.apply()
                    dialog.dismiss()
                    render()
                },
                top = 14,
            )
            if (server != null) button(getString(R.string.remove), R.drawable.ic_delete, Kind.TEXT, top = 4) {
                Servers.remove(context, server)
                SharedSession.current?.apply()
                dialog.dismiss()
                render()
            }
        }
    }

    private suspend fun tryIt(s: OwnServer, password: String): String {
        val info = withContext(Dispatchers.IO) { runCatching { RelayInfo.ask(s.address) } }
        val found = info.getOrNull()
        return when {
            info.isFailure -> getString(R.string.server_no_answer)
            found == null -> getString(R.string.server_not_ours)
            found.password && password.isBlank() -> getString(R.string.server_needs_password)
            else -> getString(if (found.calls || found.turn) R.string.server_works_calls else R.string.server_works)
        }
    }
}
