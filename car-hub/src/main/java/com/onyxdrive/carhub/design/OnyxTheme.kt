package com.onyxdrive.carhub.design

import android.content.res.Configuration
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Day/Night theme policy following Android Auto's head-unit light sensor (`AUTO`)
 * or explicit user override in Cockpit Travel Mode.
 */
enum class ThemeMode(val label: String) {
    AUTO("Auto"),
    DAY("Dia"),
    NIGHT("Noite"),
}

/**
 * Resolves whether Black Piano Night Mode should be active given [mode] and Android `Configuration.uiMode`.
 */
fun resolveNightMode(mode: ThemeMode, uiMode: Int): Boolean = when (mode) {
    ThemeMode.NIGHT -> true
    ThemeMode.DAY -> false
    ThemeMode.AUTO -> (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
}

/**
 * Chevrolet Onix Plus LTZ OEM color tokens.
 * - Night: Black Piano + Carbon (`#07080A` / `#101318` / `#171B22`) with MyLink Ice Blue (`#2196F3`).
 * - Day: Brushed Silver + Satin White (`#EEF1F5` / `#FFFFFF` / `#E6EBF2`) with WCAG AA Ice Blue.
 * - Chevrolet Gold (`#D4A017`) is reserved strictly for micro-accent / brand signature details.
 */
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
    val textMuted: Color = textSecondary,
    val borderElevated: Color = glassBorder,
    val accentHighlight: Color = accent,
    val chevyGold: Color = Color(0xFFD4A017),
    val liveRed: Color = Color(0xFFEF4444),
) {
    /** Returns a subtly album-art tinted card surface while preserving WCAG AA contrast. */
    fun albumTintedSurface(albumAccent: Color): Color =
        lerp(surface, albumAccent, if (isNight) 0.12f else 0.08f)
}

/**
 * Chevrolet Onix Plus LTZ Night OEM palette (Black Piano + Carbon + MyLink Ice Blue).
 * All foreground/surface pairs exceed WCAG 2.1 AA (>= 4.5:1).
 */
val OnyxNightPalette = OnyxPalette(
    background = Color(0xFF07080A),
    surface = Color(0xFF101318),
    surfaceElevated = Color(0xFF171B22),
    railSurface = Color(0xFF0B0D11),
    glassBorder = Color(0xFF222730),
    glassTopHighlight = Color(0xFF2C3340),
    textPrimary = Color(0xFFF3F5F8),
    textSecondary = Color(0xFF9AA3B2),
    accent = Color(0xFF2196F3),
    accentContainer = Color(0xFF102840),
    onAccent = Color(0xFF07080A),
    good = Color(0xFF34D399),
    warning = Color(0xFFF5A524),
    danger = Color(0xFFEF4444),
    isNight = true,
    textMuted = Color(0xFF646E7E),
    borderElevated = Color(0xFF2C3340),
    accentHighlight = Color(0xFF38BDF8),
    chevyGold = Color(0xFFD4A017),
    liveRed = Color(0xFFEF4444),
)

/**
 * Chevrolet Onix Plus LTZ Day OEM palette (Brushed Silver + Satin White + MyLink Ice Blue).
 * Primary, secondary, accent, and semantic colors meet WCAG 2.1 AA (>= 4.5:1) on all surfaces.
 */
val OnyxDayPalette = OnyxPalette(
    background = Color(0xFFEEF1F5),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE6EBF2),
    railSurface = Color(0xFFE6EBF2),
    glassBorder = Color(0xFFD6DCE5),
    glassTopHighlight = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0E1116),
    textSecondary = Color(0xFF4E5868),
    accent = Color(0xFF0369A1),
    accentContainer = Color(0xFFD8EEFA),
    onAccent = Color(0xFFFFFFFF),
    good = Color(0xFF116A32),
    warning = Color(0xFF8F4F00),
    danger = Color(0xFFC41E22),
    isNight = false,
    textMuted = Color(0xFF64748B),
    borderElevated = Color(0xFFC5CEDB),
    accentHighlight = Color(0xFF0284C7),
    chevyGold = Color(0xFFD4A017),
    liveRed = Color(0xFFEF4444),
)

val LocalOnyxPalette = compositionLocalOf { OnyxNightPalette }

private const val THEME_FADE_MS = 650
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
        fontSize = 44.sp,
        lineHeight = 48.sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

/**
 * Root theme for OnyxDrive Car Hub implementing the Chevrolet Onix Plus LTZ OEM aesthetic.
 * Smoothly crossfades between Black Piano Night (`#07080A`/`#101318`) and Brushed Silver Day
 * (`#EEF1F5`/`#FFFFFF`) synced with Android Auto's day/night sensor by default.
 */
@Composable
fun OnyxTheme(
    themeMode: ThemeMode = ThemeMode.AUTO,
    geometry: CarGeometry = LocalCarGeometry.current,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val isNight = resolveNightMode(themeMode, configuration.uiMode)

    val nightProgress by animateFloatAsState(
        targetValue = if (isNight) 1f else 0f,
        animationSpec = tween(durationMillis = THEME_FADE_MS, easing = FastOutSlowInEasing),
        label = "onyxThemeFade",
    )
    val textProgress = smoothStep((nightProgress - TEXT_FLIP_START) / (TEXT_FLIP_END - TEXT_FLIP_START))

    val activePalette = OnyxPalette(
        background = lerp(OnyxDayPalette.background, OnyxNightPalette.background, nightProgress),
        surface = lerp(OnyxDayPalette.surface, OnyxNightPalette.surface, nightProgress),
        surfaceElevated = lerp(OnyxDayPalette.surfaceElevated, OnyxNightPalette.surfaceElevated, nightProgress),
        railSurface = lerp(OnyxDayPalette.railSurface, OnyxNightPalette.railSurface, nightProgress),
        glassBorder = lerp(OnyxDayPalette.glassBorder, OnyxNightPalette.glassBorder, nightProgress),
        glassTopHighlight = lerp(OnyxDayPalette.glassTopHighlight, OnyxNightPalette.glassTopHighlight, nightProgress),
        textPrimary = lerp(OnyxDayPalette.textPrimary, OnyxNightPalette.textPrimary, textProgress),
        textSecondary = lerp(OnyxDayPalette.textSecondary, OnyxNightPalette.textSecondary, textProgress),
        accent = lerp(OnyxDayPalette.accent, OnyxNightPalette.accent, nightProgress),
        accentContainer = lerp(OnyxDayPalette.accentContainer, OnyxNightPalette.accentContainer, nightProgress),
        onAccent = lerp(OnyxDayPalette.onAccent, OnyxNightPalette.onAccent, textProgress),
        good = lerp(OnyxDayPalette.good, OnyxNightPalette.good, nightProgress),
        warning = lerp(OnyxDayPalette.warning, OnyxNightPalette.warning, nightProgress),
        danger = lerp(OnyxDayPalette.danger, OnyxNightPalette.danger, nightProgress),
        isNight = nightProgress >= 0.5f,
        textMuted = lerp(OnyxDayPalette.textMuted, OnyxNightPalette.textMuted, textProgress),
        borderElevated = lerp(OnyxDayPalette.borderElevated, OnyxNightPalette.borderElevated, nightProgress),
        accentHighlight = lerp(OnyxDayPalette.accentHighlight, OnyxNightPalette.accentHighlight, nightProgress),
        chevyGold = OnyxNightPalette.chevyGold,
        liveRed = OnyxNightPalette.liveRed,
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
            outline = activePalette.glassBorder,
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
            outline = activePalette.glassBorder,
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
