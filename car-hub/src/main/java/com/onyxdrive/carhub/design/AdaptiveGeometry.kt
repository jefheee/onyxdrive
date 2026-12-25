package com.onyxdrive.carhub.design

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Canonical 8-inch landscape display profiles for Chevrolet MyLink 3 and Android Auto head units.
 */
enum class CarDisplayPreset(
    val widthPx: Int,
    val heightPx: Int,
    val recommendedDpi: Int,
    val label: String,
) {
    HD_720P(widthPx = 1280, heightPx = 720, recommendedDpi = 145, label = "8\" HD 1280x720"),
    WVGA_480P(widthPx = 800, heightPx = 480, recommendedDpi = 120, label = "8\" WVGA 800x480"),
    CUSTOM(widthPx = 1280, heightPx = 720, recommendedDpi = 160, label = "Personalizado"),
}

/**
 * Single canonical 8" landscape geometry tokens (`1280x720` logical reference, scaled cleanly on
 * `800x480` via [AdaptiveDensity]). Enforces unified 20.dp card radii, 14.dp button radii,
 * 16.dp outer padding, 12.dp gaps, and >= 56.dp automotive touch targets.
 */
@Immutable
data class CarGeometry(
    val widthPx: Int,
    val heightPx: Int,
    val densityDpi: Int,
    val preset: CarDisplayPreset,
    val scaleFactor: Float,
    val railWidth: Dp,
    val minTouchTarget: Dp,
    val cardCornerRadius: Dp,
    val cardPadding: Dp,
    val sectionSpacing: Dp,
    val isCompact: Boolean,
    val buttonCornerRadius: Dp = AdaptiveGeometry.DefaultButtonCornerRadius,
    val outerPadding: Dp = AdaptiveGeometry.OuterPadding,
) {
    val logicalWidthDp: Int
        get() = if (densityDpi > 0) (widthPx * DisplayMetrics.DENSITY_DEFAULT.toFloat() / densityDpi).roundToInt() else widthPx

    val logicalHeightDp: Int
        get() = if (densityDpi > 0) (heightPx * DisplayMetrics.DENSITY_DEFAULT.toFloat() / densityDpi).roundToInt() else heightPx
}

object AdaptiveGeometry {
    private const val REFERENCE_WIDTH_PX = 1280f
    private const val REFERENCE_HEIGHT_PX = 720f
    private const val COMPACT_HEIGHT_THRESHOLD_PX = 540
    private const val COMPACT_WIDTH_THRESHOLD_PX = 960

    val DefaultCardCornerRadius: Dp = 20.dp
    val DefaultButtonCornerRadius: Dp = 14.dp
    val OuterPadding: Dp = 16.dp
    val SectionGap: Dp = 12.dp
    val TouchTargetCompact: Dp = 56.dp
    val TouchTargetStandard: Dp = 56.dp

    fun preset720p(dpi: Int = CarDisplayPreset.HD_720P.recommendedDpi): CarGeometry =
        resolve(widthPx = 1280, heightPx = 720, densityDpi = dpi)

    fun preset480p(dpi: Int = CarDisplayPreset.WVGA_480P.recommendedDpi): CarGeometry =
        resolve(widthPx = 800, heightPx = 480, densityDpi = dpi)

    /**
     * Resolves canonical 8" landscape [CarGeometry] from physical/projected pixel dimensions and DPI.
     * Guarantees 20.dp card radii, 14.dp button radii, 16.dp outer padding, 12.dp gaps, and 56.dp min touch targets.
     */
    fun resolve(widthPx: Int, heightPx: Int, densityDpi: Int): CarGeometry {
        val safeWidth = widthPx.coerceAtLeast(320)
        val safeHeight = heightPx.coerceAtLeast(240)
        val safeDpi = if (densityDpi > 0) densityDpi else DisplayMetrics.DENSITY_DEFAULT

        val landscapeW = maxOf(safeWidth, safeHeight)
        val landscapeH = minOf(safeWidth, safeHeight)

        val preset = when {
            landscapeW in 1180..1440 && landscapeH in 640..820 -> CarDisplayPreset.HD_720P
            landscapeW in 720..920 && landscapeH in 420..560 -> CarDisplayPreset.WVGA_480P
            else -> CarDisplayPreset.CUSTOM
        }

        val isCompact = preset == CarDisplayPreset.WVGA_480P ||
            landscapeH <= COMPACT_HEIGHT_THRESHOLD_PX ||
            landscapeW <= COMPACT_WIDTH_THRESHOLD_PX

        val rawScale = min(landscapeW / REFERENCE_WIDTH_PX, landscapeH / REFERENCE_HEIGHT_PX)
        val scaleFactor = rawScale.coerceIn(0.625f, 1.15f)

        val railWidth = if (isCompact) 88.dp else 94.dp
        val minTouchTarget = TouchTargetStandard
        val cardPadding = if (isCompact) 14.dp else 16.dp

        return CarGeometry(
            widthPx = landscapeW,
            heightPx = landscapeH,
            densityDpi = safeDpi,
            preset = preset,
            scaleFactor = scaleFactor,
            railWidth = railWidth,
            minTouchTarget = minTouchTarget,
            cardCornerRadius = DefaultCardCornerRadius,
            cardPadding = cardPadding,
            sectionSpacing = SectionGap,
            isCompact = isCompact,
            buttonCornerRadius = DefaultButtonCornerRadius,
            outerPadding = OuterPadding,
        )
    }
}

