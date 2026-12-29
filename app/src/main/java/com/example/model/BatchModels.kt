package com.example.model

enum class BatchItemStage {
    QUEUED,
    REMOVING_BACKGROUND,
    IDENTIFYING_AI,
    PRICING,
    READY,
    FAILED,
    PUBLISHING,
    PUBLISHED;

    val isInFlight: Boolean
        get() = this == QUEUED || this == REMOVING_BACKGROUND || this == IDENTIFYING_AI || this == PRICING
}

enum class BatchFilter(val label: String) {
    ALL("All"),
    READY("Ready"),
    PROCESSING("Processing"),
    FAILED("Failed"),
    PUBLISHED("Published"),
}

enum class BatchLaunchAction {
    NONE,
    SNAP_BATCH,
    PICK_MULTIPLE,
}

data class BatchCardItem(
    val id: String,
    val sourceUriString: String,
    val localStudioPath: String = "",
    val thumbnailBase64: String = "",
    val outputWidth: Int = 0,
    val outputHeight: Int = 0,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val cropPaddingFraction: Float = 0.08f,
    val stage: BatchItemStage = BatchItemStage.QUEUED,
    val isSelected: Boolean = false,
    val aiCompleted: Boolean = false,
    val title: String = "",
    val characterOrPlayer: String = "",
    val cardSet: String = "",
    val releaseYear: String = "2024",
    val cardNumber: String = "",
    val condition: CardCondition = CardCondition.NEAR_MINT,
    val category: CardCategory = CardCategory.TCG,
    val sportOrGame: String = "Pokemon",
    val formattedDescription: String = "",
    val tagsInput: String = "",
    val sku: String = "",
    val quantity: String = "1",
    val askingPriceDollars: String = "",
    val valuation: MarketValuationResult? = null,
    val errorMessage: String? = null,
    val priceNote: String? = null,
    val savedCardId: String? = null,
    val syncedPlatforms: List<String> = emptyList(),
    val failedPlatformCount: Int = 0,
    val exportedPlatformCount: Int = 0,
    val publishSummary: String? = null,
    val variant: String = "",
    val rarity: String = "",
    val language: String = "English",
    val gradingCompany: String = "Raw",
    val gradeScore: String = "",
    val team: String = "",
    val isRookieOrAuto: Boolean = false,
    val priceConfidence: String = "",
    val needsReview: Boolean = false,
    val missingFields: List<String> = emptyList(),
    val routingLabel: String = "",
    val routingReason: String = "",
    val displayName: String = "",
    val backSourceUriString: String = "",
    val backLocalStudioPath: String = "",
    val backThumbnailBase64: String = "",
    val backDisplayName: String = "",
) {
    val isImageProcessed: Boolean
        get() = localStudioPath.isNotBlank() || thumbnailBase64.isNotBlank()

    val hasBackPhoto: Boolean
        get() = backLocalStudioPath.isNotBlank() || backThumbnailBase64.isNotBlank() || backSourceUriString.isNotBlank()

    fun parsedAskingCents(): Long {
        val raw = askingPriceDollars.trim().removePrefix("$").replace(",", "")
        val parsed = raw.toDoubleOrNull()?.let { kotlin.math.round(it * 100.0).toLong() }?.coerceAtLeast(0L) ?: 0L
        return parsed.takeIf { it > 0L } ?: (valuation?.medianPriceCents ?: 0L)
    }

    fun parsedQuantity(): Long = quantity.toLongOrNull()?.coerceIn(1L, 99999L) ?: 1L
}

data class BatchUploadUiState(
    val items: List<BatchCardItem> = emptyList(),
    val selectedPlatforms: Set<String> = DEFAULT_DIRECT_PLATFORM_CODES,
    val activeFilter: BatchFilter = BatchFilter.ALL,
    val rapidSnapEnabled: Boolean = true,
    val isPublishing: Boolean = false,
    val publishCompletedCount: Int = 0,
    val publishTotalCount: Int = 0,
    val editingItemId: String? = null,
    val bannerMessage: String? = null,
    val lastPublishedCardId: String? = null,
) {
    val totalCount: Int get() = items.size
    val queuedCount: Int get() = items.count { it.stage == BatchItemStage.QUEUED }
    val bgCount: Int get() = items.count { it.stage == BatchItemStage.REMOVING_BACKGROUND }
    val aiCount: Int get() = items.count { it.stage == BatchItemStage.IDENTIFYING_AI }
    val pricingCount: Int get() = items.count { it.stage == BatchItemStage.PRICING }
    val inFlightCount: Int get() = items.count { it.stage.isInFlight }
    val readyCount: Int get() = items.count { it.stage == BatchItemStage.READY }
    val failedCount: Int get() = items.count { it.stage == BatchItemStage.FAILED }
    val publishingCount: Int get() = items.count { it.stage == BatchItemStage.PUBLISHING }
    val publishedCount: Int get() = items.count { it.stage == BatchItemStage.PUBLISHED }
    val selectedReadyCount: Int get() = items.count { it.stage == BatchItemStage.READY && it.isSelected }

    val selectedEstimatedTotalCents: Long
        get() = items
            .asSequence()
            .filter { it.stage == BatchItemStage.READY && it.isSelected }
            .sumOf { it.parsedAskingCents() * it.parsedQuantity() }

    val processedFraction: Float
        get() {
            if (items.isEmpty()) return 0f
            val settled = readyCount + failedCount + publishedCount
            val partial = bgCount * 0.25f + aiCount * 0.65f + pricingCount * 0.85f + publishingCount * 0.9f
            return ((settled + partial) / items.size.toFloat()).coerceIn(0f, 1f)
        }

    val editingItem: BatchCardItem?
        get() = editingItemId?.let { id -> items.firstOrNull { it.id == id } }

    val hasActiveBatch: Boolean
        get() = items.isNotEmpty()

    val isAllPublished: Boolean
        get() = items.isNotEmpty() && publishedCount == items.size

    fun filteredItems(): List<BatchCardItem> = when (activeFilter) {
        BatchFilter.ALL -> items
        BatchFilter.READY -> items.filter { it.stage == BatchItemStage.READY }
        BatchFilter.PROCESSING -> items.filter { it.stage.isInFlight || it.stage == BatchItemStage.PUBLISHING }
        BatchFilter.FAILED -> items.filter { it.stage == BatchItemStage.FAILED }
        BatchFilter.PUBLISHED -> items.filter { it.stage == BatchItemStage.PUBLISHED }
    }

    companion object {
        val DEFAULT_DIRECT_PLATFORM_CODES: Set<String> = setOf(
            MarketplacePlatform.SHOPIFY.code,
            MarketplacePlatform.EBAY.code,
            MarketplacePlatform.TCGPLAYER.code,
            MarketplacePlatform.MERCARI.code,
            MarketplacePlatform.FACEBOOK_MARKETPLACE.code,
        )
    }
}
