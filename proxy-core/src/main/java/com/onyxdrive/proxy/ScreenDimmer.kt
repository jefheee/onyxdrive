package com.onyxdrive.proxy

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.util.Log
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dims the phone screen to level-1 OLED brightness while Android Auto is projecting or when
 * explicitly toggled during screen mirroring (preventing OLED burn-in and windshield glare).
 *
 * Backs up the user's brightness level & auto-brightness mode once to [SharedPreferences] and
 * restores them on [restore], disconnect, setting toggle off, or process recovery
 * ([restoreIfIdle]). Touching or waking the phone ([onUserTouch]) restores brightness immediately
 * and re-dims after [dimTimeoutMs] (default 10s).
 *
 * Ported & modernized from `refs/MyCar/ScreenDimmer.kt`.
 */
object ScreenDimmer {
    private const val TAG = "OnyxScreenDimmer"
    private const val PREFS_NAME = "onyxdrive_screen_dimmer"
    private const val KEY_BRIGHTNESS_BACKUP = "brightness_backup"
    private const val KEY_BRIGHTNESS_MODE_BACKUP = "brightness_mode_backup"
    private const val KEY_ENABLED_CACHE = "dim_enabled_cache"

    /** Lowest visible brightness value (level-1 OLED dim) that keeps the display active. */
    const val DIM_BRIGHTNESS: Int = 1

    /** How long a phone touch keeps the screen awake before re-dimming. */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var dimTimeoutMs: Long = 10_000L

    internal interface Platform {
        fun isAllowed(context: Context): Boolean
        fun getSystemInt(context: Context, key: String, defaultValue: Int): Int
        fun putSystemInt(context: Context, key: String, value: Int): Boolean
        fun hasBackup(context: Context): Boolean
        fun getBackupBrightness(context: Context): Int
        fun getBackupMode(context: Context): Int
        fun saveBackup(context: Context, brightness: Int, mode: Int)
        fun clearBackup(context: Context)
        fun isEnabledCached(context: Context): Boolean
        fun setEnabledCached(context: Context, enabled: Boolean)
        fun isProjecting(context: Context): Boolean
        fun postDelayed(delayMs: Long, action: Runnable)
        fun removeCallbacks(action: Runnable)
        fun logWarn(message: String, cause: Throwable? = null)
    }

    private object AndroidPlatform : Platform {
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        private fun prefs(context: Context): SharedPreferences =
            (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        override fun isAllowed(context: Context): Boolean =
            runCatching {
                AndroidSettings.System.canWrite(context.applicationContext ?: context)
            }.getOrDefault(false)

        override fun getSystemInt(context: Context, key: String, defaultValue: Int): Int =
            runCatching {
                AndroidSettings.System.getInt(context.contentResolver, key, defaultValue)
            }.getOrDefault(defaultValue)

        override fun putSystemInt(context: Context, key: String, value: Int): Boolean =
            try {
                AndroidSettings.System.putInt(context.contentResolver, key, value)
                true
            } catch (t: Throwable) {
                logWarn("Could not write brightness setting $key=$value", t)
                false
            }

        override fun hasBackup(context: Context): Boolean =
            prefs(context).contains(KEY_BRIGHTNESS_BACKUP)

        override fun getBackupBrightness(context: Context): Int =
            prefs(context).getInt(KEY_BRIGHTNESS_BACKUP, 128).takeIf { it >= 0 } ?: 128

        override fun getBackupMode(context: Context): Int =
            prefs(context).getInt(
                KEY_BRIGHTNESS_MODE_BACKUP,
                AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            ).coerceIn(0, 1)

        override fun saveBackup(context: Context, brightness: Int, mode: Int) {
            prefs(context).edit()
                .putInt(KEY_BRIGHTNESS_BACKUP, brightness)
                .putInt(KEY_BRIGHTNESS_MODE_BACKUP, mode)
                .apply()
        }

        override fun clearBackup(context: Context) {
            prefs(context).edit()
                .remove(KEY_BRIGHTNESS_BACKUP)
                .remove(KEY_BRIGHTNESS_MODE_BACKUP)
                .apply()
        }

        override fun isEnabledCached(context: Context): Boolean =
            prefs(context).getBoolean(KEY_ENABLED_CACHE, false)

        override fun setEnabledCached(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(KEY_ENABLED_CACHE, enabled).apply()
        }

        override fun isProjecting(context: Context): Boolean =
            CarConnectionWatcher.isProjecting(context)

        override fun postDelayed(delayMs: Long, action: Runnable) {
            mainHandler.postDelayed(action, delayMs)
        }

        override fun removeCallbacks(action: Runnable) {
            mainHandler.removeCallbacks(action)
        }

        override fun logWarn(message: String, cause: Throwable?) {
            if (cause != null) Log.w(TAG, message, cause) else Log.w(TAG, message)
        }
    }

