package com.osscv.bleremote.share

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.osscv.bleremote.core.LanClient

/** A phone on this Wi-Fi that currently lets others control it. */
data class NearbyPhone(val name: String, val client: LanClient)

/** Announces this phone on the Wi-Fi while Wi-Fi control is on, so the app elsewhere finds it by itself. */
class NearbyHost(context: Context) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.RegistrationListener? = null

    fun announce(port: Int) {
        hide()
        val info = NsdServiceInfo().apply {
            serviceName = Build.MODEL.take(40)
            serviceType = TYPE
            setPort(port)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {} // The address still works.
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
        }
        listener = l
        runCatching { manager?.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun hide() {
        listener?.let { l -> runCatching { manager?.unregisterService(l) } }
        listener = null
    }

    companion object {
        const val TYPE = "_bleremote._tcp."
    }
}

/** Looks for phones that announce themselves with [NearbyHost]. */
class NearbySearch(context: Context, private val onChange: (List<NearbyPhone>) -> Unit) {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val found = linkedMapOf<String, NearbyPhone>()
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) = later {
                waiting += info
                next()
            }
            override fun onServiceLost(info: NsdServiceInfo) = later {
                if (found.remove(info.serviceName) != null) onChange(found.values.toList())
            }
        }
        listener = l
        runCatching { manager?.discoverServices(NearbyHost.TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    fun stop() {
        listener?.let { l -> runCatching { manager?.stopServiceDiscovery(l) } }
        listener = null
        waiting.clear()
        found.clear()
        resolving = false
    }

    private fun later(action: () -> Unit) {
        main.post { if (listener != null) action() }
    }

    /** Android looks up one address at a time. */
    private fun next() {
        if (resolving) return
        val info = waiting.removeFirstOrNull() ?: return
        resolving = true
        @Suppress("DEPRECATION") // The replacement needs Android 14.
        val started = runCatching {
            manager!!.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) = done(null)
                override fun onServiceResolved(info: NsdServiceInfo) = done(info)
            })
        }
        if (started.isFailure) done(null)
    }

    private fun done(info: NsdServiceInfo?) = later {
        resolving = false
        @Suppress("DEPRECATION")
        val client = info?.host?.hostAddress?.let { LanClient.parse("$it:${info.port}") }
        if (client != null) {
            found[info.serviceName] = NearbyPhone(info.serviceName, client)
            onChange(found.values.toList())
        }
        next()
    }
}
