package com.onyxdrive.carhub.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

val OnyxCardShape = RoundedCornerShape(24.dp)

/**
 * Coolwalk + CarPlay frosted card surface with 24dp rounding, directional top specular rim,
 * subtle gradient sheen, and optional dynamic album-art tinting.
 * Zero expensive GPU RenderEffect blur so projection stays locked at 60 fps.
 */
fun Modifier.onyxGlassCard(
    palette: OnyxPalette,
    cornerRadius: Dp = AdaptiveGeometry.DefaultCardCornerRadius,
    accentTint: Color? = null,
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    val baseFill = accentTint?.let { palette.albumTintedSurface(it) } ?: palette.surface
    val topFill = if (palette.isNight) {
        lerp(baseFill, Color.White, 0.045f)
    } else {
        lerp(baseFill, Color.White, 0.35f)
    }
    return this
        .clip(shape)
        .drawWithCache {
            val radiusPx = cornerRadius.toPx()
            val fillBrush = Brush.verticalGradient(listOf(topFill, baseFill))
            val rimBrush = Brush.verticalGradient(
                listOf(palette.glassTopHighlight, palette.glassBorder, palette.glassBorder.copy(alpha = 0.08f))
            )
            onDrawBehind {
                drawRoundRect(
                    brush = fillBrush,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                )
                drawRoundRect(
                    brush = rimBrush,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }
}

/**
 * Material You Expressive wavy progress indicator for the unified Now Playing card.
 * Throttles phase steps to ~6 fps (`delay(167L)`, per `refs/BetterAuto/MusicWidget.kt`) when
 * playing so wireless Android Auto H.264 streams remain smooth without redundant frame churn;
 * flattens cleanly when paused.
 */
@Composable
fun WavyProgressBar(
    progress: Float,
    isPlaying: Boolean,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 4.dp,
) {
    val clamped = progress.coerceIn(0f, 1f)
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            delay(167L)
            phase = (phase + 0.48f) % (2f * PI.toFloat())
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(16.dp)
    ) {
        val midY = size.height / 2f
        val strokePx = strokeWidth.toPx()
        val activeEndX = size.width * clamped

        // Unplayed straight track
        if (activeEndX < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(activeEndX.coerceAtLeast(0f), midY),
                end = Offset(size.width, midY),
                strokeWidth = strokePx * 0.85f,
                cap = StrokeCap.Round,
            )
        }

        // Played wavy segment
        if (activeEndX > 1f) {
            val amplitude = if (isPlaying) 3.dp.toPx() else 0f
            val wavelengthPx = 22.dp.toPx()
            val path = Path()
            val stepPx = 3f
            var x = 0f
            while (x <= activeEndX) {
                val y = if (amplitude > 0f) {
                    midY + sin((x / wavelengthPx) * 2f * PI.toFloat() - phase) * amplitude
                } else {
                    midY
                }
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += stepPx
            }
            val endY = if (amplitude > 0f) {
                midY + sin((activeEndX / wavelengthPx) * 2f * PI.toFloat() - phase) * amplitude
            } else {
                midY
            }
            path.lineTo(activeEndX, endY)

            drawPath(
                path = path,
                color = activeColor,
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            // Expressive pill thumb
            drawRoundRect(
                color = activeColor,
                topLeft = Offset((activeEndX - 3.dp.toPx()).coerceAtLeast(0f), midY - 6.dp.toPx()),
                size = Size(6.dp.toPx(), 12.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )
        }
    }
}

/**
 * Ergonomic automotive touch/rotary button enforcing the 56dp-64dp minimum touch target size.
 */
@Composable
fun CarTouchButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    containerColor: Color = LocalOnyxPalette.current.surfaceElevated,
    cornerRadius: Dp = 18.dp,
    minSize: Dp = LocalCarGeometry.current.minTouchTarget,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalOnyxPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = when {
        isFocused -> palette.accent
        selected -> palette.accent.copy(alpha = 0.7f)
        else -> palette.glassBorder
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minSize, minHeight = minSize)
            .clip(shape)
            .background(containerColor, shape)
            .border(width = if (isFocused || selected) 2.dp else 1.dp, color = borderColor, shape = shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
        content = content,
    )
}
