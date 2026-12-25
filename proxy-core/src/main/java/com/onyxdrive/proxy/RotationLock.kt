package com.onyxdrive.proxy

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.annotation.VisibleForTesting

/**
 * Forces the device display into landscape and holds it there for whole-screen mirroring.
 *
 * Uses [AndroidSettings.System] (`accelerometer_rotation` and `user_rotation`) rather than
 * `Activity.setRequestedOrientation` so every mirrored app rotates consistently on the car screen.
 * Writing these settings requires the "Modify system settings" special access; [permissionIntent]
 * opens that Settings screen.
 *
 * Ported & modernized from `refs/MyCar/app/src/main/java/com/example/mycar/RotationLock.kt`.
 */
object RotationLock {

    private const val TAG = "OnyxRotationLock"
    private const val PREFS_NAME = "onyxdrive_rotation_lock"
    internal const val USER_ROTATION = "user_rotation"
    private const val KEY_AUTOROTATE_BACKUP = "autorotate_backup"
    private const val KEY_USER_ROTATION_BACKUP = "user_rotation_backup"
    private const val KEY_LOCK_LANDSCAPE_PREF = "lock_landscape_pref"

    /** How long a one-shot rotation is held before auto-rotate is handed back. */
    @VisibleForTesting
    internal var oneShotHoldMs: Long = 700L

    /** Invalidates a pending one-shot restore when a newer action takes over. */
    @Volatile
    private var oneShotGeneration = 0

    internal interface Platform {
        fun isAllowed(context: Context): Boolean
        fun getSystemInt(context: Context, key: String, defaultValue: Int): Int
        fun putSystemInt(context: Context, key: String, value: Int): Boolean
        fun displayRotation(context: Context): Int?
        fun hasBackup(context: Context, key: String): Boolean
        fun getBackupInt(context: Context, key: String, defaultValue: Int): Int
        fun putBackupInts(context: Context, autoRotate: Int, userRotation: Int)
        fun clearBackups(context: Context)
        fun isLockLandscapePreferred(context: Context): Boolean
        fun setLockLandscapePreferred(context: Context, enabled: Boolean)
        fun postDelayed(delayMs: Long, action: Runnable)
        fun logWarn(message: String, cause: Throwable? = null)
    }

    private object AndroidPlatform : Platform {
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        private fun prefs(context: Context) =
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
                logWarn("Could not write system setting $key=$value", t)
                false
            }

        override fun displayRotation(context: Context): Int? = runCatching {
            val appCtx = context.applicationContext ?: context
            appCtx.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.rotation
        }.getOrNull()

        override fun hasBackup(context: Context, key: String): Boolean =
            prefs(context).contains(key)

        override fun getBackupInt(context: Context, key: String, defaultValue: Int): Int =
            prefs(context).getInt(key, defaultValue)

        override fun putBackupInts(context: Context, autoRotate: Int, userRotation: Int) {
            prefs(context).edit()
                .putInt(KEY_AUTOROTATE_BACKUP, autoRotate)
                .putInt(KEY_USER_ROTATION_BACKUP, userRotation)
                .apply()
        }

        override fun clearBackups(context: Context) {
            prefs(context).edit()
                .remove(KEY_AUTOROTATE_BACKUP)
                .remove(KEY_USER_ROTATION_BACKUP)
                .apply()
        }

        override fun isLockLandscapePreferred(context: Context): Boolean =
            prefs(context).getBoolean(KEY_LOCK_LANDSCAPE_PREF, true)

        override fun setLockLandscapePreferred(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(KEY_LOCK_LANDSCAPE_PREF, enabled).apply()
        }

        override fun postDelayed(delayMs: Long, action: Runnable) {
            mainHandler.postDelayed(action, delayMs)
        }

