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
 * Target 8-inch landscape display profiles for Chevrolet MyLink 3 and Android Auto head units.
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
 * Computed automotive UI geometry tokens scaled cleanly for 8" 720p vs 480p head-unit panels.
 * Touch targets stay strictly within the 56dp-64dp automotive glove/driving ergonomics band.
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

    val DefaultCardCornerRadius: Dp = 24.dp
    val TouchTargetCompact: Dp = 56.dp
    val TouchTargetStandard: Dp = 64.dp

    fun preset720p(dpi: Int = CarDisplayPreset.HD_720P.recommendedDpi): CarGeometry =
        resolve(widthPx = 1280, heightPx = 720, densityDpi = dpi)

    fun preset480p(dpi: Int = CarDisplayPreset.WVGA_480P.recommendedDpi): CarGeometry =
        resolve(widthPx = 800, heightPx = 480, densityDpi = dpi)

    /**
     * Resolves an automotive [CarGeometry] from physical/projected pixel dimensions and DPI.
     * Guarantees 24dp card rounding and 56dp-64dp minimum touch targets across 8" 720p and 480p panels.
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
        val scaleFactor = rawScale.coerceIn(0.68f, 1.15f)

        val railWidth = if (isCompact) 76.dp else 92.dp
        val minTouchTarget = if (isCompact) TouchTargetCompact else TouchTargetStandard
        val cardPadding = if (isCompact) 14.dp else 20.dp
        val sectionSpacing = if (isCompact) 10.dp else 16.dp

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
            sectionSpacing = sectionSpacing,
            isCompact = isCompact,
        )
    }
}

/**
 * Ported from Vela's AdaptiveDensity: shrinks densityDpi once inside `attachBaseContext`
 * only when the true physical display is narrower than [MIN_WIDTH_DP], preventing clipping
 * on misconfigured head-unit displays while leaving normal/large screens untouched.
 */
object AdaptiveDensity {
    const val MIN_WIDTH_DP = 360

    fun override(base: Context): Configuration? {
        val cfg = base.resources.configuration
        if (cfg.screenWidthDp <= 0 || cfg.screenWidthDp >= MIN_WIDTH_DP) return null
        val scale = scale(cfg.screenWidthDp, displayWidthDp(base, cfg)) ?: return null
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

    private fun displayWidthDp(base: Context, cfg: Configuration): Int {
        if (cfg.densityDpi <= 0) return 0
        val px = runCatching {
            val wm = base.getSystemService(WindowManager::class.java) ?: return@runCatching 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                wm.maximumWindowMetrics.bounds.width()
            } else {
                @Suppress("DEPRECATION")
                DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.widthPixels
            }
        }.getOrDefault(0)
        return if (px > 0) (px * DisplayMetrics.DENSITY_DEFAULT.toFloat() / cfg.densityDpi).roundToInt() else 0
    }
}

val LocalCarGeometry = compositionLocalOf { AdaptiveGeometry.preset720p() }
