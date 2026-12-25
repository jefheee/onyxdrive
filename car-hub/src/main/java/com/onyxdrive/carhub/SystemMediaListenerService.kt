package com.onyxdrive.carhub

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of the currently active external MediaSession (Spotify, YouTube Music, YouTube, etc.)
 * observed through [MediaSessionManager] + [SystemMediaListenerService].
 */
data class ExternalMediaState(
    val packageName: String,
    val appName: String,
    val title: String,
    val artist: String,
    val album: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val lastPositionUpdateElapsedMs: Long,
    val playbackSpeed: Float,
    val artwork: Bitmap?,
    val canSkipNext: Boolean,
    val canSkipPrevious: Boolean,
) {
    /** Computes interpolated playback position in milliseconds for smooth progress display. */
    fun currentPositionMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
        if (!isPlaying || durationMs <= 0L) return positionMs.coerceAtLeast(0L)
        val delta = (nowElapsedMs - lastPositionUpdateElapsedMs).coerceAtLeast(0L)
        return (positionMs + (delta * playbackSpeed).toLong()).coerceIn(0L, durationMs)
    }
}

/**
 * NotificationListenerService enabling OnyxDrive Car Hub to read active Android MediaSessions
 * (Spotify, YouTube, Deezer, IPTV, etc.) and forward steering-wheel or touch transport commands.
 */
class SystemMediaListenerService : NotificationListenerService() {

    private var mediaSessionManager: MediaSessionManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        updateControllers(applicationContext, controllers.orEmpty())
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val manager = getSystemService(MediaSessionManager::class.java) ?: return
        mediaSessionManager = manager
        val component = ComponentName(this, SystemMediaListenerService::class.java)
        runCatching {
            manager.addOnActiveSessionsChangedListener(sessionsListener, component, mainHandler)
            updateControllers(applicationContext, manager.getActiveSessions(component))
        }
    }

    override fun onListenerDisconnected() {
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        }
        clearActiveController()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        }
        clearActiveController()
        super.onDestroy()
    }

    companion object {
        private val _activeMediaFlow = MutableStateFlow<ExternalMediaState?>(null)
        val activeMediaFlow: StateFlow<ExternalMediaState?> = _activeMediaFlow.asStateFlow()

        @Volatile
        private var currentController: MediaController? = null

        @Volatile
        private var currentCallback: MediaController.Callback? = null

        /**
         * Returns true when the user has granted Notification Access to [SystemMediaListenerService].
         */
        fun isNotificationAccessEnabled(context: Context): Boolean {
            return runCatching {
                val enabledListeners = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners",
                ).orEmpty()
                if (enabledListeners.isBlank()) return@runCatching false

                val component = ComponentName(context, SystemMediaListenerService::class.java)
                val fullName = component.flattenToString()
                val shortName = component.flattenToShortString()
                enabledListeners.split(':').any { entry ->
                    entry.equals(fullName, ignoreCase = true) ||
                        entry.equals(shortName, ignoreCase = true) ||
                        ComponentName.unflattenFromString(entry) == component
                }
            }.getOrDefault(false)
        }

        /**
         * Refreshes active MediaSessions on demand when notification access is already granted.
         */
        fun refreshSessions(context: Context) {
            if (!isNotificationAccessEnabled(context)) {
                clearActiveController()
                return
            }
            val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
            val component = ComponentName(context, SystemMediaListenerService::class.java)
            runCatching {
                updateControllers(context.applicationContext, manager.getActiveSessions(component))
            }
        }

        fun togglePlayPause(): Boolean {
            val controller = currentController ?: return false
            val state = controller.playbackState?.state
            return runCatching {
                if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
                true
            }.getOrDefault(false)
        }

        fun skipToNext(): Boolean {
            val controller = currentController ?: return false
            return runCatching {
                controller.transportControls.skipToNext()
                true
            }.getOrDefault(false)
        }

        fun skipToPrevious(): Boolean {
            val controller = currentController ?: return false
            return runCatching {
                controller.transportControls.skipToPrevious()
                true
            }.getOrDefault(false)
        }

        fun seekTo(positionMs: Long): Boolean {
            val controller = currentController ?: return false
            return runCatching {
                controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
                true
            }.getOrDefault(false)
        }

        private fun updateControllers(context: Context, controllers: List<MediaController>) {
            val preferred = controllers.firstOrNull { controller ->
                val st = controller.playbackState?.state
                st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
            } ?: controllers.firstOrNull { controller ->
                controller.metadata != null
            } ?: controllers.firstOrNull()

            if (preferred == null) {
                clearActiveController()
                return
            }

            if (currentController?.sessionToken != preferred.sessionToken) {
                detachCallback()
                currentController = preferred
                val callback = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        publishSnapshot(context, preferred)
                    }

                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        publishSnapshot(context, preferred)
                    }

                    override fun onSessionDestroyed() {
                        if (currentController?.sessionToken == preferred.sessionToken) {
                            clearActiveController()
                        }
                    }
                }
                currentCallback = callback
                runCatching { preferred.registerCallback(callback, Handler(Looper.getMainLooper())) }
            }
            publishSnapshot(context, preferred)
        }

        private fun publishSnapshot(context: Context, controller: MediaController) {
            val metadata = controller.metadata
            val playback = controller.playbackState
            val title = metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: ""
            val artist = metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: ""
            val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val artwork = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            val isPlaying = playback?.state == PlaybackState.STATE_PLAYING ||
                playback?.state == PlaybackState.STATE_BUFFERING
            val actions = playback?.actions ?: 0L
            val pkg = controller.packageName.orEmpty()

            if (title.isBlank() && artist.isBlank() && !isPlaying) {
                _activeMediaFlow.value = null
                return
            }

            _activeMediaFlow.value = ExternalMediaState(
                packageName = pkg,
                appName = resolveAppLabel(context, pkg),
                title = title.ifBlank { resolveAppLabel(context, pkg) },
                artist = artist,
                album = album,
                isPlaying = isPlaying,
                positionMs = playback?.position?.coerceAtLeast(0L) ?: 0L,
                durationMs = durationMs,
                lastPositionUpdateElapsedMs = playback?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
                playbackSpeed = playback?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
                artwork = artwork,
                canSkipNext = (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L || actions == 0L,
                canSkipPrevious = (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L || actions == 0L,
            )
        }

        private fun resolveAppLabel(context: Context, packageName: String): String {
            if (packageName.isBlank()) return "Mídia"
            return runCatching {
                val pm = context.packageManager
                val appInfo = pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
                pm.getApplicationLabel(appInfo).toString()
            }.recoverCatching {
                @Suppress("DEPRECATION")
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
            }.getOrDefault(
                packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            )
        }

        private fun detachCallback() {
            val controller = currentController
            val callback = currentCallback
            if (controller != null && callback != null) {
                runCatching { controller.unregisterCallback(callback) }
            }
            currentCallback = null
        }

        private fun clearActiveController() {
            detachCallback()
            currentController = null
            _activeMediaFlow.value = null
        }
    }
}
