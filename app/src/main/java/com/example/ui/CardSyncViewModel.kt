package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CardAiAnalyzer
import com.example.data.CardRepository
import com.example.model.AiCardAnalysis
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.CrossListingRecord
import com.example.model.ListingStatus
import com.example.model.MarketValuationResult
import com.example.model.MarketplacePlatform
import com.example.model.PriceSnapshot
import com.example.model.TradingCard
import com.example.model.UserProfile
import com.example.model.buildStandardDescription
import com.example.network.EbayBusinessPoliciesLookup
import com.example.network.MarketPriceService
import com.example.network.MarketplaceCrossListService
import com.example.vision.CardImageProcessor
import com.example.vision.ParsedSlabCert
import com.example.vision.ProcessedCardImage
import com.example.vision.SlabCertParser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "CardSyncViewModel"
private const val STOP_TIMEOUT_MILLIS = 5000L

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class InventorySortOrder(val label: String) {
    UPDATED_DESC("Recently Updated"),
    PRICE_DESC("Highest Value"),
    PRICE_ASC("Lowest Value"),
    GROWTH_DESC("Top Gainers %"),
    NAME_ASC("Name A–Z"),
}

data class InventoryFilterState(
    val searchQuery: String = "",
    val categoryFilter: CardCategory? = null,
    val selectedTag: String? = null,
    val selectedPlatform: MarketplacePlatform? = null,
    val conditionFilter: CardCondition? = null,
    val sortOrder: InventorySortOrder = InventorySortOrder.UPDATED_DESC,
)

