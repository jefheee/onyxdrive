package com.onyxdrive.proxy

import android.content.Context
import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverPolicyTest {

    private class FakeContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = null
    }

    @After
    fun tearDown() {
        DataSaverPolicy.resetForTesting()
    }

    @Test
    fun dataSaverLevelsExposeExactSpecsAndLabels() {
        assertEquals(Int.MAX_VALUE, DataSaverLevel.OFF.maxWidth)
        assertEquals(Int.MAX_VALUE, DataSaverLevel.OFF.maxHeight)
        assertEquals(Int.MAX_VALUE, DataSaverLevel.OFF.maxBitrateBps)
        assertEquals("Desligado", DataSaverLevel.OFF.label)

        assertEquals(1280, DataSaverLevel.BALANCED.maxWidth)
        assertEquals(720, DataSaverLevel.BALANCED.maxHeight)
        assertEquals(2_000_000, DataSaverLevel.BALANCED.maxBitrateBps)
        assertEquals("Equilibrado (720p)", DataSaverLevel.BALANCED.label)

        assertEquals(854, DataSaverLevel.MAX.maxWidth)
        assertEquals(480, DataSaverLevel.MAX.maxHeight)
        assertEquals(1_200_000, DataSaverLevel.MAX.maxBitrateBps)
        assertEquals("Máximo (480p)", DataSaverLevel.MAX.label)
    }

    @Test
    fun resolveOnWifiDoesNotCapVideoRegardlessOfLevel() {
        for (level in DataSaverLevel.entries) {
            val result = DataSaverPolicy.resolve(
                isCellular = false,
                dataSaverEnabled = true,
                level = level,
                isAudioOnly = false
            )
            assertEquals(Int.MAX_VALUE, result.maxVideoWidth)
            assertEquals(Int.MAX_VALUE, result.maxVideoHeight)
            assertEquals(Int.MAX_VALUE, result.maxVideoBitrateBps)
            assertFalse(result.disableVideoTrack)
            assertEquals("auto", result.youtubeQualityHint)
            assertFalse(result.isMeteredCellular)
        }
    }

    @Test
    fun resolveOnCellularWithDataSaverDisabledDoesNotCapVideo() {
        val result = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = false,
            level = DataSaverLevel.MAX,
            isAudioOnly = false
        )
        assertEquals(Int.MAX_VALUE, result.maxVideoWidth)
        assertEquals(Int.MAX_VALUE, result.maxVideoHeight)
        assertEquals(Int.MAX_VALUE, result.maxVideoBitrateBps)
        assertFalse(result.disableVideoTrack)
        assertEquals("auto", result.youtubeQualityHint)
        assertTrue(result.isMeteredCellular)
    }

    @Test
    fun resolveOnCellularBalancedCapsAt720pAnd2Mbps() {
        val result = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.BALANCED,
            isAudioOnly = false
        )
        assertEquals(1280, result.maxVideoWidth)
        assertEquals(720, result.maxVideoHeight)
        assertEquals(2_000_000, result.maxVideoBitrateBps)
        assertFalse(result.disableVideoTrack)
        assertEquals("hd720", result.youtubeQualityHint)
        assertTrue(result.isMeteredCellular)
    }

    @Test
    fun resolveOnCellularMaxCapsAt480pAnd1200Kbps() {
        val result = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.MAX,
            isAudioOnly = false
        )
        assertEquals(854, result.maxVideoWidth)
        assertEquals(480, result.maxVideoHeight)
        assertEquals(1_200_000, result.maxVideoBitrateBps)
        assertFalse(result.disableVideoTrack)
        assertEquals("medium", result.youtubeQualityHint)
        assertTrue(result.isMeteredCellular)
    }

    @Test
    fun resolveOnCellularLevelOffLeavesStreamUncapped() {
        val result = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.OFF,
            isAudioOnly = false
        )
        assertEquals(Int.MAX_VALUE, result.maxVideoWidth)
        assertEquals(Int.MAX_VALUE, result.maxVideoHeight)
        assertEquals(Int.MAX_VALUE, result.maxVideoBitrateBps)
        assertFalse(result.disableVideoTrack)
        assertEquals("auto", result.youtubeQualityHint)
        assertTrue(result.isMeteredCellular)
    }

    @Test
    fun resolveAudioOnlyDisablesVideoAndSetsTinyHintOnCellularAndWifi() {
        val cellularAudio = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.BALANCED,
            isAudioOnly = true
        )
        assertTrue(cellularAudio.disableVideoTrack)
        assertEquals("tiny", cellularAudio.youtubeQualityHint)
        assertEquals(1280, cellularAudio.maxVideoWidth)
        assertEquals(720, cellularAudio.maxVideoHeight)
        assertEquals(2_000_000, cellularAudio.maxVideoBitrateBps)
        assertTrue(cellularAudio.isMeteredCellular)

        val wifiAudio = DataSaverPolicy.resolve(
            isCellular = false,
            dataSaverEnabled = true,
            level = DataSaverLevel.BALANCED,
            isAudioOnly = true
        )
        assertTrue(wifiAudio.disableVideoTrack)
        assertEquals("tiny", wifiAudio.youtubeQualityHint)
        assertEquals(Int.MAX_VALUE, wifiAudio.maxVideoWidth)
        assertFalse(wifiAudio.isMeteredCellular)
    }

    @Test
    fun resolveAudioOnlyRespectsAudioOnlyDisablesVideoFalse() {
        val cellular = DataSaverPolicy.resolve(
            isCellular = true,
            dataSaverEnabled = true,
            level = DataSaverLevel.BALANCED,
            isAudioOnly = true,
            audioOnlyDisablesVideo = false
        )
        assertFalse(cellular.disableVideoTrack)
        assertEquals("hd720", cellular.youtubeQualityHint)
        assertEquals(1280, cellular.maxVideoWidth)

        val wifi = DataSaverPolicy.resolve(
            isCellular = false,
            dataSaverEnabled = true,
            level = DataSaverLevel.MAX,
            isAudioOnly = true,
            audioOnlyDisablesVideo = false
        )
        assertFalse(wifi.disableVideoTrack)
        assertEquals("auto", wifi.youtubeQualityHint)
    }

    @Test
    fun classifyTransportDistinguishesCellularWifiAndEthernet() {
        assertTrue(DataSaverPolicy.classifyTransport(hasCellular = true, hasWifi = false))
        assertFalse(DataSaverPolicy.classifyTransport(hasCellular = false, hasWifi = true))
        assertFalse(DataSaverPolicy.classifyTransport(hasCellular = true, hasWifi = true))
        assertFalse(
            DataSaverPolicy.classifyTransport(
                hasCellular = true,
                hasWifi = false,
                hasEthernet = true
            )
        )
        assertFalse(DataSaverPolicy.classifyTransport(hasCellular = false, hasWifi = false))
    }

    @Test
    fun isOnCellularDelegatesToInspectorAndFailsSafeWithoutConnectivityManager() {
        val fakeContext = allocateWithoutConstructor(FakeContext::class.java)

        // Default AndroidNetworkInspector fails safe to false when ConnectivityManager is unavailable
        assertFalse(DataSaverPolicy.isOnCellular(fakeContext))

        DataSaverPolicy.networkInspector = object : DataSaverPolicy.NetworkInspector {
            override fun isOnCellular(context: Context): Boolean = true
        }
        assertTrue(DataSaverPolicy.isOnCellular(fakeContext))

        DataSaverPolicy.networkInspector = object : DataSaverPolicy.NetworkInspector {
            override fun isOnCellular(context: Context): Boolean = false
        }
        assertFalse(DataSaverPolicy.isOnCellular(fakeContext))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocateWithoutConstructor(clazz: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }
}
