package com.onyxdrive.carhub.design

import android.content.res.Configuration
import android.os.Build
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Day/Night theme policy following Android Auto's head-unit light sensor (`AUTO`)
 * or explicit user override in Quick Settings.
 */
enum class ThemeMode(val label: String) {
    AUTO("Automático"),
    DAY("Claro"),
    NIGHT("Escuro"),
}

/**
 * Resolves whether OLED Night Mode should be active given [mode] and Android `Configuration.uiMode`.
 */
fun resolveNightMode(mode: ThemeMode, uiMode: Int): Boolean = when (mode) {
    ThemeMode.NIGHT -> true
    ThemeMode.DAY -> false
    ThemeMode.AUTO -> (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}

@Immutable
data class OnyxPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val railSurface: Color,
    val glassBorder: Color,
    val glassTopHighlight: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentContainer: Color,
    val onAccent: Color,
    val good: Color,
    val warning: Color,
    val danger: Color,
    val isNight: Boolean,
) {
    /** Returns a subtly album-art tinted card surface while keeping OLED contrast safe. */
    fun albumTintedSurface(albumAccent: Color): Color =
        lerp(surface, albumAccent, if (isNight) 0.16f else 0.10f)
}

/**
 * OLED-first Coolwalk/CarPlay dark palette (`#0E1117` background, `#171B24` primary cards).
 */
val OnyxNightPalette = OnyxPalette(
    background = Color(0xFF0E1117),
    surface = Color(0xFF171B24),
    surfaceElevated = Color(0xFF202634),
    railSurface = Color(0xFF12161F),
    glassBorder = Color(0x28FFFFFF),
    glassTopHighlight = Color(0x36FFFFFF),
    textPrimary = Color(0xFFF3F6FC),
    textSecondary = Color(0xFFB2BCCF),
    accent = Color(0xFF6EA8FE),
    accentContainer = Color(0xFF1E3252),
    onAccent = Color(0xFF0B111A),
    good = Color(0xFF3DD68C),
    warning = Color(0xFFF5A524),
    danger = Color(0xFFFF6B70),
    isNight = true,
)

/**
 * High-contrast daylight Material You inspired palette for direct sunlight readability.
 * Primary, secondary, and semantic colors meet WCAG AA (>= 4.5:1) across all surfaces.
 */
val OnyxDayPalette = OnyxPalette(
    background = Color(0xFFEEF2F7),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF5F7FB),
    railSurface = Color(0xFFE4EAF3),
    glassBorder = Color(0x220E1117),
    glassTopHighlight = Color(0xE6FFFFFF),
    textPrimary = Color(0xFF0E1117),
    textSecondary = Color(0xFF424E61),
    accent = Color(0xFF1652B8),
    accentContainer = Color(0xFFDCE8FF),
    onAccent = Color(0xFFFFFFFF),
    good = Color(0xFF116A32),
    warning = Color(0xFF8F4F00),
    danger = Color(0xFFB42328),
    isNight = false,
)

val LocalOnyxPalette = compositionLocalOf { OnyxNightPalette }

private const val THEME_FADE_MS = 900
private const val TEXT_FLIP_START = 0.42f
private const val TEXT_FLIP_END = 0.58f

private fun smoothStep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private val OnyxTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 48.sp,
        lineHeight = 52.sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

/**
 * Root theme for OnyxDrive Car Hub.
 * Crossfades smoothly between OLED Night (`#0E1117`/`#171B24`) and Dynamic Material You Light
 * while flipping text contrast cleanly across mid-luminance (inspired by BetterAuto's CarTheme).
 */
@Composable
fun OnyxTheme(
    themeMode: ThemeMode = ThemeMode.AUTO,
    geometry: CarGeometry = LocalCarGeometry.current,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val isNight = resolveNightMode(themeMode, configuration.uiMode)

    val dayBase = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dyn = dynamicLightColorScheme(context)
        val safeAccent = DynamicPalette.ensureMinContrast(
            accent = dyn.primary,
            surface = OnyxDayPalette.railSurface,
            isNightMode = false,
            minRatio = DynamicPalette.MIN_TEXT_CONTRAST_RATIO,
        )
        OnyxDayPalette.copy(
            background = lerp(OnyxDayPalette.background, dyn.surfaceContainerLow, 0.45f),
            accent = safeAccent,
            accentContainer = dyn.primaryContainer,
            onAccent = DynamicPalette.onAccentColor(safeAccent),
        )
    } else {
        OnyxDayPalette
    }

    val nightProgress by animateFloatAsState(
        targetValue = if (isNight) 1f else 0f,
        animationSpec = tween(durationMillis = THEME_FADE_MS, easing = FastOutSlowInEasing),
        label = "onyxThemeFade",
    )
    val textProgress = smoothStep((nightProgress - TEXT_FLIP_START) / (TEXT_FLIP_END - TEXT_FLIP_START))

    val activePalette = OnyxPalette(
        background = lerp(dayBase.background, OnyxNightPalette.background, nightProgress),
        surface = lerp(dayBase.surface, OnyxNightPalette.surface, nightProgress),
        surfaceElevated = lerp(dayBase.surfaceElevated, OnyxNightPalette.surfaceElevated, nightProgress),
        railSurface = lerp(dayBase.railSurface, OnyxNightPalette.railSurface, nightProgress),
        glassBorder = lerp(dayBase.glassBorder, OnyxNightPalette.glassBorder, nightProgress),
        glassTopHighlight = lerp(dayBase.glassTopHighlight, OnyxNightPalette.glassTopHighlight, nightProgress),
        textPrimary = lerp(dayBase.textPrimary, OnyxNightPalette.textPrimary, textProgress),
        textSecondary = lerp(dayBase.textSecondary, OnyxNightPalette.textSecondary, textProgress),
        accent = lerp(dayBase.accent, OnyxNightPalette.accent, nightProgress),
        accentContainer = lerp(dayBase.accentContainer, OnyxNightPalette.accentContainer, nightProgress),
        onAccent = lerp(dayBase.onAccent, OnyxNightPalette.onAccent, textProgress),
        good = lerp(dayBase.good, OnyxNightPalette.good, nightProgress),
        warning = lerp(dayBase.warning, OnyxNightPalette.warning, nightProgress),
        danger = lerp(dayBase.danger, OnyxNightPalette.danger, nightProgress),
        isNight = nightProgress >= 0.5f,
    )

    val m3Scheme = if (activePalette.isNight) {
        darkColorScheme(
            primary = activePalette.accent,
            onPrimary = activePalette.onAccent,
            primaryContainer = activePalette.accentContainer,
            background = activePalette.background,
            onBackground = activePalette.textPrimary,
            surface = activePalette.surface,
            onSurface = activePalette.textPrimary,
            surfaceVariant = activePalette.surfaceElevated,
            onSurfaceVariant = activePalette.textSecondary,
            error = activePalette.danger,
        )
    } else {
        lightColorScheme(
            primary = activePalette.accent,
            onPrimary = activePalette.onAccent,
            primaryContainer = activePalette.accentContainer,
            background = activePalette.background,
            onBackground = activePalette.textPrimary,
            surface = activePalette.surface,
            onSurface = activePalette.textPrimary,
            surfaceVariant = activePalette.surfaceElevated,
            onSurfaceVariant = activePalette.textSecondary,
            error = activePalette.danger,
        )
    }

    CompositionLocalProvider(
        LocalOnyxPalette provides activePalette,
        LocalCarGeometry provides geometry,
    ) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = OnyxTypography,
            content = content,
        )
    }
}