data class ScanDraftState(
    val isProcessingImage: Boolean = false,
    val isAnalyzingAi: Boolean = false,
    val isFetchingMarketPrice: Boolean = false,
    val isSaving: Boolean = false,
    val processedImage: ProcessedCardImage? = null,
    val cropPaddingFraction: Float = 0.08f,
    val sourceUri: Uri? = null,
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
    val listingUrl: String = "",
    val detectedSlab: ParsedSlabCert? = null,
    val quantity: String = "1",
    val costBasisDollars: String = "",
    val ebayCompsInput: String = "",
    val tcgPlayerCompsInput: String = "",
    val computedValuation: MarketValuationResult? = null,
    val askingPriceDollars: String = "",
    val selectedPlatforms: Set<String> = setOf(
        MarketplacePlatform.SHOPIFY.code,
        MarketplacePlatform.EBAY.code,
        MarketplacePlatform.TCGPLAYER.code,
        MarketplacePlatform.MERCARI.code,
        MarketplacePlatform.FACEBOOK_MARKETPLACE.code,
    ),
    val aiStatusMessage: String? = null,
    val marketStatusMessage: String? = null,
    val errorMessage: String? = null,
    val savedCardId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class CardSyncViewModel(
    private val repository: CardRepository,
    private val imageProcessor: CardImageProcessor,
    private val aiAnalyzer: CardAiAnalyzer,
    private val priceService: MarketPriceService,
    private val currentUserId: String,
    private val displayName: String,
    private val crossListService: MarketplaceCrossListService = MarketplaceCrossListService(priceService),
) : ViewModel() {

    val userProfileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = unwrapFirestoreError(error)
            emit(UiState.Error(fsErr.message ?: "Failed to load profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val cardsState: StateFlow<UiState<List<TradingCard>>> = repository.observeCards(currentUserId)
        .map<List<TradingCard>, UiState<List<TradingCard>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = unwrapFirestoreError(error)
            Log.w(TAG, "Error observing cards", fsErr)
            emit(UiState.Error(fsErr.message ?: "Failed to observe inventory"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val crossListingsState: StateFlow<UiState<List<CrossListingRecord>>> = repository.observeCrossListings(currentUserId)
        .map<List<CrossListingRecord>, UiState<List<CrossListingRecord>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = unwrapFirestoreError(error)
            emit(UiState.Error(fsErr.message ?: "Failed to observe cross-listings"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    private val _selectedCardId = MutableStateFlow<String?>(null)
    val selectedCardId: StateFlow<String?> = _selectedCardId.asStateFlow()

    val selectedCardPriceHistory: StateFlow<UiState<List<PriceSnapshot>>> = _selectedCardId
        .flatMapLatest { cardId ->
            if (cardId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                repository.observePriceHistory(currentUserId, cardId)
                    .map<List<PriceSnapshot>, UiState<List<PriceSnapshot>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = unwrapFirestoreError(error)
                        emit(UiState.Error(fsErr.message ?: "Failed to observe price history"))
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Success(emptyList()))

    private val _filterState = MutableStateFlow(InventoryFilterState())
    val filterState: StateFlow<InventoryFilterState> = _filterState.asStateFlow()

    val filteredCards: StateFlow<List<TradingCard>> = combine(cardsState, _filterState) { state, filter ->
        val list = (state as? UiState.Success)?.data ?: return@combine emptyList()
        val query = filter.searchQuery.trim().lowercase()

        val filtered = list.asSequence()
            .filter { card ->
                if (filter.categoryFilter != null && card.category != filter.categoryFilter.label) {
                    return@filter false
                }
                if (filter.conditionFilter != null && card.condition != filter.conditionFilter.label) {
                    return@filter false
                }
                if (filter.selectedTag != null && filter.selectedTag !in card.tags) {
                    return@filter false
                }
                if (filter.selectedPlatform != null && filter.selectedPlatform.code !in card.listedPlatforms) {
                    return@filter false
                }
                if (query.isNotEmpty()) {
                    val matchesText = card.title.lowercase().contains(query) ||
                        card.characterOrPlayer.lowercase().contains(query) ||
                        card.cardSet.lowercase().contains(query) ||
                        card.formattedDescription.lowercase().contains(query) ||
                        card.sku.lowercase().contains(query) ||
                        card.tags.any { it.contains(query) }
                    if (!matchesText) return@filter false
                }
                true
            }
            .toList()

        when (filter.sortOrder) {
            InventorySortOrder.UPDATED_DESC -> filtered
            InventorySortOrder.PRICE_DESC -> filtered.sortedByDescending { it.medianPriceCents }
            InventorySortOrder.PRICE_ASC -> filtered.sortedBy { it.medianPriceCents }
            InventorySortOrder.GROWTH_DESC -> filtered.sortedByDescending { it.dailyChangePercent() }
            InventorySortOrder.NAME_ASC -> filtered.sortedBy { it.title.lowercase() }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    private val _scanDraft = MutableStateFlow(ScanDraftState())
    val scanDraft: StateFlow<ScanDraftState> = _scanDraft.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isBusyGlobalSync = MutableStateFlow(false)
    val isBusyGlobalSync: StateFlow<Boolean> = _isBusyGlobalSync.asStateFlow()

    private val _crossListingCardIds = MutableStateFlow<Set<String>>(emptySet())
    val crossListingCardIds: StateFlow<Set<String>> = _crossListingCardIds.asStateFlow()

    private val _ebayPoliciesState = MutableStateFlow<UiState<EbayBusinessPoliciesLookup>?>(null)
    val ebayPoliciesState: StateFlow<UiState<EbayBusinessPoliciesLookup>?> = _ebayPoliciesState.asStateFlow()

    private var reprocessJob: Job? = null

    init {
        viewModelScope.launch {
            repository.ensureUserProfile(displayName)
        }
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun selectCard(cardId: String?) {
        _selectedCardId.value = cardId
    }

    // --- Filter & Spreadsheet Controls ---
    fun updateSearchQuery(query: String) {
        _filterState.update { it.copy(searchQuery = query) }
    }

    fun toggleCategoryFilter(category: CardCategory?) {
        _filterState.update { it.copy(categoryFilter = if (it.categoryFilter == category) null else category) }
    }

    fun toggleTagFilter(tag: String?) {
        _filterState.update { it.copy(selectedTag = if (it.selectedTag == tag) null else tag) }
    }

    fun togglePlatformFilter(platform: MarketplacePlatform?) {
        _filterState.update { it.copy(selectedPlatform = if (it.selectedPlatform == platform) null else platform) }
    }

    fun toggleConditionFilter(condition: CardCondition?) {
        _filterState.update { it.copy(conditionFilter = if (it.conditionFilter == condition) null else condition) }
    }

    fun updateSortOrder(order: InventorySortOrder) {
        _filterState.update { it.copy(sortOrder = order) }
    }

    fun clearAllFilters() {
        _filterState.value = InventoryFilterState()
    }

    // --- Automatic Card Capture, Cropping, White Framing, AI Identification & Price Lookup ---
    fun processUploadedCardPhoto(uri: Uri) {
        viewModelScope.launch {
            _scanDraft.update {
                it.copy(
                    isProcessingImage = true,
                    isAnalyzingAi = false,
                    isFetchingMarketPrice = false,
                    sourceUri = uri,
                    errorMessage = null,
                    aiStatusMessage = "Detecting card edges & framing on pure white...",
                    savedCardId = null,
                )
            }

            val padding = _scanDraft.value.cropPaddingFraction
            val imageResult = imageProcessor.processCardUri(uri, padding)
            imageResult.fold(
                onSuccess = { processed ->
                    _scanDraft.update {
                        it.copy(
                            isProcessingImage = false,
                            isAnalyzingAi = true,
                            processedImage = processed,
                            aiStatusMessage = "Identifying card, set, year & condition with Gemini AI...",
                        )
                    }
                    try {
                        runAiAndPriceLookup(processed.studioBitmap)
                    } finally {
                        if (!processed.studioBitmap.isRecycled) {
                            processed.studioBitmap.recycle()
                        }
                    }
                },
                onFailure = { err ->
                    _scanDraft.update {
                        it.copy(
                            isProcessingImage = false,
                            errorMessage = err.localizedMessage ?: "Failed to crop and frame card image.",
                            aiStatusMessage = null,
                        )
                    }
                }
            )
        }
    }

    fun reprocessPadding(newPadding: Float) {
        val uri = _scanDraft.value.sourceUri ?: return
        reprocessJob?.cancel()
        reprocessJob = viewModelScope.launch {
            _scanDraft.update { it.copy(cropPaddingFraction = newPadding, isProcessingImage = true) }
            imageProcessor.processCardUri(uri, newPadding).fold(
                onSuccess = { processed ->
                    _scanDraft.update { it.copy(isProcessingImage = false, processedImage = processed) }
                    if (!processed.studioBitmap.isRecycled) {
                        processed.studioBitmap.recycle()
                    }
                },
                onFailure = {
                    _scanDraft.update { it.copy(isProcessingImage = false) }
                }
            )
        }
    }

    private suspend fun runAiAndPriceLookup(bitmap: Bitmap) {
        val aiResult = aiAnalyzer.analyzeCardImage(bitmap)
        aiResult.fold(
            onSuccess = { analysis ->
                applyAiAnalysisToDraft(analysis)
                fetchLiveMarketPriceForDraft()
            },
            onFailure = { err ->
                _scanDraft.update {
                    it.copy(
                        isAnalyzingAi = false,
                        errorMessage = "AI recognition failed: ${err.localizedMessage ?: "Check App Check / network"}. You can still fill details manually.",
                        aiStatusMessage = null,
                    )
                }
            }
        )
    }

    private fun applyAiAnalysisToDraft(analysis: AiCardAnalysis) {
        val titleBuilder = buildString {
            append(analysis.characterOrPlayer)
            if (analysis.cardNumber.isNotBlank()) {
                append(" ")
                append(analysis.cardNumber)
            }
        }
        val skuAuto = "${analysis.sportOrGame.take(3).uppercase()}-${analysis.releaseYear}-${analysis.cardNumber.ifBlank { "01" }}"
            .replace(Regex("[^A-Z0-9\\-]"), "")

        _scanDraft.update { draft ->
            draft.copy(
                isAnalyzingAi = false,
                title = titleBuilder,
                characterOrPlayer = analysis.characterOrPlayer,
                cardSet = analysis.cardSet,
                releaseYear = analysis.releaseYear.toString(),
                cardNumber = analysis.cardNumber,
                condition = analysis.condition,
                category = analysis.category,
                sportOrGame = analysis.sportOrGame,
                formattedDescription = analysis.formattedDescription,
                tagsInput = draft.detectedSlab?.let { slab ->
                    SlabCertParser.mergeTags(analysis.tags.joinToString(", "), slab.suggestedTags)
                } ?: analysis.tags.joinToString(", "),
                sku = draft.sku.ifBlank { skuAuto },
                aiStatusMessage = "AI identified: ${analysis.formattedDescription}",
            )
        }
    }

    fun fetchLiveMarketPriceForDraft() {
        val draft = _scanDraft.value
        val query = "${draft.characterOrPlayer} ${draft.releaseYear} ${draft.cardSet} ${draft.cardNumber}".trim()
        if (query.isBlank()) return

        viewModelScope.launch {
            _scanDraft.update {
                it.copy(
                    isFetchingMarketPrice = true,
                    marketStatusMessage = "Polling eBay & TCGPlayer sold listings...",
                )
            }
            priceService.fetchLiveValuation(query, draft.category, draft.sportOrGame).fold(
                onSuccess = { valuation ->
                    val dollars = String.format(java.util.Locale.US, "%.2f", valuation.medianPriceCents / 100.0)
                    _scanDraft.update {
                        it.copy(
                            isFetchingMarketPrice = false,
                            computedValuation = valuation,
                            askingPriceDollars = if (it.askingPriceDollars.isBlank()) dollars else it.askingPriceDollars,
                            ebayCompsInput = valuation.ebaySalesCents.joinToString(", ") { c ->
                                String.format(java.util.Locale.US, "%.2f", c / 100.0)
                            },
                            tcgPlayerCompsInput = valuation.tcgPlayerSalesCents.joinToString(", ") { c ->
                                String.format(java.util.Locale.US, "%.2f", c / 100.0)
                            },
                            marketStatusMessage = valuation.statusMessage,
                        )
                    }
                },
                onFailure = { err ->
                    _scanDraft.update {
                        it.copy(
                            isFetchingMarketPrice = false,
                            marketStatusMessage = err.localizedMessage
                                ?: "Live API keys not configured. Enter recent sold prices below to compute the exact median.",
                        )
                    }
                }
            )
        }
    }

    fun recalculateDraftMedianFromManualComps() {
        val draft = _scanDraft.value
        val ebayCents = parseDollarListToCents(draft.ebayCompsInput)
        val tcgCents = parseDollarListToCents(draft.tcgPlayerCompsInput)
        val combinedCount = ebayCents.size + tcgCents.size
        if (combinedCount == 0) {
            _scanDraft.update { it.copy(marketStatusMessage = "Enter at least 1 sold price (e.g. 42.50, 45.00, 39.99).") }
            return
        }
        val valuation = priceService.computeMedianValuation(
            ebaySalesCents = ebayCents,
            tcgPlayerSalesCents = tcgCents,
            category = draft.category,
            sourceLabel = "MANUAL_COMPS",
        )
        val dollars = String.format(java.util.Locale.US, "%.2f", valuation.medianPriceCents / 100.0)
        _scanDraft.update {
            it.copy(
                computedValuation = valuation,
                askingPriceDollars = dollars,
                marketStatusMessage = valuation.statusMessage,
            )
        }
    }

    fun updateDraftField(transform: (ScanDraftState) -> ScanDraftState) {
        _scanDraft.update { updated ->
            val next = transform(updated)
            next
        }
    }

    fun regenerateStandardDescription() {
        _scanDraft.update { d ->
            val yearInt = d.releaseYear.toIntOrNull() ?: 2024
            d.copy(
                formattedDescription = buildStandardDescription(
                    characterOrPlayer = d.characterOrPlayer,
                    cardSet = d.cardSet,
                    releaseYear = yearInt,
                    condition = d.condition.label,
                )
            )
        }
    }

    fun toggleDraftPlatform(platformCode: String) {
        _scanDraft.update { d ->
            val next = d.selectedPlatforms.toMutableSet()
            if (platformCode in next) next.remove(platformCode) else next.add(platformCode)
            d.copy(selectedPlatforms = next)
        }
    }

    fun applySlabCert(cert: ParsedSlabCert) {
        _scanDraft.update { draft ->
            draft.copy(
                detectedSlab = cert,
                sku = cert.suggestedSku,
                listingUrl = cert.verifyUrl,
                tagsInput = SlabCertParser.mergeTags(draft.tagsInput, cert.suggestedTags),
                errorMessage = null,
                aiStatusMessage = "Slab linked: ${cert.displayLabel}. Snap or upload the slab front for AI label reading.",
            )
        }
    }

    fun clearSlabCert() {
        _scanDraft.update { draft ->
            val oldSlab = draft.detectedSlab
            val clearUrl = oldSlab != null && draft.listingUrl == oldSlab.verifyUrl
            val clearSku = oldSlab != null && draft.sku == oldSlab.suggestedSku
            draft.copy(
                detectedSlab = null,
                listingUrl = if (clearUrl) "" else draft.listingUrl,
                sku = if (clearSku) "" else draft.sku,
            )
        }
    }

    fun resetScanDraft() {
        _scanDraft.value = ScanDraftState()
    }

    fun saveDraftToInventoryAndAutoCrossList() {
        val draft = _scanDraft.value
        val charName = draft.characterOrPlayer.trim()
        val setName = draft.cardSet.trim()
        val yearVal = draft.releaseYear.toLongOrNull()?.coerceIn(1850L, 2100L) ?: 2024L
        if (charName.isBlank() || setName.isBlank()) {
            _scanDraft.update { it.copy(errorMessage = "Please enter at least the player/character name and card set.") }
            return
        }

        val desc = draft.formattedDescription.trim().ifBlank {
            buildStandardDescription(charName, setName, yearVal.toInt(), draft.condition.label)
        }
        val title = draft.title.trim().ifBlank { "$charName ${draft.cardNumber}".trim() }
        val tags = draft.tagsInput.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(15)

        val valuation = draft.computedValuation
        val askingCents = parseDollarToCents(draft.askingPriceDollars)
            .takeIf { it > 0L }
            ?: valuation?.medianPriceCents
            ?: 0L
        val medianCents = valuation?.medianPriceCents ?: askingCents
        val costCents = parseDollarToCents(draft.costBasisDollars)

        val selectedList = draft.selectedPlatforms.toList()
        val card = TradingCard(
            userId = currentUserId,
            title = title,
            characterOrPlayer = charName,
            cardSet = setName,
            releaseYear = yearVal,
            cardNumber = draft.cardNumber.trim(),
            condition = draft.condition.label,
            category = draft.category.label,
            sportOrGame = draft.sportOrGame.trim().ifBlank { if (draft.category == CardCategory.SPORTS) "Sports" else "Pokemon" },
            formattedDescription = desc,
            tags = tags,
            sku = draft.sku.trim(),
            quantity = draft.quantity.toLongOrNull()?.coerceIn(1L, 99999L) ?: 1L,
            costBasisCents = costCents,
            medianPriceCents = medianCents,
            ebayMedianCents = valuation?.ebayMedianCents ?: 0L,
            tcgPlayerMedianCents = valuation?.tcgPlayerMedianCents ?: 0L,
            previousMedianCents = medianCents,
            listedPriceCents = askingCents,
            imageLocalPath = draft.processedImage?.localPath.orEmpty(),
            thumbnailBase64 = draft.processedImage?.thumbnailBase64.orEmpty(),
            listedPlatforms = emptyList(),
            listingStatus = ListingStatus.DRAFT.name,
            listingUrl = draft.listingUrl.trim(),
        )

        viewModelScope.launch {
            _scanDraft.update { it.copy(isSaving = true, errorMessage = null) }
            repository.addCard(card, valuation).fold(
                onSuccess = { newCardId ->
                    var workingCard = card.copy(id = newCardId)
                    var syncedCount = 0
                    val directPlatforms = selectedList.mapNotNull { MarketplacePlatform.fromCode(it) }
                        .filter { it.supportsDirectApi }
                    val sharePlatforms = selectedList.mapNotNull { MarketplacePlatform.fromCode(it) }
                        .filter { !it.supportsDirectApi }

                    if (directPlatforms.isNotEmpty()) {
                        val outcomes = crossListService.crossListToAllDirectPlatforms(workingCard, directPlatforms)
                        for (outcome in outcomes) {
                            repository.recordCrossListing(
                                card = workingCard,
                                platformCode = outcome.platform.code,
                                status = outcome.status,
                                externalListingId = outcome.externalListingId,
                                externalUrl = outcome.externalUrl,
                            )
                            if (outcome.success) {
                                syncedCount++
                                workingCard = workingCard.copy(
                                    listedPlatforms = (workingCard.listedPlatforms + outcome.platform.code).distinct(),
                                    listingStatus = ListingStatus.ACTIVE.name,
                                )
                            }
                        }
                    }

                    for (platform in sharePlatforms) {
                        repository.recordCrossListing(
                            card = workingCard,
                            platformCode = platform.code,
                            status = "EXPORTED",
                            externalUrl = platform.webUrl,
                        )
                        workingCard = workingCard.copy(
                            listedPlatforms = (workingCard.listedPlatforms + platform.code).distinct(),
                            listingStatus = ListingStatus.ACTIVE.name,
                        )
                    }

                    _scanDraft.update {
                        it.copy(
                            isSaving = false,
                            savedCardId = newCardId,
                            aiStatusMessage = "Saved to spreadsheet • $syncedCount/${directPlatforms.size} direct APIs synced.",
                        )
                    }
                    _bannerMessage.value = if (syncedCount > 0) {
                        "Saved \"$title\" & cross-listed live on $syncedCount API marketplace(s)"
                    } else {
                        "Saved \"$title\" to spreadsheet inventory"
                    }
                },
                onFailure = { err ->
                    _scanDraft.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = err.localizedMessage ?: "Failed to save card to Firestore.",
                        )
                    }
                }
            )
        }
    }

    // --- Card Detail Market Comp Updates & Cross-Listing Actions ---
    fun refreshLivePriceForCard(card: TradingCard) {
        viewModelScope.launch {
            val category = CardCategory.fromLabel(card.category)
            val query = "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} ${card.cardNumber}".trim()
            priceService.fetchLiveValuation(query, category, card.sportOrGame).fold(
                onSuccess = { valuation ->
                    repository.updateCardPriceAndListings(card = card, newValuation = valuation)
                    _bannerMessage.value = "Updated ${card.title}: ${valuation.statusMessage}"
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Unable to fetch live market comps."
                }
            )
        }
    }

    fun submitManualCompsForCard(
        card: TradingCard,
        ebayCompsRaw: String,
        tcgCompsRaw: String,
    ) {
        val category = CardCategory.fromLabel(card.category)
        val ebayCents = parseDollarListToCents(ebayCompsRaw)
        val tcgCents = parseDollarListToCents(tcgCompsRaw)
        if (ebayCents.isEmpty() && tcgCents.isEmpty()) {
            _bannerMessage.value = "Enter at least one recent sold comp price."
            return
        }
        val valuation = priceService.computeMedianValuation(
            ebaySalesCents = ebayCents,
            tcgPlayerSalesCents = tcgCents,
            category = category,
            sourceLabel = "MANUAL_COMPS",
        )
        viewModelScope.launch {
            repository.updateCardPriceAndListings(card = card, newValuation = valuation).fold(
                onSuccess = {
                    _bannerMessage.value = "Recorded median snapshot (${valuation.statusMessage})"
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Failed to save price snapshot."
                }
            )
        }
    }

    fun markCrossListed(card: TradingCard, platform: MarketplacePlatform) {
        viewModelScope.launch {
            _crossListingCardIds.update { it + card.id }
            try {
                if (platform.supportsDirectApi) {
                    val outcome = crossListService.crossListSingle(card, platform)
                    repository.recordCrossListing(
                        card = card,
                        platformCode = platform.code,
                        status = outcome.status,
                        externalListingId = outcome.externalListingId,
                        externalUrl = outcome.externalUrl,
                    )
                    _bannerMessage.value = outcome.message.ifBlank {
                        if (outcome.success) "Cross-listed ${card.title} to ${platform.displayName}"
                        else "Cross-list failed for ${platform.displayName}"
                    }
                } else {
                    repository.recordCrossListing(
                        card = card,
                        platformCode = platform.code,
                        status = "LISTED",
                        externalUrl = platform.webUrl,
                    )
                    _bannerMessage.value = "Cross-listed ${card.title} to ${platform.displayName}"
                }
            } finally {
                _crossListingCardIds.update { it - card.id }
            }
        }
    }

    fun oneClickCrossListCard(card: TradingCard) {
        viewModelScope.launch {
            _crossListingCardIds.update { it + card.id }
            try {
                val targetPlatforms = listOf(
                    MarketplacePlatform.TCGPLAYER,
                    MarketplacePlatform.EBAY,
                    MarketplacePlatform.MERCARI,
                    MarketplacePlatform.FACEBOOK_MARKETPLACE,
                    MarketplacePlatform.SHOPIFY,
                ).filter { platform ->
                    val isSports = card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)
                    if (isSports) platform.supportsSports else platform.supportsTcg
                }

                val outcomes = crossListService.crossListToAllDirectPlatforms(card, targetPlatforms)
                var workingCard = card
                var successCount = 0
                var firstFailureMsg: String? = null

                for (outcome in outcomes) {
                    repository.recordCrossListing(
                        card = workingCard,
                        platformCode = outcome.platform.code,
                        status = outcome.status,
                        externalListingId = outcome.externalListingId,
                        externalUrl = outcome.externalUrl,
                    )
                    if (outcome.success) {
                        successCount++
                        workingCard = workingCard.copy(
                            listedPlatforms = (workingCard.listedPlatforms + outcome.platform.code).distinct(),
                            listingStatus = ListingStatus.ACTIVE.name,
                        )
                    } else if (firstFailureMsg == null) {
                        firstFailureMsg = "${outcome.platform.displayName}: ${outcome.message}"
                    }
                }

                _bannerMessage.value = when {
                    successCount == outcomes.size ->
                        "1-Click cross-listed \"${card.title}\" live across all $successCount API marketplaces!"
                    successCount > 0 ->
                        "Cross-listed \"$successCount/${outcomes.size}\" APIs for ${card.title}. ${firstFailureMsg.orEmpty()}"
                    else ->
                        firstFailureMsg ?: "Configure marketplace API tokens in AI Studio Secrets to cross-list."
                }
            } finally {
                _crossListingCardIds.update { it - card.id }
            }
        }
    }

    fun oneClickCrossListBatch(cards: List<TradingCard>) {
        val eligible = cards.filter { it.listingStatus != ListingStatus.SOLD.name }
        if (eligible.isEmpty()) {
            _bannerMessage.value = "No active inventory items available to cross-list."
            return
        }
        viewModelScope.launch {
            _isBusyGlobalSync.value = true
            var totalSucceeded = 0
            var totalAttempted = 0
            var firstFailure: String? = null

            for (card in eligible) {
                _crossListingCardIds.update { it + card.id }
                try {
                    val targets = crossListService.eligibleDirectApiPlatforms(card)
                    val outcomes = crossListService.crossListToAllDirectPlatforms(card, targets)
                    var workingCard = card
                    for (outcome in outcomes) {
                        totalAttempted++
                        repository.recordCrossListing(
                            card = workingCard,
                            platformCode = outcome.platform.code,
                            status = outcome.status,
                            externalListingId = outcome.externalListingId,
                            externalUrl = outcome.externalUrl,
                        )
                        if (outcome.success) {
                            totalSucceeded++
                            workingCard = workingCard.copy(
                                listedPlatforms = (workingCard.listedPlatforms + outcome.platform.code).distinct(),
                                listingStatus = ListingStatus.ACTIVE.name,
                            )
                        } else if (firstFailure == null) {
                            firstFailure = "${outcome.platform.displayName}: ${outcome.message}"
                        }
                    }
                } finally {
                    _crossListingCardIds.update { it - card.id }
                }
            }
            _isBusyGlobalSync.value = false
            _bannerMessage.value = when {
                totalSucceeded == totalAttempted ->
                    "1-Click batch complete: $totalSucceeded marketplace listings published!"
                totalSucceeded > 0 ->
                    "Batch synced $totalSucceeded/$totalAttempted listings. ${firstFailure.orEmpty()}"
                else ->
                    firstFailure ?: "Configure marketplace API keys in AI Studio Secrets for 1-click publishing."
            }
        }
    }

    fun updateCardStatus(card: TradingCard, status: ListingStatus) {
        viewModelScope.launch {
            repository.updateCardPriceAndListings(card = card, newStatus = status)
            _bannerMessage.value = "Updated status to ${status.name}"
        }
    }

    fun deleteCard(cardId: String) {
        viewModelScope.launch {
            repository.deleteCard(cardId).fold(
                onSuccess = {
                    if (_selectedCardId.value == cardId) _selectedCardId.value = null
                    _bannerMessage.value = "Removed card from inventory"
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Failed to delete card"
                }
            )
        }
    }

    // --- Global Daily Sync & Shopify Store Import ---
    fun runGlobalMarketPriceSync() {
        val currentCards = (cardsState.value as? UiState.Success)?.data ?: emptyList()
        if (currentCards.isEmpty()) {
            _bannerMessage.value = "Add cards to your inventory first before running price sync."
            return
        }
        viewModelScope.launch {
            _isBusyGlobalSync.value = true
            var updated = 0
            var lastError: String? = null
            for (card in currentCards.filter { it.listingStatus != ListingStatus.SOLD.name }) {
                val category = CardCategory.fromLabel(card.category)
                val query = "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} ${card.cardNumber}".trim()
                val res = priceService.fetchLiveValuation(query, category, card.sportOrGame)
                res.fold(
                    onSuccess = { valuation ->
                        repository.updateCardPriceAndListings(card = card, newValuation = valuation)
                        updated++
                    },
                    onFailure = { err ->
                        lastError = err.localizedMessage
                    }
                )
            }
            _isBusyGlobalSync.value = false
            _bannerMessage.value = if (updated > 0) {
                "Daily median sync updated $updated card(s)."
            } else {
                lastError ?: "Configure EBAY_OAUTH_TOKEN / TCGPLAYER_BEARER_TOKEN in AI Studio Secrets for automated scraping."
            }
        }
    }

    fun importFromShopifyStore() {
        viewModelScope.launch {
            _isBusyGlobalSync.value = true
            priceService.importShopifyProducts(currentUserId).fold(
                onSuccess = { imported ->
                    val existingIds = ((cardsState.value as? UiState.Success)?.data ?: emptyList())
                        .mapNotNull { it.shopifyProductId.takeIf(String::isNotBlank) }
                        .toSet()
                    var addedCount = 0
                    for (card in imported) {
                        if (card.shopifyProductId !in existingIds) {
                            repository.addCard(card)
                            addedCount++
                        }
                    }
                    _isBusyGlobalSync.value = false
                    _bannerMessage.value = "Imported $addedCount new card(s) from Shopify (${imported.size} fetched)."
                },
                onFailure = { err ->
                    _isBusyGlobalSync.value = false
                    _bannerMessage.value = err.localizedMessage ?: "Shopify import failed."
                }
            )
        }
    }

    fun setDailySyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateDailySyncPreference(enabled).onFailure { err ->
                _bannerMessage.value = err.localizedMessage ?: "Failed to update daily sync preference."
            }
        }
    }

    fun fetchEbayBusinessPolicies() {
        viewModelScope.launch {
            _ebayPoliciesState.value = UiState.Loading
            crossListService.fetchEbayBusinessPolicies().fold(
                onSuccess = { lookup ->
                    _ebayPoliciesState.value = UiState.Success(lookup)
                },
                onFailure = { err ->
                    _ebayPoliciesState.value = UiState.Error(
                        err.localizedMessage ?: "Unable to fetch eBay business policies."
                    )
                },
            )
        }
    }

    fun clearEbayBusinessPolicies() {
        _ebayPoliciesState.value = null
    }

    private fun unwrapFirestoreError(error: Throwable): Throwable {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        return firestoreError ?: error
    }

    private fun parseDollarListToCents(raw: String): List<Long> =
        raw.split(",", "\n", ";", " ")
            .mapNotNull { token ->
                val cleaned = token.trim().removePrefix("$")
                if (cleaned.isBlank()) null else cleaned.toDoubleOrNull()?.let { Math.round(it * 100.0) }
            }
            .filter { it > 0L }

    private fun parseDollarToCents(raw: String): Long =
        raw.trim().removePrefix("$").toDoubleOrNull()?.let { Math.round(it * 100.0) }?.coerceAtLeast(0L) ?: 0L
}
