package com.onyxdrive.proxy

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyConfigTest {

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences
        ): Preferences = mutex.withLock {
            val updated = transform(state.value)
            state.value = updated
            updated
        }
    }

    @Test
    fun resolutionPresetsMatchMyLink3Specs() {
        assertEquals(1280, ResolutionPreset.HD_720P_60.width)
        assertEquals(720, ResolutionPreset.HD_720P_60.height)
        assertEquals(60, ResolutionPreset.HD_720P_60.fps)

        assertEquals(800, ResolutionPreset.WVGA_480P_60.width)
        assertEquals(480, ResolutionPreset.WVGA_480P_60.height)
        assertEquals(60, ResolutionPreset.WVGA_480P_60.fps)
    }

    @Test
    fun dpiPresetsExposeExpectedValuesAndLabels() {
        assertEquals(0, DpiPreset.DEFAULT.dpi)
        assertEquals("Padrão", DpiPreset.DEFAULT.label)
        assertEquals(130, DpiPreset.DPI_130.dpi)
        assertEquals(145, DpiPreset.DPI_145.dpi)
        assertEquals("145 DPI (8\" Ideal)", DpiPreset.DPI_145.label)
        assertEquals(160, DpiPreset.DPI_160.dpi)
    }

    @Test
    fun defaultProxySettingsTargetMyChevroletAnd8InchIdeal() {
        val defaults = ProxySettings()
        assertEquals("myChevrolet", defaults.targetBluetoothName)
        assertTrue(defaults.passengerModeEnabled)
        assertTrue(defaults.autoConnectBluetooth)
        assertTrue(defaults.autoStartHeadUnitServer)
        assertEquals(ResolutionPreset.HD_720P_60, defaults.resolutionPreset)
        assertEquals(DpiPreset.DPI_145, defaults.dpiPreset)
        assertTrue(defaults.dimPhoneScreen)
        assertFalse(defaults.solarNightModeFallback)
        assertTrue(defaults.lockLandscapeOnMirror)
        assertTrue(defaults.dataSaverEnabled)
        assertEquals(DataSaverLevel.BALANCED, defaults.dataSaverLevel)
        assertTrue(defaults.audioOnlyDisablesVideo)
        assertTrue(defaults.autoThemeSync)
    }

    @Test
    fun aaUiDensityClampsUnsafeDpiWhilePreservingValidPresets() {
        assertEquals(0, AaUiDensity.effective(DpiPreset.DEFAULT, ResolutionPreset.HD_720P_60))
        assertEquals(145, AaUiDensity.effective(DpiPreset.DPI_145, ResolutionPreset.HD_720P_60))
        assertEquals(145, AaUiDensity.effective(DpiPreset.DPI_145, ResolutionPreset.WVGA_480P_60))
        assertEquals(160, AaUiDensity.effective(DpiPreset.DPI_160, ResolutionPreset.WVGA_480P_60))

        // On 800x480, 300 DPI would shrink logical canvas below 748x450 dp -> must clamp <= 170
        val clamped = AaUiDensity.effective(300, 800, 480)
        assertTrue("Expected clamped DPI <= 170, got $clamped", clamped in 120..170)
    }

    @Test
    fun preferencesRepositoryPersistsAllSettings() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val repo = ProxyPreferencesRepository(dataStore)

        assertEquals(ProxySettings(), repo.settingsFlow.first())

        repo.updateTargetBluetooth("Onix Premier BT")
        repo.updatePassengerMode(false)
        repo.updateAutoConnect(false)
        repo.updateAutoStart(false)
        repo.updateResolution(ResolutionPreset.WVGA_480P_60)
        repo.updateDpi(DpiPreset.DPI_130)
        repo.updateDimScreen(false)
        repo.updateSolarNightModeFallback(true)
        repo.updateLockLandscapeOnMirror(false)
        repo.updateDataSaverEnabled(false)
        repo.updateDataSaverLevel(DataSaverLevel.MAX)
        repo.updateAudioOnlyDisablesVideo(false)
        repo.updateAutoThemeSync(false)
        repo.updateLastCarAddress("AA:BB:CC:DD:EE:FF")

        val updated = repo.settingsFlow.first()
        assertEquals("Onix Premier BT", updated.targetBluetoothName)
        assertFalse(updated.passengerModeEnabled)
        assertFalse(updated.autoConnectBluetooth)
        assertFalse(updated.autoStartHeadUnitServer)
        assertEquals(ResolutionPreset.WVGA_480P_60, updated.resolutionPreset)
        assertEquals(DpiPreset.DPI_130, updated.dpiPreset)
        assertFalse(updated.dimPhoneScreen)
        assertTrue(updated.solarNightModeFallback)
        assertFalse(updated.lockLandscapeOnMirror)
        assertFalse(updated.dataSaverEnabled)
        assertEquals(DataSaverLevel.MAX, updated.dataSaverLevel)
        assertFalse(updated.audioOnlyDisablesVideo)
        assertFalse(updated.autoThemeSync)
        assertEquals("AA:BB:CC:DD:EE:FF", repo.getLastCarAddress())
    }

    @Test
    fun nativeProxyBridgeHandlesMissingNativeLibraryGracefullyOnJvm() {
        assertFalse(NativeProxyBridge.isNativeLoaded())
        assertEquals(
            0L,
            NativeProxyBridge.startProxySafe(
                listenPort = 5277,
                targetHost = "127.0.0.1",
                targetPort = 5000,
                passengerMode = true,
                prefWidth = 1280,
                prefHeight = 720,
                prefFps = 60,
                dpiOverride = 145
            )
        )
        assertEquals(
            0L,
            NativeProxyBridge.startProxyWithTlsSafe(
                listenPort = 5277,
                targetHost = "127.0.0.1",
                targetPort = 5000,
                certsDir = "/tmp/certs",
                passengerMode = true,
                prefWidth = 1280,
                prefHeight = 720,
                prefFps = 60,
                dpiOverride = 145,
                solarNightMode = true,
                lat = -23.55,
                lon = -46.63
            )
        )
        assertEquals(
            -1,
            NativeProxyBridge.runSessionFdSafe(
                carFd = 10,
                phoneFd = 11,
                certsDir = "/tmp/certs",
                passengerMode = true,
                prefWidth = 1280,
                prefHeight = 720,
                prefFps = 60,
                dpiOverride = 145,
                solarNightMode = false,
                lat = 0.0,
                lon = 0.0
            )
        )
        NativeProxyBridge.updateConfigSafe(0L, true, 130)
        NativeProxyBridge.stopProxySafe(0L)
        assertEquals("unavailable", NativeProxyBridge.versionSafe())
    }

    @Test
    fun bluetoothMatcherMatchesNameOrSavedMac() {
        assertTrue(CarBluetoothMatcher.matches("myChevrolet", "11:22:33:44:55:66", "myChevrolet", null))
        assertTrue(CarBluetoothMatcher.matches("MYCHEVROLET 2024", null, "myChevrolet", null))
        assertTrue(CarBluetoothMatcher.matches("Unknown HU", "aa:bb:cc:dd:ee:ff", "myChevrolet", "AA:BB:CC:DD:EE:FF"))
        assertFalse(CarBluetoothMatcher.matches("Galaxy Buds2 Pro", "00:11:22:33:44:55", "myChevrolet", "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun carWifiInfoToStringRedactsPassphrase() {
        val info = CarWifiInfo(
            ssid = "DIRECT-MyLink3",
            key = "SuperSecretPassphrase123",
            bssid = "AA:BB:CC:DD:EE:FF",
            securityMode = 8
        )
        val rendered = info.toString()
        assertFalse(rendered.contains("SuperSecretPassphrase123"))
        assertTrue(rendered.contains("DIRECT-MyLink3"))
        assertTrue(rendered.contains("EE:FF"))
    }
}
