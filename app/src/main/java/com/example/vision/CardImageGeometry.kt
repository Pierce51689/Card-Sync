package com.example.vision

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class PixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

data class StudioFrameSize(
    val width: Int,
    val height: Int,
)

/**
 * Pure-Kotlin geometry helpers for lossless two-pass card cropping and adaptive Ultra-HD framing.
 */
object CardImageGeometry {
    const val STUDIO_ASPECT_WIDTH = 20
    const val STUDIO_ASPECT_HEIGHT = 27
    const val MIN_STUDIO_LONG_EDGE = 1600
    const val DEFAULT_SINGLE_MAX_LONG_EDGE = 3600
    const val DEFAULT_BATCH_MAX_LONG_EDGE = 3200
    const val LOW_RAM_MAX_LONG_EDGE = 2400
    const val DEFAULT_MAX_DECODED_PIXELS = 20_000_000L
    const val LOW_RAM_MAX_DECODED_PIXELS = 10_000_000L

    /**
     * Picks the largest power-of-two `inSampleSize` whose decoded long edge still covers
     * [targetMaxDim] (preserving native 1:1 sharpness on 12–16 MP captures), then bumps the sample
     * size only if needed to keep decoded pixel count within [maxPixels].
     */
    fun computeSampleSize(
        width: Int,
        height: Int,
        targetMaxDim: Int,
        maxPixels: Long = DEFAULT_MAX_DECODED_PIXELS,
    ): Int {
        if (width <= 0 || height <= 0 || targetMaxDim <= 0) return 1
        val longEdge = max(width, height)
        var sample = 1
        while (longEdge / (sample * 2) >= targetMaxDim) {
            sample *= 2
        }
        if (maxPixels > 0L) {
            while ((width.toLong() / sample) * (height.toLong() / sample) > maxPixels) {
                sample *= 2
            }
        }
        return sample
    }

    /**
     * Maps a normalized `[0, 1]` crop rectangle detected in the EXIF-oriented (clockwise-rotated)
     * preview frame back into raw unrotated sensor pixel coordinates for [android.graphics.BitmapRegionDecoder].
     */
    fun mapOrientedNormalizedRectToRaw(
        rect: NormalizedRect,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int,
    ): PixelBounds {
        if (rawWidth <= 0 || rawHeight <= 0) return PixelBounds(0, 0, 0, 0)

        val l = rect.left.coerceIn(0f, 1f)
        val t = rect.top.coerceIn(0f, 1f)
        val r = rect.right.coerceIn(l, 1f)
        val b = rect.bottom.coerceIn(t, 1f)

        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val rawLeft: Float
        val rawTop: Float
        val rawRight: Float
        val rawBottom: Float

        when (normalizedRot) {
            90 -> {
                rawLeft = t * rawWidth
                rawTop = (1f - r) * rawHeight
                rawRight = b * rawWidth
                rawBottom = (1f - l) * rawHeight
            }
            180 -> {
                rawLeft = (1f - r) * rawWidth
                rawTop = (1f - b) * rawHeight
                rawRight = (1f - l) * rawWidth
                rawBottom = (1f - t) * rawHeight
            }
            270 -> {
                rawLeft = (1f - b) * rawWidth
                rawTop = l * rawHeight
                rawRight = (1f - t) * rawWidth
                rawBottom = r * rawHeight
            }
            else -> {
                rawLeft = l * rawWidth
                rawTop = t * rawHeight
                rawRight = r * rawWidth
                rawBottom = b * rawHeight
            }
        }

        val minSpanW = min(10, rawWidth)
        val minSpanH = min(10, rawHeight)
        val left = rawLeft.roundToInt().coerceIn(0, rawWidth - minSpanW)
        val top = rawTop.roundToInt().coerceIn(0, rawHeight - minSpanH)
        val right = rawRight.roundToInt().coerceIn(left + minSpanW, rawWidth)
        val bottom = rawBottom.roundToInt().coerceIn(top + minSpanH, rawHeight)
        return PixelBounds(left = left, top = top, right = right, bottom = bottom)
    }

    /**
     * Computes an even-dimensioned 20:27 pure-white studio frame that keeps the cropped card at
     * native pixel density up to [maxLongEdge] without unnecessarily shrinking high-MP shots.
     */
    fun computeAdaptiveStudioFrameSize(
        croppedWidth: Int,
        croppedHeight: Int,
        paddingFraction: Float,
        minLongEdge: Int = MIN_STUDIO_LONG_EDGE,
        maxLongEdge: Int = DEFAULT_SINGLE_MAX_LONG_EDGE,
    ): StudioFrameSize {
        val safeMax = maxLongEdge.coerceAtLeast(2)
        val safeMin = minLongEdge.coerceIn(2, safeMax)
        val pad = paddingFraction.coerceIn(0.03f, 0.16f)
        val innerFraction = 1f - pad * 2f
        val aspect = STUDIO_ASPECT_WIDTH.toFloat() / STUDIO_ASPECT_HEIGHT.toFloat()

        val safeCropW = croppedWidth.coerceAtLeast(1)
        val safeCropH = croppedHeight.coerceAtLeast(1)
        val requiredByHeight = safeCropH / innerFraction
        val requiredByWidth = (safeCropW / innerFraction) / aspect
        val idealLongEdge = max(requiredByHeight, requiredByWidth)

        val clampedLong = idealLongEdge.roundToInt().coerceIn(safeMin, safeMax)
        val evenLong = (clampedLong - (clampedLong % 2)).coerceAtLeast(2)
        val rawShort = (evenLong * aspect).roundToInt()
        val evenShort = (if (rawShort % 2 == 0) rawShort else rawShort + 1).coerceAtLeast(2)
        return StudioFrameSize(width = evenShort, height = evenLong)
    }

    /**
     * Formats a concise hardware or output resolution label (e.g. `4032 × 3024 • 12.2 MP • MAX HD`).
     */
    fun formatResolutionBadge(width: Int, height: Int, suffix: String = "MAX HD"): String {
        if (width <= 0 || height <= 0) return ""
        val megapixels = (width.toLong() * height.toLong()) / 1_000_000.0
        val dims = "$width × $height"
        val withMp = if (megapixels >= 0.95) {
            "$dims • ${String.format(Locale.US, "%.1f MP", megapixels)}"
        } else {
            dims
        }
        return if (suffix.isBlank()) withMp else "$withMp • $suffix"
    }
}
