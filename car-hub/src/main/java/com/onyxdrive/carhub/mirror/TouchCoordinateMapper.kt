package com.onyxdrive.carhub.mirror

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Display scaling strategy for mirroring the phone display onto the car head-unit container.
 */
enum class MirrorScaleMode(val label: String) {
    /** Preserves full phone frame inside the container with letterbox/pillarbox bars. */
    ASPECT_FIT("Ajustar"),

    /** Scales uniformly to fill the entire container, cropping symmetric overflow edges. */
    FILL("Preencher"),
}

/**
 * Subpixel 2D point in either container coordinates or phone display coordinates.
 */
data class ScreenPoint(
    val x: Float,
    val y: Float,
)

/**
 * Rendered rectangle of the mirrored phone frame inside the car container, in container pixels.
 * In [MirrorScaleMode.FILL], [left]/[top] may be negative and [right]/[bottom] may exceed
 * container dimensions because overflow is symmetrically cropped.
 */
data class MirrorContentRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun contains(x: Float, y: Float): Boolean =
        x in left..right && y in top..bottom
}

/**
 * Immutable geometry snapshot connecting the car mirror container and the phone's real display.
 */
data class MirrorViewport(
    val containerWidth: Float,
    val containerHeight: Float,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val scaleMode: MirrorScaleMode = MirrorScaleMode.ASPECT_FIT,
) {
    val isValid: Boolean
        get() = containerWidth.isFinite() && containerHeight.isFinite() &&
            sourceWidth.isFinite() && sourceHeight.isFinite() &&
            containerWidth > 0f && containerHeight > 0f &&
            sourceWidth > 0f && sourceHeight > 0f
}

/**
 * Pure-Kotlin subpixel 1:1 coordinate mapper between the car head-unit mirror surface and
 * the phone's physical display.
 *
 * Supports both [MirrorScaleMode.ASPECT_FIT] (letterbox/pillarbox) and [MirrorScaleMode.FILL]
 * (center-crop), clamping out-of-bounds touches cleanly to `[0, sourceWidth] x [0, sourceHeight]`.
 */
object TouchCoordinateMapper {

    /**
     * Uniform scale factor mapping source phone pixels to rendered container pixels.
     * Returns `0f` when [viewport] has invalid/non-positive dimensions.
     */
    fun computeScale(viewport: MirrorViewport): Float {
        if (!viewport.isValid) return 0f
        val scaleX = viewport.containerWidth / viewport.sourceWidth
        val scaleY = viewport.containerHeight / viewport.sourceHeight
        return when (viewport.scaleMode) {
            MirrorScaleMode.ASPECT_FIT -> min(scaleX, scaleY)
            MirrorScaleMode.FILL -> max(scaleX, scaleY)
        }
    }

    /**
     * Computes the exact centered content rectangle of the mirrored frame in container pixels.
     * Sizing the hardware `SurfaceView` to this rectangle inside a clipped container guarantees
     * zero aspect distortion and 1:1 alignment with [mapPoint].
     */
    fun computeContentRect(viewport: MirrorViewport): MirrorContentRect {
        val scale = computeScale(viewport)
        if (scale <= 0f) return MirrorContentRect(0f, 0f, 0f, 0f)
        val renderedWidth = viewport.sourceWidth * scale
        val renderedHeight = viewport.sourceHeight * scale
        val offsetX = (viewport.containerWidth - renderedWidth) / 2f
        val offsetY = (viewport.containerHeight - renderedHeight) / 2f
        return MirrorContentRect(
            left = offsetX,
            top = offsetY,
            right = offsetX + renderedWidth,
            bottom = offsetY + renderedHeight,
        )
    }

    /**
     * Returns `true` if `(touchX, touchY)` falls inside the visible mirrored phone content
     * (false when touching black letterbox/pillarbox margins or outside container bounds).
     */
    fun isInsideContent(touchX: Float, touchY: Float, viewport: MirrorViewport): Boolean {
        if (!viewport.isValid) return false
        if (touchX < 0f || touchX > viewport.containerWidth) return false
        if (touchY < 0f || touchY > viewport.containerHeight) return false
        return computeContentRect(viewport).contains(touchX, touchY)
    }

    /**
     * Maps a touch point `(touchX, touchY)` in container pixels to subpixel phone display
     * coordinates, clamped strictly to `[0f, sourceWidth]` and `[0f, sourceHeight]`.
     */
    fun mapPoint(touchX: Float, touchY: Float, viewport: MirrorViewport): ScreenPoint {
        val scale = computeScale(viewport)
        if (scale <= 0f) return ScreenPoint(0f, 0f)
        val rect = computeContentRect(viewport)
        val rawX = (touchX - rect.left) / scale
        val rawY = (touchY - rect.top) / scale
        return ScreenPoint(
            x = rawX.coerceIn(0f, viewport.sourceWidth),
            y = rawY.coerceIn(0f, viewport.sourceHeight),
        )
    }

    /**
     * Maps a relative drag delta `(deltaX, deltaY)` in container pixels into proportional
     * phone display pixel deltas (preserving 1:1 subpixel tracking speed).
     */
    fun mapDelta(deltaX: Float, deltaY: Float, viewport: MirrorViewport): ScreenPoint {
        val scale = computeScale(viewport)
        if (scale <= 0f) return ScreenPoint(0f, 0f)
        return ScreenPoint(
            x = deltaX / scale,
            y = deltaY / scale,
        )
    }

    /**
     * Maps a swipe gesture from `(startX, startY)` to `(endX, endY)` in container pixels
     * into clamped phone display start/end coordinates.
     */
    fun mapSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        viewport: MirrorViewport,
    ): Pair<ScreenPoint, ScreenPoint> =
        mapPoint(startX, startY, viewport) to mapPoint(endX, endY, viewport)

    /**
     * Computes even-aligned hardware `VirtualDisplay` capture dimensions preserving the phone's
     * aspect ratio inside `[maxWidth x maxHeight]` (default `1280x720` for MyLink 3 8" HD).
     * Matching the source aspect ratio eliminates double-letterboxing inside `AUTO_MIRROR`.
     */
    fun computeCaptureSize(
        sourceWidth: Int,
        sourceHeight: Int,
        maxWidth: Int = DEFAULT_CAPTURE_WIDTH,
        maxHeight: Int = DEFAULT_CAPTURE_HEIGHT,
    ): Pair<Int, Int> {
        val safeMaxW = maxWidth.coerceAtLeast(320)
        val safeMaxH = maxHeight.coerceAtLeast(240)
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return alignEven(safeMaxW) to alignEven(safeMaxH)
        }
        val scale = min(
            safeMaxW.toFloat() / sourceWidth.toFloat(),
            safeMaxH.toFloat() / sourceHeight.toFloat(),
        ).coerceAtMost(1f)
        val width = alignEven((sourceWidth * scale).roundToInt().coerceAtLeast(2))
        val height = alignEven((sourceHeight * scale).roundToInt().coerceAtLeast(2))
        return width to height
    }

    private fun alignEven(value: Int): Int {
        val clamped = value.coerceAtLeast(2)
        return if (clamped % 2 == 0) clamped else clamped - 1
    }

    const val DEFAULT_CAPTURE_WIDTH = 1280
    const val DEFAULT_CAPTURE_HEIGHT = 720
}
