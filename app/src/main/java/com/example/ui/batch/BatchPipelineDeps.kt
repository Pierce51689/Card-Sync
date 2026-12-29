package com.example.ui.batch

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.ai.CardAiAnalyzer
import com.example.data.CardRepository
import com.example.data.CrossListingWriteEntry
import com.example.listing.NamedPhotoRef
import com.example.model.AiCardAnalysis
import com.example.model.CardCategory
import com.example.model.MarketValuationResult
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import com.example.network.ApiCredentialsConfig
import com.example.network.CrossListOutcome
import com.example.network.MarketPriceService
import com.example.network.MarketplaceCrossListService
import com.example.util.SafeFileReader
import com.example.vision.CardImageGeometry
import com.example.vision.CardImageProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val TAG = "BatchPipelineDeps"

data class StagedStudioImage(
    val localPath: String,
    val thumbnailBase64: String,
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
)

interface BatchImagePipeline {
    /**
     * Crops, centers, and places the card photo onto pure white, saving both full PNG
     * and compact thumbnail without leaking the large studio bitmap across items.
     */
    suspend fun processToStudioWhite(
        sourceUriString: String,
        paddingFraction: Float = 0.08f,
    ): Result<StagedStudioImage>
}

interface BatchAiPipeline {
    suspend fun identifyStudioCard(
        localStudioPath: String,
        thumbnailBase64: String,
        backLocalStudioPath: String = "",
        backThumbnailBase64: String = "",
    ): Result<AiCardAnalysis>
}

interface BatchPricePipeline {
    fun hasLivePricingCredentials(): Boolean
    suspend fun fetchLiveValuation(
        query: String,
        category: CardCategory,
        sportOrGame: String = "",
    ): Result<MarketValuationResult>
}

interface BatchInventoryGateway {
    suspend fun addCard(
        card: TradingCard,
        initialValuation: MarketValuationResult?,
    ): Result<String>

    suspend fun crossListDirect(
        card: TradingCard,
        platforms: List<MarketplacePlatform>,
    ): List<CrossListOutcome>

    suspend fun recordCrossListing(
        card: TradingCard,
        platformCode: String,
        status: String,
        externalListingId: String = "",
        externalUrl: String = "",
    ): Result<Unit>

    suspend fun recordCrossListingsBatch(
        card: TradingCard,
        entries: List<CrossListingWriteEntry>,
    ): Result<Unit> = run {
        entries.forEach { entry ->
            val res = recordCrossListing(
                card = card,
                platformCode = entry.platformCode,
                status = entry.status,
                externalListingId = entry.externalListingId,
                externalUrl = entry.externalUrl,
            )
            if (res.isFailure) return@run res
        }
        Result.success(Unit)
    }
}

class AndroidBatchImagePipeline(
    private val imageProcessor: CardImageProcessor,
) : BatchImagePipeline {
    override suspend fun processToStudioWhite(
        sourceUriString: String,
        paddingFraction: Float,
    ): Result<StagedStudioImage> {
        val uri = sourceUriString.toUri()
        return imageProcessor.processCardUri(
            uri = uri,
            paddingFraction = paddingFraction,
            maxOutputLongEdge = CardImageGeometry.DEFAULT_BATCH_MAX_LONG_EDGE,
        ).map { processed ->
            // Release the full-res ARGB_8888 bitmap right away; UI & AI read from disk/thumbnail
            // so 20+ queued photos never exhaust heap memory.
            val outW = processed.outputWidth
            val outH = processed.outputHeight
            val srcW = processed.sourceWidth
            val srcH = processed.sourceHeight
            processed.studioBitmap.recycle()
            StagedStudioImage(
                localPath = processed.localPath,
                thumbnailBase64 = processed.thumbnailBase64,
                outputWidth = outW,
                outputHeight = outH,
                sourceWidth = srcW,
                sourceHeight = srcH,
            )
        }
    }
}

class FirebaseBatchAiPipeline(
    private val imageProcessor: CardImageProcessor,
    private val aiAnalyzer: CardAiAnalyzer,
) : BatchAiPipeline {
    override suspend fun identifyStudioCard(
        localStudioPath: String,
        thumbnailBase64: String,
        backLocalStudioPath: String,
        backThumbnailBase64: String,
    ): Result<AiCardAnalysis> {
        val frontBitmap = withContext(Dispatchers.IO) {
            imageProcessor.loadBitmapFromPathOrBase64(localStudioPath, thumbnailBase64, maxDim = 1600)
        } ?: return Result.failure(IllegalStateException("Unable to load framed studio card image for AI analysis."))

        val backBitmap = if (backLocalStudioPath.isNotBlank() || backThumbnailBase64.isNotBlank()) {
            withContext(Dispatchers.IO) {
                imageProcessor.loadBitmapFromPathOrBase64(backLocalStudioPath, backThumbnailBase64, maxDim = 1600)
            }
        } else {
            null
        }

        return try {
            aiAnalyzer.analyzeCardImage(frontBitmap, backBitmap)
        } finally {
            if (!frontBitmap.isRecycled) {
                frontBitmap.recycle()
            }
            if (backBitmap != null && !backBitmap.isRecycled) {
                backBitmap.recycle()
            }
        }
    }
}

