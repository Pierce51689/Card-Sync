package com.example

import com.example.vision.CameraAnalyticsSnapshot
import com.example.vision.CameraResolutionAnalytics
import com.example.vision.CameraSensorCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraResolutionAnalyticsTest {

    @Test
    fun computeAndFormatMegapixels_handlesStandardAndZeroDimensions() {
        assertEquals(12.192768, CameraResolutionAnalytics.computeMegapixels(4032, 3024), 0.0001)
        assertEquals("12.2", CameraResolutionAnalytics.formatMegapixels(4032, 3024))
        assertEquals("49.9", CameraResolutionAnalytics.formatMegapixels(8160, 6120))
        assertEquals(0.0, CameraResolutionAnalytics.computeMegapixels(0, 1080), 0.0001)
        assertEquals("0.0", CameraResolutionAnalytics.formatMegapixels(-10, 1080))
    }

    @Test
    fun evaluateCameraWarnings_detectsDowngradesLowMpFixedFocusAndLatency() {
        val optimal = CameraAnalyticsSnapshot(
            bindTierLabel = "MAX_QUALITY_HIGHEST_RES",
            boundCaptureWidth = 4032,
            boundCaptureHeight = 3024,
            sensorCapabilities = CameraSensorCapabilities(
                hardwareLevelLabel = "FULL",
                maxStandardJpegWidth = 4032,
                maxStandardJpegHeight = 3024,
                minimumFocusDistanceDiopters = 10f, // 10 cm min focus
            ),
            lastCaptureLatencyMs = 450L,
        )
        assertTrue(CameraResolutionAnalytics.evaluateCameraWarnings(optimal).isEmpty())

        val degraded = CameraAnalyticsSnapshot(
            bindTierLabel = "SAFE_COMPATIBILITY_FALLBACK",
            boundCaptureWidth = 1920,
            boundCaptureHeight = 1440, // 2.8 MP
            sensorCapabilities = CameraSensorCapabilities(
                hardwareLevelLabel = "LIMITED",
                maxStandardJpegWidth = 4032,
                maxStandardJpegHeight = 3024,
                minimumFocusDistanceDiopters = 0f, // Fixed focus
            ),
            lastCaptureLatencyMs = 3100L,
            lastStudioLowRamMode = true,
            lastStudioCropWidth = 800,
            lastStudioCropHeight = 1120,
            lastStudioSampleSize = 2,
        )
        val warnings = CameraResolutionAnalytics.evaluateCameraWarnings(degraded)
        assertTrue(warnings.any { it.contains("2.8 MP") })
        assertTrue(warnings.any { it.contains("SAFE_COMPATIBILITY_FALLBACK") })
        assertTrue(warnings.any { it.contains("Fixed-focus lens") })
        assertTrue(warnings.any { it.contains("3100 ms") })
        assertTrue(warnings.any { it.contains("Low-RAM mode") })
        assertTrue(warnings.any { it.contains("800×1120px") })
    }

    @Test
    fun recordStudioProcessingAndSlabBound_updatesSnapshotAndBoundedLog() {
        CameraResolutionAnalytics.clearLog()
        CameraResolutionAnalytics.recordSlabScannerBound(1920, 1440)
        CameraResolutionAnalytics.recordStudioProcessing(
            sourceWidth = 4032,
            sourceHeight = 3024,
            croppedWidth = 2800,
            croppedHeight = 3920,
            outputWidth = 2964,
            outputHeight = 4000,
            sampleSize = 1,
            usedRegionDecoder = true,
            lowRamMode = false,
            pngBytes = 4_200_000L,
            durationMs = 185L,
        )

        val snap = CameraResolutionAnalytics.snapshot.value
        assertEquals(1920, snap.slabAnalysisWidth)
        assertEquals(1440, snap.slabAnalysisHeight)
        assertEquals(2964, snap.lastStudioOutputWidth)
        assertEquals(4000, snap.lastStudioOutputHeight)
        assertEquals(1, snap.lastStudioSampleSize)
        assertTrue(snap.events.size >= 2)
        assertEquals("STUDIO", snap.events.first().category)

        CameraResolutionAnalytics.clearLog()
        assertTrue(CameraResolutionAnalytics.snapshot.value.events.isEmpty())
    }
}