    @VisibleForTesting
    internal var platform: Platform = AndroidPlatform

    @Volatile
    private var appContext: Context? = null

    /** True while an Android Auto projection session is active. */
    @Volatile
    private var active: Boolean = false

    /** True while explicitly dimmed via [dim] / [toggle] (e.g., from MirrorScreen sidebar). */
    @Volatile
    private var manualDim: Boolean = false

    /** True during the temporary [dimTimeoutMs] window after [onUserTouch]. */
    @Volatile
    private var awake: Boolean = false

    private val _dimmed = MutableStateFlow(false)
    val dimmedFlow: StateFlow<Boolean> = _dimmed.asStateFlow()

    private val dimAgain = Runnable {
        awake = false
        val context = appContext ?: return@Runnable
        if (manualDim || (active && platform.isEnabledCached(context))) {
            applyDim(context)
        }
    }

    @VisibleForTesting
    internal fun resetForTesting() {
        if (platform !== AndroidPlatform) {
            platform.removeCallbacks(dimAgain)
        }
        platform = AndroidPlatform
        dimTimeoutMs = 10_000L
        appContext = null
        active = false
        manualDim = false
        awake = false
        _dimmed.value = false
    }

    /** Whether the user has granted "Modify system settings" (`WRITE_SETTINGS`). */
    fun isAllowed(context: Context): Boolean = platform.isAllowed(context)

    /** Backward-compatible alias for [isAllowed]. */
    fun canWriteSettings(context: Context): Boolean = isAllowed(context)

    /** Opens the Android Settings screen where the user grants "Modify system settings". */
    fun permissionIntent(context: Context): Intent =
        Intent(
            AndroidSettings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Returns `true` when the phone screen is currently dimmed to level-1 OLED brightness. */
    fun isDimmed(): Boolean = _dimmed.value

    /**
     * Explicitly dims the phone screen to level-1 OLED brightness, backing up the previous
     * brightness and automatic mode once so [restore] or [onUserTouch] can recover them.
     * Returns `false` if [isAllowed] is `false` or writing system settings fails.
     */
    fun dim(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        if (!isAllowed(appCtx)) return false
        appContext = appCtx
        manualDim = true
        awake = false
        platform.removeCallbacks(dimAgain)
        val applied = applyDim(appCtx)
        if (!applied) {
            manualDim = false
        }
        return applied
    }

    /**
     * Restores the backed-up brightness and auto-brightness mode and exits dim mode (both manual
     * and projection-driven). Returns `false` if [isAllowed] is `false` while a backup exists.
     */
    fun restore(context: Context): Boolean {
        val appCtx = context.applicationContext ?: context
        active = false
        manualDim = false
        awake = false
        platform.removeCallbacks(dimAgain)
        _dimmed.value = false
        return release(appCtx)
    }

    /**
     * Toggles level-1 OLED dim on or off.
     * Returns the resulting [isDimmed] state (`true` if now dimmed, `false` if restored or
     * permission not granted).
     */
    fun toggle(context: Context): Boolean {
        return if (isDimmed() || manualDim) {
            restore(context)
            false
        } else {
            dim(context)
        }
    }

    /** Syncs the cached enabled flag from [ProxySettings.dimPhoneScreen] and applies immediately. */
    fun onSettingChanged(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext ?: context
        platform.setEnabledCached(appCtx, enabled)
        if (!enabled) {
            active = false
            if (!manualDim) {
                awake = false
                platform.removeCallbacks(dimAgain)
                _dimmed.value = false
                release(appCtx)
            }
            return
        }
        if (platform.isProjecting(appCtx)) {
            onConnected(appCtx, enabled = true)
        } else {
            active = false
        }
    }

    fun onConnected(context: Context, enabled: Boolean = platform.isEnabledCached(context)) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        platform.setEnabledCached(appCtx, enabled)
        if (!active) {
            awake = false
            platform.removeCallbacks(dimAgain)
        }
        active = true
        if (enabled && !awake) {
            applyDim(appCtx)
        }
    }

