package com.onyxdrive.carhub.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.onyxdrive.carhub.iptv.IptvChannel
import com.onyxdrive.proxy.DataSaverPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Unified car playback controller for IPTV, Audio-Only YouTube/stream background playback,
 * cellular Data Saver track capping, steering-wheel Next/Previous zapping, and automatic
 * 4G/5G transient error reconnection.
 */
class CarPlaybackController(context: Context) {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _stateFlow = MutableStateFlow(CarPlaybackState())
    val stateFlow: StateFlow<CarPlaybackState> = _stateFlow.asStateFlow()

    private var channels: List<IptvChannel> = emptyList()
    private var currentChannelIndex: Int = -1
    private var reconnectAttempt: Int = 0
    private var pendingReconnectRunnable: Runnable? = null
    private var listenerAttached: Boolean = false
    private var isReleased: Boolean = false
    private var lastDataSaverConstraints: DataSaverPolicy.StreamConstraints? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (_stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO &&
                !isDirectPlayableStream(_stateFlow.value.currentUrl)
            ) {
                return
            }
            if (isPlaying) {
                reconnectAttempt = 0
                cancelScheduledReconnect()
            }
            val player = CarMediaEngine.peekPlayer()
            val buffering = player?.playbackState == Player.STATE_BUFFERING
            _stateFlow.update { prev ->
                CarMediaReducer.onPlaybackChanged(
                    previous = prev,
                    isPlaying = isPlaying,
                    isBuffering = buffering
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (_stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO &&
                !isDirectPlayableStream(_stateFlow.value.currentUrl)
            ) {
                return
            }
            val player = CarMediaEngine.peekPlayer()
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val isPlaying = player?.isPlaying == true
            if (playbackState == Player.STATE_READY) {
                reconnectAttempt = 0
                cancelScheduledReconnect()
            }
            _stateFlow.update { prev ->
                CarMediaReducer.onPlaybackChanged(
                    previous = prev,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering
                )
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = CarMediaEngine.peekPlayer() ?: return
            if (_stateFlow.value.source != PlaybackSource.IPTV) return
            val index = player.currentMediaItemIndex
            if (channels.isNotEmpty() && index in channels.indices) {
                currentChannelIndex = index
                val ch = channels[index]
                _stateFlow.update { prev ->
                    prev.copy(
                        title = ch.name,
                        subtitle = ch.group,
                        currentUrl = ch.url,
                        errorMessage = null,
                        source = PlaybackSource.IPTV
                    )
                }
            } else if (mediaItem != null) {
                val meta = mediaItem.mediaMetadata
                _stateFlow.update { prev ->
                    prev.copy(
                        title = meta.title?.toString().orEmpty().ifBlank { prev.title },
                        subtitle = meta.subtitle?.toString().orEmpty().ifBlank { prev.subtitle },
                        currentUrl = mediaItem.localConfiguration?.uri?.toString() ?: prev.currentUrl,
                        errorMessage = null
                    )
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val isTransient = CarMediaReducer.isTransientNetworkError(error.errorCode)
            val canRetry = isTransient && reconnectAttempt < CarMediaReducer.MAX_AUTO_RECONNECT_ATTEMPTS

            if (canRetry) {
                reconnectAttempt += 1
                val delayMs = CarMediaReducer.reconnectDelayMs(reconnectAttempt)
                _stateFlow.update { prev ->
                    CarMediaReducer.onError(
                        previous = prev,
                        message = "Sinal instável (4G/5G). Reconectando (${reconnectAttempt}/${CarMediaReducer.MAX_AUTO_RECONNECT_ATTEMPTS})...",
                        willRetry = true
                    )
                }
                scheduleReconnect(delayMs)
            } else {
                _stateFlow.update { prev ->
                    CarMediaReducer.onError(
                        previous = prev,
                        message = "Transmissão indisponível no momento. Tente reconectar ou use o Player Web.",
                        willRetry = false
                    )
                }
            }
        }
    }

    fun getPlayer(): ExoPlayer? {
        if (isReleased) return null
        val player = runCatching { CarMediaEngine.getOrCreatePlayer(appContext) }.getOrNull()
        if (player != null && !listenerAttached) {
            attachListener(player)
        }
        return player
    }

    /**
     * Applies adaptive cellular Data Saver constraints to the underlying Media3
     * [androidx.media3.exoplayer.trackselection.DefaultTrackSelector] and [ExoPlayer].
     */
    fun applyDataSaver(constraints: DataSaverPolicy.StreamConstraints) {
        lastDataSaverConstraints = constraints
        runOnMain {
            CarMediaEngine.applyDataSaver(constraints)
        }
    }

    /**
     * Activates background YouTube Audio Mode tagged as [PlaybackSource.YOUTUBE_AUDIO],
     * isolated cleanly from [PlaybackSource.IPTV] so TV Aberta never shows YouTube metadata.
     */
    fun playYouTubeAudio(url: String, title: String) {
        if (url.isBlank()) return
        cancelScheduledReconnect()
        reconnectAttempt = 0
        currentChannelIndex = -1
        ensureBackgroundServiceStarted()

        val directStream = isDirectPlayableStream(url)
        _stateFlow.update { prev ->
            CarMediaReducer.onYouTubeAudioSelected(
                previous = prev,
                url = url,
                title = title,
                isDirectStream = directStream
            )
        }

        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            applyVideoTrackDisabled(player, disabled = true)
            if (directStream) {
                val mediaItem = buildMediaItem(
                    id = url,
                    url = url,
                    title = title.ifBlank { "YouTube • Modo Áudio" },
                    subtitle = "YouTube • Modo Áudio",
                    logoUrl = null
                )
                player.setMediaItem(mediaItem)
                player.prepare()
                player.playWhenReady = true
            } else {
                // Pause any previous IPTV stream so YouTube WebView background audio plays cleanly
                player.pause()
            }
        }
    }

    fun playStream(url: String, title: String, subtitle: String = "AO VIVO") {
        if (url.isBlank()) return
        cancelScheduledReconnect()
        reconnectAttempt = 0
        ensureBackgroundServiceStarted()

        val wasYouTubeAudio = _stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO
        _stateFlow.update { prev ->
            CarMediaReducer.onStreamSelected(
                previous = prev,
                url = url,
                title = title,
                subtitle = subtitle,
                source = PlaybackSource.IPTV
            )
        }

        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            if (wasYouTubeAudio) {
                applyVideoTrackDisabled(player, disabled = false)
            }
            val matchingIndex = channels.indexOfFirst { it.url == url }
            if (matchingIndex >= 0) {
                currentChannelIndex = matchingIndex
                if (player.mediaItemCount == channels.size) {
                    player.seekToDefaultPosition(matchingIndex)
                    player.prepare()
                    player.playWhenReady = true
                    return@runOnMain
                }
            }

            val mediaItem = buildMediaItem(
                id = url,
                url = url,
                title = title,
                subtitle = subtitle,
                logoUrl = null
            )
            player.setMediaItem(mediaItem)
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun setChannelList(channels: List<IptvChannel>, startIndex: Int = 0) {
        this.channels = channels
        cancelScheduledReconnect()
        reconnectAttempt = 0

        if (channels.isEmpty()) {
            currentChannelIndex = -1
            return
        }

        val safeIndex = startIndex.coerceIn(0, channels.lastIndex)
        currentChannelIndex = safeIndex
        val activeChannel = channels[safeIndex]

        ensureBackgroundServiceStarted()
        val wasYouTubeAudio = _stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO
        _stateFlow.update { prev ->
            CarMediaReducer.onStreamSelected(
                previous = prev,
                url = activeChannel.url,
                title = activeChannel.name,
                subtitle = activeChannel.group,
                source = PlaybackSource.IPTV
            )
        }

        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            if (wasYouTubeAudio) {
                applyVideoTrackDisabled(player, disabled = false)
            }
            val items = channels.map { ch ->
                buildMediaItem(
                    id = ch.id,
                    url = ch.url,
                    title = ch.name,
                    subtitle = ch.group,
                    logoUrl = ch.logoUrl
                )
            }
            player.setMediaItems(items, safeIndex, C.TIME_UNSET)
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun stopPlayback() {
        cancelScheduledReconnect()
        reconnectAttempt = 0
        _stateFlow.update { prev -> CarMediaReducer.onStopped(prev) }
        runOnMain {
            CarMediaEngine.peekPlayer()?.apply {
                pause()
                stop()
            }
        }
    }

    fun togglePlayPause() {
        if (_stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO &&
            !isDirectPlayableStream(_stateFlow.value.currentUrl)
        ) {
            _stateFlow.update { prev -> prev.copy(isPlaying = !prev.isPlaying) }
            return
        }
        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            if (player.isPlaying || player.playWhenReady) {
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) {
                    player.prepare()
                }
                player.play()
            }
        }
    }

    fun nextChannel() {
        if (channels.isEmpty()) {
            runOnMain {
                val player = getPlayer() ?: return@runOnMain
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.playWhenReady = true
                }
            }
            return
        }

        val nextIdx = CarMediaReducer.nextChannelIndex(currentChannelIndex, channels.size)
        if (nextIdx >= 0) {
            zapToChannelIndex(nextIdx)
        }
    }

    fun previousChannel() {
        if (channels.isEmpty()) {
            runOnMain {
                val player = getPlayer() ?: return@runOnMain
                if (player.hasPreviousMediaItem()) {
                    player.seekToPreviousMediaItem()
                    player.playWhenReady = true
                }
            }
            return
        }

        val prevIdx = CarMediaReducer.previousChannelIndex(currentChannelIndex, channels.size)
        if (prevIdx >= 0) {
            zapToChannelIndex(prevIdx)
        }
    }

    fun setAudioOnlyMode(enabled: Boolean) {
        _stateFlow.update { prev -> CarMediaReducer.onAudioOnlyChanged(prev, enabled) }
        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            applyVideoTrackDisabled(player, disabled = enabled)
        }
    }

