package com.onyxdrive.carhub

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionParameters
import com.onyxdrive.carhub.media.CarMediaEngine
import com.onyxdrive.carhub.media.CarMediaReducer
import com.onyxdrive.carhub.media.CarPlaybackController
import com.onyxdrive.carhub.media.CarPlaybackState
import com.onyxdrive.carhub.media.PlaybackSource
import com.onyxdrive.proxy.DataSaverLevel
import com.onyxdrive.proxy.DataSaverPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMediaStateTest {

    @Test
    fun `default CarPlaybackState starts idle with NONE source and no error`() {
        val state = CarPlaybackState()
        assertFalse(state.isPlaying)
        assertEquals("", state.title)
        assertEquals("", state.subtitle)
        assertNull(state.currentUrl)
        assertFalse(state.isAudioOnly)
        assertFalse(state.isBuffering)
        assertNull(state.errorMessage)
        assertEquals(PlaybackSource.NONE, state.source)
    }

    @Test
    fun `state transitions cleanly through IPTV select playing audio-only and error recovery`() {
        val initial = CarPlaybackState()

        val selected = CarMediaReducer.onStreamSelected(
            previous = initial,
            url = "https://streaming.cnnbrasil.com.br/cnnbrasil/index.m3u8",
            title = "CNN Brasil",
            subtitle = "Notícias"
        )
        assertTrue(selected.isBuffering)
        assertFalse(selected.isPlaying)
        assertEquals("CNN Brasil", selected.title)
        assertEquals("https://streaming.cnnbrasil.com.br/cnnbrasil/index.m3u8", selected.currentUrl)
        assertEquals(PlaybackSource.IPTV, selected.source)
        assertNull(selected.errorMessage)

        val playing = CarMediaReducer.onPlaybackChanged(selected, isPlaying = true, isBuffering = false)
        assertTrue(playing.isPlaying)
        assertFalse(playing.isBuffering)
        assertNull(playing.errorMessage)

        val audioOnly = CarMediaReducer.onAudioOnlyChanged(playing, enabled = true)
        assertTrue(audioOnly.isAudioOnly)
        assertTrue(audioOnly.isPlaying)

        val transientErr = CarMediaReducer.onError(
            previous = audioOnly,
            message = "Reconectando 4G/5G...",
            willRetry = true
        )
        assertFalse(transientErr.isPlaying)
        assertTrue(transientErr.isBuffering)
        assertEquals("Reconectando 4G/5G...", transientErr.errorMessage)

        val recovered = CarMediaReducer.onPlaybackChanged(transientErr, isPlaying = true, isBuffering = false)
        assertTrue(recovered.isPlaying)
        assertFalse(recovered.isBuffering)
        assertNull(recovered.errorMessage)
    }

    @Test
    fun `isolates YouTube Audio Mode from IPTV so YouTube metadata never bleeds into TV Aberta`() {
        val initial = CarPlaybackState()

        val ytAudio = CarMediaReducer.onYouTubeAudioSelected(
            previous = initial,
            url = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            title = "Mix Estrada SC",
            isDirectStream = false
        )
        assertEquals(PlaybackSource.YOUTUBE_AUDIO, ytAudio.source)
        assertTrue(ytAudio.isAudioOnly)
        assertTrue(ytAudio.isPlaying)
        assertEquals("YouTube • Modo Áudio", ytAudio.subtitle)
        assertEquals("Mix Estrada SC", ytAudio.title)

        // Switching to TV Aberta must switch source to IPTV and exit YouTube's forced audio-only flag
        val iptv = CarMediaReducer.onStreamSelected(
            previous = ytAudio,
            url = "https://tvbrasil-stream.ebc.com.br/index.m3u8",
            title = "TV UFSC / TV Brasil (63.1)",
            subtitle = "SC / Regionais",
            source = PlaybackSource.IPTV
        )
        assertEquals(PlaybackSource.IPTV, iptv.source)
        assertFalse(iptv.isAudioOnly)
        assertEquals("TV UFSC / TV Brasil (63.1)", iptv.title)
        assertEquals("SC / Regionais", iptv.subtitle)

        val stopped = CarMediaReducer.onStopped(iptv)
        assertEquals(PlaybackSource.NONE, stopped.source)
        assertFalse(stopped.isPlaying)
        assertFalse(stopped.isBuffering)
    }

    @Test
    fun `applies DataSaverPolicy StreamConstraints cleanly to Media3 TrackSelectionParameters`() {
        val base = TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT

        val max480p = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.MAX,
            isAudioOnly = false
        )
        val params480p = CarMediaEngine.applyConstraintsToParameters(base, max480p)
        assertEquals(854, params480p.maxVideoWidth)
        assertEquals(480, params480p.maxVideoHeight)
        assertEquals(1_200_000, params480p.maxVideoBitrate)
        assertFalse(params480p.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))

        val audioOnly = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.BALANCED,
            isAudioOnly = true,
            audioOnlyDisablesVideo = true
        )
        val paramsAudioOnly = CarMediaEngine.applyConstraintsToParameters(base, audioOnly)
        assertEquals(1280, paramsAudioOnly.maxVideoWidth)
        assertEquals(720, paramsAudioOnly.maxVideoHeight)
        assertTrue(paramsAudioOnly.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO))
    }

    @Test
    fun `identifies direct playable streams vs YouTube HTML watch pages`() {
        assertTrue(CarPlaybackController.isDirectPlayableStream("https://example.org/live/master.m3u8"))
        assertTrue(CarPlaybackController.isDirectPlayableStream("https://example.org/live/manifest.mpd"))
        assertTrue(CarPlaybackController.isDirectPlayableStream("https://rr1.googlevideo.com/videoplayback?itag=140"))
        assertFalse(CarPlaybackController.isDirectPlayableStream("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(CarPlaybackController.isDirectPlayableStream("https://globoplay.globo.com/tv-globo/ao-vivo/6120663/"))
        assertFalse(CarPlaybackController.isDirectPlayableStream(null))
    }

    @Test
    fun `channel zapping wraps around cleanly in both directions`() {
        assertEquals(-1, CarMediaReducer.nextChannelIndex(0, 0))
        assertEquals(-1, CarMediaReducer.previousChannelIndex(0, 0))

        assertEquals(1, CarMediaReducer.nextChannelIndex(0, 4))
        assertEquals(0, CarMediaReducer.nextChannelIndex(3, 4))
        assertEquals(0, CarMediaReducer.nextChannelIndex(-1, 4))

        assertEquals(2, CarMediaReducer.previousChannelIndex(3, 4))
        assertEquals(3, CarMediaReducer.previousChannelIndex(0, 4))
        assertEquals(3, CarMediaReducer.previousChannelIndex(-1, 4))
    }

    @Test
    fun `reconnect delay uses capped exponential backoff for 4G 5G resilience`() {
        assertEquals(1_500L, CarMediaReducer.reconnectDelayMs(1))
        assertEquals(3_000L, CarMediaReducer.reconnectDelayMs(2))
        assertEquals(6_000L, CarMediaReducer.reconnectDelayMs(3))
        assertEquals(12_000L, CarMediaReducer.reconnectDelayMs(4))
        assertEquals(15_000L, CarMediaReducer.reconnectDelayMs(5))
        assertEquals(15_000L, CarMediaReducer.reconnectDelayMs(10))
    }

    @Test
    fun `classifies Media3 transient network errors accurately`() {
        assertTrue(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertTrue(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertTrue(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_TIMEOUT))

        assertFalse(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertFalse(CarMediaReducer.isTransientNetworkError(PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED))
    }
}