/**
 * Proportional density scaler applied once inside `attachBaseContext`.
 * Guarantees that both 8" WVGA (`800x480`) head units and high-DPI phone landscape previews
 * receive at least the canonical `800dp x 480dp` logical canvas so cards and labels never clip.
 */
object AdaptiveDensity {
    const val MIN_WIDTH_DP = 360
    const val CANONICAL_LANDSCAPE_MIN_WIDTH_DP = 800
    const val CANONICAL_LANDSCAPE_MIN_HEIGHT_DP = 480

    fun override(base: Context): Configuration? {
        val cfg = base.resources.configuration
        if (cfg.screenWidthDp <= 0 || cfg.screenHeightDp <= 0) return null
        val (displayW, displayH) = displayDimensionsDp(base, cfg)
        val scale = scaleForCanvas(
            windowWidthDp = cfg.screenWidthDp,
            windowHeightDp = cfg.screenHeightDp,
            displayWidthDp = displayW,
            displayHeightDp = displayH,
        ) ?: return null
        return Configuration().apply {
            densityDpi = (cfg.densityDpi * scale).roundToInt().coerceAtLeast(1)
            screenWidthDp = (cfg.screenWidthDp / scale).roundToInt()
            screenHeightDp = (cfg.screenHeightDp / scale).roundToInt()
            smallestScreenWidthDp = (cfg.smallestScreenWidthDp / scale).roundToInt()
        }
    }

    internal fun scale(windowDp: Int, displayDp: Int): Float? {
        if (windowDp <= 0 || windowDp >= MIN_WIDTH_DP) return null
        val widthDp = if (displayDp > 0) displayDp else windowDp
        return if (widthDp >= MIN_WIDTH_DP) null else widthDp.toFloat() / MIN_WIDTH_DP
    }

    internal fun scaleForCanvas(
        windowWidthDp: Int,
        windowHeightDp: Int,
        displayWidthDp: Int,
        displayHeightDp: Int,
    ): Float? {
        if (windowWidthDp <= 0 || windowHeightDp <= 0) return null
        val isLandscape = windowWidthDp >= windowHeightDp
        if (!isLandscape) {
            return scale(windowWidthDp, displayWidthDp)
        }
        val effectiveW = if (displayWidthDp > 0) maxOf(displayWidthDp, displayHeightDp) else windowWidthDp
        val effectiveH = if (displayHeightDp > 0) minOf(displayWidthDp, displayHeightDp) else windowHeightDp

        // Ignore small split-screen / PiP windows hosted on an already roomy display.
        if (effectiveW >= CANONICAL_LANDSCAPE_MIN_WIDTH_DP &&
            effectiveH >= CANONICAL_LANDSCAPE_MIN_HEIGHT_DP
        ) {
            return null
        }

        val scaleW = effectiveW.toFloat() / CANONICAL_LANDSCAPE_MIN_WIDTH_DP
        val scaleH = effectiveH.toFloat() / CANONICAL_LANDSCAPE_MIN_HEIGHT_DP
        val requiredScale = min(scaleW, scaleH)
        return if (requiredScale < 0.995f) requiredScale.coerceAtLeast(0.45f) else null
    }

    private fun displayDimensionsDp(base: Context, cfg: Configuration): Pair<Int, Int> {
        if (cfg.densityDpi <= 0) return 0 to 0
        val (pxW, pxH) = runCatching {
            val wm = base.getSystemService(WindowManager::class.java) ?: return@runCatching 0 to 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.maximumWindowMetrics.bounds
                bounds.width() to bounds.height()
            } else {
                @Suppress("DEPRECATION")
                val dm = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
                dm.widthPixels to dm.heightPixels
            }
        }.getOrDefault(0 to 0)
        if (pxW <= 0 || pxH <= 0) return 0 to 0
        val wDp = (pxW * DisplayMetrics.DENSITY_DEFAULT.toFloat() / cfg.densityDpi).roundToInt()
        val hDp = (pxH * DisplayMetrics.DENSITY_DEFAULT.toFloat() / cfg.densityDpi).roundToInt()
        return wDp to hDp
    }
}

val LocalCarGeometry = compositionLocalOf { AdaptiveGeometry.preset720p() }
