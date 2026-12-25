package com.onyxdrive.proxy

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.onyxProxyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "onyxdrive_proxy_settings"
)

/**
 * DataStore-backed repository for [ProxySettings] and learned car Bluetooth metadata.
 */
class ProxyPreferencesRepository internal constructor(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(context.applicationContext.onyxProxyDataStore)

    val settingsFlow: Flow<ProxySettings> = dataStore.data
        .catch { cause ->
            if (cause is IOException) {
                emit(emptyPreferences())
            } else {
                throw cause
            }
        }
        .map { prefs ->
            ProxySettings(
                targetBluetoothName = prefs[KEY_TARGET_BT_NAME]?.ifBlank { DEFAULT_BT_NAME }
                    ?: DEFAULT_BT_NAME,
                passengerModeEnabled = prefs[KEY_PASSENGER_MODE] ?: true,
                autoConnectBluetooth = prefs[KEY_AUTO_CONNECT_BT] ?: true,
                autoStartHeadUnitServer = prefs[KEY_AUTO_START_HUS] ?: true,
                resolutionPreset = prefs[KEY_RESOLUTION]
                    ?.let { name -> ResolutionPreset.entries.firstOrNull { it.name == name } }
                    ?: ResolutionPreset.HD_720P_60,
                dpiPreset = prefs[KEY_DPI]
                    ?.let { name -> DpiPreset.entries.firstOrNull { it.name == name } }
                    ?: DpiPreset.DPI_145,
                dimPhoneScreen = prefs[KEY_DIM_PHONE_SCREEN] ?: true,
                solarNightModeFallback = prefs[KEY_SOLAR_NIGHT_MODE_FALLBACK] ?: false,
                lockLandscapeOnMirror = prefs[KEY_LOCK_LANDSCAPE_ON_MIRROR] ?: true,
                dataSaverEnabled = prefs[KEY_DATA_SAVER_ENABLED] ?: true,
                dataSaverLevel = prefs[KEY_DATA_SAVER_LEVEL]
                    ?.let { name -> DataSaverLevel.entries.firstOrNull { it.name == name } }
                    ?: DataSaverLevel.BALANCED,
                audioOnlyDisablesVideo = prefs[KEY_AUDIO_ONLY_DISABLES_VIDEO] ?: true,
                autoThemeSync = prefs[KEY_AUTO_THEME_SYNC] ?: true
            )
        }

    suspend fun currentSettings(): ProxySettings = settingsFlow.first()

    suspend fun updateTargetBluetooth(name: String) {
        val sanitized = name.trim().ifEmpty { DEFAULT_BT_NAME }
        dataStore.edit { prefs ->
            prefs[KEY_TARGET_BT_NAME] = sanitized
        }
    }

    suspend fun updatePassengerMode(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_PASSENGER_MODE] = enabled
        }
    }

    suspend fun updateAutoConnect(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_CONNECT_BT] = enabled
        }
    }

    suspend fun updateAutoStart(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_START_HUS] = enabled
        }
    }

    suspend fun updateResolution(preset: ResolutionPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_RESOLUTION] = preset.name
        }
    }

    suspend fun updateDpi(preset: DpiPreset) {
        dataStore.edit { prefs ->
            prefs[KEY_DPI] = preset.name
        }
    }

    suspend fun updateDimScreen(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DIM_PHONE_SCREEN] = enabled
        }
    }

    suspend fun updateSolarNightModeFallback(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_SOLAR_NIGHT_MODE_FALLBACK] = enabled
        }
    }

    suspend fun updateLockLandscapeOnMirror(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_LOCK_LANDSCAPE_ON_MIRROR] = enabled
        }
    }

    suspend fun updateDataSaverEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DATA_SAVER_ENABLED] = enabled
        }
    }

    suspend fun updateDataSaverLevel(level: DataSaverLevel) {
        dataStore.edit { prefs ->
            prefs[KEY_DATA_SAVER_LEVEL] = level.name
        }
    }

    suspend fun updateAudioOnlyDisablesVideo(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUDIO_ONLY_DISABLES_VIDEO] = enabled
        }
    }

    suspend fun updateAutoThemeSync(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_AUTO_THEME_SYNC] = enabled
        }
    }

    /** Persists the last matched car Bluetooth MAC address for faster presence matching & reconnects. */
    internal suspend fun getLastCarAddress(): String? = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it[KEY_LAST_CAR_MAC]?.takeIf(String::isNotBlank) }
        .first()

    internal suspend fun updateLastCarAddress(address: String?) {
        dataStore.edit { prefs ->
            val trimmed = address?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                prefs.remove(KEY_LAST_CAR_MAC)
            } else {
                prefs[KEY_LAST_CAR_MAC] = trimmed
            }
        }
    }

    private companion object {
        const val DEFAULT_BT_NAME = "myChevrolet"
        val KEY_TARGET_BT_NAME = stringPreferencesKey("target_bluetooth_name")
        val KEY_PASSENGER_MODE = booleanPreferencesKey("passenger_mode_enabled")
        val KEY_AUTO_CONNECT_BT = booleanPreferencesKey("auto_connect_bluetooth")
        val KEY_AUTO_START_HUS = booleanPreferencesKey("auto_start_head_unit_server")
        val KEY_RESOLUTION = stringPreferencesKey("resolution_preset")
        val KEY_DPI = stringPreferencesKey("dpi_preset")
        val KEY_DIM_PHONE_SCREEN = booleanPreferencesKey("dim_phone_screen")
        val KEY_SOLAR_NIGHT_MODE_FALLBACK = booleanPreferencesKey("solar_night_mode_fallback")
        val KEY_LOCK_LANDSCAPE_ON_MIRROR = booleanPreferencesKey("lock_landscape_on_mirror")
        val KEY_DATA_SAVER_ENABLED = booleanPreferencesKey("data_saver_enabled")
        val KEY_DATA_SAVER_LEVEL = stringPreferencesKey("data_saver_level")
        val KEY_AUDIO_ONLY_DISABLES_VIDEO = booleanPreferencesKey("audio_only_disables_video")
        val KEY_AUTO_THEME_SYNC = booleanPreferencesKey("auto_theme_sync")
        val KEY_LAST_CAR_MAC = stringPreferencesKey("last_car_bluetooth_mac")
    }
}
