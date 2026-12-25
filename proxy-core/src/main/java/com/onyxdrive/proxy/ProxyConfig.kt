package com.onyxdrive.proxy

import kotlin.math.min

/**
 * Target video stream resolution and refresh rate presets negotiated with the head unit.
 */
enum class ResolutionPreset(val width: Int, val height: Int, val fps: Int) {
    HD_720P_60(1280, 720, 60),
    WVGA_480P_60(800, 480, 60)
}

/**
 * Display density (DPI) overrides for Android Auto projection on 8" MyLink 3 displays.
 */
enum class DpiPreset(val dpi: Int, val label: String) {
    DEFAULT(0, "Padrão"),
    DPI_130(130, "130 DPI"),
    DPI_145(145, "145 DPI (8\" Ideal)"),
    DPI_160(160, "160 DPI")
}

/**
 * Persisted configuration for the OnyxDrive wireless proxy and car automation services.
 */
data class ProxySettings(
    val targetBluetoothName: String = "myChevrolet",
    val passengerModeEnabled: Boolean = true,
    val autoConnectBluetooth: Boolean = true,
    val autoStartHeadUnitServer: Boolean = true,
    val resolutionPreset: ResolutionPreset = ResolutionPreset.HD_720P_60,
    val dpiPreset: DpiPreset = DpiPreset.DPI_145,
    val dimPhoneScreen: Boolean = true,
    val solarNightModeFallback: Boolean = false,
    val lockLandscapeOnMirror: Boolean = true,
    val dataSaverEnabled: Boolean = true,
    val dataSaverLevel: DataSaverLevel = DataSaverLevel.BALANCED,
    val audioOnlyDisablesVideo: Boolean = true,
    val autoThemeSync: Boolean = true
)

/**
 * Guardrails for Android Auto DPI override so low-resolution displays (e.g. 800x480)
 * never receive a DPI that collapses the logical canvas below usable thresholds.
 */
object AaUiDensity {
    const val MIN_DPI = 120
    const val MAX_DPI = 480
    const val LEGACY_DPI = 160
    const val MIN_WIDTH_DP = 748
    const val MIN_HEIGHT_DP = 450

    /**
     * Computes a safe effective DPI for the given display pixel dimensions.
     * Returns 0 when [requestedDpi] <= 0 (meaning pass-through car default).
     */
    fun effective(requestedDpi: Int, widthPx: Int, heightPx: Int): Int {
        if (requestedDpi <= 0) return 0
        val clamped = requestedDpi.coerceIn(MIN_DPI, MAX_DPI)
        if (widthPx <= 0 || heightPx <= 0) return clamped
        val widthLimit = widthPx.toLong() * 160L / MIN_WIDTH_DP
        val heightLimit = heightPx.toLong() * 160L / MIN_HEIGHT_DP
        val safeLimit = min(widthLimit, heightLimit).coerceAtLeast(MIN_DPI.toLong()).toInt()
        return clamped.coerceAtMost(safeLimit)
    }

    fun effective(preset: DpiPreset, resolution: ResolutionPreset): Int =
        effective(preset.dpi, resolution.width, resolution.height)
}
