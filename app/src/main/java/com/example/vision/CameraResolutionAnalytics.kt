package com.example.vision

import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

enum class AnalyticsLevel {
    INFO,
    WARN,
}

data class CameraSensorCapabilities(
    val hardwareLevelLabel: String = "UNKNOWN",
    val maxStandardJpegWidth: Int = 0,
    val maxStandardJpegHeight: Int = 0,
    val maxHighResJpegWidth: Int = 0,
    val maxHighResJpegHeight: Int = 0,
    val minimumFocusDistanceDiopters: Float? = null,
    val supportsContinuousPictureAf: Boolean = true,
) {
    val maxReportedJpegWidth: Int
        get() = if (maxHighResJpegWidth * 1L * maxHighResJpegHeight > maxStandardJpegWidth * 1L * maxStandardJpegHeight) {
            maxHighResJpegWidth
        } else {
            maxStandardJpegWidth
        }

    val maxReportedJpegHeight: Int
        get() = if (maxHighResJpegWidth * 1L * maxHighResJpegHeight > maxStandardJpegWidth * 1L * maxStandardJpegHeight) {
            maxHighResJpegHeight
        } else {
            maxStandardJpegHeight
        }

    val minFocusDistanceCm: Float?
        get() = minimumFocusDistanceDiopters?.takeIf { it > 0.01f }?.let { 100f / it }

    val hasFixedFocusLens: Boolean
        get() = minimumFocusDistanceDiopters != null && minimumFocusDistanceDiopters == 0f
}

data class CameraAnalyticsEvent(
    val id: Long,
    val timestampMs: Long,
    val level: AnalyticsLevel,
    val category: String,
    val message: String,
) {
    fun formattedTime(): String {
        val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
        return formatter.format(Date(timestampMs))
    }
}

data class CameraAnalyticsSnapshot(
    val cameraModeLabel: String = "Not bound",
    val bindTierLabel: String = "",
    val sensorCapabilities: CameraSensorCapabilities? = null,
    val boundPreviewWidth: Int = 0,
    val boundPreviewHeight: Int = 0,
    val boundCaptureWidth: Int = 0,
    val boundCaptureHeight: Int = 0,
    val slabAnalysisWidth: Int = 0,
    val slabAnalysisHeight: Int = 0,
    val lastCaptureWidth: Int = 0,
    val lastCaptureHeight: Int = 0,
    val lastCaptureRotationDegrees: Int = 0,
    val lastCaptureBytes: Long = 0L,
    val lastCaptureLatencyMs: Long = 0L,
    val lastStudioInputWidth: Int = 0,
    val lastStudioInputHeight: Int = 0,
    val lastStudioCropWidth: Int = 0,
    val lastStudioCropHeight: Int = 0,
    val lastStudioOutputWidth: Int = 0,
    val lastStudioOutputHeight: Int = 0,
    val lastStudioSampleSize: Int = 1,
    val lastStudioDurationMs: Long = 0L,
    val lastStudioPngBytes: Long = 0L,
    val lastStudioLowRamMode: Boolean = false,
    val warnings: List<String> = emptyList(),
    val events: List<CameraAnalyticsEvent> = emptyList(),
)

/**
 * Structured camera hardware, megapixel resolution, focus, and studio-crop analytics tracker.
 * Logs diagnostics both to Logcat (`CardCameraAnalytics`) and an observable in-app snapshot.
 */
object CameraResolutionAnalytics {
    private const val TAG = "CardCameraAnalytics"
    private const val MAX_LOG_EVENTS = 50
    private val eventIdSeq = AtomicLong(1L)

    private val _snapshot = MutableStateFlow(CameraAnalyticsSnapshot())
    val snapshot: StateFlow<CameraAnalyticsSnapshot> = _snapshot.asStateFlow()

    fun computeMegapixels(width: Int, height: Int): Double {
        if (width <= 0 || height <= 0) return 0.0
        return (width.toLong() * height.toLong()) / 1_000_000.0
    }

    fun formatMegapixels(width: Int, height: Int): String {
        val mp = computeMegapixels(width, height)
        return if (mp <= 0.0) "0.0" else String.format(Locale.US, "%.1f", mp)
    }