        override fun logWarn(message: String, cause: Throwable?) {
            if (cause != null) Log.w(TAG, message, cause) else Log.w(TAG, message)
        }
    }

    @VisibleForTesting
    internal var platform: Platform = AndroidPlatform

    @VisibleForTesting
    internal fun resetForTesting() {
        platform = AndroidPlatform
        oneShotHoldMs = 700L
        oneShotGeneration = 0
    }

    /** Whether the user has granted "Modify system settings" (`WRITE_SETTINGS`). */
    fun isAllowed(context: Context): Boolean = platform.isAllowed(context)

    /** Opens the Android Settings screen where the user grants "Modify system settings". */
    fun permissionIntent(context: Context): Intent =
        Intent(
            AndroidSettings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Syncs the cached `lockLandscapeOnMirror` preference used by [togglePortraitLandscape]. */
    fun setLockLandscapePreference(context: Context, enabled: Boolean) {
        platform.setLockLandscapePreferred(context, enabled)
    }

    /**
     * Turns auto-rotate off and rotates the display to landscape (`ROTATION_90`), remembering
     * the previous auto-rotate value and orientation once so [unlock] can restore both.
     * Returns `false` (and changes nothing) when [isAllowed] is `false`.
     */
    fun lockLandscape(context: Context): Boolean {
        if (!isAllowed(context)) return false
        oneShotGeneration++
        rememberRotation(context)
        return setRotation(context, Surface.ROTATION_90)
    }

    /**
     * Rotates the display between portrait (`ROTATION_0`) and landscape (`ROTATION_90`).
     *
     * - When "Lock landscape" preference is on, auto-rotate stays off and the new orientation is
     *   held until [unlock].
     * - When it is off and auto-rotate was originally on, forces the new orientation for
     *   [oneShotHoldMs] and then restores auto-rotate via [unlock].
     * - When it is off and the user already keeps auto-rotate off manually, changes only
     *   `user_rotation` and leaves their auto-rotate preference untouched.
     *
     * Returns `false` (and changes nothing) when [isAllowed] is `false`.
     */
    fun togglePortraitLandscape(context: Context): Boolean {
        if (!isAllowed(context)) return false
        val next = nextOrientation(context)

        if (platform.isLockLandscapePreferred(context)) {
            rememberRotation(context)
            oneShotGeneration++
            return setRotation(context, next)
        }

        val autoRotateBefore = if (platform.hasBackup(context, KEY_AUTOROTATE_BACKUP)) {
            platform.getBackupInt(context, KEY_AUTOROTATE_BACKUP, 1)
        } else {
            platform.getSystemInt(context, AndroidSettings.System.ACCELEROMETER_ROTATION, 1)
        }

        if (autoRotateBefore == 0) {
            if (platform.hasBackup(context, KEY_AUTOROTATE_BACKUP)) {
                unlock(context)
            }
            return setUserRotation(context, next)
        }

        rememberRotation(context)
        if (!setRotation(context, next)) return false
        oneShotGeneration++
        val generation = oneShotGeneration
        platform.postDelayed(oneShotHoldMs) {
            if (generation == oneShotGeneration && !platform.isLockLandscapePreferred(context)) {
                unlock(context)
            }
        }
        return true
    }

    /**
     * Restores the rotation settings backed up by [lockLandscape] or [togglePortraitLandscape]:
     * both `user_rotation` (first, while auto-rotate is off) and `accelerometer_rotation`.
     * No-op if no backup exists or [isAllowed] is `false`.
     */
    fun unlock(context: Context) {
        oneShotGeneration++
        if (!isAllowed(context)) return
        val hadAutoRotate = platform.hasBackup(context, KEY_AUTOROTATE_BACKUP)
        val hadUserRotation = platform.hasBackup(context, KEY_USER_ROTATION_BACKUP)
        if (!hadAutoRotate && !hadUserRotation) return

        val previousAutoRotate = platform.getBackupInt(context, KEY_AUTOROTATE_BACKUP, 1)
        val previousUserRotation = platform.getBackupInt(
            context,
            KEY_USER_ROTATION_BACKUP,
            Surface.ROTATION_0
        )
        platform.clearBackups(context)

        // Restore orientation before re-enabling auto-rotate so the display immediately follows
        // the saved user_rotation rather than remaining pinned to forced landscape.
        if (hadUserRotation) {
            platform.putSystemInt(context, USER_ROTATION, previousUserRotation)
        }
        if (hadAutoRotate) {
            platform.putSystemInt(
                context,
                AndroidSettings.System.ACCELEROMETER_ROTATION,
                previousAutoRotate
            )
        }
    }

    private fun nextOrientation(context: Context): Int {
        val current = displayRotation(context)
        val landscape = current == Surface.ROTATION_90 || current == Surface.ROTATION_270
        return if (landscape) Surface.ROTATION_0 else Surface.ROTATION_90
    }

    private fun setRotation(context: Context, next: Int): Boolean {
        val disabledAuto = platform.putSystemInt(
            context,
            AndroidSettings.System.ACCELEROMETER_ROTATION,
            0
        )
        if (!disabledAuto) return false
        return platform.putSystemInt(context, USER_ROTATION, next)
    }

    private fun setUserRotation(context: Context, next: Int): Boolean =
        platform.putSystemInt(context, USER_ROTATION, next)

    private fun rememberRotation(context: Context) {
        if (platform.hasBackup(context, KEY_AUTOROTATE_BACKUP)) return
        val currentAuto = platform.getSystemInt(
            context,
            AndroidSettings.System.ACCELEROMETER_ROTATION,
            1
        )
        val currentRotation = platform.getSystemInt(
            context,
            USER_ROTATION,
            Surface.ROTATION_0
        )
        platform.putBackupInts(context, currentAuto, currentRotation)
    }

    private fun displayRotation(context: Context): Int {
        val actual = platform.displayRotation(context)
        if (actual != null) return actual
        return platform.getSystemInt(context, USER_ROTATION, Surface.ROTATION_0)
    }
}
