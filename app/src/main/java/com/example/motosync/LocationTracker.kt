package com.example.motosync

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

// Ask for both, so the phone can give precise or approximate location
val locationPermissions = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION
)

class LocationTracker(private val context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listener: LocationListener? = null

    // Shown on screen so we can see what the GPS is doing
    var lastAccuracyM by mutableStateOf<Float?>(null)
    var lastFixTimeMs by mutableStateOf(0L)
    var lastProvider by mutableStateOf("")

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun hasFine() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    fun hasPermission() = hasFine() || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    fun servicesOn(): Boolean = LocationManagerCompat.isLocationEnabled(lm)
    fun isRunning() = listener != null

    @SuppressLint("MissingPermission")
    fun lastKnown(): LatLon? {
        if (!hasPermission()) return null
        val loc = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        return loc?.let { LatLon(it.latitude, it.longitude) }
    }

    // onFix gives the position and its accuracy in metres
    @SuppressLint("MissingPermission")
    fun start(onFix: (LatLon, Float) -> Unit): Boolean {
        if (!hasPermission() || listener != null) return listener != null
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val acc = if (location.hasAccuracy()) location.accuracy else 9999f
                lastAccuracyM = acc
                lastFixTimeMs = System.currentTimeMillis()
                lastProvider = location.provider ?: ""
                onFix(LatLon(location.latitude, location.longitude), acc)
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}

            @Deprecated("Not used on newer Android versions")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }

        var started = false
        if (hasFine() && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            try {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 1000L, 0f, l, Looper.getMainLooper()
                )
                started = true
            } catch (e: SecurityException) {
            }
        }
        if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            try {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 1000L, 0f, l, Looper.getMainLooper()
                )
                started = true
            } catch (e: SecurityException) {
            }
        }
        listener = if (started) l else null
        return started
    }

    fun stop() {
        listener?.let { lm.removeUpdates(it) }
        listener = null
    }
}