package com.onyxdrive.carhub

import androidx.media3.common.PlaybackException
import com.onyxdrive.carhub.media.CarMediaReducer
import com.onyxdrive.carhub.media.CarPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMediaStateTest {

    @Test
    fun `default CarPlaybackState starts idle with no error`() {
        val state = CarPlaybackState()
        assertFalse(state.isPlaying)
        assertEquals("", state.title)
        assertEquals("", state.subtitle)
        assertNull(state.currentUrl)
        assertFalse(state.isAudioOnly)
        assertFalse(state.isBuffering)
        assertNull(state.errorMessage)
    }

    @Test
    fun `state transitions cleanly through select playing audio-only and error recovery`() {
        val initial = CarPlaybackState()

        val selected = CarMediaReducer.onStreamSelected(
            previous = initial,
            url = "https://example.org/live.m3u8",
            title = "NASA TV Public",
            subtitle = "AO VIVO"
        )
        assertTrue(selected.isBuffering)
        assertFalse(selected.isPlaying)
        assertEquals("NASA TV Public", selected.title)
        assertEquals("https://example.org/live.m3u8", selected.currentUrl)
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
