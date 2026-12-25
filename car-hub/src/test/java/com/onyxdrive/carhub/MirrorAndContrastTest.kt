package com.onyxdrive.carhub

import androidx.compose.ui.graphics.Color
import com.onyxdrive.carhub.design.DynamicPalette
import com.onyxdrive.carhub.design.OnyxDayPalette
import com.onyxdrive.carhub.design.OnyxNightPalette
import com.onyxdrive.carhub.design.OnyxPalette
import com.onyxdrive.carhub.mirror.MirrorScaleMode
import com.onyxdrive.carhub.mirror.MirrorViewport
import com.onyxdrive.carhub.mirror.TouchCoordinateMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorAndContrastTest {

    @Test
    fun aspectFit_pillarboxPortraitInLandscape720p_mapsSubpixelAndClampsEdges() {
        val viewport = MirrorViewport(
            containerWidth = 1280f,
            containerHeight = 720f,
            sourceWidth = 1080f,
            sourceHeight = 1920f,
            scaleMode = MirrorScaleMode.ASPECT_FIT,
        )

        // scale = min(1280/1080, 720/1920) = 0.375; rendered = 405 x 720; offsetX = 437.5
        assertEquals(0.375f, TouchCoordinateMapper.computeScale(viewport), 1e-4f)
        val rect = TouchCoordinateMapper.computeContentRect(viewport)
        assertEquals(437.5f, rect.left, 1e-3f)
        assertEquals(0f, rect.top, 1e-3f)
        assertEquals(842.5f, rect.right, 1e-3f)
        assertEquals(720f, rect.bottom, 1e-3f)

        // Exact center -> exact phone center
        val center = TouchCoordinateMapper.mapPoint(640f, 360f, viewport)
        assertEquals(540f, center.x, 1e-3f)
        assertEquals(960f, center.y, 1e-3f)

        // Content edges -> exact 0..source bounds
        val topLeft = TouchCoordinateMapper.mapPoint(437.5f, 0f, viewport)
        assertEquals(0f, topLeft.x, 1e-3f)
        assertEquals(0f, topLeft.y, 1e-3f)

        val bottomRight = TouchCoordinateMapper.mapPoint(842.5f, 720f, viewport)
        assertEquals(1080f, bottomRight.x, 1e-3f)
        assertEquals(1920f, bottomRight.y, 1e-3f)

        // Letterbox / pillarbox margins are flagged outside content and clamped to edges
        assertFalse(TouchCoordinateMapper.isInsideContent(100f, 360f, viewport))
        assertFalse(TouchCoordinateMapper.isInsideContent(1200f, 360f, viewport))
        assertTrue(TouchCoordinateMapper.isInsideContent(640f, 360f, viewport))

        val clampedLeft = TouchCoordinateMapper.mapPoint(100f, -40f, viewport)
        assertEquals(0f, clampedLeft.x, 1e-3f)
        assertEquals(0f, clampedLeft.y, 1e-3f)

        val clampedRight = TouchCoordinateMapper.mapPoint(1250f, 900f, viewport)
        assertEquals(1080f, clampedRight.x, 1e-3f)
        assertEquals(1920f, clampedRight.y, 1e-3f)
    }

    @Test
    fun aspectFit_letterboxUltrawideIn480p_mapsTopBottomBarsAndSubpixelCenter() {
        val viewport = MirrorViewport(
            containerWidth = 800f,
            containerHeight = 480f,
            sourceWidth = 2400f,
            sourceHeight = 1080f,
            scaleMode = MirrorScaleMode.ASPECT_FIT,
        )

        // scale = min(800/2400, 480/1080) = 1/3; rendered = 800 x 360; offsetY = 60
        assertEquals(1f / 3f, TouchCoordinateMapper.computeScale(viewport), 1e-4f)
        val rect = TouchCoordinateMapper.computeContentRect(viewport)
        assertEquals(0f, rect.left, 1e-3f)
        assertEquals(60f, rect.top, 1e-3f)
        assertEquals(800f, rect.right, 1e-3f)
        assertEquals(420f, rect.bottom, 1e-3f)

        assertFalse(TouchCoordinateMapper.isInsideContent(400f, 20f, viewport))
        assertFalse(TouchCoordinateMapper.isInsideContent(400f, 450f, viewport))
        assertTrue(TouchCoordinateMapper.isInsideContent(400f, 240f, viewport))

        // Top black bar clamps to y = 0; bottom black bar clamps to y = 1080
        val topBar = TouchCoordinateMapper.mapPoint(400f, 10f, viewport)
        assertEquals(1200f, topBar.x, 1e-2f)
        assertEquals(0f, topBar.y, 1e-3f)

        val bottomBar = TouchCoordinateMapper.mapPoint(400f, 470f, viewport)
        assertEquals(1200f, bottomBar.x, 1e-2f)
        assertEquals(1080f, bottomBar.y, 1e-3f)
    }

    @Test
    fun fillMode_centerCropPortraitInLandscape720p_mapsSymmetrically() {
        val viewport = MirrorViewport(
            containerWidth = 1280f,
            containerHeight = 720f,
            sourceWidth = 1080f,
            sourceHeight = 1920f,
            scaleMode = MirrorScaleMode.FILL,
        )

        val expectedScale = 1280f / 1080f
        assertEquals(expectedScale, TouchCoordinateMapper.computeScale(viewport), 1e-4f)

        val center = TouchCoordinateMapper.mapPoint(640f, 360f, viewport)
        assertEquals(540f, center.x, 1e-2f)
        assertEquals(960f, center.y, 1e-2f)

        val topLeft = TouchCoordinateMapper.mapPoint(0f, 0f, viewport)
        val bottomRight = TouchCoordinateMapper.mapPoint(1280f, 720f, viewport)
        assertEquals(0f, topLeft.x, 1e-2f)
        assertEquals(1080f, bottomRight.x, 1e-2f)
        // Visible vertical span = 720 / (1280/1080) = 607.5 px centered on 960 -> [656.25, 1263.75]
        assertEquals(656.25f, topLeft.y, 1e-2f)
        assertEquals(1263.75f, bottomRight.y, 1e-2f)
        assertEquals(960f - topLeft.y, bottomRight.y - 960f, 1e-2f)
    }

    @Test
    fun dragDeltasAndSwipes_scaleProportionallyAndClampBounds() {
        val fitViewport = MirrorViewport(
            containerWidth = 1280f,
            containerHeight = 720f,
            sourceWidth = 2560f,
            sourceHeight = 1440f,
            scaleMode = MirrorScaleMode.ASPECT_FIT,
        )

        // Exact 0.5 scale -> container delta doubles in phone pixels
        val delta = TouchCoordinateMapper.mapDelta(100.5f, -40.25f, fitViewport)
        assertEquals(201.0f, delta.x, 1e-3f)
        assertEquals(-80.5f, delta.y, 1e-3f)

        // Swipe starting out of bounds clamps cleanly while preserving in-bounds endpoint
        val (start, end) = TouchCoordinateMapper.mapSwipe(
            startX = -50f,
            startY = 360f,
            endX = 640f,
            endY = 750f,
            viewport = fitViewport,
        )
        assertEquals(0f, start.x, 1e-3f)
        assertEquals(720f, start.y, 1e-3f)
        assertEquals(1280f, end.x, 1e-3f)
        assertEquals(1440f, end.y, 1e-3f)
    }

    @Test
    fun invalidViewportAndCaptureSizeHelpers_handleEdgeCasesSafely() {
        val invalid = MirrorViewport(0f, 720f, 1080f, 1920f, MirrorScaleMode.ASPECT_FIT)
        assertEquals(0f, TouchCoordinateMapper.computeScale(invalid), 1e-6f)
        assertFalse(TouchCoordinateMapper.isInsideContent(10f, 10f, invalid))
        val p = TouchCoordinateMapper.mapPoint(10f, 10f, invalid)
        assertEquals(0f, p.x, 1e-6f)
        assertEquals(0f, p.y, 1e-6f)
        val d = TouchCoordinateMapper.mapDelta(25f, 25f, invalid)
        assertEquals(0f, d.x, 1e-6f)
        assertEquals(0f, d.y, 1e-6f)

        // 16:9 landscape phone -> exact 1280x720 even capture
        val (capW16, capH16) = TouchCoordinateMapper.computeCaptureSize(2560, 1440, 1280, 720)
        assertEquals(1280, capW16)
        assertEquals(720, capH16)

        // Portrait phone -> even dimensions preserving aspect ratio within 1280x720
        val (capWP, capHP) = TouchCoordinateMapper.computeCaptureSize(1080, 2400, 1280, 720)
        assertEquals(0, capWP % 2)
        assertEquals(0, capHP % 2)
        assertEquals(720, capHP)
        assertEquals(324, capWP)
    }

    @Test
    fun lightAndDarkPalettes_meetWcagAaContrastForPrimarySecondaryAndSemanticText() {
        assertPaletteMeetsWcagAa("OnyxNightPalette", OnyxNightPalette)
        assertPaletteMeetsWcagAa("OnyxDayPalette", OnyxDayPalette)
    }

    @Test
    fun dynamicPalette_guaranteesWcagAaContrastAndReadableOnAccent() {
        val lowContrastNight = Color(0xFF1A1F2C)
        val liftedNight = DynamicPalette.ensureMinContrast(
            accent = lowContrastNight,
            surface = OnyxNightPalette.surface,
            isNightMode = true,
        )
        assertTrue(
            "Dynamic night accent must clear WCAG AA 4.5:1",
            DynamicPalette.contrastRatio(liftedNight, OnyxNightPalette.surface) >= 4.5f,
        )

        val lowContrastDay = Color(0xFFE5EAF2)
        val liftedDay = DynamicPalette.ensureMinContrast(
            accent = lowContrastDay,
            surface = OnyxDayPalette.surface,
            isNightMode = false,
        )
        assertTrue(
            "Dynamic day accent must clear WCAG AA 4.5:1",
            DynamicPalette.contrastRatio(liftedDay, OnyxDayPalette.surface) >= 4.5f,
        )

        val sampleAccents = listOf(
            OnyxNightPalette.accent,
            OnyxDayPalette.accent,
            Color(0xFF1DB954),
            Color(0xFFFFC107),
            Color(0xFF6B21A8),
            Color(0xFFE50914),
        )
        for (accent in sampleAccents) {
            val ink = DynamicPalette.onAccentColor(accent)
            val ratio = DynamicPalette.contrastRatio(ink, accent)
            assertTrue(
                "onAccentColor($accent) contrast $ratio must be >= 4.5",
                ratio >= 4.5f,
            )
        }
    }

    private fun assertPaletteMeetsWcagAa(name: String, palette: OnyxPalette) {
        val surfaces = mapOf(
            "background" to palette.background,
            "surface" to palette.surface,
            "surfaceElevated" to palette.surfaceElevated,
            "railSurface" to palette.railSurface,
        )

        for ((surfaceName, surfaceColor) in surfaces) {
            val primaryRatio = DynamicPalette.contrastRatio(palette.textPrimary, surfaceColor)
            val secondaryRatio = DynamicPalette.contrastRatio(palette.textSecondary, surfaceColor)
            val accentRatio = DynamicPalette.contrastRatio(palette.accent, surfaceColor)
            val goodRatio = DynamicPalette.contrastRatio(palette.good, surfaceColor)
            val warningRatio = DynamicPalette.contrastRatio(palette.warning, surfaceColor)
            val dangerRatio = DynamicPalette.contrastRatio(palette.danger, surfaceColor)

            assertTrue("$name textPrimary on $surfaceName ($primaryRatio) < 4.5", primaryRatio >= 4.5f)
            assertTrue("$name textSecondary on $surfaceName ($secondaryRatio) < 4.5", secondaryRatio >= 4.5f)
            assertTrue("$name accent on $surfaceName ($accentRatio) < 4.5", accentRatio >= 4.5f)
            assertTrue("$name good on $surfaceName ($goodRatio) < 4.5", goodRatio >= 4.5f)
            assertTrue("$name warning on $surfaceName ($warningRatio) < 4.5", warningRatio >= 4.5f)
            assertTrue("$name danger on $surfaceName ($dangerRatio) < 4.5", dangerRatio >= 4.5f)
        }

        // Worst-case album-tinted card surface
        val extremeAlbum = if (palette.isNight) Color.White else Color.Black
        val tintedSurface = palette.albumTintedSurface(extremeAlbum)
        assertTrue(
            "$name textPrimary on albumTintedSurface < 4.5",
            DynamicPalette.contrastRatio(palette.textPrimary, tintedSurface) >= 4.5f,
        )
        assertTrue(
            "$name textSecondary on albumTintedSurface < 4.5",
            DynamicPalette.contrastRatio(palette.textSecondary, tintedSurface) >= 4.5f,
        )

        // Button ink on accent
        val onAccentRatio = DynamicPalette.contrastRatio(palette.onAccent, palette.accent)
        assertTrue("$name onAccent on accent ($onAccentRatio) < 4.5", onAccentRatio >= 4.5f)
    }
}
