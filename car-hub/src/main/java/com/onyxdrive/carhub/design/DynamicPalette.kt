package com.onyxdrive.carhub.design

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts dynamic Material You album-art accents using [androidx.palette.graphics.Palette]
 * and adjusts contrast so controls and progress indicators remain readable in both OLED night
 * and bright daylight driving conditions.
 */
object DynamicPalette {
    /** WCAG 2.1 AA minimum contrast ratio for normal text (4.5:1). */
    const val MIN_TEXT_CONTRAST_RATIO = 4.5f

    /** WCAG 2.1 AA minimum contrast ratio for large icons/UI indicators (3.0:1). */
    const val MIN_UI_CONTRAST_RATIO = 3.0f

    private val DARK_INK = Color(0xFF0E1117)
    private val LIGHT_INK = Color(0xFFF3F6FC)

    /**
     * Extracts the best vibrant/muted accent color from [bitmap] synchronously (call off-main-thread).
     */
    fun extractAccent(bitmap: Bitmap, fallback: Color, isNightMode: Boolean): Color {
        val palette = Palette.from(bitmap)
            .maximumColorCount(16)
            .resizeBitmapArea(128 * 128)
            .generate()

        val candidates = if (isNightMode) {
            listOfNotNull(
                palette.lightVibrantSwatch,
                palette.vibrantSwatch,
                palette.lightMutedSwatch,
                palette.dominantSwatch,
                palette.mutedSwatch,
            )
        } else {
            listOfNotNull(
                palette.vibrantSwatch,
                palette.darkVibrantSwatch,
                palette.dominantSwatch,
                palette.darkMutedSwatch,
                palette.mutedSwatch,
            )
        }

        val raw = candidates.firstOrNull()?.let { Color(it.rgb) } ?: fallback
        val referenceSurface = if (isNightMode) OnyxNightPalette.surface else OnyxDayPalette.surface
        return ensureMinContrast(raw, referenceSurface, isNightMode, MIN_TEXT_CONTRAST_RATIO)
    }

    /**
     * Nudges [accent] toward high-luminance tint (night) or deep ink (day) until it meets
     * [minRatio] WCAG contrast against [surface].
     */
    fun ensureMinContrast(
        accent: Color,
        surface: Color,
        isNightMode: Boolean,
        minRatio: Float = MIN_TEXT_CONTRAST_RATIO,
    ): Color {
        if (contrastRatio(accent, surface) >= minRatio) return accent
        val target = if (isNightMode) LIGHT_INK else DARK_INK
        var current = accent
        for (step in 1..16) {
            current = lerp(accent, target, step / 16f)
            if (contrastRatio(current, surface) >= minRatio) return current
        }
        val extreme = if (isNightMode) Color.White else Color.Black
        return if (contrastRatio(target, surface) >= minRatio) target else extreme
    }

    /**
     * Computes the highest-contrast readable ink color (dark or white) over [accent].
     */
    fun onAccentColor(accent: Color): Color {
        val darkRatio = contrastRatio(DARK_INK, accent)
        val lightRatio = contrastRatio(Color.White, accent)
        return if (darkRatio >= lightRatio) DARK_INK else Color.White
    }

    /**
     * WCAG 2.1 contrast ratio between [a] and [b] (1.0 .. 21.0).
     */
    fun contrastRatio(a: Color, b: Color): Float {
        val l1 = a.luminance()
        val l2 = b.luminance()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}

/**
 * Remembers and smoothly animates a dynamic album-art accent color extracted via [DynamicPalette].
 */
@Composable
fun rememberDynamicAlbumAccent(
    artwork: Bitmap?,
    fallback: Color,
    isNightMode: Boolean,
): Color {
    var extracted by remember(fallback) { mutableStateOf(fallback) }

    LaunchedEffect(artwork, fallback, isNightMode) {
        extracted = if (artwork == null || artwork.isRecycled) {
            fallback
        } else {
            withContext(Dispatchers.Default) {
                runCatching {
                    DynamicPalette.extractAccent(artwork, fallback, isNightMode)
                }.getOrDefault(fallback)
            }
        }
    }

    val animated by animateColorAsState(
        targetValue = extracted,
        animationSpec = tween(durationMillis = 700),
        label = "dynamicAlbumAccent",
    )
    return animated
}
