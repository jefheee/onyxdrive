package com.onyxdrive.carhub.cockpit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coarse location snapshot used exclusively to keep local weather fresh without waking GPS hardware.
 */
data class TelemetryState(
    val speedKmh: Int = 0,
    val bearingDegrees: Float = 0f,
    val cardinalDirection: String = "N",
    val hasGpsFix: Boolean = false,
    val tripDurationSeconds: Long = 0L,
    val tripDistanceKm: Double = 0.0,
    val maxSpeedKmh: Int = 0,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/**
 * Maps azimuth bearing [0..360) degrees to a Portuguese 8-point compass cardinal label.
 */
fun bearingToCardinal(degrees: Float): String {
    val normalized = ((degrees % 360f) + 360f) % 360f
    val sectors = arrayOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")
    val index = ((normalized + 22.5f) / 45f).toInt() % sectors.size
    return sectors[index]
}

/**
 * Formats elapsed trip duration seconds into `MM:SS` or `H:MM:SS`.
 */
fun formatTripDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

/**
 * Battery-friendly coarse location tracker for local weather only.
 * Never activates continuous high-frequency GPS (`GPS_PROVIDER` 1-second polling removed);
 * reads passive/coarse last-known coordinates and registers at most a 15-minute / 5 km
 * coarse network/passive listener.
 */
class TelemetryTracker(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(LocationManager::class.java)

    private val _state = MutableStateFlow(TelemetryState())
    val state: StateFlow<TelemetryState> = _state.asStateFlow()

    private var isTracking = false

    private val coarseListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            publishCoarseLocation(location)
        }

        @Deprecated("Deprecated in Android API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (isTracking || !hasLocationPermission()) return
        val manager = locationManager ?: return
        isTracking = true

        runCatching {
            val cached = readBestCoarseLastKnown(manager)
            if (cached != null) {
                publishCoarseLocation(cached)
            }

            // Coarse 15-min / >5 km updates ONLY for weather (never continuous GPS_PROVIDER).
            val passiveProvider = when {
                manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                manager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) -> LocationManager.PASSIVE_PROVIDER
                else -> null
            }
            if (passiveProvider != null) {
                manager.requestLocationUpdates(
                    passiveProvider,
                    COARSE_INTERVAL_MS,
                    COARSE_MIN_DISTANCE_METERS,
                    coarseListener,
                    Looper.getMainLooper(),
                )
            }
        }
    }

    fun stop() {
        if (!isTracking) return
        isTracking = false
        runCatching { locationManager?.removeUpdates(coarseListener) }
    }

    fun tickTripSecond() = Unit

    fun resetTrip() {
        _state.value = _state.value.copy(
            tripDurationSeconds = 0L,
            tripDistanceKm = 0.0,
            maxSpeedKmh = 0,
        )
    }

    @SuppressLint("MissingPermission")
    private fun readBestCoarseLastKnown(manager: LocationManager): Location? {
        val providers = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER,
        )
        var best: Location? = null
        for (provider in providers) {
            val candidate = runCatching { manager.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || candidate.time > best.time) {
                best = candidate
            }
        }
        return best
    }

    private fun publishCoarseLocation(location: Location) {
        _state.value = _state.value.copy(
            latitude = location.latitude,
            longitude = location.longitude,
        )
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    companion object {
        const val COARSE_INTERVAL_MS = 15 * 60_000L
        const val COARSE_MIN_DISTANCE_METERS = 5_000f
    }
}
