package com.onyxdrive.carhub

import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.onyxdrive.carhub.cockpit.CarDestination
import com.onyxdrive.carhub.cockpit.DirectAccessApp
import com.onyxdrive.carhub.cockpit.TelemetryTracker
import com.onyxdrive.carhub.cockpit.WeatherRepository
import com.onyxdrive.carhub.cockpit.bearingToCardinal
import com.onyxdrive.carhub.cockpit.formatTripDuration
import com.onyxdrive.carhub.design.AdaptiveDensity
import com.onyxdrive.carhub.design.AdaptiveGeometry
import com.onyxdrive.carhub.design.CarDisplayPreset
import com.onyxdrive.carhub.design.DynamicPalette
import com.onyxdrive.carhub.design.OnyxDayPalette
import com.onyxdrive.carhub.design.OnyxNightPalette
import com.onyxdrive.carhub.design.OnyxPalette
import com.onyxdrive.carhub.design.ThemeMode
import com.onyxdrive.carhub.design.resolveNightMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
    fun chevroletOnixLtzNightPalette_matchesExactOemTokensAndWcagAa() {
        assertEquals(Color(0xFF07080A), OnyxNightPalette.background)
        assertEquals(Color(0xFF101318), OnyxNightPalette.surface)
        assertEquals(Color(0xFF222730), OnyxNightPalette.glassBorder)
        assertEquals(Color(0xFF171B22), OnyxNightPalette.surfaceElevated)
        assertEquals(Color(0xFF2C3340), OnyxNightPalette.borderElevated)
        assertEquals(Color(0xFFF3F5F8), OnyxNightPalette.textPrimary)
        assertEquals(Color(0xFF9AA3B2), OnyxNightPalette.textSecondary)
        assertEquals(Color(0xFF646E7E), OnyxNightPalette.textMuted)
        assertEquals(Color(0xFF2196F3), OnyxNightPalette.accent)
        assertEquals(Color(0xFF38BDF8), OnyxNightPalette.accentHighlight)
        assertEquals(Color(0xFFEF4444), OnyxNightPalette.danger)
        assertEquals(Color(0xFFD4A017), OnyxNightPalette.chevyGold)
        assertTrue(OnyxNightPalette.isNight)

        assertPaletteWcagAa("OnyxNightPalette", OnyxNightPalette)
    }

    @Test
    fun chevroletOnixLtzDayPalette_matchesExactOemTokensAndWcagAa() {
        assertEquals(Color(0xFFEEF1F5), OnyxDayPalette.background)
        assertEquals(Color(0xFFFFFFFF), OnyxDayPalette.surface)
        assertEquals(Color(0xFFD6DCE5), OnyxDayPalette.glassBorder)
        assertEquals(Color(0xFFE6EBF2), OnyxDayPalette.surfaceElevated)
        assertEquals(Color(0xFF0E1116), OnyxDayPalette.textPrimary)
        assertEquals(Color(0xFF4E5868), OnyxDayPalette.textSecondary)
        assertEquals(Color(0xFF0284C7), OnyxDayPalette.accentHighlight)
        assertEquals(Color(0xFFD4A017), OnyxDayPalette.chevyGold)
        assertFalse(OnyxDayPalette.isNight)

        assertPaletteWcagAa("OnyxDayPalette", OnyxDayPalette)
    }

    @Test
    fun dynamicPalette_liftsLowContrastAlbumAccent() {
        val darkBlue = Color(0xFF151924)
        val adjustedNight = DynamicPalette.ensureMinContrast(
            accent = darkBlue,
            surface = OnyxNightPalette.surface,
            isNightMode = true,
            minRatio = 4.5f,
        )
        assertTrue(
            DynamicPalette.contrastRatio(adjustedNight, OnyxNightPalette.surface) >= 4.5f,
        )

        val veryLightAccent = Color(0xFFF6F7FA)
        val adjustedDay = DynamicPalette.ensureMinContrast(
            accent = veryLightAccent,
            surface = OnyxDayPalette.surface,
            isNightMode = false,
            minRatio = 4.5f,
        )
        assertTrue(
            DynamicPalette.contrastRatio(adjustedDay, OnyxDayPalette.surface) >= 4.5f,
        )
    }

    @Test
    fun adaptiveGeometry_enforcesUnifiedTokensAndZeroOverflowAcross8InchPresets() {
        val geo720 = AdaptiveGeometry.resolve(widthPx = 1280, heightPx = 720, densityDpi = 145)
        assertEquals(CarDisplayPreset.HD_720P, geo720.preset)
        assertFalse(geo720.isCompact)
        assertEquals(20.dp, geo720.cardCornerRadius)
        assertEquals(14.dp, geo720.buttonCornerRadius)
        assertEquals(16.dp, geo720.outerPadding)
        assertEquals(12.dp, geo720.sectionSpacing)
        assertEquals(56.dp, geo720.minTouchTarget)
        assertEquals(1.0f, geo720.scaleFactor, 0.001f)
        assertCanonicalCanvasFitsWithoutOverflow(geo720, canvasWidthDp = 1280, canvasHeightDp = 720)

        val geo480 = AdaptiveGeometry.resolve(widthPx = 800, heightPx = 480, densityDpi = 120)
        assertEquals(CarDisplayPreset.WVGA_480P, geo480.preset)
        assertTrue(geo480.isCompact)
        assertEquals(20.dp, geo480.cardCornerRadius)
        assertEquals(14.dp, geo480.buttonCornerRadius)
        assertEquals(16.dp, geo480.outerPadding)
        assertEquals(12.dp, geo480.sectionSpacing)
        assertEquals(56.dp, geo480.minTouchTarget)
        assertTrue("480p scale factor should scale proportionally below 720p", geo480.scaleFactor < 0.70f)
        assertCanonicalCanvasFitsWithoutOverflow(geo480, canvasWidthDp = 800, canvasHeightDp = 480)
    }

    @Test
    fun adaptiveGeometry_handlesPortraitDimensionsByNormalizingLandscape() {
        val geo = AdaptiveGeometry.resolve(widthPx = 720, heightPx = 1280, densityDpi = 145)
        assertEquals(1280, geo.widthPx)
        assertEquals(720, geo.heightPx)
        assertEquals(CarDisplayPreset.HD_720P, geo.preset)
    }

    @Test
    fun adaptiveDensity_scalesSmallLandscapeCanvasesProportionallyAndIgnoresRoomyOrPip() {
        // Normal portrait/small-width check
        assertNull(AdaptiveDensity.scale(windowDp = 800, displayDp = 800))
        assertNull(AdaptiveDensity.scale(windowDp = 360, displayDp = 360))
        assertNull(AdaptiveDensity.scale(windowDp = 260, displayDp = 800))
        val tinyScale = AdaptiveDensity.scale(windowDp = 240, displayDp = 240)
        assertNotNull(tinyScale)
        assertEquals(240f / 360f, tinyScale!!, 0.001f)

        // Roomy 1280x720 and 800x480 logical canvases: untouched
        assertNull(AdaptiveDensity.scaleForCanvas(1280, 720, 1280, 720))
        assertNull(AdaptiveDensity.scaleForCanvas(800, 480, 800, 480))

        // PiP window on a roomy display: untouched
        assertNull(AdaptiveDensity.scaleForCanvas(480, 270, 1280, 720))

        // High-DPI 800x480 panel (e.g. 640x384 dp) -> scales down to exact 800x480 dp logical canvas
        val wvgaScale = AdaptiveDensity.scaleForCanvas(640, 384, 640, 384)
        assertNotNull(wvgaScale)
        assertEquals(0.8f, wvgaScale!!, 0.001f)

        // Phone landscape preview (e.g. 914x411 dp) -> scales height to 480 dp so nothing clips vertically
        val phoneScale = AdaptiveDensity.scaleForCanvas(914, 411, 914, 411)
        assertNotNull(phoneScale)
        assertEquals(411f / 480f, phoneScale!!, 0.001f)
    }

    @Test
    fun navigationAndDirectAccessContracts_matchFixedLtzLayout() {
        assertEquals(
            listOf(
                CarDestination.HOME,
                CarDestination.YOUTUBE,
                CarDestination.TV_WEB,
                CarDestination.MIRROR,
            ),
            CarDestination.entries,
        )
        assertEquals(
            listOf("Início", "YouTube", "TV & Web", "Espelhar"),
            CarDestination.entries.map { it.label },
        )

        assertEquals(6, DirectAccessApp.entries.size)
        assertEquals(
            listOf("YouTube", "TV Aberta", "Pluto TV", "Globoplay", "Netflix", "Espelhar"),
            DirectAccessApp.entries.map { it.title },
        )
    }

    @Test
    fun coarseLocationAndWeatherParsing_zeroContinuousGpsAndParsesRainPercent() {
        assertTrue(
            "Coarse weather interval must be >= 15 minutes",
            TelemetryTracker.COARSE_INTERVAL_MS >= 15 * 60_000L,
        )
        assertTrue(
            "Coarse weather distance must be >= 5 km",
            TelemetryTracker.COARSE_MIN_DISTANCE_METERS >= 5_000f,
        )

        val sampleJson = """
            {
              "utc_offset_seconds": -10800,
              "current": {
                "temperature_2m": 24.4,
                "apparent_temperature": 25.1,
                "weather_code": 2,
                "wind_speed_10m": 11.2
              },
              "daily": {
                "temperature_2m_max": [28.0],
                "temperature_2m_min": [18.5],
                "precipitation_probability_max": [45]
              }
            }
        """.trimIndent()
        val parsed = WeatherRepository.parseOpenMeteoJson(sampleJson, nowMs = 1_700_000_000_000L)
        assertEquals(24.4, parsed.tempC, 0.01)
        assertEquals(28.0, parsed.highC, 0.01)
        assertEquals(18.5, parsed.lowC, 0.01)
        assertEquals(45, parsed.rainProbabilityPercent)
        assertEquals("Parcialmente nublado", parsed.conditionLabelPtBr())

        assertEquals("N", bearingToCardinal(0f))
        assertEquals("L", bearingToCardinal(90f))
        assertEquals("S", bearingToCardinal(180f))
        assertEquals("O", bearingToCardinal(270f))
        assertEquals("05:09", formatTripDuration(309))
    }

    private fun assertPaletteWcagAa(name: String, palette: OnyxPalette) {
        val surfaces = mapOf(
            "background" to palette.background,
            "surface" to palette.surface,
            "surfaceElevated" to palette.surfaceElevated,
            "railSurface" to palette.railSurface,
        )
        for ((surfaceName, surfaceColor) in surfaces) {
            assertTrue(
                "$name textPrimary on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.textPrimary, surfaceColor) >= 4.5f,
            )
            assertTrue(
                "$name textSecondary on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.textSecondary, surfaceColor) >= 4.5f,
            )
            assertTrue(
                "$name accent on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.accent, surfaceColor) >= 4.5f,
            )
            assertTrue(
                "$name good on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.good, surfaceColor) >= 4.5f,
            )
            assertTrue(
                "$name warning on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.warning, surfaceColor) >= 4.5f,
            )
            assertTrue(
                "$name danger on $surfaceName must be >= 4.5",
                DynamicPalette.contrastRatio(palette.danger, surfaceColor) >= 4.5f,
            )
        }
        assertTrue(
            "$name onAccent on accent must be >= 4.5",
            DynamicPalette.contrastRatio(palette.onAccent, palette.accent) >= 4.5f,
        )
    }

    private fun assertCanonicalCanvasFitsWithoutOverflow(
        geo: com.onyxdrive.carhub.design.CarGeometry,
        canvasWidthDp: Int,
        canvasHeightDp: Int,
    ) {
        // 1. AppRail vertical fit: top status (~48dp) + 4 nav items (>= 56dp each) + gaps + footer (56dp)
        val railAvailableHeight = canvasHeightDp - 24f
        val railNavBudget = railAvailableHeight - 48f - 56f - (4 * 8f)
        val perNavItemHeight = railNavBudget / CarDestination.entries.size
        assertTrue(
            "AppRail item height ($perNavItemHeight dp) must be >= 56dp without scroll on ${canvasWidthDp}x${canvasHeightDp}",
            perNavItemHeight >= geo.minTouchTarget.value,
        )

        // 2. Cockpit 60/40 horizontal & vertical fit
        val contentWidth = canvasWidthDp - geo.railWidth.value - (geo.outerPadding.value * 2f) - geo.sectionSpacing.value
        val contentHeight = canvasHeightDp - (geo.outerPadding.value * 2f) - geo.sectionSpacing.value
        val leftWidth = contentWidth * 0.60f
        val rightWidth = contentWidth * 0.40f

        // Direct Access 2x3 tiles must fit >= 56dp wide & tall without clipping
        val gridHeight = contentHeight * 0.55f - (geo.cardPadding.value * 2f) - 10f
        val tileHeight = gridHeight / 2f
        val gridWidth = leftWidth - (geo.cardPadding.value * 2f) - 20f
        val tileWidth = gridWidth / 3f
        assertTrue("2x3 tile height ($tileHeight dp) >= 56dp", tileHeight >= geo.minTouchTarget.value)
        assertTrue("2x3 tile width ($tileWidth dp) >= 90dp for untruncated labels", tileWidth >= 90f)

        // Travel mode 3 pill toggles must fit >= 56dp wide each inside Right 40%
        val pillsWidth = rightWidth - (geo.cardPadding.value * 2f) - 16f
        val pillWidth = pillsWidth / 3f
        assertTrue("Travel pill width ($pillWidth dp) >= 56dp", pillWidth >= geo.minTouchTarget.value)
    }
}