class DefaultBatchPricePipeline(
    private val priceService: MarketPriceService,
) : BatchPricePipeline {
    override fun hasLivePricingCredentials(): Boolean =
        ApiCredentialsConfig.isEbayConfigured() || ApiCredentialsConfig.isTcgPlayerConfigured()

    override suspend fun fetchLiveValuation(
        query: String,
        category: CardCategory,
        sportOrGame: String,
    ): Result<MarketValuationResult> = priceService.fetchLiveValuation(query, category, sportOrGame)
}

class FirestoreBatchInventoryGateway(
    private val repository: CardRepository,
    private val crossListService: MarketplaceCrossListService,
) : BatchInventoryGateway {
    override suspend fun addCard(
        card: TradingCard,
        initialValuation: MarketValuationResult?,
    ): Result<String> = repository.addCard(card, initialValuation)

    override suspend fun crossListDirect(
        card: TradingCard,
        platforms: List<MarketplacePlatform>,
    ): List<CrossListOutcome> = crossListService.crossListToAllDirectPlatforms(card, platforms)

    override suspend fun recordCrossListing(
        card: TradingCard,
        platformCode: String,
        status: String,
        externalListingId: String,
        externalUrl: String,
    ): Result<Unit> = repository.recordCrossListing(
        card = card,
        platformCode = platformCode,
        status = status,
        externalListingId = externalListingId,
        externalUrl = externalUrl,
    )

    override suspend fun recordCrossListingsBatch(
        card: TradingCard,
        entries: List<CrossListingWriteEntry>,
    ): Result<Unit> = repository.recordCrossListingsBatch(card = card, entries = entries)
}

object BatchPhotoStager {
    /**
     * Copies temporary Photo Picker URIs into app-private cache so background workers
     * and user-triggered retries never lose read permission mid-batch or across rotation.
     */
    suspend fun stagePickedUris(context: Context, uris: List<Uri>): List<String> =
        stagePickedUrisNamed(context, uris).map { it.uriString }

    /**
     * Stages picked URIs into app-private cache while retaining each original display filename
     * so [com.example.listing.CardPhotoPairer] can match `*_front` and `*_back` pairs.
     */
    suspend fun stagePickedUrisNamed(context: Context, uris: List<Uri>): List<NamedPhotoRef> =
        withContext(Dispatchers.IO) {
            val intakeDir = File(context.cacheDir, "batch_intake").apply { if (!exists()) mkdirs() }
            uris.mapNotNull { uri ->
                try {
                    val displayName = queryDisplayName(context, uri)
                    val dest = File(intakeDir, "intake_${UUID.randomUUID()}.img")
                    val copied = SafeFileReader.openStream(
                        context,
                        uri,
                        preferredMimePrefixes = SafeFileReader.IMAGE_MIME_PREFS,
                    )?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                        true
                    } ?: false
                    if (copied && dest.length() > 0L) {
                        NamedPhotoRef(
                            uriString = Uri.fromFile(dest).toString(),
                            displayName = displayName.ifBlank { dest.name },
                        )
                    } else {
                        dest.delete()
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to stage picked photo URI", e)
                    null
                }
            }
        }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return c.getString(idx).orEmpty()
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }

    fun createCameraCaptureFile(context: Context): Pair<File, Uri> {
        val camDir = File(context.cacheDir, "camera").apply { if (!exists()) mkdirs() }
        val tempFile = File(camDir, "batch_capture_${UUID.randomUUID()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile,
        )
        return tempFile to uri
    }

    fun cleanupStagedSourceIfCached(context: Context, sourceUriString: String) {
        runCatching {
            val uri = sourceUriString.toUri()
            if (uri.scheme == "file") {
                val file = uri.path?.let(::File) ?: return
                val cacheRoot = context.cacheDir.canonicalPath
                if (file.canonicalPath.startsWith(cacheRoot + File.separator) && file.exists()) {
                    file.delete()
                }
            }
        }
    }

    suspend fun pruneStaleCache(
        context: Context,
        maxAgeMillis: Long = 24L * 60L * 60L * 1000L,
    ) = withContext(Dispatchers.IO) {
        val cutoffMs = System.currentTimeMillis() - maxAgeMillis
        listOf(
            "camera",
            "batch_intake",
            "single_intake",
            "photo_vault",
            "intake_work",
            "decode_work",
            "exports",
            "ai_attachments",
        ).forEach { dirName ->
            val dir = File(context.cacheDir, dirName)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { child ->
                    if (child.isFile && child.lastModified() in 1L until cutoffMs) {
                        runCatching { child.delete() }
                    }
                }
            }
        }
    }
}
