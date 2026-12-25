package com.onyxdrive.carhub.media

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.onyxdrive.carhub.browser.WebViewThemeSync
import com.onyxdrive.proxy.DataSaverPolicy

/**
 * Shared process-level ExoPlayer engine adopted by both [CarMediaPlaybackService] and
 * [CarPlaybackController] so UI surfaces (IPTV PlayerView) bind instantaneously while
 * [CarMediaPlaybackService] maintains the MediaSession, foreground notification, steering-wheel
 * buttons, cellular Data Saver track caps, and uninterrupted background audio.
 */
internal object CarMediaEngine {

    private val lock = Any()

    @Volatile
    private var sharedPlayer: ExoPlayer? = null

    @Volatile
    private var sharedTrackSelector: DefaultTrackSelector? = null

    @Volatile
    private var pendingDataSaverConstraints: DataSaverPolicy.StreamConstraints? = null

    @OptIn(UnstableApi::class)
    fun getOrCreatePlayer(context: Context): ExoPlayer {
        sharedPlayer?.let { return it }
        synchronized(lock) {
            sharedPlayer?.let { return it }

            val appContext = context.applicationContext
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()

            val httpDataSourceFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setUserAgent(WebViewThemeSync.CHROME_MOBILE_UA)
                .setConnectTimeoutMs(8_000)
                .setReadTimeoutMs(12_000)

            val trackSelector = DefaultTrackSelector(appContext)
            pendingDataSaverConstraints?.let { constraints ->
                trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                        .setMaxVideoSize(constraints.maxVideoWidth, constraints.maxVideoHeight)
                        .setMaxVideoBitrate(constraints.maxVideoBitrateBps)
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, constraints.disableVideoTrack)
                )
            }

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 5_000,
                    /* maxBufferMs = */ 30_000,
                    /* bufferForPlaybackMs = */ 1_000,
                    /* bufferForPlaybackAfterRebufferMs = */ 2_000
                )
                .build()

            val player = ExoPlayer.Builder(appContext)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpDataSourceFactory))
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()

            sharedTrackSelector = trackSelector
            sharedPlayer = player
            return player
        }
    }

    fun peekPlayer(): ExoPlayer? = sharedPlayer

    fun peekTrackSelector(): DefaultTrackSelector? = sharedTrackSelector

    @OptIn(UnstableApi::class)
    fun applyDataSaver(constraints: DataSaverPolicy.StreamConstraints) {
        pendingDataSaverConstraints = constraints
        synchronized(lock) {
            val trackSelector = sharedTrackSelector
            if (trackSelector != null) {
                trackSelector.setParameters(
                    trackSelector.buildUponParameters()
                        .setMaxVideoSize(constraints.maxVideoWidth, constraints.maxVideoHeight)
                        .setMaxVideoBitrate(constraints.maxVideoBitrateBps)
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, constraints.disableVideoTrack)
                )
            }
            val player = sharedPlayer
            if (player != null) {
                player.trackSelectionParameters = applyConstraintsToParameters(
                    base = player.trackSelectionParameters,
                    constraints = constraints
                )
            }
        }
    }

    fun applyConstraintsToParameters(
        base: TrackSelectionParameters,
        constraints: DataSaverPolicy.StreamConstraints
    ): TrackSelectionParameters {
        return base.buildUpon()
            .setMaxVideoSize(constraints.maxVideoWidth, constraints.maxVideoHeight)
            .setMaxVideoBitrate(constraints.maxVideoBitrateBps)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, constraints.disableVideoTrack)
            .build()
    }

    fun releaseIfIdle() {
        synchronized(lock) {
            val player = sharedPlayer ?: return
            if (!player.isPlaying && !player.playWhenReady) {
                player.release()
                sharedPlayer = null
                sharedTrackSelector = null
            }
        }
    }

    fun forceRelease() {
        synchronized(lock) {
            sharedPlayer?.release()
            sharedPlayer = null
            sharedTrackSelector = null
        }
    }
}

/**
 * AndroidX Media3 [MediaSessionService] providing:
 * - AudioAttributes.USAGE_MEDIA + handleAudioFocus = true
 * - FEATURE_BACKGROUND_AUDIO_WHILE_DRIVING metadata support
 * - Steering wheel Next/Prev/Play/Pause media button routing via MediaSession
 * - Continuous background audio playback when user switches to Waze/Maps or UI pauses
 */
class CarMediaPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = CarMediaEngine.getOrCreatePlayer(applicationContext)

        val sessionExtras = Bundle().apply {
            putBoolean(FEATURE_BACKGROUND_AUDIO_WHILE_DRIVING, true)
            putBoolean(KEY_CONTENT_STYLE_SUPPORTED, true)
            putInt(KEY_CONTENT_STYLE_BROWSABLE, CONTENT_STYLE_LIST_ITEM_VALUE)
            putInt(KEY_CONTENT_STYLE_PLAYABLE, CONTENT_STYLE_LIST_ITEM_VALUE)
        }

        mediaSession = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .setExtras(sessionExtras)
            .setCallback(CarMediaSessionCallback())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        // Keep audio playing uninterrupted when user switches to Waze/Maps or leaves the hub UI
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        CarMediaEngine.releaseIfIdle()
        super.onDestroy()
    }

    private class CarMediaSessionCallback : MediaSession.Callback

    companion object {
        const val SESSION_ID = "OnyxDriveCarMediaSession"
        const val FEATURE_BACKGROUND_AUDIO_WHILE_DRIVING =
            "com.onyxdrive.carhub.FEATURE_BACKGROUND_AUDIO_WHILE_DRIVING"
        private const val KEY_CONTENT_STYLE_SUPPORTED =
            "android.media.browse.CONTENT_STYLE_SUPPORTED"
        private const val KEY_CONTENT_STYLE_BROWSABLE =
            "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val KEY_CONTENT_STYLE_PLAYABLE =
            "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val CONTENT_STYLE_LIST_ITEM_VALUE = 1
    }
}
