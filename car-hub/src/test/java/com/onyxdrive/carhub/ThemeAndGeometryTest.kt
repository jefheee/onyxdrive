package com.onyxdrive.carhub

import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.onyxdrive.carhub.cockpit.bearingToCardinal
import com.onyxdrive.carhub.cockpit.formatTripDuration
import com.onyxdrive.carhub.design.AdaptiveDensity
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.CarDisplayPreset
import com.onyxdrive.carhub.design.DynamicPalette
import com.onyxdrive.carhub.design.OnyxDayPalette
import com.onyxdrive.carhub.design.OnyxNightPalette
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.design.resolveNightMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAndGeometryTest {

    @Test
    fun resolveNightMode_respectsAutoUiModeAndOverrides() {
        val nightUiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_CAR
        val dayUiMode = Configuration.UI_MODE_NIGHT_NO or Configuration.UI_MODE_TYPE_CAR

        assertTrue(resolveNightMode(ThemeMode.AUTO, nightUiMode))
        assertFalse(resolveNightMode(ThemeMode.AUTO, dayUiMode))
        assertFalse(resolveNightMode(ThemeMode.DAY, nightUiMode))
        assertTrue(resolveNightMode(ThemeMode.NIGHT, dayUiMode))
    }

    @Test
    fun oledNightPalette_matchesTargetHexAndContrast() {
        assertEquals(Color(0xFF0E1117), OnyxNightPalette.background)
        assertEquals(Color(0xFF171B24), OnyxNightPalette.surface)
        assertTrue(OnyxNightPalette.isNight)
        assertFalse(OnyxDayPalette.isNight)

        val nightTextContrast = DynamicPalette.contrastRatio(
            OnyxNightPalette.textPrimary,
            OnyxNightPalette.surface,
        )
        val dayTextContrast = DynamicPalette.contrastRatio(
            OnyxDayPalette.textPrimary,
            OnyxDayPalette.surface,
        )
        assertTrue("OLED night text contrast must exceed WCAG AA (4.5)", nightTextContrast >= 4.5f)
        assertTrue("Daylight text contrast must exceed WCAG AA (4.5)", dayTextContrast >= 4.5f)
    }

    @Test
    fun dynamicPalette_liftsLowContrastAlbumAccent() {
        val darkBlue = Color(0xFF151924)
        val adjustedNight = DynamicPalette.ensureMinContrast(
            accent = darkBlue,
            surface = OnyxNightPalette.surface,
            isNightMode = true,
            minRatio = 3.0f,
        )
        assertTrue(
            DynamicPalette.contrastRatio(adjustedNight, OnyxNightPalette.surface) >= 3.0f
        )

        val veryLightAccent = Color(0xFFF6F7FA)
        val adjustedDay = DynamicPalette.ensureMinContrast(
            accent = veryLightAccent,
            surface = OnyxDayPalette.surface,
            isNightMode = false,
            minRatio = 3.0f,
        )
        assertTrue(
            DynamicPalette.contrastRatio(adjustedDay, OnyxDayPalette.surface) >= 3.0f
        )
    }

    @Test
    fun adaptiveGeometry_classifies8Inch720pPresetCorrectly() {
        val geo = AdaptiveGeometry.resolve(widthPx = 1280, heightPx = 720, densityDpi = 145)

        assertEquals(CarDisplayPreset.HD_720P, geo.preset)
        assertFalse(geo.isCompact)
        assertEquals(24.dp, geo.cardCornerRadius)
        assertEquals(64.dp, geo.minTouchTarget)
        assertEquals(1.0f, geo.scaleFactor, 0.001f)
        assertTrue(geo.minTouchTarget in 56.dp..64.dp)
    }

    @Test
    fun adaptiveGeometry_classifies8Inch480pPresetCorrectly() {
        val geo = AdaptiveGeometry.resolve(widthPx = 800, heightPx = 480, densityDpi = 120)

        assertEquals(CarDisplayPreset.WVGA_480P, geo.preset)
        assertTrue(geo.isCompact)
        assertEquals(24.dp, geo.cardCornerRadius)
        assertEquals(56.dp, geo.minTouchTarget)
        assertTrue("480p scale factor should shrink relative to 720p", geo.scaleFactor < 0.85f)
        assertTrue(geo.minTouchTarget in 56.dp..64.dp)
    }

    @Test
    fun adaptiveGeometry_handlesPortraitDimensionsByNormalizingLandscape() {
        val geo = AdaptiveGeometry.resolve(widthPx = 720, heightPx = 1280, densityDpi = 145)
        assertEquals(1280, geo.widthPx)
        assertEquals(720, geo.heightPx)
        assertEquals(CarDisplayPreset.HD_720P, geo.preset)
    }

    @Test
    fun adaptiveDensity_shrinksOnlyTinyDisplaysAndIgnoresNormalOrPipWindows() {
        // Normal display >= 360dp: untouched
        assertNull(AdaptiveDensity.scale(windowDp = 800, displayDp = 800))
        assertNull(AdaptiveDensity.scale(windowDp = 360, displayDp = 360))

        // Narrow PiP/split-screen window on a wide display: untouched
        assertNull(AdaptiveDensity.scale(windowDp = 260, displayDp = 800))

        // Genuinely tiny display (< 360dp): returns proportional scale < 1
        val tinyScale = AdaptiveDensity.scale(windowDp = 240, displayDp = 240)
        assertNotNull(tinyScale)
        assertEquals(240f / 360f, tinyScale!!, 0.001f)
    }

    @Test
    fun telemetryHelpers_formatCompassAndTripDuration() {
        assertEquals("N", bearingToCardinal(0f))
        assertEquals("NE", bearingToCardinal(45f))
        assertEquals("L", bearingToCardinal(90f))
        assertEquals("S", bearingToCardinal(180f))
        assertEquals("O", bearingToCardinal(270f))
        assertEquals("N", bearingToCardinal(355f))

        assertEquals("00:00", formatTripDuration(0))
        assertEquals("05:09", formatTripDuration(309))
        assertEquals("1:02:03", formatTripDuration(3723))
    }
}
