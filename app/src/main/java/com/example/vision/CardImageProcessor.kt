package com.example.vision

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withClip
import androidx.exifinterface.media.ExifInterface
import com.example.util.SafeFileReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class ProcessedCardImage(
    val localPath: String,
    val thumbnailBase64: String,
    val studioBitmap: Bitmap,
    val detectedWidthRatio: Float,
    val detectedHeightRatio: Float,
    val outputWidth: Int = studioBitmap.width,
    val outputHeight: Int = studioBitmap.height,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
)

private data class DetectedCardBounds(
    val normalizedRect: NormalizedRect,
    val widthRatio: Float,
    val heightRatio: Float,
)

private data class RawImageMetadata(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
)

/**
 * On-device Ultra-HD trading card boundary detector & studio white-background framer.
 *
 * Workflow:
 * 1. Pass 1: Decodes a lightweight analysis preview (<= 320px long edge) respecting EXIF orientation
 *    and detects a normalized 5:7 trading card bounding box via perimeter color-distance + gradient salience.
 * 2. Pass 2: Maps the oriented crop rectangle back to raw sensor pixels and decodes only the card
 *    region via [BitmapRegionDecoder] at native resolution (up to 3600px single / 3200px batch,
 *    2400px on low-RAM devices), falling back cleanly to full-frame decode when needed.
 * 3. Applies progressive 2x anti-moiré downscaling (when scale < 0.6) and a gentle luminance-preserving
 *    3x3 Gaussian unsharp mask (sliding 3-row buffer) for crisp text and borders without color fringing.
 * 4. Centers the card on an adaptive 20:27 pure `#FFFFFF` studio canvas with a soft 3-layer drop
 *    shadow, saves a lossless PNG, and encodes a compact 180x243 JPEG thumbnail for Firestore sync.
 */
class CardImageProcessor(private val context: Context) {

