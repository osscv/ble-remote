package com.osscv.bleremote.share

import android.content.Context
import com.osscv.bleremote.core.OwnServer
import com.osscv.bleremote.core.RelayHost
import com.osscv.bleremote.core.RelayLink
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.SecretStore

/** The person's own servers, with their passwords and links kept in the phone's secure storage. */
object Servers {
    /** The key in the link, what proves to the server that the room is this phone's, and the server's password. */
    data class Secrets(val key: String, val token: String, val password: String?)

    private const val PASSWORD = "server_password_"
    private const val KEY = "server_key_"
    private const val TOKEN = "server_token_"

    fun secrets(context: Context, server: OwnServer): Secrets {
        val store = SecretStore(context)
        val key = store.read(KEY + server.id) ?: RelayLink.create(server.address).key.also { store.write(KEY + server.id, it) }
        val token = store.read(TOKEN + server.id) ?: RelayHost.newToken().also { store.write(TOKEN + server.id, it) }
        return Secrets(key, token, password(context, server))
    }

    fun password(context: Context, server: OwnServer): String? = SecretStore(context).read(PASSWORD + server.id)

    fun save(context: Context, server: OwnServer, password: String?) {
        val prefs = Prefs(context)
        val before = prefs.servers.firstOrNull { it.id == server.id }
        // Another server never learns the old link.
        if (before != null && before.address != server.address) newLink(context, server)
        prefs.servers = if (before == null) prefs.servers + server else prefs.servers.map { if (it.id == server.id) server else it }
        SecretStore(context).write(PASSWORD + server.id, password)
    }

    /** The old link stops working. */
    fun newLink(context: Context, server: OwnServer) {
        val store = SecretStore(context)
        store.write(KEY + server.id, null)
        store.write(TOKEN + server.id, null)
    }

    fun remove(context: Context, server: OwnServer) {
        val prefs = Prefs(context)
        prefs.servers = prefs.servers.filter { it.id != server.id }
        if (prefs.shareServerId == server.id) prefs.shareServerId = null
        newLink(context, server)
        SecretStore(context).write(PASSWORD + server.id, null)
    }

    fun mcpToken(context: Context): String = SecretStore(context).let { s -> s.read(SecretStore.MCP_TOKEN) ?: RelayHost.newToken().also { s.write(SecretStore.MCP_TOKEN, it) } }

    fun newMcpToken(context: Context) = SecretStore(context).write(SecretStore.MCP_TOKEN, null)
}
