package com.onyxdrive.carhub.cockpit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Local weather snapshot with offline cache, rain probability, and resolved city name.
 */
data class WeatherSnapshot(
    val tempC: Double,
    val feelsLikeC: Double,
    val weatherCode: Int,
    val windKmh: Double,
    val highC: Double,
    val lowC: Double,
    val fetchedAtMs: Long,
    val rainFromMs: Long? = null,
    val rainUntilMs: Long? = null,
    val isFromCache: Boolean = false,
    val rainProbabilityPercent: Int = 0,
    val cityName: String? = null,
) {
    fun conditionLabelPtBr(): String = when (weatherCode) {
        0 -> "Céu limpo"
        1 -> "Predom. limpo"
        2 -> "Parcialmente nublado"
        3 -> "Nublado"
        45, 48 -> "Neblina"
        51, 53, 55 -> "Garoa"
        56, 57 -> "Garoa congelante"
        61, 63, 65 -> "Chuva"
        66, 67 -> "Chuva forte"
        71, 73, 75, 77 -> "Neve"
        80, 81, 82 -> "Pancadas de chuva"
        85, 86 -> "Neve isolada"
        95 -> "Tempestade"
        96, 99 -> "Tempestade c/ granizo"
        else -> "Condição local"
    }

    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs - fetchedAtMs > WeatherRepository.REFRESH_INTERVAL_MS
}

data class WeatherUiState(
    val snapshot: WeatherSnapshot? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val hasLocationPermission: Boolean = false,
)

/**
 * Battery-friendly weather repository using passive/coarse last-known coordinates only
 * (zero continuous GPS wakeups) and offline SharedPreferences caching.
 */
class WeatherRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(
        WeatherUiState(
            snapshot = loadCachedSnapshot(),
            hasLocationPermission = hasLocationPermission(),
        )
    )
    val state: StateFlow<WeatherUiState> = _state.asStateFlow()

    private var lastLat = Double.NaN
    private var lastLng = Double.NaN
    private var lastAttemptMs = 0L
    private var consecutiveFailures = 0

    fun hasLocationPermission(): Boolean {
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

    suspend fun refreshFromLastKnownLocation(force: Boolean = false) {
        val permitted = hasLocationPermission()
        if (!permitted) {
            _state.value = _state.value.copy(
                hasLocationPermission = false,
                isLoading = false,
                errorMessage = if (_state.value.snapshot == null) "Permita localização aproximada" else null,
            )
            return
        }

        val loc = getBestPassiveOrCoarseLocation()
        if (loc == null) {
            val cachedLat = prefs.getFloat(KEY_LAT, Float.NaN).toDouble()
            val cachedLng = prefs.getFloat(KEY_LNG, Float.NaN).toDouble()
            if (!cachedLat.isNaN() && !cachedLng.isNaN()) {
                refresh(cachedLat, cachedLng, force)
            } else {
                _state.value = _state.value.copy(
                    hasLocationPermission = true,
                    isLoading = false,
                    errorMessage = if (_state.value.snapshot == null) "Aguardando localização" else null,
                )
            }
            return
        }

        refresh(loc.latitude, loc.longitude, force)
    }

    suspend fun refresh(lat: Double, lng: Double, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val moved = lastLat.isNaN() || abs(lat - lastLat) > MOVE_DEG || abs(lng - lastLng) > MOVE_DEG
        val currentSnapshot = _state.value.snapshot
        val isFresh = currentSnapshot != null && !currentSnapshot.isFromCache && !currentSnapshot.isStale(now)
        if (!force && !moved && (isFresh || now - lastAttemptMs < backoffDelayMs())) return

        lastAttemptMs = now
        lastLat = lat
        lastLng = lng

        _state.value = _state.value.copy(
            isLoading = true,
            hasLocationPermission = true,
            errorMessage = null,
        )

        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&hourly=precipitation,precipitation_probability&timezone=auto&forecast_days=2",
            lat,
            lng,
        )

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val city = resolveCityName(lat, lng) ?: prefs.getString(KEY_CITY, null)
                httpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body?.string().orEmpty()
                    parseOpenMeteoJson(body, now).copy(cityName = city)
                }
            }
        }

        result.onSuccess { snapshot ->
            consecutiveFailures = 0
            saveCachedSnapshot(snapshot, lat, lng)
            _state.value = WeatherUiState(
                snapshot = snapshot,
                isLoading = false,
                errorMessage = null,
                hasLocationPermission = true,
            )
        }.onFailure {
            consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(5)
            _state.value = _state.value.copy(
                isLoading = false,
                errorMessage = if (_state.value.snapshot != null) "Sem conexão" else "Indisponível",
            )
        }
    }

    private fun backoffDelayMs(): Long {
        if (consecutiveFailures <= 0) return REFRESH_INTERVAL_MS
        val factor = 1L shl (consecutiveFailures - 1)
        return (RETRY_BASE_MS * factor).coerceAtMost(REFRESH_INTERVAL_MS)
    }

    @SuppressLint("MissingPermission")
    private fun getBestPassiveOrCoarseLocation(): Location? {
        val manager = appContext.getSystemService(LocationManager::class.java) ?: return null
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

    @Suppress("DEPRECATION")
    private fun resolveCityName(lat: Double, lng: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return@runCatching null
        val geocoder = Geocoder(appContext, Locale("pt", "BR"))
        val addresses = geocoder.getFromLocation(lat, lng, 1).orEmpty()
        val first = addresses.firstOrNull() ?: return@runCatching null
        first.locality
            ?: first.subAdminArea
            ?: first.adminArea
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun saveCachedSnapshot(snapshot: WeatherSnapshot, lat: Double, lng: Double) {
        prefs.edit()
            .putFloat(KEY_TEMP, snapshot.tempC.toFloat())
            .putFloat(KEY_FEELS, snapshot.feelsLikeC.toFloat())
            .putInt(KEY_CODE, snapshot.weatherCode)
            .putFloat(KEY_WIND, snapshot.windKmh.toFloat())
            .putFloat(KEY_HIGH, snapshot.highC.toFloat())
            .putFloat(KEY_LOW, snapshot.lowC.toFloat())
            .putLong(KEY_FETCHED_AT, snapshot.fetchedAtMs)
            .putLong(KEY_RAIN_FROM, snapshot.rainFromMs ?: -1L)
            .putLong(KEY_RAIN_UNTIL, snapshot.rainUntilMs ?: -1L)
            .putInt(KEY_RAIN_PROB, snapshot.rainProbabilityPercent)
            .putString(KEY_CITY, snapshot.cityName)
            .putFloat(KEY_LAT, lat.toFloat())
            .putFloat(KEY_LNG, lng.toFloat())
            .apply()
    }

    private fun loadCachedSnapshot(): WeatherSnapshot? {
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, -1L)
        if (fetchedAt <= 0L) return null
        val rainFrom = prefs.getLong(KEY_RAIN_FROM, -1L).takeIf { it > 0L }
        val rainUntil = prefs.getLong(KEY_RAIN_UNTIL, -1L).takeIf { it > 0L }
        return WeatherSnapshot(
            tempC = prefs.getFloat(KEY_TEMP, 22f).toDouble(),
            feelsLikeC = prefs.getFloat(KEY_FEELS, 22f).toDouble(),
            weatherCode = prefs.getInt(KEY_CODE, 0),
            windKmh = prefs.getFloat(KEY_WIND, 0f).toDouble(),
            highC = prefs.getFloat(KEY_HIGH, 25f).toDouble(),
            lowC = prefs.getFloat(KEY_LOW, 18f).toDouble(),
            fetchedAtMs = fetchedAt,
            rainFromMs = rainFrom,
            rainUntilMs = rainUntil,
            isFromCache = true,
            rainProbabilityPercent = prefs.getInt(KEY_RAIN_PROB, 0),
            cityName = prefs.getString(KEY_CITY, null),
        )
    }

    companion object {
        internal const val REFRESH_INTERVAL_MS = 15 * 60_000L
        private const val RETRY_BASE_MS = 60_000L
        private const val MOVE_DEG = 0.05 // ~5.5 km
        private const val RAIN_HORIZON_HOURS = 12

        private const val PREFS_NAME = "onyx_weather_cache"
        private const val KEY_TEMP = "temp_c"
        private const val KEY_FEELS = "feels_c"
        private const val KEY_CODE = "code"
        private const val KEY_WIND = "wind_kmh"
        private const val KEY_HIGH = "high_c"
        private const val KEY_LOW = "low_c"
        private const val KEY_FETCHED_AT = "fetched_at"
        private const val KEY_RAIN_FROM = "rain_from"
        private const val KEY_RAIN_UNTIL = "rain_until"
        private const val KEY_RAIN_PROB = "rain_prob_pct"
        private const val KEY_CITY = "city_name"
        private const val KEY_LAT = "last_lat"
        private const val KEY_LNG = "last_lng"

        internal fun parseOpenMeteoJson(rawJson: String, nowMs: Long): WeatherSnapshot {
            val json = JSONObject(rawJson)
            val current = json.getJSONObject("current")
            val daily = json.getJSONObject("daily")
            val tempC = current.getDouble("temperature_2m")
            val utcOffsetSeconds = json.optInt("utc_offset_seconds", 0)
            val hourly = json.optJSONObject("hourly")
            val rainWindow = hourly?.let { parseNextRainSpell(it, utcOffsetSeconds, nowMs) }
            val hourlyRainProb = hourly?.let { parseCurrentRainProbability(it, utcOffsetSeconds, nowMs) }
            val dailyRainProb = daily.optJSONArray("precipitation_probability_max")?.optInt(0, 0) ?: 0
            val rainProb = (hourlyRainProb ?: dailyRainProb).coerceIn(0, 100)
            return WeatherSnapshot(
                tempC = tempC,
                feelsLikeC = current.optDouble("apparent_temperature", tempC),
                weatherCode = current.optInt("weather_code", 0),
                windKmh = current.optDouble("wind_speed_10m", 0.0),
                highC = daily.getJSONArray("temperature_2m_max").optDouble(0, tempC),
                lowC = daily.getJSONArray("temperature_2m_min").optDouble(0, tempC),
                fetchedAtMs = nowMs,
                rainFromMs = rainWindow?.first,
                rainUntilMs = rainWindow?.second,
                isFromCache = false,
                rainProbabilityPercent = rainProb,
            )
        }

        private fun parseCurrentRainProbability(
            hourly: JSONObject,
            utcOffsetSeconds: Int,
            nowMs: Long,
        ): Int? = runCatching {
            val times = hourly.getJSONArray("time")
            val prob = hourly.optJSONArray("precipitation_probability") ?: return@runCatching null
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val oneHourMs = 3_600_000L
            var maxUpcoming: Int? = null
            for (i in 0 until times.length()) {
                val slotStart = (parser.parse(times.getString(i)) ?: continue).time - utcOffsetSeconds * 1000L
                if (slotStart + oneHourMs <= nowMs) continue
                if (slotStart > nowMs + 6 * oneHourMs) break
                val pct = prob.optInt(i, 0)
                maxUpcoming = if (maxUpcoming == null) pct else maxOf(maxUpcoming, pct)
            }
            maxUpcoming
        }.getOrNull()

        private fun parseNextRainSpell(
            hourly: JSONObject,
            utcOffsetSeconds: Int,
            nowMs: Long,
        ): Pair<Long, Long>? = runCatching {
            val times = hourly.getJSONArray("time")
            val precip = hourly.optJSONArray("precipitation")
            val prob = hourly.optJSONArray("precipitation_probability")
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val oneHourMs = 3_600_000L
            var startMs: Long? = null
            var endMs: Long? = null
            for (i in 0 until times.length()) {
                val slotStart = (parser.parse(times.getString(i)) ?: continue).time - utcOffsetSeconds * 1000L
                if (slotStart + oneHourMs <= nowMs) continue
                if (slotStart > nowMs + RAIN_HORIZON_HOURS * oneHourMs) break
                val isWet = (precip?.optDouble(i, 0.0) ?: 0.0) >= 0.3 ||
                    (prob?.optInt(i, 0) ?: 0) >= 60
                if (isWet) {
                    if (startMs == null) startMs = slotStart
                    endMs = slotStart + oneHourMs
                } else if (startMs != null) {
                    break
                }
            }
            startMs?.let { it to (endMs ?: it + oneHourMs) }
        }.getOrNull()
    }
}