    fun retryCurrentStream() {
        cancelScheduledReconnect()
        reconnectAttempt = 0
        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            _stateFlow.update { it.copy(isBuffering = true, errorMessage = null) }
            player.prepare()
            player.playWhenReady = true
        }
    }

    fun release() {
        isReleased = true
        cancelScheduledReconnect()
        val player = CarMediaEngine.peekPlayer()
        if (player != null && listenerAttached) {
            runOnMain {
                player.removeListener(playerListener)
            }
            listenerAttached = false
        }
        // Only release the underlying engine if audio is not actively playing in background
        CarMediaEngine.releaseIfIdle()
    }

    @OptIn(UnstableApi::class)
    private fun applyVideoTrackDisabled(player: ExoPlayer, disabled: Boolean) {
        val constraints = lastDataSaverConstraints
        val builder = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
        if (constraints != null) {
            builder
                .setMaxVideoSize(constraints.maxVideoWidth, constraints.maxVideoHeight)
                .setMaxVideoBitrate(constraints.maxVideoBitrateBps)
        }
        val params = builder.build()
        player.trackSelectionParameters = params
        CarMediaEngine.peekTrackSelector()?.let { selector ->
            val selectorBuilder = selector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
            if (constraints != null) {
                selectorBuilder
                    .setMaxVideoSize(constraints.maxVideoWidth, constraints.maxVideoHeight)
                    .setMaxVideoBitrate(constraints.maxVideoBitrateBps)
            }
            selector.setParameters(selectorBuilder)
        }
    }

    private fun zapToChannelIndex(index: Int) {
        val target = channels.getOrNull(index) ?: return
        currentChannelIndex = index
        cancelScheduledReconnect()
        reconnectAttempt = 0
        ensureBackgroundServiceStarted()

        val wasYouTubeAudio = _stateFlow.value.source == PlaybackSource.YOUTUBE_AUDIO
        _stateFlow.update { prev ->
            CarMediaReducer.onStreamSelected(
                previous = prev,
                url = target.url,
                title = target.name,
                subtitle = target.group,
                source = PlaybackSource.IPTV
            )
        }

        runOnMain {
            val player = getPlayer() ?: return@runOnMain
            if (wasYouTubeAudio) {
                applyVideoTrackDisabled(player, disabled = false)
            }
            if (player.mediaItemCount == channels.size) {
                player.seekToDefaultPosition(index)
                player.prepare()
                player.playWhenReady = true
            } else {
                setChannelList(channels, startIndex = index)
            }
        }
    }

    private fun attachListener(player: ExoPlayer) {
        runOnMain {
            if (!listenerAttached) {
                player.addListener(playerListener)
                listenerAttached = true
            }
        }
    }

    private fun ensureBackgroundServiceStarted() {
        runCatching {
            val intent = Intent(appContext, CarMediaPlaybackService::class.java)
            appContext.startService(intent)
        }
    }

    private fun scheduleReconnect(delayMs: Long) {
        cancelScheduledReconnect()
        val runnable = Runnable {
            val player = CarMediaEngine.peekPlayer() ?: return@Runnable
            player.prepare()
            player.playWhenReady = true
        }
        pendingReconnectRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelScheduledReconnect() {
        pendingReconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingReconnectRunnable = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun buildMediaItem(
        id: String,
        url: String,
        title: String,
        subtitle: String,
        logoUrl: String?
    ): MediaItem {
        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setSubtitle(subtitle)
            .setArtist(subtitle)

        if (!logoUrl.isNullOrBlank()) {
            runCatching { Uri.parse(logoUrl) }.getOrNull()?.let { uri ->
                metadataBuilder.setArtworkUri(uri)
            }
        }

        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(url)
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    companion object {
        internal fun isDirectPlayableStream(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.lowercase()
            return lower.contains(".m3u8") ||
                lower.contains(".mpd") ||
                lower.contains(".mp3") ||
                lower.contains(".aac") ||
                lower.contains(".m4a") ||
                lower.contains(".opus") ||
                lower.contains("googlevideo.com/videoplayback")
        }
    }
}