    suspend fun processCardUri(
        uri: Uri,
        paddingFraction: Float = 0.08f,
        maxOutputLongEdge: Int = CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
    ): Result<ProcessedCardImage> = withContext(Dispatchers.Default) {
        runCatching {
            val startNs = System.nanoTime()
            val isLowRam = isLowRamDevice()
            val effectiveMaxLongEdge = if (isLowRam) {
                min(maxOutputLongEdge, CardImageGeometry.LOW_RAM_MAX_LONG_EDGE)
            } else {
                maxOutputLongEdge.coerceIn(
                    CardImageGeometry.MIN_STUDIO_LONG_EDGE,
                    CardImageGeometry.DEFAULT_SINGLE_MAX_LONG_EDGE,
                )
            }
            val maxDecodedPixels = if (isLowRam) {
                CardImageGeometry.LOW_RAM_MAX_DECODED_PIXELS
            } else {
                CardImageGeometry.DEFAULT_MAX_DECODED_PIXELS
            }
            val clampedPadding = paddingFraction.coerceIn(0.03f, 0.16f)

            val materialized = SafeFileReader.materializeForRandomAccess(context, uri)
                ?: throw IllegalStateException("Unable to read selected card photo. If stored in the cloud, wait for download or re-select it.")
            val workUri = Uri.fromFile(materialized.file)

            val croppedWidth: Int
            val croppedHeight: Int
            var usedRegionDecoder = false
            var decodedSampleSize = 1
            val metadata: RawImageMetadata
            val detection: DetectedCardBounds
            val studioBitmap: Bitmap

            try {
                metadata = readImageMetadata(workUri)
                    ?: throw IllegalStateException("Unable to read selected card photo dimensions.")

                // Pass 1: Lightweight oriented preview for boundary detection
                val analysisBitmap = decodeOrientedBitmap(
                    uri = workUri,
                    rawWidth = metadata.width,
                    rawHeight = metadata.height,
                    rotationDegrees = metadata.rotationDegrees,
                    targetMaxDim = ANALYSIS_MAX_DIM,
                    maxPixels = 1_500_000L,
                ) ?: throw IllegalStateException("Unable to decode selected card photo.")

                detection = try {
                    detectCardNormalizedBounds(analysisBitmap)
                } finally {
                    if (!analysisBitmap.isRecycled) analysisBitmap.recycle()
                }

                // Pass 2: Full-resolution region decode of just the detected card
                val rawRegion = CardImageGeometry.mapOrientedNormalizedRectToRaw(
                    rect = detection.normalizedRect,
                    rawWidth = metadata.width,
                    rawHeight = metadata.height,
                    rotationDegrees = metadata.rotationDegrees,
                )
                val regionResult = decodeCardRegionOriented(
                    uri = workUri,
                    rawRegion = rawRegion,
                    rotationDegrees = metadata.rotationDegrees,
                    targetMaxDim = effectiveMaxLongEdge,
                    maxPixels = maxDecodedPixels,
                )
                val croppedCard = if (regionResult != null) {
                    usedRegionDecoder = true
                    decodedSampleSize = regionResult.second
                    regionResult.first
                } else {
                    decodedSampleSize = CardImageGeometry.computeSampleSize(
                        width = metadata.width,
                        height = metadata.height,
                        targetMaxDim = effectiveMaxLongEdge,
                        maxPixels = maxDecodedPixels,
                    )
                    decodeFullAndCropFallback(
                        uri = workUri,
                        metadata = metadata,
                        normalizedRect = detection.normalizedRect,
                        targetMaxDim = effectiveMaxLongEdge,
                        maxPixels = maxDecodedPixels,
                    )
                } ?: throw IllegalStateException("Unable to decode high-resolution card region.")

                croppedWidth = croppedCard.width
                croppedHeight = croppedCard.height

                studioBitmap = try {
                    renderCenteredWhiteStudioFrame(
                        croppedCard = croppedCard,
                        paddingFraction = clampedPadding,
                        maxLongEdge = effectiveMaxLongEdge,
                    )
                } finally {
                    if (!croppedCard.isRecycled) croppedCard.recycle()
                }
            } finally {
                if (materialized.isTemporaryCopy) {
                    runCatching { materialized.file.delete() }
                }
            }

            val savedFile = saveStudioPng(studioBitmap)
            val thumbBase64 = encodeCompactThumbnailBase64(studioBitmap)
            val durationMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

            CameraResolutionAnalytics.recordStudioProcessing(
                sourceWidth = metadata.width,
                sourceHeight = metadata.height,
                croppedWidth = croppedWidth,
                croppedHeight = croppedHeight,
                outputWidth = studioBitmap.width,
                outputHeight = studioBitmap.height,
                sampleSize = decodedSampleSize,
                usedRegionDecoder = usedRegionDecoder,
                lowRamMode = isLowRam,
                pngBytes = runCatching { savedFile.length() }.getOrDefault(0L),
                durationMs = durationMs,
            )

            ProcessedCardImage(
                localPath = savedFile.absolutePath,
                thumbnailBase64 = thumbBase64,
                studioBitmap = studioBitmap,
                detectedWidthRatio = detection.widthRatio,
                detectedHeightRatio = detection.heightRatio,
                outputWidth = studioBitmap.width,
                outputHeight = studioBitmap.height,
                sourceWidth = metadata.width,
                sourceHeight = metadata.height,
            )
        }.onFailure { if (it is CancellationException) throw it }
    }