    fun evaluateCameraWarnings(snapshot: CameraAnalyticsSnapshot): List<String> {
        val warnings = mutableListOf<String>()
        val sensor = snapshot.sensorCapabilities
        val captureMp = computeMegapixels(snapshot.boundCaptureWidth, snapshot.boundCaptureHeight)
        val sensorMaxW = sensor?.maxReportedJpegWidth ?: 0
        val sensorMaxH = sensor?.maxReportedJpegHeight ?: 0
        val sensorMaxMp = computeMegapixels(sensorMaxW, sensorMaxH)

        if (captureMp > 0.0 && sensorMaxMp > captureMp * 1.25) {
            warnings += "Bound still stream is ${formatMegapixels(snapshot.boundCaptureWidth, snapshot.boundCaptureHeight)} MP " +
                "(${snapshot.boundCaptureWidth}×${snapshot.boundCaptureHeight}), below ${formatMegapixels(sensorMaxW, sensorMaxH)} MP " +
                "max JPEG capability (mode: ${snapshot.bindTierLabel.ifBlank { "default" }})."
        }
        if (captureMp in 0.01..4.99) {
            warnings += "Low camera still resolution (${formatMegapixels(snapshot.boundCaptureWidth, snapshot.boundCaptureHeight)} MP). " +
                "Move to stronger light or use System Camera if sensor is restricted."
        }
        if (snapshot.bindTierLabel.contains("FALLBACK", ignoreCase = true) ||
            snapshot.bindTierLabel.contains("SAFE", ignoreCase = true)
        ) {
            warnings += "Device HAL downgraded stream combination to '${snapshot.bindTierLabel}' to preserve stability."
        }
        if (sensor?.hasFixedFocusLens == true) {
            warnings += "Fixed-focus lens detected: hold card ~25–30 cm away so card text stays sharp."
        } else {
            val minFocusCm = sensor?.minFocusDistanceCm
            if (minFocusCm != null && minFocusCm > 18f) {
                warnings += "Minimum focus distance is ~${minFocusCm.roundToInt()} cm; back up slightly if close-up text blurs."
            }
        }
        if (snapshot.lastCaptureLatencyMs > 2500L) {
            warnings += "Slow shutter latency (${snapshot.lastCaptureLatencyMs} ms): keep hand steady until preview flashes."
        }
        if (snapshot.lastStudioLowRamMode) {
            warnings += "Low-RAM mode active: studio PNG long edge capped at ${CardImageGeometry.LOW_RAM_MAX_LONG_EDGE}px."
        }
        val cropMp = computeMegapixels(snapshot.lastStudioCropWidth, snapshot.lastStudioCropHeight)
        if (snapshot.lastStudioCropWidth > 0 && snapshot.lastStudioSampleSize > 1 && cropMp < 3.0) {
            warnings += "Small detected card crop (${snapshot.lastStudioCropWidth}×${snapshot.lastStudioCropHeight}px): " +
                "fill more of the 5:7 guide frame for sharper text."
        }
        return warnings
    }

    fun recordCameraBound(
        cameraInfo: CameraInfo,
        modeLabel: String,
        bindTierLabel: String,
        previewResolution: Size?,
        captureResolution: Size?,
    ) {
        val capabilities = inspectSensorCapabilities(cameraInfo)
        val capW = captureResolution?.width ?: 0
        val capH = captureResolution?.height ?: 0
        val prevW = previewResolution?.width ?: 0
        val prevH = previewResolution?.height ?: 0

        val isFallback = bindTierLabel.contains("FALLBACK", ignoreCase = true) ||
            bindTierLabel.contains("SAFE", ignoreCase = true)
        val level = if (isFallback || (capW > 0 && computeMegapixels(capW, capH) < 5.0)) {
            AnalyticsLevel.WARN
        } else {
            AnalyticsLevel.INFO
        }

        val summaryMsg = buildString {
            append("$modeLabel bound [$bindTierLabel]")
            if (capW > 0 && capH > 0) {
                append(" • Capture ${capW}×$capH (${formatMegapixels(capW, capH)} MP)")
            }
            if (prevW > 0 && prevH > 0) {
                append(" • Preview ${prevW}×$prevH")
            }
            if (capabilities != null && capabilities.maxReportedJpegWidth > 0) {
                append(" • HAL=${capabilities.hardwareLevelLabel} MaxSensor=${capabilities.maxReportedJpegWidth}×${capabilities.maxReportedJpegHeight} (${formatMegapixels(capabilities.maxReportedJpegWidth, capabilities.maxReportedJpegHeight)} MP)")
            }
        }

        updateWithEvent(level = level, category = "BIND", message = summaryMsg) { current ->
            current.copy(
                cameraModeLabel = modeLabel,
                bindTierLabel = bindTierLabel,
                sensorCapabilities = capabilities ?: current.sensorCapabilities,
                boundPreviewWidth = prevW,
                boundPreviewHeight = prevH,
                boundCaptureWidth = capW,
                boundCaptureHeight = capH,
            )
        }
    }

    fun recordCaptureFile(file: File, latencyMs: Long) {
        val inspect = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val exif = ExifInterface(file.absolutePath)
            Triple(bounds.outWidth.coerceAtLeast(0), bounds.outHeight.coerceAtLeast(0), exif.rotationDegrees)
        }.getOrDefault(Triple(0, 0, 0))

        val (w, h, rot) = inspect
        val fileBytes = runCatching { file.length() }.getOrDefault(0L)
        val kb = fileBytes / 1024L
        val level = if (latencyMs > 2500L || (w > 0 && computeMegapixels(w, h) < 5.0)) {
            AnalyticsLevel.WARN
        } else {
            AnalyticsLevel.INFO
        }
        val msg = "Captured JPEG ${w}×$h (${formatMegapixels(w, h)} MP, rot ${rot}°, ${kb} KB) in ${latencyMs} ms"

