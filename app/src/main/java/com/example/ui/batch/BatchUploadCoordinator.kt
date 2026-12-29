package com.example.ui.batch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CrossListingWriteEntry
import com.example.listing.CardPhotoPairer
import com.example.listing.ListingExpertRules
import com.example.listing.ListingExpertRules.toListingExpertInput
import com.example.listing.PairedCardPhoto
import com.example.model.AiCardAnalysis
import com.example.model.BatchCardItem
import com.example.model.BatchFilter
import com.example.model.BatchItemStage
import com.example.model.BatchUploadUiState
import com.example.model.CardCategory
import com.example.model.ListingStatus
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import com.example.model.buildStandardDescription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val MAX_BATCH_ITEMS = 40

/**
 * Coordinates parallel image framing (background removal onto pure white), Gemini AI card
 * identification, optional live median pricing, batch review editing, and concurrent
 * Firestore + marketplace cross-listing publication.
 */
class BatchUploadCoordinator(
    private val scope: CoroutineScope,
    private val currentUserId: String,
    private val imagePipeline: BatchImagePipeline,
    private val aiPipeline: BatchAiPipeline,
    private val pricePipeline: BatchPricePipeline,
    private val inventoryGateway: BatchInventoryGateway,
    imageConcurrency: Int = 2,
    aiConcurrency: Int = 3,
    priceConcurrency: Int = 3,
    publishConcurrency: Int = 3,
    private val onSourceDiscarded: (String) -> Unit = {},
) {
    private val imageSemaphore = Semaphore(imageConcurrency.coerceAtLeast(1))
    private val aiSemaphore = Semaphore(aiConcurrency.coerceAtLeast(1))
    private val priceSemaphore = Semaphore(priceConcurrency.coerceAtLeast(1))
    private val publishSemaphore = Semaphore(publishConcurrency.coerceAtLeast(1))

    private val itemJobs = ConcurrentHashMap<String, Job>()
    private var publishJob: Job? = null

    private val _uiState = MutableStateFlow(BatchUploadUiState())
    val uiState: StateFlow<BatchUploadUiState> = _uiState.asStateFlow()

    fun enqueuePhotos(sourceUriStrings: List<String>) {
        val pairs = CardPhotoPairer.pairUriStrings(sourceUriStrings)
        enqueuePairedPhotos(pairs)
    }

    fun enqueuePairedPhotos(pairs: List<PairedCardPhoto>) {
        val uniqueValid = pairs.filter { it.frontUriString.isNotBlank() }
        if (uniqueValid.isEmpty()) return

        val remainingSlots = (MAX_BATCH_ITEMS - _uiState.value.items.size).coerceAtLeast(0)
        if (remainingSlots == 0) {
            setBanner("Batch limit reached ($MAX_BATCH_ITEMS cards). Publish or clear items to add more.")
            return
        }

        val accepted = uniqueValid.take(remainingSlots)
        val skipped = uniqueValid.size - accepted.size
        val pairedCount = accepted.count { it.hasBack }
        val newItems = accepted.map { pair ->
            BatchCardItem(
                id = UUID.randomUUID().toString(),
                sourceUriString = pair.frontUriString,
                displayName = pair.frontDisplayName,
                backSourceUriString = pair.backUriString,
                backDisplayName = pair.backDisplayName,
                stage = BatchItemStage.QUEUED,
            )
        }

        _uiState.update { state ->
            state.copy(
                items = state.items + newItems,
                activeFilter = if (state.activeFilter == BatchFilter.PUBLISHED) BatchFilter.ALL else state.activeFilter,
            )
        }

        when {
            skipped > 0 && pairedCount > 0 ->
                setBanner("Added ${accepted.size} card(s) ($pairedCount front+back pairs, $skipped skipped).")
            skipped > 0 ->
                setBanner("Added ${accepted.size} card(s) to batch ($skipped skipped at $MAX_BATCH_ITEMS max).")
            pairedCount > 0 ->
                setBanner("Paired $pairedCount front+back card photo set(s) for dual-side condition checks.")
        }

        newItems.forEach { launchPipelineForItem(it.id, forceReprocessImage = false) }
    }

    fun attachBackPhotoToItem(
        itemId: String,
        backUriString: String,
        backDisplayName: String = "",
    ) {
        if (backUriString.isBlank()) return
        val existing = _uiState.value.items.firstOrNull { it.id == itemId } ?: return
        if (existing.stage == BatchItemStage.PUBLISHING || existing.stage == BatchItemStage.PUBLISHED) return
        updateItem(itemId) {
            it.copy(
                backSourceUriString = backUriString,
                backDisplayName = backDisplayName.ifBlank { backUriString.substringAfterLast('/') },
                backLocalStudioPath = "",
                backThumbnailBase64 = "",
                stage = BatchItemStage.QUEUED,
                errorMessage = null,
            )
        }
        launchPipelineForItem(itemId, forceReprocessImage = false)
    }

    fun clearBackPhotoFromItem(itemId: String) {
        val existing = _uiState.value.items.firstOrNull { it.id == itemId } ?: return
        if (existing.backSourceUriString.isNotBlank()) {
            onSourceDiscarded(existing.backSourceUriString)
        }
        updateItem(itemId) {
            it.copy(
                backSourceUriString = "",
                backDisplayName = "",
                backLocalStudioPath = "",
                backThumbnailBase64 = "",
            )
        }
    }

    fun retryItem(
        itemId: String,
        reprocessImage: Boolean = false,
        forceReanalyzeAi: Boolean = false,
    ) {
        val existing = _uiState.value.items.firstOrNull { it.id == itemId } ?: return
        if (existing.stage == BatchItemStage.PUBLISHING || existing.stage == BatchItemStage.PUBLISHED) return

        val needsImage = reprocessImage || !existing.isImageProcessed
        val needsAi = forceReanalyzeAi || !existing.aiCompleted || existing.characterOrPlayer.isBlank()
        if (!needsImage && !needsAi) {
            updateItem(itemId) {
                it.copy(
                    stage = BatchItemStage.READY,
                    errorMessage = null,
                    isSelected = true,
                )
            }
            return
        }

        updateItem(itemId) {
            it.copy(
                stage = BatchItemStage.QUEUED,
                errorMessage = null,
                isSelected = false,
            )
        }
        launchPipelineForItem(itemId, forceReprocessImage = needsImage)
    }

    fun retryAllFailed() {
        val failedIds = _uiState.value.items
            .filter { it.stage == BatchItemStage.FAILED }
            .map { it.id }
        if (failedIds.isEmpty()) return
        failedIds.forEach { retryItem(it, reprocessImage = false) }
    }

    fun reframeItemPadding(itemId: String, newPaddingFraction: Float) {
        val existing = _uiState.value.items.firstOrNull { it.id == itemId } ?: return
        if (existing.stage == BatchItemStage.PUBLISHING || existing.stage == BatchItemStage.PUBLISHED) return
        val clamped = newPaddingFraction.coerceIn(0.03f, 0.16f)
        val previousStage = if (existing.stage == BatchItemStage.FAILED) BatchItemStage.FAILED else BatchItemStage.READY

        itemJobs.remove(itemId)?.cancel()
        val job = scope.launch {
            updateItem(itemId) {
                it.copy(
                    cropPaddingFraction = clamped,
                    stage = BatchItemStage.REMOVING_BACKGROUND,
                    errorMessage = null,
                )
            }
            val result = imageSemaphore.withPermit {
                imagePipeline.processToStudioWhite(existing.sourceUriString, clamped)
            }
            result.fold(
                onSuccess = { staged ->
                    updateItem(itemId) {
                        it.copy(
                            localStudioPath = staged.localPath,
                            thumbnailBase64 = staged.thumbnailBase64,
                            outputWidth = staged.outputWidth,
                            outputHeight = staged.outputHeight,
                            sourceWidth = staged.sourceWidth,
                            sourceHeight = staged.sourceHeight,
                            stage = previousStage,
                        )
                    }
                },
                onFailure = { err ->
                    updateItem(itemId) {
                        it.copy(
                            stage = BatchItemStage.FAILED,
                            errorMessage = err.localizedMessage ?: "Failed to re-frame card.",
                            isSelected = false,
                        )
                    }
                },
            )
        }
        trackJob(itemId, job)
    }

    fun pollLivePricesForReadyItems() {
        if (!pricePipeline.hasLivePricingCredentials()) {
            setBanner("Add EBAY_OAUTH_TOKEN or TCGPLAYER_BEARER_TOKEN in AI Studio Secrets for live pricing.")
            return
        }
        val targets = _uiState.value.items.filter {
            it.stage == BatchItemStage.READY && it.characterOrPlayer.isNotBlank()
        }
        if (targets.isEmpty()) return

        targets.forEach { item ->
            val job = scope.launch {
                val query = "${item.characterOrPlayer} ${item.releaseYear} ${item.cardSet} ${item.cardNumber}".trim()
                updateItem(item.id) { it.copy(stage = BatchItemStage.PRICING) }
                val res = priceSemaphore.withPermit {
                    pricePipeline.fetchLiveValuation(query, item.category, item.sportOrGame)
                }
                res.fold(
                    onSuccess = { valuation ->
                        val dollars = formatCentsPlain(valuation.medianPriceCents)
                        updateItem(item.id) {
                            it.copy(
                                stage = BatchItemStage.READY,
                                valuation = valuation,
                                askingPriceDollars = if (it.askingPriceDollars.isBlank()) dollars else it.askingPriceDollars,
                                priceNote = valuation.statusMessage,
                            )
                        }
                    },
                    onFailure = { err ->
                        updateItem(item.id) {
                            it.copy(
                                stage = BatchItemStage.READY,
                                priceNote = err.localizedMessage ?: "No live comps found",
                            )
                        }
                    },
                )
            }
            trackJob(item.id, job)
        }
    }

    fun toggleItemSelected(itemId: String) {
        updateItem(itemId) { item ->
            if (item.stage != BatchItemStage.READY) item
            else item.copy(isSelected = !item.isSelected)
        }
    }

    fun selectAllReady(selected: Boolean) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    if (item.stage == BatchItemStage.READY) item.copy(isSelected = selected) else item
                }
            )
        }
    }

    fun removeItem(itemId: String) {
        itemJobs.remove(itemId)?.cancel()
        val removed = _uiState.value.items.firstOrNull { it.id == itemId }
        _uiState.update { state ->
            state.copy(
                items = state.items.filterNot { it.id == itemId },
                editingItemId = if (state.editingItemId == itemId) null else state.editingItemId,
            )
        }
        removed?.let {
            onSourceDiscarded(it.sourceUriString)
            if (it.backSourceUriString.isNotBlank()) onSourceDiscarded(it.backSourceUriString)
        }
    }

    fun clearPublishedItems() {
        val published = _uiState.value.items.filter { it.stage == BatchItemStage.PUBLISHED }
        if (published.isEmpty()) return
        val removedIds = published.map { it.id }.toSet()
        removedIds.forEach { itemJobs.remove(it)?.cancel() }
        _uiState.update { state ->
            state.copy(
                items = state.items.filterNot { it.id in removedIds },
                activeFilter = if (state.activeFilter == BatchFilter.PUBLISHED) BatchFilter.ALL else state.activeFilter,
            )
        }
        published.forEach {
            onSourceDiscarded(it.sourceUriString)
            if (it.backSourceUriString.isNotBlank()) onSourceDiscarded(it.backSourceUriString)
        }
    }

    fun clearAllItems() {
        val existing = _uiState.value.items
        publishJob?.cancel()
        publishJob = null
        itemJobs.values.forEach { it.cancel() }
        itemJobs.clear()
        _uiState.update { state ->
            BatchUploadUiState(
                selectedPlatforms = state.selectedPlatforms,
                rapidSnapEnabled = state.rapidSnapEnabled,
            )
        }
        existing.forEach {
            onSourceDiscarded(it.sourceUriString)
            if (it.backSourceUriString.isNotBlank()) onSourceDiscarded(it.backSourceUriString)
        }
    }

    fun openItemEditor(itemId: String?) {
        _uiState.update { it.copy(editingItemId = itemId) }
    }

    fun updateEditingItem(itemId: String, transform: (BatchCardItem) -> BatchCardItem) {
        updateItem(itemId) { current ->
            val next = transform(current)
            // Promote a manually completed failed item into READY so the seller can publish it.
            val canPromote = current.stage == BatchItemStage.FAILED &&
                next.characterOrPlayer.isNotBlank() &&
                next.cardSet.isNotBlank()
            if (canPromote) {
                next.copy(stage = BatchItemStage.READY, errorMessage = null, isSelected = true, aiCompleted = true)
            } else {
                next
            }
        }
    }

    fun regenerateItemDescription(itemId: String) {
        updateItem(itemId) { item ->
            val yearInt = item.releaseYear.toIntOrNull()?.coerceIn(1850, 2100) ?: 2024
            item.copy(
                formattedDescription = buildStandardDescription(
                    characterOrPlayer = item.characterOrPlayer,
                    cardSet = item.cardSet,
                    releaseYear = yearInt,
                    condition = item.condition.label,
                )
            )
        }
    }

    fun applyQuickPriceToSelected(priceDollarsRaw: String, overwriteExisting: Boolean) {
        val cleaned = priceDollarsRaw.trim().removePrefix("$").replace(",", "")
        val parsed = cleaned.toDoubleOrNull()
        if (parsed == null || !parsed.isFinite() || parsed <= 0.0) {
            setBanner("Enter a valid price greater than $0.00.")
            return
        }
        val formatted = String.format(Locale.US, "%.2f", parsed)
        var updatedCount = 0
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    val eligible = item.stage == BatchItemStage.READY && item.isSelected
                    val hasPrice = item.parsedAskingCents() > 0L
                    if (eligible && (overwriteExisting || !hasPrice)) {
                        updatedCount++
                        item.copy(askingPriceDollars = formatted, priceNote = null)
                    } else {
                        item
                    }
                }
            )
        }
        setBanner("Applied $$formatted to $updatedCount card(s).")
    }

    fun matchMedianPriceForSelected() {
        var updatedCount = 0
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item ->
                    val median = item.valuation?.medianPriceCents ?: 0L
                    if (item.stage == BatchItemStage.READY && item.isSelected && median > 0L) {
                        updatedCount++
                        item.copy(askingPriceDollars = formatCentsPlain(median))
                    } else {
                        item
                    }
                }
            )
        }
        setBanner(
            if (updatedCount > 0) "Matched live median on $updatedCount card(s)."
            else "No selected cards have a live median price yet."
        )
    }

    fun togglePlatform(platformCode: String) {
        _uiState.update { state ->
            val next = state.selectedPlatforms.toMutableSet()
            if (platformCode in next) next.remove(platformCode) else next.add(platformCode)
            state.copy(selectedPlatforms = next)
        }
    }

    fun setFilter(filter: BatchFilter) {
        _uiState.update { it.copy(activeFilter = filter) }
    }

    fun setRapidSnapEnabled(enabled: Boolean) {
        _uiState.update { it.copy(rapidSnapEnabled = enabled) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun publishSelected() {
        val snapshot = _uiState.value
        if (snapshot.isPublishing) return
        val selectedItems = snapshot.items.filter { it.stage == BatchItemStage.READY && it.isSelected }
        if (selectedItems.isEmpty()) {
            setBanner("Select at least one ready card to publish.")
            return
        }

        val chosenPlatforms = snapshot.selectedPlatforms.mapNotNull { MarketplacePlatform.fromCode(it) }
        val completedCounter = AtomicInteger(0)
        val savedCounter = AtomicInteger(0)
        val syncedCounter = AtomicInteger(0)
        val attemptedDirectCounter = AtomicInteger(0)
        val failedSaveCounter = AtomicInteger(0)

        publishJob = scope.launch {
            _uiState.update {
                it.copy(
                    isPublishing = true,
                    publishCompletedCount = 0,
                    publishTotalCount = selectedItems.size,
                )
            }
            var wasCancelled = false
            try {
                coroutineScope {
                    selectedItems.map { item ->
                        async {
                            publishSemaphore.withPermit {
                                val stats = publishSingleItem(item, chosenPlatforms)
                                if (stats.saved) {
                                    savedCounter.incrementAndGet()
                                    syncedCounter.addAndGet(stats.syncedCount)
                                    attemptedDirectCounter.addAndGet(stats.attemptedDirectCount)
                                } else {
                                    failedSaveCounter.incrementAndGet()
                                }
                                val done = completedCounter.incrementAndGet()
                                _uiState.update { it.copy(publishCompletedCount = done) }
                            }
                        }
                    }.awaitAll()
                }
            } catch (e: CancellationException) {
                wasCancelled = true
                throw e
            } finally {
                publishJob = null
                if (!wasCancelled && currentCoroutineContext().isActive) {
                    val saved = savedCounter.get()
                    val synced = syncedCounter.get()
                    val attempted = attemptedDirectCounter.get()
                    val failedSaves = failedSaveCounter.get()
                    val summary = when {
                        saved == 0 && failedSaves > 0 ->
                            "Failed to save $failedSaves card(s). Review errors and retry."
                        attempted > 0 ->
                            "Saved $saved card(s) • $synced/$attempted direct API listings synced."
                        else ->
                            "Saved $saved card(s) to spreadsheet inventory."
                    }
                    _uiState.update {
                        it.copy(
                            isPublishing = false,
                            bannerMessage = summary,
                        )
                    }
                } else {
                    _uiState.update { it.copy(isPublishing = false) }
                }
            }
        }
    }

    fun cancelAll() {
        publishJob?.cancel()
        publishJob = null
        itemJobs.values.forEach { it.cancel() }
        itemJobs.clear()
    }

    private fun launchPipelineForItem(itemId: String, forceReprocessImage: Boolean) {
        itemJobs.remove(itemId)?.cancel()
        val job = scope.launch {
            val startItem = _uiState.value.items.firstOrNull { it.id == itemId } ?: return@launch

            var studioPath = startItem.localStudioPath
            var thumbBase64 = startItem.thumbnailBase64

            if (forceReprocessImage || !startItem.isImageProcessed) {
                updateItem(itemId) {
                    it.copy(stage = BatchItemStage.REMOVING_BACKGROUND, errorMessage = null)
                }
                val imgRes = imageSemaphore.withPermit {
                    imagePipeline.processToStudioWhite(startItem.sourceUriString, startItem.cropPaddingFraction)
                }
                val staged = imgRes.getOrElse { err ->
                    updateItem(itemId) {
                        it.copy(
                            stage = BatchItemStage.FAILED,
                            errorMessage = err.localizedMessage ?: "Failed to crop & remove background.",
                            isSelected = false,
                        )
                    }
                    return@launch
                }
                studioPath = staged.localPath
                thumbBase64 = staged.thumbnailBase64
                updateItem(itemId) {
                    it.copy(
                        localStudioPath = studioPath,
                        thumbnailBase64 = thumbBase64,
                        outputWidth = staged.outputWidth,
                        outputHeight = staged.outputHeight,
                        sourceWidth = staged.sourceWidth,
                        sourceHeight = staged.sourceHeight,
                    )
                }
            }

            var backStudioPath = startItem.backLocalStudioPath
            var backThumbBase64 = startItem.backThumbnailBase64
            if (startItem.backSourceUriString.isNotBlank() && backStudioPath.isBlank() && backThumbBase64.isBlank()) {
                val backImgRes = imageSemaphore.withPermit {
                    imagePipeline.processToStudioWhite(startItem.backSourceUriString, startItem.cropPaddingFraction)
                }
                backImgRes.onSuccess { backStaged ->
                    backStudioPath = backStaged.localPath
                    backThumbBase64 = backStaged.thumbnailBase64
                    updateItem(itemId) {
                        it.copy(
                            backLocalStudioPath = backStudioPath,
                            backThumbnailBase64 = backThumbBase64,
                        )
                    }
                }
            }

            updateItem(itemId) {
                it.copy(stage = BatchItemStage.IDENTIFYING_AI, errorMessage = null)
            }
            val aiRes = aiSemaphore.withPermit {
                aiPipeline.identifyStudioCard(
                    localStudioPath = studioPath,
                    thumbnailBase64 = thumbBase64,
                    backLocalStudioPath = backStudioPath,
                    backThumbnailBase64 = backThumbBase64,
                )
            }
            val analysis = aiRes.getOrElse { err ->
                updateItem(itemId) {
                    it.copy(
                        stage = BatchItemStage.FAILED,
                        errorMessage = err.localizedMessage ?: "AI identification failed. Tap to retry or edit.",
                        isSelected = false,
                    )
                }
                return@launch
            }

            applyAiAnalysis(itemId, analysis)

            if (pricePipeline.hasLivePricingCredentials()) {
                val query = "${analysis.characterOrPlayer} ${analysis.releaseYear} ${analysis.cardSet} ${analysis.cardNumber}".trim()
                if (query.isNotBlank()) {
                    updateItem(itemId) { it.copy(stage = BatchItemStage.PRICING) }
                    val priceRes = priceSemaphore.withPermit {
                        pricePipeline.fetchLiveValuation(query, analysis.category, analysis.sportOrGame)
                    }
                    priceRes.fold(
                        onSuccess = { valuation ->
                            val dollars = formatCentsPlain(valuation.medianPriceCents)
                            updateItem(itemId) {
                                val updated = it.copy(
                                    valuation = valuation,
                                    askingPriceDollars = if (it.askingPriceDollars.isBlank()) dollars else it.askingPriceDollars,
                                    priceNote = valuation.statusMessage,
                                    stage = BatchItemStage.READY,
                                    isSelected = true,
                                )
                                enrichWithExpertMetadata(updated)
                            }
                            return@launch
                        },
                        onFailure = {
                            updateItem(itemId) {
                                val updated = it.copy(
                                    priceNote = "Set ask price",
                                    stage = BatchItemStage.READY,
                                    isSelected = true,
                                )
                                enrichWithExpertMetadata(updated)
                            }
                            return@launch
                        },
                    )
                }
            }

            updateItem(itemId) {
                val updated = it.copy(
                    priceNote = if (it.askingPriceDollars.isBlank()) "Set ask price" else null,
                    stage = BatchItemStage.READY,
                    isSelected = true,
                )
                enrichWithExpertMetadata(updated)
            }
        }
        trackJob(itemId, job)
    }

    private fun applyAiAnalysis(itemId: String, analysis: AiCardAnalysis) {
        val skuAuto = "${analysis.sportOrGame.take(3).uppercase()}-${analysis.releaseYear}-${analysis.cardNumber.ifBlank { "01" }}"
            .replace(Regex("[^A-Z0-9\\-]"), "")
        val aiDollars = if (analysis.estimatedPriceCents > 0L) formatCentsPlain(analysis.estimatedPriceCents) else ""

        updateItem(itemId) { item ->
            val updated = item.copy(
                title = analysis.listingTitle.ifBlank {
                    buildString {
                        append(analysis.characterOrPlayer)
                        if (analysis.cardNumber.isNotBlank()) {
                            append(" ")
                            append(analysis.cardNumber)
                        }
                    }
                },
                characterOrPlayer = analysis.characterOrPlayer,
                cardSet = analysis.cardSet,
                releaseYear = analysis.releaseYear.toString(),
                cardNumber = analysis.cardNumber,
                condition = analysis.condition,
                category = analysis.category,
                sportOrGame = analysis.sportOrGame,
                formattedDescription = analysis.formattedDescription,
                tagsInput = analysis.tags.joinToString(", "),
                sku = item.sku.ifBlank { skuAuto },
                askingPriceDollars = if (item.askingPriceDollars.isBlank() && aiDollars.isNotEmpty()) aiDollars else item.askingPriceDollars,
                variant = analysis.variant,
                rarity = analysis.rarity,
                language = analysis.language,
                gradingCompany = analysis.gradingCompany,
                gradeScore = analysis.gradeScore,
                team = analysis.team,
                isRookieOrAuto = analysis.isRookieOrAuto,
                priceConfidence = analysis.priceConfidence,
                aiCompleted = true,
                errorMessage = null,
            )
            enrichWithExpertMetadata(updated)
        }
    }

    private fun enrichWithExpertMetadata(item: BatchCardItem): BatchCardItem {
        val input = item.toListingExpertInput()
        val routing = ListingExpertRules.recommendPlatform(input)
        val missing = ListingExpertRules.findMissingCriticalFields(input)
        return item.copy(
            routingLabel = routing.channel.label,
            routingReason = routing.reason,
            missingFields = missing,
            needsReview = missing.isNotEmpty(),
        )
    }

    private data class SinglePublishStats(
        val saved: Boolean,
        val syncedCount: Int = 0,
        val attemptedDirectCount: Int = 0,
    )

    private suspend fun publishSingleItem(
        item: BatchCardItem,
        chosenPlatforms: List<MarketplacePlatform>,
    ): SinglePublishStats {
        updateItem(item.id) { it.copy(stage = BatchItemStage.PUBLISHING, errorMessage = null) }

        val charName = item.characterOrPlayer.trim().ifBlank { "Trading Card" }
        val setName = item.cardSet.trim().ifBlank { "Base Set" }
        val yearVal = item.releaseYear.toLongOrNull()?.coerceIn(1850L, 2100L) ?: 2024L
        val desc = item.formattedDescription.trim().ifBlank {
            buildStandardDescription(charName, setName, yearVal.toInt(), item.condition.label)
        }
        val title = item.title.trim().ifBlank { "$charName ${item.cardNumber}".trim() }
        val tags = item.tagsInput.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(15)
        val askingCents = item.parsedAskingCents()
        val medianCents = item.valuation?.medianPriceCents ?: askingCents

        val card = TradingCard(
            userId = currentUserId,
            title = title,
            characterOrPlayer = charName,
            cardSet = setName,
            releaseYear = yearVal,
            cardNumber = item.cardNumber.trim(),
            condition = item.condition.label,
            category = item.category.label,
            sportOrGame = item.sportOrGame.trim().ifBlank {
                if (item.category == CardCategory.SPORTS) "Sports" else "Pokemon"
            },
            formattedDescription = desc,
            tags = tags,
            sku = item.sku.trim(),
            quantity = item.parsedQuantity(),
            medianPriceCents = medianCents,
            ebayMedianCents = item.valuation?.ebayMedianCents ?: 0L,
            tcgPlayerMedianCents = item.valuation?.tcgPlayerMedianCents ?: 0L,
            previousMedianCents = medianCents,
            listedPriceCents = askingCents,
            imageLocalPath = item.localStudioPath,
            thumbnailBase64 = item.thumbnailBase64,
            listedPlatforms = emptyList(),
            listingStatus = ListingStatus.DRAFT.name,
        )

        val saveRes = try {
            inventoryGateway.addCard(card, item.valuation)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

        val newCardId = saveRes.getOrElse { err ->
            updateItem(item.id) {
                it.copy(
                    stage = BatchItemStage.FAILED,
                    errorMessage = err.localizedMessage ?: "Failed to save card to inventory.",
                    isSelected = false,
                )
            }
            return SinglePublishStats(saved = false)
        }

        val workingCard = card.copy(id = newCardId)
        val isSports = item.category == CardCategory.SPORTS
        val eligiblePlatforms = chosenPlatforms.filter {
            if (isSports) it.supportsSports else it.supportsTcg
        }
        val directPlatforms = eligiblePlatforms.filter { it.supportsDirectApi }
        val sharePlatforms = eligiblePlatforms.filter { !it.supportsDirectApi }

        val synced = mutableListOf<String>()
        var failedDirect = 0
        val crossListEntries = mutableListOf<CrossListingWriteEntry>()

        if (directPlatforms.isNotEmpty()) {
            val outcomes = inventoryGateway.crossListDirect(workingCard, directPlatforms)
            for (outcome in outcomes) {
                crossListEntries.add(
                    CrossListingWriteEntry(
                        platformCode = outcome.platform.code,
                        status = outcome.status,
                        externalListingId = outcome.externalListingId,
                        externalUrl = outcome.externalUrl,
                    )
                )
                if (outcome.success) {
                    synced.add(outcome.platform.code)
                } else {
                    failedDirect++
                }
            }
        }

        for (platform in sharePlatforms) {
            crossListEntries.add(
                CrossListingWriteEntry(
                    platformCode = platform.code,
                    status = "EXPORTED",
                    externalUrl = platform.webUrl,
                )
            )
        }

        if (crossListEntries.isNotEmpty()) {
            inventoryGateway.recordCrossListingsBatch(
                card = workingCard,
                entries = crossListEntries,
            )
        }

        val summary = buildString {
            when {
                directPlatforms.isNotEmpty() && sharePlatforms.isNotEmpty() ->
                    append("${synced.size}/${directPlatforms.size} API • ${sharePlatforms.size} queued")
                directPlatforms.isNotEmpty() ->
                    append("${synced.size}/${directPlatforms.size} API synced")
                sharePlatforms.isNotEmpty() ->
                    append("${sharePlatforms.size} queued")
                else ->
                    append("Saved to vault")
            }
        }

        _uiState.update { state ->
            state.copy(
                lastPublishedCardId = newCardId,
                items = state.items.map { existing ->
                    if (existing.id == item.id) {
                        existing.copy(
                            stage = BatchItemStage.PUBLISHED,
                            isSelected = false,
                            savedCardId = newCardId,
                            syncedPlatforms = synced,
                            failedPlatformCount = failedDirect,
                            exportedPlatformCount = sharePlatforms.size,
                            publishSummary = summary,
                            errorMessage = null,
                        )
                    } else {
                        existing
                    }
                }
            )
        }

        return SinglePublishStats(
            saved = true,
            syncedCount = synced.size,
            attemptedDirectCount = directPlatforms.size,
        )
    }

    private fun trackJob(itemId: String, job: Job) {
        itemJobs[itemId] = job
        job.invokeOnCompletion {
            itemJobs.remove(itemId, job)
        }
    }

    private fun updateItem(itemId: String, transform: (BatchCardItem) -> BatchCardItem) {
        _uiState.update { state ->
            state.copy(
                items = state.items.map { item -> if (item.id == itemId) transform(item) else item }
            )
        }
    }

    private fun setBanner(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    private fun formatCentsPlain(cents: Long): String =
        String.format(Locale.US, "%.2f", cents / 100.0)
}

class BatchManagerViewModel(
    currentUserId: String,
    imagePipeline: BatchImagePipeline,
    aiPipeline: BatchAiPipeline,
    pricePipeline: BatchPricePipeline,
    inventoryGateway: BatchInventoryGateway,
    onSourceDiscarded: (String) -> Unit = {},
) : ViewModel() {

    val coordinator = BatchUploadCoordinator(
        scope = viewModelScope,
        currentUserId = currentUserId,
        imagePipeline = imagePipeline,
        aiPipeline = aiPipeline,
        pricePipeline = pricePipeline,
        inventoryGateway = inventoryGateway,
        onSourceDiscarded = onSourceDiscarded,
    )

    val uiState: StateFlow<BatchUploadUiState> = coordinator.uiState

    override fun onCleared() {
        coordinator.cancelAll()
        super.onCleared()
    }
}