    fun loadBitmapFromPathOrBase64(
        localPath: String,
        thumbnailBase64: String,
        maxDim: Int = 2048,
    ): Bitmap? {
        if (localPath.isNotBlank()) {
            val file = File(localPath)
            if (file.exists()) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val sample = CardImageGeometry.computeSampleSize(
                        width = bounds.outWidth,
                        height = bounds.outHeight,
                        targetMaxDim = maxDim,
                    )
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeFile(file.absolutePath, opts)?.let { return it }
                }
            }
        }
        if (thumbnailBase64.isNotBlank()) {
            return runCatching {
                val bytes = Base64.decode(thumbnailBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
        return null
    }

    private fun isLowRamDevice(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return am?.isLowRamDevice == true
    }

    private fun readImageMetadata(uri: Uri): RawImageMetadata? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        SafeFileReader.openStream(context, uri, preferredMimePrefixes = SafeFileReader.IMAGE_MIME_PREFS)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        val rotationDegrees = SafeFileReader.openStream(context, uri, preferredMimePrefixes = SafeFileReader.IMAGE_MIME_PREFS)?.use { stream ->
            runCatching {
                ExifInterface(stream).rotationDegrees
            }.getOrDefault(0)
        } ?: 0

        return RawImageMetadata(
            width = boundsOpts.outWidth,
            height = boundsOpts.outHeight,
            rotationDegrees = rotationDegrees,
        )
    }

    private fun decodeCardRegionOriented(
        uri: Uri,
        rawRegion: PixelBounds,
        rotationDegrees: Int,
        targetMaxDim: Int,
        maxPixels: Long,
    ): Pair<Bitmap, Int>? {
        if (rawRegion.width < 2 || rawRegion.height < 2) return null
        return runCatching {
            SafeFileReader.openStream(context, uri, preferredMimePrefixes = SafeFileReader.IMAGE_MIME_PREFS)?.use { stream ->
                val decoder = openRegionDecoder(stream) ?: return@use null
                try {
                    val sample = CardImageGeometry.computeSampleSize(
                        width = rawRegion.width,
                        height = rawRegion.height,
                        targetMaxDim = targetMaxDim,
                        maxPixels = maxPixels,
                    )
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inMutable = true
                    }
                    val rect = Rect(rawRegion.left, rawRegion.top, rawRegion.right, rawRegion.bottom)
                    val regionBitmap = decoder.decodeRegion(rect, opts) ?: return@use null
                    rotateBitmapIfNeeded(regionBitmap, rotationDegrees) to sample
                } finally {
                    decoder.recycle()
                }
            }
        }.getOrNull()
    }

    private fun openRegionDecoder(stream: InputStream): BitmapRegionDecoder? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BitmapRegionDecoder.newInstance(stream)
        } else {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(stream, false)
        }

    private fun decodeFullAndCropFallback(
        uri: Uri,
        metadata: RawImageMetadata,
        normalizedRect: NormalizedRect,
        targetMaxDim: Int,
        maxPixels: Long,
    ): Bitmap? {
        val oriented = decodeOrientedBitmap(
            uri = uri,
            rawWidth = metadata.width,
            rawHeight = metadata.height,
            rotationDegrees = metadata.rotationDegrees,
            targetMaxDim = targetMaxDim,
            maxPixels = maxPixels,
        ) ?: return null

        val bounds = CardImageGeometry.mapOrientedNormalizedRectToRaw(
            rect = normalizedRect,
            rawWidth = oriented.width,
            rawHeight = oriented.height,
            rotationDegrees = 0,
        )
        if (bounds.width < 2 || bounds.height < 2) return oriented
        val cropped = Bitmap.createBitmap(oriented, bounds.left, bounds.top, bounds.width, bounds.height)
        if (cropped !== oriented) oriented.recycle()
        return cropped
    }

    private fun decodeOrientedBitmap(
        uri: Uri,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int,
        targetMaxDim: Int,
        maxPixels: Long,
    ): Bitmap? {
        val sampleSize = CardImageGeometry.computeSampleSize(
            width = rawWidth,
            height = rawHeight,
            targetMaxDim = targetMaxDim,
            maxPixels = maxPixels,
        )
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = SafeFileReader.openStream(context, uri, preferredMimePrefixes = SafeFileReader.IMAGE_MIME_PREFS)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null
        return rotateBitmapIfNeeded(raw, rotationDegrees)
    }

    private fun rotateBitmapIfNeeded(raw: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees == 0) return raw
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun detectCardNormalizedBounds(source: Bitmap): DetectedCardBounds {
        val analysisMax = ANALYSIS_MAX_DIM
        val scale = min(
            analysisMax.toFloat() / source.width.toFloat(),
            analysisMax.toFloat() / source.height.toFloat(),
        ).coerceAtMost(1f)

        val aw = max(32, (source.width * scale).roundToInt())
        val ah = max(32, (source.height * scale).roundToInt())
        val small = if (aw == source.width && ah == source.height) source else source.scale(aw, ah)

        val pixels = IntArray(aw * ah)
        small.getPixels(pixels, 0, aw, 0, 0, aw, ah)
        if (small !== source) small.recycle()

        // Estimate background color from outer 4% border frame
        var bgR = 0L
        var bgG = 0L
        var bgB = 0L
        var bgCount = 0L
        val borderX = max(2, (aw * 0.04f).roundToInt())
        val borderY = max(2, (ah * 0.04f).roundToInt())

        for (y in 0 until ah) {
            for (x in 0 until aw) {
                if (x < borderX || x >= aw - borderX || y < borderY || y >= ah - borderY) {
                    val c = pixels[y * aw + x]
                    bgR += Color.red(c)
                    bgG += Color.green(c)
                    bgB += Color.blue(c)
                    bgCount++
                }
            }
        }
        val meanR = if (bgCount > 0) (bgR / bgCount).toFloat() else 255f
        val meanG = if (bgCount > 0) (bgG / bgCount).toFloat() else 255f
        val meanB = if (bgCount > 0) (bgB / bgCount).toFloat() else 255f

        val luma = FloatArray(aw * ah)
        for (i in pixels.indices) {
            val c = pixels[i]
            luma[i] = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }

        val colEnergy = FloatArray(aw)
        val rowEnergy = FloatArray(ah)

        for (y in 1 until ah - 1) {
            for (x in 1 until aw - 1) {
                val c = pixels[y * aw + x]
                val dr = Color.red(c) - meanR
                val dg = Color.green(c) - meanG
                val db = Color.blue(c) - meanB
                val colorDist = sqrt(dr * dr + dg * dg + db * db)

                val gx = abs(luma[y * aw + (x + 1)] - luma[y * aw + (x - 1)])
                val gy = abs(luma[(y + 1) * aw + x] - luma[(y - 1) * aw + x])
                val edge = (gx + gy) * 0.5f

                val salience = colorDist + edge * 0.65f
                if (salience > 28f) {
                    colEnergy[x] += salience
                    rowEnergy[y] += salience
                }
            }
        }

        val colPeak = colEnergy.maxOrNull() ?: 0f
        val rowPeak = rowEnergy.maxOrNull() ?: 0f

        var left = 0
        var right = aw - 1
        var top = 0
        var bottom = ah - 1

        if (colPeak > 0f && rowPeak > 0f) {
            val colThresh = colPeak * 0.18f
            val rowThresh = rowPeak * 0.18f

            left = (0 until aw).firstOrNull { colEnergy[it] >= colThresh } ?: 0
            right = (aw - 1 downTo 0).firstOrNull { colEnergy[it] >= colThresh } ?: (aw - 1)
            top = (0 until ah).firstOrNull { rowEnergy[it] >= rowThresh } ?: 0
            bottom = (ah - 1 downTo 0).firstOrNull { rowEnergy[it] >= rowThresh } ?: (ah - 1)
        }

        val boxW = right - left
        val boxH = bottom - top
        if (boxW < aw * 0.2f || boxH < ah * 0.2f) {
            left = (aw * 0.08f).roundToInt()
            right = (aw * 0.92f).roundToInt()
            top = (ah * 0.06f).roundToInt()
            bottom = (ah * 0.94f).roundToInt()
        }

        val srcW = source.width.toFloat().coerceAtLeast(1f)
        val srcH = source.height.toFloat().coerceAtLeast(1f)
        val rawLeft = (left.toFloat() / aw) * srcW
        val rawRight = ((right + 1).coerceAtMost(aw).toFloat() / aw) * srcW
        val rawTop = (top.toFloat() / ah) * srcH
        val rawBottom = ((bottom + 1).coerceAtMost(ah).toFloat() / ah) * srcH

        val cx = (rawLeft + rawRight) / 2f
        val cy = (rawTop + rawBottom) / 2f
        var cropW = (rawRight - rawLeft).coerceAtLeast(srcW * 0.25f) * 1.03f
        var cropH = (rawBottom - rawTop).coerceAtLeast(srcH * 0.25f) * 1.03f

        // Support portrait standard cards (~0.71), graded slabs (~0.58), and landscape cards (~1.40)
        // without slicing off slab headers or wide card borders.
        val minAspect = 0.50f
        val maxAspect = 1.58f
        val currentAspect = cropW / cropH
        if (currentAspect > maxAspect) {
            cropW = cropH * maxAspect
        } else if (currentAspect < minAspect) {
            cropH = cropW / minAspect
        }

        val normLeft = ((cx - cropW / 2f) / srcW).coerceIn(0f, 0.95f)
        val normTop = ((cy - cropH / 2f) / srcH).coerceIn(0f, 0.95f)
        val normRight = ((cx + cropW / 2f) / srcW).coerceIn(normLeft + 0.05f, 1f)
        val normBottom = ((cy + cropH / 2f) / srcH).coerceIn(normTop + 0.05f, 1f)

        return DetectedCardBounds(
            normalizedRect = NormalizedRect(normLeft, normTop, normRight, normBottom),
            widthRatio = (normRight - normLeft),
            heightRatio = (normBottom - normTop),
        )
    }

    /**
     * Renders [croppedCard] onto an adaptive pure `#FFFFFF` studio canvas. May recycle [croppedCard]
     * early once scaled to minimize peak heap usage on 12–50 MP captures.
     */
    private fun renderCenteredWhiteStudioFrame(
        croppedCard: Bitmap,
        paddingFraction: Float,
        maxLongEdge: Int,
    ): Bitmap {
        val frameSize = CardImageGeometry.computeAdaptiveStudioFrameSize(
            croppedWidth = croppedCard.width,
            croppedHeight = croppedCard.height,
            paddingFraction = paddingFraction,
            maxLongEdge = maxLongEdge,
        )
        val frameWidth = frameSize.width
        val frameHeight = frameSize.height

        val availWidth = frameWidth * (1f - paddingFraction * 2f)
        val availHeight = frameHeight * (1f - paddingFraction * 2f)

        val scale = min(availWidth / croppedCard.width, availHeight / croppedCard.height)
        val drawW = max(1, (croppedCard.width * scale).roundToInt())
        val drawH = max(1, (croppedCard.height * scale).roundToInt())
        val left = (frameWidth - drawW) / 2f
        val top = (frameHeight - drawH) / 2f
        val destRect = RectF(left, top, left + drawW, top + drawH)

        // Progressive 2x downscale when shrinking significantly to avoid halftone moiré on high-MP cards
        val scaledCard = when {
            scale < 0.6f -> downscaleCrisply(croppedCard, drawW, drawH, recycleSource = false)
            drawW != croppedCard.width || drawH != croppedCard.height ->
                croppedCard.scale(drawW, drawH)
            else -> croppedCard
        }
        if (scaledCard !== croppedCard && !croppedCard.isRecycled) {
            croppedCard.recycle()
        }

        // Gentle luminance-preserving 3x3 unsharp mask directly on the card bitmap (no white-edge halo)
        val sharpenedCard = applyLuminanceUnsharpMask(scaledCard, amount = 0.24f, threshold = 8)
        if (sharpenedCard !== scaledCard && !scaledCard.isRecycled) {
            scaledCard.recycle()
        }

        return try {
            val output = createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            canvas.drawColor(Color.WHITE)

            val cornerRadius = min(drawW, drawH) * 0.042f
            val densityScale = frameHeight / 1350f

            // Fast, resolution-independent 3-layer translucent drop shadow (avoids slow BlurMaskFilter)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val shadowLayers = arrayOf(
                Triple(8, 14f * densityScale, 14f * densityScale),
                Triple(12, 8f * densityScale, 9f * densityScale),
                Triple(16, 3f * densityScale, 4f * densityScale),
            )
            for ((alpha, expand, offsetY) in shadowLayers) {
                shadowPaint.color = Color.argb(alpha, 15, 23, 42)
                val rect = RectF(
                    destRect.left - expand * 0.55f,
                    destRect.top + offsetY - expand * 0.25f,
                    destRect.right + expand * 0.55f,
                    destRect.bottom + offsetY + expand * 0.55f,
                )
                canvas.drawRoundRect(rect, cornerRadius + expand * 0.25f, cornerRadius + expand * 0.25f, shadowPaint)
            }

            // Clip outer rounded card corners cleanly so background edges remain pure white
            val clipPath = Path().apply {
                addRoundRect(destRect, cornerRadius, cornerRadius, Path.Direction.CW)
            }
            canvas.withClip(clipPath) {
                val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                drawBitmap(
                    sharpenedCard,
                    Rect(0, 0, sharpenedCard.width, sharpenedCard.height),
                    destRect,
                    bitmapPaint,
                )
            }

            // Crisp hairline border to anchor white-bordered cards cleanly against pure white
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2f, 2f * densityScale)
                color = Color.rgb(226, 232, 240)
            }
            canvas.drawRoundRect(destRect, cornerRadius, cornerRadius, borderPaint)

            output
        } finally {
            if (!sharpenedCard.isRecycled) sharpenedCard.recycle()
        }
    }

    private fun downscaleCrisply(
        source: Bitmap,
        targetW: Int,
        targetH: Int,
        recycleSource: Boolean,
    ): Bitmap {
        val safeW = targetW.coerceAtLeast(1)
        val safeH = targetH.coerceAtLeast(1)
        var current = source
        while (current.width * 0.6f > safeW && current.height * 0.6f > safeH) {
            val nextW = max(safeW, current.width / 2)
            val nextH = max(safeH, current.height / 2)
            val next = current.scale(nextW, nextH)
            if ((current !== source || recycleSource) && next !== current) {
                current.recycle()
            }
            current = next
        }
        if (current.width == safeW && current.height == safeH) return current
        val finalBitmap = current.scale(safeW, safeH)
        if ((current !== source || recycleSource) && finalBitmap !== current) {
            current.recycle()
        }
        return finalBitmap
    }

    /**
     * Applies a subtle 3x3 Gaussian unsharp mask strictly to luminance using a sliding 3-row buffer
     * (< 50 KB heap even at 2668px width) so fine card text is crisper without hue shifts or noise.
     */
    private fun applyLuminanceUnsharpMask(source: Bitmap, amount: Float, threshold: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3 || amount <= 0f) return source

        val target = if (source.isMutable && source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true) ?: return source
        }

        val amountScaled = (amount * 256f).roundToInt()
        var prevPixels = IntArray(w)
        var currPixels = IntArray(w)
        var nextPixels = IntArray(w)
        val outPixels = IntArray(w)

        var prevLuma = IntArray(w)
        var currLuma = IntArray(w)
        var nextLuma = IntArray(w)

        fun computeRowLuma(pixels: IntArray, luma: IntArray) {
            for (x in 0 until w) {
                val c = pixels[x]
                luma[x] = (((c ushr 16) and 0xFF) * 77 + ((c ushr 8) and 0xFF) * 150 + (c and 0xFF) * 29) ushr 8
            }
        }

        target.getPixels(prevPixels, 0, w, 0, 0, w, 1)
        target.getPixels(currPixels, 0, w, 0, 1, w, 1)
        computeRowLuma(prevPixels, prevLuma)
        computeRowLuma(currPixels, currLuma)

        for (y in 1 until h - 1) {
            target.getPixels(nextPixels, 0, w, 0, y + 1, w, 1)
            computeRowLuma(nextPixels, nextLuma)

            outPixels[0] = currPixels[0]
            outPixels[w - 1] = currPixels[w - 1]

            for (x in 1 until w - 1) {
                val blur = (
                    prevLuma[x - 1] + (prevLuma[x] shl 1) + prevLuma[x + 1] +
                        (currLuma[x - 1] shl 1) + (currLuma[x] shl 2) + (currLuma[x + 1] shl 1) +
                        nextLuma[x - 1] + (nextLuma[x] shl 1) + nextLuma[x + 1] + 8
                    ) ushr 4
                val diff = currLuma[x] - blur
                val c = currPixels[x]
                if (diff > threshold || diff < -threshold) {
                    val delta = (diff * amountScaled) shr 8
                    val a = c and -0x1000000
                    val r = (((c ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                    val g = (((c ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                    val b = ((c and 0xFF) + delta).coerceIn(0, 255)
                    outPixels[x] = a or (r shl 16) or (g shl 8) or b
                } else {
                    outPixels[x] = c
                }
            }

            target.setPixels(outPixels, 0, w, 0, y, w, 1)

            val tmpP = prevPixels
            prevPixels = currPixels
            currPixels = nextPixels
            nextPixels = tmpP

            val tmpL = prevLuma
            prevLuma = currLuma
            currLuma = nextLuma
            nextLuma = tmpL
        }

        return target
    }

    private fun saveStudioPng(bitmap: Bitmap): File {
        val dir = File(context.filesDir, "cards").apply { if (!exists()) mkdirs() }
        val file = File(dir, "card_${UUID.randomUUID()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return file
    }

    private fun encodeCompactThumbnailBase64(studioBitmap: Bitmap): String {
        val thumb = downscaleCrisply(studioBitmap, 180, 243, recycleSource = false)
        val baos = ByteArrayOutputStream()
        thumb.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        if (thumb !== studioBitmap) thumb.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private companion object {
        const val ANALYSIS_MAX_DIM = 320
    }
}