        updateWithEvent(level = level, category = "CAPTURE", message = msg) { current ->
            current.copy(
                lastCaptureWidth = w,
                lastCaptureHeight = h,
                lastCaptureRotationDegrees = rot,
                lastCaptureBytes = fileBytes,
                lastCaptureLatencyMs = latencyMs,
            )
        }
    }

    fun recordStudioProcessing(
        sourceWidth: Int,
        sourceHeight: Int,
        croppedWidth: Int,
        croppedHeight: Int,
        outputWidth: Int,
        outputHeight: Int,
        sampleSize: Int,
        usedRegionDecoder: Boolean,
        lowRamMode: Boolean,
        pngBytes: Long,
        durationMs: Long,
    ) {
        val decoderTag = if (usedRegionDecoder) "RegionDecoder" else "FullFallback"
        val kb = pngBytes / 1024L
        val msg = "Studio $decoderTag x$sampleSize: src ${sourceWidth}×$sourceHeight (${formatMegapixels(sourceWidth, sourceHeight)} MP) " +
            "-> crop ${croppedWidth}×$croppedHeight -> out ${outputWidth}×$outputHeight (${formatMegapixels(outputWidth, outputHeight)} MP, ${kb} KB) in ${durationMs} ms"
        val level = if (sampleSize > 1 && computeMegapixels(croppedWidth, croppedHeight) < 3.0) {
            AnalyticsLevel.WARN
        } else {
            AnalyticsLevel.INFO
        }

        updateWithEvent(level = level, category = "STUDIO", message = msg) { current ->
            current.copy(
                lastStudioInputWidth = sourceWidth,
                lastStudioInputHeight = sourceHeight,
                lastStudioCropWidth = croppedWidth,
                lastStudioCropHeight = croppedHeight,
                lastStudioOutputWidth = outputWidth,
                lastStudioOutputHeight = outputHeight,
                lastStudioSampleSize = sampleSize,
                lastStudioDurationMs = durationMs,
                lastStudioPngBytes = pngBytes,
                lastStudioLowRamMode = lowRamMode,
            )
        }
    }

    fun recordSlabScannerBound(analysisWidth: Int, analysisHeight: Int) {
        val level = if (analysisWidth > 0 && analysisWidth < 1000) AnalyticsLevel.WARN else AnalyticsLevel.INFO
        val msg = if (analysisWidth > 0 && analysisHeight > 0) {
            "Slab scanner analysis bound at ${analysisWidth}×$analysisHeight (${formatMegapixels(analysisWidth, analysisHeight)} MP)"
        } else {
            "Slab scanner lens bound"
        }
        updateWithEvent(level = level, category = "SLAB", message = msg) { current ->
            current.copy(
                slabAnalysisWidth = analysisWidth,
                slabAnalysisHeight = analysisHeight,
            )
        }
    }

    fun recordWarning(category: String, message: String) {
        updateWithEvent(level = AnalyticsLevel.WARN, category = category, message = message) { it }
    }

    fun clearLog() {
        _snapshot.update { current -> current.copy(events = emptyList()) }
    }

    private fun updateWithEvent(
        level: AnalyticsLevel,
        category: String,
        message: String,
        transform: (CameraAnalyticsSnapshot) -> CameraAnalyticsSnapshot,
    ) {
        val event = CameraAnalyticsEvent(
            id = eventIdSeq.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = message,
        )
        runCatching {
            when (level) {
                AnalyticsLevel.INFO -> Log.i(TAG, "[$category] $message")
                AnalyticsLevel.WARN -> Log.w(TAG, "[$category] $message")
            }
        }
        _snapshot.update { current ->
            val updated = transform(current).copy(
                events = (listOf(event) + current.events).take(MAX_LOG_EVENTS),
            )
            updated.copy(warnings = evaluateCameraWarnings(updated))
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun inspectSensorCapabilities(cameraInfo: CameraInfo): CameraSensorCapabilities? {
        return runCatching {
            val c2 = Camera2CameraInfo.from(cameraInfo)
            val hwLevel = when (c2.getCameraCharacteristic(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                4 -> "EXTERNAL"
                else -> "UNKNOWN"
            }
            val map = c2.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val stdMax = map?.getOutputSizes(ImageFormat.JPEG)
                ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
            val highResMax = map?.getHighResolutionOutputSizes(ImageFormat.JPEG)
                ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
            val minFocus = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            val afModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            val continuousAf = afModes == null ||
                CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes

            CameraSensorCapabilities(
                hardwareLevelLabel = hwLevel,
                maxStandardJpegWidth = stdMax?.width ?: 0,
                maxStandardJpegHeight = stdMax?.height ?: 0,
                maxHighResJpegWidth = highResMax?.width ?: 0,
                maxHighResJpegHeight = highResMax?.height ?: 0,
                minimumFocusDistanceDiopters = minFocus,
                supportsContinuousPictureAf = continuousAf,
            )
        }.getOrNull()
    }
}
