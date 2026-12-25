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

val OnyxCardShape = RoundedCornerShape(20.dp)
val OnyxButtonShape = RoundedCornerShape(14.dp)

/**
 * Chevrolet Onix Plus LTZ OEM card surface with unified 20.dp rounding, crisp 1.dp metallic border
 * (`#222730` Black Piano Night / `#D6DCE5` Satin White Day), subtle top sheen, and zero GPU blur.
 */
fun Modifier.onyxGlassCard(
    palette: OnyxPalette,
    cornerRadius: Dp = AdaptiveGeometry.DefaultCardCornerRadius,
    accentTint: Color? = null,
    elevated: Boolean = false,
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    val baseFill = when {
        accentTint != null -> palette.albumTintedSurface(accentTint)
        elevated -> palette.surfaceElevated
        else -> palette.surface
    }
    val topFill = if (palette.isNight) {
        lerp(baseFill, Color.White, 0.025f)
    } else {
        baseFill
    }
    val borderColor = if (elevated) palette.borderElevated else palette.glassBorder
    return this
        .clip(shape)
        .drawWithCache {
            val radiusPx = cornerRadius.toPx()
            val strokePx = 1.dp.toPx()
            val inset = strokePx / 2f
            val fillBrush = Brush.verticalGradient(listOf(topFill, baseFill))
            onDrawBehind {
                drawRoundRect(
                    brush = fillBrush,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                )
                drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - strokePx, size.height - strokePx),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx),
                )
            }
        }
}

/**
 * Clean thin OEM linear progress indicator for the Cockpit Now Playing card.
 */
@Composable
fun OnyxProgressBar(
    progress: Float,
    activeColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        val radius = size.height / 2f
        drawRoundRect(
            color = trackColor,
            cornerRadius = CornerRadius(radius, radius),
        )
        val fillWidth = (size.width * clamped).coerceAtLeast(if (clamped > 0f) size.height else 0f)
        if (fillWidth > 0f) {
            drawRoundRect(
                color = activeColor,
                size = Size(fillWidth, size.height),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}

/**
 * Expressive wavy progress bar kept for optional media consumers; throttles phase to ~6 fps.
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
            .height(14.dp)
    ) {
        val midY = size.height / 2f
        val strokePx = strokeWidth.toPx()
        val activeEndX = size.width * clamped

        if (activeEndX < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(activeEndX.coerceAtLeast(0f), midY),
                end = Offset(size.width, midY),
                strokeWidth = strokePx * 0.85f,
                cap = StrokeCap.Round,
            )
        }

        if (activeEndX > 1f) {
            val amplitude = if (isPlaying) 2.5.dp.toPx() else 0f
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
        }
    }
}

/**
 * Ergonomic automotive touch/rotary button enforcing 56.dp minimum touch target size and 14.dp radius.
 */
@Composable
fun CarTouchButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    containerColor: Color = LocalOnyxPalette.current.surfaceElevated,
    cornerRadius: Dp = AdaptiveGeometry.DefaultButtonCornerRadius,
    minSize: Dp = LocalCarGeometry.current.minTouchTarget,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = LocalOnyxPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = when {
        isFocused -> palette.accentHighlight
        selected -> palette.accent
        else -> palette.borderElevated
    }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minSize, minHeight = minSize)
            .clip(shape)
            .background(containerColor, shape)
            .border(width = if (isFocused || selected) 1.5.dp else 1.dp, color = borderColor, shape = shape)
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
