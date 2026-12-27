package com.example

import com.example.vision.CardImageGeometry
import com.example.vision.NormalizedRect
import com.example.vision.PixelBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CardImageGeometryTest {

    @Test
    fun computeSampleSize_preservesFullDetailOn12And16MpCaptures() {
        assertEquals(
            1,
            CardImageGeometry.computeSampleSize(
                width = 4032,
                height = 3024,
                targetMaxDim = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
            ),
        )
        assertEquals(
            1,
            CardImageGeometry.computeSampleSize(
                width = 4624,
                height = 3468,
                targetMaxDim = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
            ),
        )
    }

    @Test
    fun computeSampleSize_scalesDown48MpAnd108MpSafely() {
        // 8000x6000 -> sample 2 gives 4000x3000 (12 MP, covers 3600px long edge)
        assertEquals(
            2,
            CardImageGeometry.computeSampleSize(
                width = 8000,
                height = 6000,
                targetMaxDim = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
            ),
        )
        // 12000x9000 -> sample 2 is 27 MP (> 20 MP safety cap), so bumped to 4 (3000x2250)
        assertEquals(
            4,
            CardImageGeometry.computeSampleSize(
                width = 12000,
                height = 9000,
                targetMaxDim = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
            ),
        )
        // Cropped 5:7 card region from a 108 MP shot (~6000x8400) -> sample 2 (3000x4200 = 12.6 MP)
        assertEquals(
            2,
            CardImageGeometry.computeSampleSize(
                width = 6000,
                height = 8400,
                targetMaxDim = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
            ),
        )
    }

    @Test
    fun computeSampleSize_handlesAnalysisPassLowRamAndInvalidInputs() {
        assertEquals(8, CardImageGeometry.computeSampleSize(4032, 3024, targetMaxDim = 320, maxPixels = 1_500_000L))
        assertEquals(
            2,
            CardImageGeometry.computeSampleSize(
                width = 4032,
                height = 3024,
                targetMaxDim = CardImageGeometry.LOW_RAM_MAX_LONG_EDGE,
                maxPixels = CardImageGeometry.LOW_RAM_MAX_DECODED_PIXELS,
            ),
        )
        assertEquals(1, CardImageGeometry.computeSampleSize(0, 1000, 3600))
        assertEquals(1, CardImageGeometry.computeSampleSize(1000, -5, 3600))
        assertEquals(1, CardImageGeometry.computeSampleSize(1000, 750, 0))
        assertEquals(1, CardImageGeometry.computeSampleSize(800, 600, 3600))
    }

    @Test
    fun mapOrientedNormalizedRectToRaw_mapsAllCardinalRotationsAccurately() {
        val rawW = 4000
        val rawH = 3000
        val rect = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.6f, bottom = 0.9f)

        // 0°
        assertEquals(
            PixelBounds(left = 400, top = 600, right = 2400, bottom = 2700),
            CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = 0),
        )

        // 90° CW: rawLeft = t*W, rawTop = (1-r)*H, rawRight = b*W, rawBottom = (1-l)*H
        assertEquals(
            PixelBounds(left = 800, top = 1200, right = 3600, bottom = 2700),
            CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = 90),
        )

        // 180° CW: rawLeft = (1-r)*W, rawTop = (1-b)*H, rawRight = (1-l)*W, rawBottom = (1-t)*H
        assertEquals(
            PixelBounds(left = 1600, top = 300, right = 3600, bottom = 2400),
            CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = 180),
        )

        // 270° CW: rawLeft = (1-b)*W, rawTop = l*H, rawRight = (1-t)*W, rawBottom = r*H
        val rot270 = CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = 270)
        assertEquals(
            PixelBounds(left = 400, top = 300, right = 3200, bottom = 1800),
            rot270,
        )

        // Negative & wrapped angles normalize cleanly
        assertEquals(
            rot270,
            CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = -90),
        )
        assertEquals(
            PixelBounds(left = 400, top = 600, right = 2400, bottom = 2700),
            CardImageGeometry.mapOrientedNormalizedRectToRaw(rect, rawW, rawH, rotationDegrees = 360),
        )
    }

    @Test
    fun mapOrientedNormalizedRectToRaw_clampsOutOfBoundsAndTinyImages() {
        val clamped = CardImageGeometry.mapOrientedNormalizedRectToRaw(
            rect = NormalizedRect(left = -0.5f, top = -0.2f, right = 1.4f, bottom = 2.0f),
            rawWidth = 1000,
            rawHeight = 800,
            rotationDegrees = 90,
        )
        assertEquals(PixelBounds(0, 0, 1000, 800), clamped)

        // Degenerate zero-size rect enforces minimum 10px span inside bounds
        val degenerate = CardImageGeometry.mapOrientedNormalizedRectToRaw(
            rect = NormalizedRect(left = 0.999f, top = 0.999f, right = 0.999f, bottom = 0.999f),
            rawWidth = 1000,
            rawHeight = 800,
            rotationDegrees = 0,
        )
        assertEquals(10, degenerate.width)
        assertEquals(10, degenerate.height)
        assertEquals(1000, degenerate.right)
        assertEquals(800, degenerate.bottom)

        // Tiny image smaller than 10px does not crash
        val tiny = CardImageGeometry.mapOrientedNormalizedRectToRaw(
            rect = NormalizedRect(0.2f, 0.2f, 0.3f, 0.3f),
            rawWidth = 6,
            rawHeight = 4,
            rotationDegrees = 0,
        )
        assertEquals(PixelBounds(0, 0, 6, 4), tiny)

        // Zero dimensions return empty bounds
        assertEquals(
            PixelBounds(0, 0, 0, 0),
            CardImageGeometry.mapOrientedNormalizedRectToRaw(NormalizedRect(0f, 0f, 1f, 1f), 0, 100, 0),
        )
    }

    @Test
    fun computeAdaptiveStudioFrameSize_respectsBoundsAspectAndParity() {
        // High-res single shot caps cleanly at 2964 x 4000 (even, 20:27 aspect, 11.9 MP)
        val singleMax = CardImageGeometry.computeAdaptiveStudioFrameSize(
            croppedWidth = 2800,
            croppedHeight = 3920,
            paddingFraction = 0.08f,
            maxLongEdge = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
        )
        assertEquals(2964, singleMax.width)
        assertEquals(4000, singleMax.height)

        // High-res batch shot also matches 2964 x 4000 (no artificial batch downscaling)
        val batchMax = CardImageGeometry.computeAdaptiveStudioFrameSize(
            croppedWidth = 2800,
            croppedHeight = 3920,
            paddingFraction = 0.08f,
            maxLongEdge = CardImageGeometry.DEFAULT_BATCH_MAX_LONG_EDGE,
        )
        assertEquals(2964, batchMax.width)
        assertEquals(4000, batchMax.height)

        // Small input floors at 1186 x 1600
        val minFrame = CardImageGeometry.computeAdaptiveStudioFrameSize(
            croppedWidth = 500,
            croppedHeight = 700,
            paddingFraction = 0.08f,
        )
        assertEquals(1186, minFrame.width)
        assertEquals(1600, minFrame.height)

        // Mid-res input retains native pixel density with even dimensions
        val midFrame = CardImageGeometry.computeAdaptiveStudioFrameSize(
            croppedWidth = 1500,
            croppedHeight = 2100,
            paddingFraction = 0.08f,
        )
        assertTrue(midFrame.height in 2498..2502)
        assertEquals(0, midFrame.width % 2)
        assertEquals(0, midFrame.height % 2)
    }

    @Test
    fun formatResolutionBadge_formatsHardwareAndSubMegapixelValues() {
        assertEquals(
            "4032 × 3024 • 12.2 MP • MAX HD",
            CardImageGeometry.formatResolutionBadge(4032, 3024, "MAX HD"),
        )
        assertEquals(
            "8000 × 6000 • 48.0 MP",
            CardImageGeometry.formatResolutionBadge(8000, 6000, ""),
        )
        assertEquals(
            "800 × 600 • HD",
            CardImageGeometry.formatResolutionBadge(800, 600, "HD"),
        )
        assertEquals("", CardImageGeometry.formatResolutionBadge(0, 1080))
    }
}
