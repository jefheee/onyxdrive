package com.onyxdrive.carhub.media

import androidx.media3.common.PlaybackException

/**
 * Identifies the active media source inside OnyxDrive's internal [CarPlaybackController]
 * so TV Aberta and YouTube Audio Mode never bleed metadata or overlays into each other.
 */
enum class PlaybackSource {
    NONE,
    IPTV,
    YOUTUBE_AUDIO
}

data class CarPlaybackState(
    val isPlaying: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val currentUrl: String? = null,
    val isAudioOnly: Boolean = false,
    val isBuffering: Boolean = false,
    val errorMessage: String? = null,
    val source: PlaybackSource = PlaybackSource.NONE
)

/**
 * Pure, deterministic state transition & network-recovery helpers for [CarPlaybackController].
 */
object CarMediaReducer {

    const val MAX_AUTO_RECONNECT_ATTEMPTS = 5
    private const val BASE_RECONNECT_DELAY_MS = 1_500L
    private const val MAX_RECONNECT_DELAY_MS = 15_000L

    fun nextChannelIndex(currentIndex: Int, totalChannels: Int): Int {
        if (totalChannels <= 0) return -1
        if (currentIndex < 0 || currentIndex >= totalChannels) return 0
        return (currentIndex + 1) % totalChannels
    }

    fun previousChannelIndex(currentIndex: Int, totalChannels: Int): Int {
        if (totalChannels <= 0) return -1
        if (currentIndex < 0 || currentIndex >= totalChannels) return totalChannels - 1
        return (currentIndex - 1 + totalChannels) % totalChannels
    }

    fun reconnectDelayMs(attempt: Int): Long {
        if (attempt <= 1) return BASE_RECONNECT_DELAY_MS
        val shift = (attempt - 1).coerceAtMost(4)
        return (BASE_RECONNECT_DELAY_MS shl shift).coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    fun isTransientNetworkError(errorCode: Int): Boolean {
        return errorCode in setOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_TIMEOUT
        )
    }

    fun onStreamSelected(
        previous: CarPlaybackState,
        url: String,
        title: String,
        subtitle: String,
        source: PlaybackSource = PlaybackSource.IPTV
    ): CarPlaybackState {
        // Switching away from YouTube Audio Mode into TV Aberta restores video by default
        val keepAudioOnly = if (previous.source == PlaybackSource.YOUTUBE_AUDIO && source == PlaybackSource.IPTV) {
            false
        } else {
            previous.isAudioOnly
        }
        return previous.copy(
            isPlaying = false,
            title = title,
            subtitle = subtitle,
            currentUrl = url,
            isAudioOnly = keepAudioOnly,
            isBuffering = true,
            errorMessage = null,
            source = source
        )
    }

    fun onYouTubeAudioSelected(
        previous: CarPlaybackState,
        url: String,
        title: String,
        isDirectStream: Boolean = false
    ): CarPlaybackState {
        val cleanTitle = title.trim().ifBlank { "YouTube • Modo Áudio" }
        return previous.copy(
            isPlaying = !isDirectStream,
            title = cleanTitle,
            subtitle = "YouTube • Modo Áudio",
            currentUrl = url,
            isAudioOnly = true,
            isBuffering = isDirectStream,
            errorMessage = null,
            source = PlaybackSource.YOUTUBE_AUDIO
        )
    }

    fun onPlaybackChanged(
        previous: CarPlaybackState,
        isPlaying: Boolean,
        isBuffering: Boolean
    ): CarPlaybackState {
        return previous.copy(
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            errorMessage = if (isPlaying) null else previous.errorMessage
        )
    }

    fun onAudioOnlyChanged(
        previous: CarPlaybackState,
        enabled: Boolean
    ): CarPlaybackState {
        return previous.copy(isAudioOnly = enabled)
    }

    fun onError(
        previous: CarPlaybackState,
        message: String,
        willRetry: Boolean
    ): CarPlaybackState {
        return previous.copy(
            isPlaying = false,
            isBuffering = willRetry,
            errorMessage = message
        )
    }

    fun onStopped(previous: CarPlaybackState): CarPlaybackState {
        return previous.copy(
            isPlaying = false,
            isBuffering = false,
            errorMessage = null,
            source = PlaybackSource.NONE
        )
    }
}
