package com.osscv.bleremote.sense

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.osscv.bleremote.core.Geo
import com.osscv.bleremote.core.GeoPoint
import com.osscv.bleremote.core.WalkMeter

/** What the app may remember about where it is used. */
enum class LocationUse { OFF, SPOT, WALKS }

/** Where the phone is, from Android itself. Only asked after the person switched it on; it is not sent anywhere. */
object Whereabouts {

    val permissions = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    fun allowed(context: Context) = permissions.any { granted(context, it) }
    fun precise(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    private fun granted(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun switchedOn(context: Context) = context.getSystemService(LocationManager::class.java)?.let(LocationManagerCompat::isLocationEnabled) == true

    internal fun provider(context: Context): String? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            if (precise(context)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        return wanted.firstOrNull { runCatching { it in lm.allProviders && lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    /** Asks once; [then] always runs, with null when it cannot be found out. */
    @SuppressLint("MissingPermission")
    fun once(context: Context, then: (GeoPoint?) -> Unit) {
        val lm = context.getSystemService(LocationManager::class.java)
        val provider = if (allowed(context)) provider(context) else null
        if (lm == null || provider == null) return then(null)
        runCatching {
            val last = lm.getLastKnownLocation(provider)
            if (last != null && SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos < RECENT_NS) return then(last.point())
            LocationManagerCompat.getCurrentLocation(lm, provider, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(context)) { then(it?.point()) }
        }.onFailure { then(null) }
    }

    internal fun Location.point() = GeoPoint(latitude, longitude)
    private const val RECENT_NS = 120_000_000_000L
}

/** Follows a walk while a session runs. */
class WalkTracker(private val context: Context) {
    private val meter = WalkMeter()

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) =
            meter.feed(GeoPoint(location.latitude, location.longitude), if (location.hasAccuracy()) location.accuracy else 100f, SystemClock.elapsedRealtime())

        // Required before Android 11.
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    }

    val metres get() = meter.metres
    val seconds get() = meter.seconds

    /** The way as saved text (about 10 m exact), or nothing when it was hardly any. */
    val track: String get() = if (metres < SHORTEST) "" else Geo.encode(Geo.simplify(meter.track.map { it.rounded(4) }))

    @SuppressLint("MissingPermission")
    fun start() {
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val provider = Whereabouts.provider(context) ?: return
        runCatching { lm.requestLocationUpdates(provider, 5_000, 8f, listener, Looper.getMainLooper()) }
    }

    fun stop() {
        runCatching { context.getSystemService(LocationManager::class.java)?.removeUpdates(listener) }
    }

    private companion object {
        const val SHORTEST = 100
    }
}
