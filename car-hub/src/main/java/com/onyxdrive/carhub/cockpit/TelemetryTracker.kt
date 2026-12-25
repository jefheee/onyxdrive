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
import kotlin.math.roundToInt

/**
 * Live GPS driving telemetry for the minimalist cockpit speedometer, compass, and trip timer.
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

class TelemetryTracker(context: Context) {
    private val appContext = context.applicationContext
    private val locationManager = appContext.getSystemService(LocationManager::class.java)

    private val _state = MutableStateFlow(TelemetryState())
    val state: StateFlow<TelemetryState> = _state.asStateFlow()

    private var lastLocation: Location? = null
    private var isTracking = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleLocation(location)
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
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { loc ->
                _state.value = _state.value.copy(
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    bearingDegrees = if (loc.hasBearing()) loc.bearing else _state.value.bearingDegrees,
                    cardinalDirection = if (loc.hasBearing()) bearingToCardinal(loc.bearing) else _state.value.cardinalDirection,
                )
            }
            if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                manager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1_000L,
                    1f,
                    listener,
                    Looper.getMainLooper(),
                )
            }
        }
    }

    fun stop() {
        if (!isTracking) return
        isTracking = false
        runCatching { locationManager?.removeUpdates(listener) }
    }

    fun tickTripSecond() {
        _state.value = _state.value.copy(tripDurationSeconds = _state.value.tripDurationSeconds + 1L)
    }

    fun resetTrip() {
        lastLocation = null
        _state.value = _state.value.copy(
            tripDurationSeconds = 0L,
            tripDistanceKm = 0.0,
            maxSpeedKmh = _state.value.speedKmh,
        )
    }

    private fun handleLocation(location: Location) {
        val speedKmh = if (location.hasSpeed()) {
            (location.speed * 3.6f).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        val prev = lastLocation
        val deltaKm = if (prev != null && location.accuracy <= 35f) {
            val meters = prev.distanceTo(location)
            if (meters in 1.5f..500f) meters / 1000.0 else 0.0
        } else {
            0.0
        }
        lastLocation = location

        val bearing = if (location.hasBearing() && speedKmh >= 3) {
            location.bearing
        } else {
            _state.value.bearingDegrees
        }

        _state.value = _state.value.copy(
            speedKmh = if (speedKmh <= 2) 0 else speedKmh,
            bearingDegrees = bearing,
            cardinalDirection = bearingToCardinal(bearing),
            hasGpsFix = true,
            tripDistanceKm = _state.value.tripDistanceKm + deltaKm,
            maxSpeedKmh = maxOf(_state.value.maxSpeedKmh, speedKmh),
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
}