    fun onDisconnected(context: Context) {
        val appCtx = context.applicationContext ?: context
        active = false
        manualDim = false
        awake = false
        platform.removeCallbacks(dimAgain)
        _dimmed.value = false
        release(appCtx)
    }

    /**
     * Wakes a dimmed phone screen immediately on user touch, keeping the backup intact and
     * scheduling re-dimming after [dimTimeoutMs] (default 10s).
     */
    fun onUserTouch(context: Context) {
        val appCtx = context.applicationContext ?: context
        val shouldMaintainDim = manualDim || (active && platform.isEnabledCached(appCtx))
        if (!shouldMaintainDim) return
        if (!platform.hasBackup(appCtx)) return
        appContext = appCtx
        awake = true
        _dimmed.value = false
        platform.removeCallbacks(dimAgain)
        restoreBrightness(appCtx)
        platform.postDelayed(dimTimeoutMs, dimAgain)
    }

    /**
     * Restores brightness if a previous process exited while dimmed and Android Auto is no longer
     * projecting.
     */
    fun restoreIfIdle(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!manualDim && !platform.isProjecting(appCtx) && platform.hasBackup(appCtx)) {
            active = false
            awake = false
            platform.removeCallbacks(dimAgain)
            _dimmed.value = false
            release(appCtx)
        }
    }

    private fun applyDim(context: Context): Boolean {
        if (awake) return false
        if (!isAllowed(context)) return false
        saveBackupOnce(context)
        val modeSet = platform.putSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        val brightnessSet = modeSet && platform.putSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS,
            DIM_BRIGHTNESS
        )
        _dimmed.value = brightnessSet
        return brightnessSet
    }

    private fun saveBackupOnce(context: Context) {
        if (platform.hasBackup(context)) return
        val currentBrightness = platform.getSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS,
            128
        ).takeIf { it >= 0 } ?: 128
        val currentMode = platform.getSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ).coerceIn(0, 1)
        platform.saveBackup(context, currentBrightness, currentMode)
    }

    /** Restores saved brightness & mode while keeping the backup so the 10s timer can re-dim. */
    private fun restoreBrightness(context: Context): Boolean {
        if (!platform.hasBackup(context)) return true
        if (!isAllowed(context)) return false
        val brightness = platform.getBackupBrightness(context)
        val mode = platform.getBackupMode(context)
        // Restore value BEFORE mode so automatic brightness resumes seamlessly when mode == 1.
        val brightnessOk = platform.putSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS,
            brightness
        )
        val modeOk = platform.putSystemInt(
            context,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE,
            mode
        )
        return brightnessOk && modeOk
    }

    private fun release(context: Context): Boolean {
        if (!platform.hasBackup(context)) return true
        if (!isAllowed(context)) return false
        val restored = restoreBrightness(context)
        if (restored) {
            platform.clearBackup(context)
        }
        return restored
    }
}
