package com.example.ui

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.CardAiAnalyzer
import com.example.data.CardRepository
import com.example.data.CardsWindow
import com.example.data.CrossListingWriteEntry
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
import com.example.network.EbayInventoryLocationEntry
import com.example.network.MarketPriceService
import com.example.network.MarketplaceCrossListService
import com.example.util.SafeFileReader
import com.example.vision.CardImageProcessor
import com.example.vision.ParsedSlabCert
import com.example.vision.ProcessedCardImage
import com.example.vision.SlabCertParser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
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
import kotlinx.coroutines.flow.onEach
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
    val estimatedLowCents: Long = 0L,
    val estimatedHighCents: Long = 0L,
    val priceConfidence: String = "",
    val isSavingPhoto: Boolean = false,
    val variant: String = "",
    val rarity: String = "",
    val language: String = "English",
    val gradingCompany: String = "Raw",
    val gradeScore: String = "",
    val team: String = "",
    val isRookieOrAuto: Boolean = false,
    val isProcessingBackImage: Boolean = false,
    val backSourceUri: Uri? = null,
    val backProcessedImage: ProcessedCardImage? = null,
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

    private val extraPagedCards = MutableStateFlow<List<TradingCard>>(emptyList())
    private var nextCursor: DocumentSnapshot? = null

    private val _hasMoreCards = MutableStateFlow(false)
    val hasMoreCards: StateFlow<Boolean> = _hasMoreCards.asStateFlow()

    private val _isLoadingMoreCards = MutableStateFlow(false)
    val isLoadingMoreCards: StateFlow<Boolean> = _isLoadingMoreCards.asStateFlow()

    private val _totalCardCount = MutableStateFlow<Long?>(null)
    val totalCardCount: StateFlow<Long?> = _totalCardCount.asStateFlow()

    private val cardsWindowState: StateFlow<UiState<CardsWindow>> = repository.observeCardsWindow(currentUserId)
        .onEach { window ->
            if (extraPagedCards.value.isEmpty()) {
                nextCursor = window.lastSnapshot
                _hasMoreCards.value = window.hasMore && window.lastSnapshot != null
            }
        }
        .map<CardsWindow, UiState<CardsWindow>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = unwrapFirestoreError(error)
            Log.w(TAG, "Error observing cards window", fsErr)
            emit(UiState.Error(fsErr.message ?: "Failed to observe inventory"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val cardsState: StateFlow<UiState<List<TradingCard>>> = combine(cardsWindowState, extraPagedCards) { windowState, extra ->
        when (windowState) {
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> UiState.Error(windowState.message)
            is UiState.Success -> UiState.Success((windowState.data.cards + extra).distinctBy { it.id })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    val crossListingsState: StateFlow<UiState<List<CrossListingRecord>>> = repository.observeCrossListings(currentUserId)
        .map<List<CrossListingRecord>, UiState<List<CrossListingRecord>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = unwrapFirestoreError(error)
            emit(UiState.Error(fsErr.message ?: "Failed to observe cross-listings"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Loading)

    private val _selectedCardId = MutableStateFlow<String?>(null)
    val selectedCardId: StateFlow<String?> = _selectedCardId.asStateFlow()

    val selectedCardCrossListings: StateFlow<UiState<List<CrossListingRecord>>> = _selectedCardId
        .flatMapLatest { cardId ->
            if (cardId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                repository.observeCrossListingsForCard(currentUserId, cardId)
                    .map<List<CrossListingRecord>, UiState<List<CrossListingRecord>>> { UiState.Success(it) }
                    .catch { error ->
                        val fsErr = unwrapFirestoreError(error)
                        emit(UiState.Error(fsErr.message ?: "Failed to observe card cross-listings"))
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), UiState.Success(emptyList()))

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

    private val _isCreatingEbayLocation = MutableStateFlow(false)
    val isCreatingEbayLocation: StateFlow<Boolean> = _isCreatingEbayLocation.asStateFlow()

    private val _ebayLocationFeedback = MutableStateFlow<String?>(null)
    val ebayLocationFeedback: StateFlow<String?> = _ebayLocationFeedback.asStateFlow()

    private var reprocessJob: Job? = null

    init {
        viewModelScope.launch {
            repository.ensureUserProfile(displayName)
        }
        refreshTotalCardCount()
    }

    fun refreshTotalCardCount() {
        viewModelScope.launch {
            repository.fetchCardCount(currentUserId).onSuccess { count ->
                _totalCardCount.value = count
            }
        }
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun selectCard(cardId: String?) {
        _selectedCardId.value = cardId
    }

    fun loadMoreCards() {
        if (_isLoadingMoreCards.value || !_hasMoreCards.value) return
        val cursor = nextCursor
            ?: (cardsWindowState.value as? UiState.Success)?.data?.lastSnapshot
            ?: run {
                _hasMoreCards.value = false
                return
            }
        viewModelScope.launch {
            _isLoadingMoreCards.value = true
            try {
                repository.fetchMoreCards(currentUserId, cursor).fold(
                    onSuccess = { page ->
                        nextCursor = page.lastSnapshot ?: cursor
                        _hasMoreCards.value = page.hasMore && page.lastSnapshot != null
                        if (page.cards.isNotEmpty()) {
                            extraPagedCards.update { existing -> (existing + page.cards).distinctBy { it.id } }
                        }
                    },
                    onFailure = { err ->
                        _bannerMessage.value = err.localizedMessage ?: "Failed to load more cards."
                    },
                )
            } finally {
                _isLoadingMoreCards.value = false
            }
        }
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
    fun processUploadedCardPhoto(uri: Uri, context: android.content.Context? = null) {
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

            val durableUri = if (context != null && !uri.scheme.equals("file", ignoreCase = true)) {
                withContext(Dispatchers.IO) {
                    SafeFileReader.stageToCacheFileUri(context, uri, "single_intake")
                } ?: uri
            } else {
                uri
            }
            if (durableUri != uri) {
                _scanDraft.update { it.copy(sourceUri = durableUri) }
            }

            val padding = _scanDraft.value.cropPaddingFraction
            val imageResult = imageProcessor.processCardUri(durableUri, padding)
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
                        val backBmp = _scanDraft.value.backProcessedImage?.let { backImg ->
                            withContext(Dispatchers.IO) {
                                imageProcessor.loadBitmapFromPathOrBase64(backImg.localPath, backImg.thumbnailBase64, maxDim = 1600)
                            }
                        }
                        try {
                            runAiAndPriceLookup(processed.studioBitmap, backBmp)
                        } finally {
                            if (backBmp != null && !backBmp.isRecycled) backBmp.recycle()
                        }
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

    fun processBackCardPhoto(uri: Uri, context: android.content.Context? = null) {
        viewModelScope.launch {
            _scanDraft.update {
                it.copy(
                    isProcessingBackImage = true,
                    backSourceUri = uri,
                    errorMessage = null,
                    aiStatusMessage = "Framing back photo for dual-side condition check…",
                )
            }
            val durableUri = if (context != null && !uri.scheme.equals("file", ignoreCase = true)) {
                withContext(Dispatchers.IO) {
                    SafeFileReader.stageToCacheFileUri(context, uri, "single_intake")
                } ?: uri
            } else {
                uri
            }
            val padding = _scanDraft.value.cropPaddingFraction
            imageProcessor.processCardUri(durableUri, padding).fold(
                onSuccess = { backProcessed ->
                    _scanDraft.update {
                        it.copy(
                            isProcessingBackImage = false,
                            backSourceUri = durableUri,
                            backProcessedImage = backProcessed,
                            isAnalyzingAi = it.processedImage != null,
                            aiStatusMessage = if (it.processedImage != null) {
                                "Re-checking condition & details using front + back photos…"
                            } else {
                                "Back photo ready. Add front photo to identify card."
                            },
                        )
                    }
                    val frontImg = _scanDraft.value.processedImage
                    if (frontImg != null) {
                        val frontBmp = withContext(Dispatchers.IO) {
                            imageProcessor.loadBitmapFromPathOrBase64(frontImg.localPath, frontImg.thumbnailBase64, maxDim = 1600)
                        }
                        if (frontBmp != null) {
                            try {
                                runAiAndPriceLookup(frontBmp, backProcessed.studioBitmap)
                            } finally {
                                if (!frontBmp.isRecycled) frontBmp.recycle()
                                if (!backProcessed.studioBitmap.isRecycled) backProcessed.studioBitmap.recycle()
                            }
                        } else if (!backProcessed.studioBitmap.isRecycled) {
                            backProcessed.studioBitmap.recycle()
                        }
                    } else if (!backProcessed.studioBitmap.isRecycled) {
                        backProcessed.studioBitmap.recycle()
                    }
                },
                onFailure = { err ->
                    _scanDraft.update {
                        it.copy(
                            isProcessingBackImage = false,
                            errorMessage = err.localizedMessage ?: "Failed to crop and frame back photo.",
                            aiStatusMessage = null,
                        )
                    }
                },
            )
        }
    }

    fun clearBackCardPhoto() {
        _scanDraft.update {
            it.copy(
                backSourceUri = null,
                backProcessedImage = null,
                isProcessingBackImage = false,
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

    private suspend fun runAiAndPriceLookup(bitmap: Bitmap, backBitmap: Bitmap? = null) {
        val aiResult = aiAnalyzer.analyzeCardImage(bitmap, backBitmap)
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
        val titleBuilder = analysis.listingTitle.trim().ifBlank {
            buildString {
                append(analysis.characterOrPlayer)
                if (analysis.cardNumber.isNotBlank()) {
                    append(" ")
                    append(analysis.cardNumber)
                }
            }
        }
        val skuAuto = "${analysis.sportOrGame.take(3).uppercase()}-${analysis.releaseYear}-${analysis.cardNumber.ifBlank { "01" }}"
            .replace(Regex("[^A-Z0-9\\-]"), "")
        val aiEstCents = analysis.estimatedPriceCents
        val aiValuation = if (aiEstCents > 0L) {
            MarketValuationResult(
                medianPriceCents = aiEstCents,
                ebayMedianCents = 0L,
                tcgPlayerMedianCents = 0L,
                ebaySalesCents = emptyList(),
                tcgPlayerSalesCents = emptyList(),
                sourceLabel = "AI_ESTIMATE",
                statusMessage = buildString {
                    append("Instant AI estimate: ")
                    append(com.example.model.formatUsdCents(aiEstCents))
                    if (analysis.estimatedLowCents > 0L && analysis.estimatedHighCents > 0L) {
                        append(" (")
                        append(com.example.model.formatUsdCents(analysis.estimatedLowCents))
                        append("–")
                        append(com.example.model.formatUsdCents(analysis.estimatedHighCents))
                        append(")")
                    }
                    if (analysis.priceConfidence.isNotBlank()) {
                        append(" • ")
                        append(analysis.priceConfidence)
                        append(" confidence")
                    }
                },
            )
        } else null
        val estDollars = if (aiEstCents > 0L) {
            String.format(java.util.Locale.US, "%.2f", aiEstCents / 100.0)
        } else ""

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
                computedValuation = aiValuation ?: draft.computedValuation,
                askingPriceDollars = if (draft.askingPriceDollars.isBlank() && estDollars.isNotEmpty()) {
                    estDollars
                } else draft.askingPriceDollars,
                estimatedLowCents = analysis.estimatedLowCents,
                estimatedHighCents = analysis.estimatedHighCents,
                priceConfidence = analysis.priceConfidence,
                variant = analysis.variant,
                rarity = analysis.rarity,
                language = analysis.language,
                gradingCompany = draft.detectedSlab?.grader?.code ?: analysis.gradingCompany,
                gradeScore = analysis.gradeScore,
                team = analysis.team,
                isRookieOrAuto = analysis.isRookieOrAuto,
                aiStatusMessage = "AI identified: ${analysis.formattedDescription}",
                marketStatusMessage = aiValuation?.statusMessage ?: draft.marketStatusMessage,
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
                    marketStatusMessage = it.marketStatusMessage ?: "Polling eBay & TCGPlayer sold listings...",
                )
            }
            priceService.fetchLiveValuation(query, draft.category, draft.sportOrGame).fold(
                onSuccess = { valuation ->
                    val dollars = String.format(java.util.Locale.US, "%.2f", valuation.medianPriceCents / 100.0)
                    _scanDraft.update {
                        val replaceAsk = it.askingPriceDollars.isBlank() ||
                            it.computedValuation?.sourceLabel == "AI_ESTIMATE"
                        it.copy(
                            isFetchingMarketPrice = false,
                            computedValuation = valuation,
                            askingPriceDollars = if (replaceAsk) dollars else it.askingPriceDollars,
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
                        val fallbackMsg = if (it.computedValuation?.sourceLabel == "AI_ESTIMATE") {
                            it.computedValuation.statusMessage + " • Connect eBay/TCGPlayer keys for live comps."
                        } else {
                            err.localizedMessage
                                ?: "Live API keys not configured. Enter recent sold prices below to compute the exact median."
                        }
                        it.copy(
                            isFetchingMarketPrice = false,
                            marketStatusMessage = fallbackMsg,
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

    fun saveDraftPhotoToDevice(context: android.content.Context) {
        val localPath = _scanDraft.value.processedImage?.localPath.orEmpty()
        if (localPath.isBlank()) {
            _bannerMessage.value = "Snap or upload a card photo first."
            return
        }
        val titleSlug = _scanDraft.value.characterOrPlayer
            .ifBlank { "card" }
            .replace(Regex("[^a-zA-Z0-9]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "card" }
        val appContext = context.applicationContext
        viewModelScope.launch {
            _scanDraft.update { it.copy(isSavingPhoto = true) }
            val result = withContext(Dispatchers.IO) {
                SafeFileReader.saveImageToDevicePhotos(
                    context = appContext,
                    sourceFile = java.io.File(localPath),
                    displayName = "CardSync_${titleSlug}_${System.currentTimeMillis()}.png",
                    mimeType = "image/png",
                )
            }
            _scanDraft.update { it.copy(isSavingPhoto = false) }
            result.fold(
                onSuccess = {
                    _bannerMessage.value = "Saved studio photo to Photos/CardSync"
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Could not save photo to device."
                },
            )
        }
    }

    fun saveDraftToCollection() {
        val draft = _scanDraft.value
        val charName = draft.characterOrPlayer.trim()
        val setName = draft.cardSet.trim()
        val yearVal = draft.releaseYear.toLongOrNull()?.coerceIn(1850L, 2100L) ?: 2024L
        if (charName.isBlank() || setName.isBlank()) {
            _scanDraft.update { it.copy(errorMessage = "Please enter at least the player/character name and card set.") }
            return
        }
        val card = buildCardFromDraft(draft, charName, setName, yearVal)
        val valuation = draft.computedValuation
        viewModelScope.launch {
            _scanDraft.update { it.copy(isSaving = true, errorMessage = null) }
            repository.addCard(card, valuation).fold(
                onSuccess = { newCardId ->
                    refreshTotalCardCount()
                    _scanDraft.update {
                        it.copy(
                            isSaving = false,
                            savedCardId = newCardId,
                            aiStatusMessage = "Saved \"${card.title}\" to your Collection.",
                        )
                    }
                    _bannerMessage.value = "Added \"${card.title}\" to your Collection!"
                },
                onFailure = { err ->
                    _scanDraft.update {
                        it.copy(
                            isSaving = false,
                            errorMessage = err.localizedMessage ?: "Failed to save card to Collection.",
                        )
                    }
                },
            )
        }
    }

    private fun buildCardFromDraft(
        draft: ScanDraftState,
        charName: String,
        setName: String,
        yearVal: Long,
    ): TradingCard {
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

        return TradingCard(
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

        val valuation = draft.computedValuation
        val selectedList = draft.selectedPlatforms.toList()
        val card = buildCardFromDraft(draft, charName, setName, yearVal)
        val title = card.title

        viewModelScope.launch {
            _scanDraft.update { it.copy(isSaving = true, errorMessage = null) }
            repository.addCard(card, valuation).fold(
                onSuccess = { newCardId ->
                    refreshTotalCardCount()
                    val workingCard = card.copy(id = newCardId)
                    var syncedCount = 0
                    val directPlatforms = selectedList.mapNotNull { MarketplacePlatform.fromCode(it) }
                        .filter { it.supportsDirectApi }
                    val sharePlatforms = selectedList.mapNotNull { MarketplacePlatform.fromCode(it) }
                        .filter { !it.supportsDirectApi }

                    val crossListEntries = mutableListOf<CrossListingWriteEntry>()

                    if (directPlatforms.isNotEmpty()) {
                        val outcomes = crossListService.crossListToAllDirectPlatforms(workingCard, directPlatforms)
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
                                syncedCount++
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
                        repository.recordCrossListingsBatch(
                            card = workingCard,
                            entries = crossListEntries,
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
                    repository.updateCardPriceAndListings(card = card, newValuation = valuation).fold(
                        onSuccess = {
                            _bannerMessage.value = "Updated ${card.title}: ${valuation.statusMessage}"
                        },
                        onFailure = { err ->
                            _bannerMessage.value = err.localizedMessage ?: "Failed to save updated market price."
                        },
                    )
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
                    val recordRes = repository.recordCrossListing(
                        card = card,
                        platformCode = platform.code,
                        status = outcome.status,
                        externalListingId = outcome.externalListingId,
                        externalUrl = outcome.externalUrl,
                    )
                    _bannerMessage.value = if (recordRes.isFailure) {
                        recordRes.exceptionOrNull()?.localizedMessage ?: "Failed to save ${platform.displayName} listing record."
                    } else {
                        outcome.message.ifBlank {
                            if (outcome.success) "Cross-listed ${card.title} to ${platform.displayName}"
                            else "Cross-list failed for ${platform.displayName}"
                        }
                    }
                } else {
                    repository.recordCrossListing(
                        card = card,
                        platformCode = platform.code,
                        status = "LISTED",
                        externalUrl = platform.webUrl,
                    ).fold(
                        onSuccess = {
                            _bannerMessage.value = "Cross-listed ${card.title} to ${platform.displayName}"
                        },
                        onFailure = { err ->
                            _bannerMessage.value = err.localizedMessage ?: "Failed to record ${platform.displayName} listing."
                        },
                    )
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
                var successCount = 0
                var firstFailureMsg: String? = null
                val entries = outcomes.map { outcome ->
                    if (outcome.success) {
                        successCount++
                    } else if (firstFailureMsg == null) {
                        firstFailureMsg = "${outcome.platform.displayName}: ${outcome.message}"
                    }
                    CrossListingWriteEntry(
                        platformCode = outcome.platform.code,
                        status = outcome.status,
                        externalListingId = outcome.externalListingId,
                        externalUrl = outcome.externalUrl,
                    )
                }
                if (entries.isNotEmpty()) {
                    repository.recordCrossListingsBatch(card = card, entries = entries)
                }

                _bannerMessage.value = when {
                    successCount == outcomes.size ->
                        "1-Click cross-listed \"${card.title}\" live across all $successCount API marketplaces!"
                    successCount > 0 ->
                        "Cross-listed $successCount/${outcomes.size} APIs for ${card.title}. ${firstFailureMsg.orEmpty()}"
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
            try {
                for (card in eligible) {
                    _crossListingCardIds.update { it + card.id }
                    try {
                        val targets = crossListService.eligibleDirectApiPlatforms(card)
                        val outcomes = crossListService.crossListToAllDirectPlatforms(card, targets)
                        val entries = outcomes.map { outcome ->
                            totalAttempted++
                            if (outcome.success) {
                                totalSucceeded++
                            } else if (firstFailure == null) {
                                firstFailure = "${outcome.platform.displayName}: ${outcome.message}"
                            }
                            CrossListingWriteEntry(
                                platformCode = outcome.platform.code,
                                status = outcome.status,
                                externalListingId = outcome.externalListingId,
                                externalUrl = outcome.externalUrl,
                            )
                        }
                        if (entries.isNotEmpty()) {
                            repository.recordCrossListingsBatch(card = card, entries = entries)
                        }
                    } finally {
                        _crossListingCardIds.update { it - card.id }
                    }
                }
                _bannerMessage.value = when {
                    totalSucceeded == totalAttempted ->
                        "1-Click batch complete: $totalSucceeded marketplace listings published!"
                    totalSucceeded > 0 ->
                        "Batch synced $totalSucceeded/$totalAttempted listings. ${firstFailure.orEmpty()}"
                    else ->
                        firstFailure ?: "Configure marketplace API keys in AI Studio Secrets for 1-click publishing."
                }
            } finally {
                _isBusyGlobalSync.value = false
            }
        }
    }

    fun updateCardStatus(card: TradingCard, status: ListingStatus) {
        viewModelScope.launch {
            repository.updateCardPriceAndListings(card = card, newStatus = status).fold(
                onSuccess = {
                    _bannerMessage.value = "Updated status to ${status.name}"
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Failed to update status."
                },
            )
        }
    }

    fun deleteCard(cardId: String) {
        viewModelScope.launch {
            repository.deleteCard(cardId).fold(
                onSuccess = {
                    extraPagedCards.update { existing -> existing.filterNot { it.id == cardId } }
                    if (_selectedCardId.value == cardId) _selectedCardId.value = null
                    refreshTotalCardCount()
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
            try {
                for (card in currentCards.filter { it.listingStatus != ListingStatus.SOLD.name }) {
                    val category = CardCategory.fromLabel(card.category)
                    val query = "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} ${card.cardNumber}".trim()
                    val res = priceService.fetchLiveValuation(query, category, card.sportOrGame)
                    res.fold(
                        onSuccess = { valuation ->
                            repository.updateCardPriceAndListings(card = card, newValuation = valuation).fold(
                                onSuccess = { updated++ },
                                onFailure = { err -> lastError = err.localizedMessage ?: "Failed to save updated price." },
                            )
                        },
                        onFailure = { err ->
                            lastError = err.localizedMessage
                        }
                    )
                }
                _bannerMessage.value = if (updated > 0) {
                    "Daily median sync updated $updated card(s)."
                } else {
                    lastError ?: "Configure EBAY_OAUTH_TOKEN / TCGPLAYER_BEARER_TOKEN in AI Studio Secrets for automated scraping."
                }
            } finally {
                _isBusyGlobalSync.value = false
            }
        }
    }

    fun importFromShopifyStore() {
        viewModelScope.launch {
            _isBusyGlobalSync.value = true
            try {
                priceService.importShopifyProducts(currentUserId).fold(
                    onSuccess = { imported ->
                        val existingIds = ((cardsState.value as? UiState.Success)?.data ?: emptyList())
                            .mapNotNull { it.shopifyProductId.takeIf(String::isNotBlank) }
                            .toSet()
                        val toAdd = imported
                            .filter { it.shopifyProductId.isBlank() || it.shopifyProductId !in existingIds }
                            .distinctBy { it.shopifyProductId.ifBlank { it.title } }
                        repository.addCardsBatch(toAdd).fold(
                            onSuccess = { createdIds ->
                                if (createdIds.isNotEmpty()) refreshTotalCardCount()
                                _bannerMessage.value = "Imported ${createdIds.size} new card(s) from Shopify (${imported.size} fetched)."
                            },
                            onFailure = { err ->
                                _bannerMessage.value = err.localizedMessage ?: "Failed to save imported Shopify cards."
                            },
                        )
                    },
                    onFailure = { err ->
                        _bannerMessage.value = err.localizedMessage ?: "Shopify import failed."
                    }
                )
            } finally {
                _isBusyGlobalSync.value = false
            }
        }
    }

    fun setDailySyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateDailySyncPreference(enabled).onFailure { err ->
                _bannerMessage.value = err.localizedMessage ?: "Failed to update daily sync preference."
            }
        }
    }

    fun fetchEbayBusinessPolicies(
        marketplaceId: String = "EBAY_US",
        overrideOAuthToken: String? = null,
    ) {
        viewModelScope.launch {
            _ebayLocationFeedback.value = null
            _ebayPoliciesState.value = UiState.Loading
            crossListService.fetchEbayBusinessPolicies(
                marketplaceId = marketplaceId,
                overrideOAuthToken = overrideOAuthToken,
            ).fold(
                onSuccess = { lookup ->
                    _ebayPoliciesState.value = UiState.Success(lookup)
                },
                onFailure = { err ->
                    _ebayPoliciesState.value = UiState.Error(
                        err.localizedMessage ?: "Unable to fetch eBay business policies and locations."
                    )
                },
            )
        }
    }

    fun createEbayInventoryLocation(
        merchantLocationKey: String,
        locationName: String,
        city: String,
        stateOrProvince: String,
        postalCode: String,
        country: String = "US",
        overrideOAuthToken: String? = null,
    ) {
        viewModelScope.launch {
            _isCreatingEbayLocation.value = true
            _ebayLocationFeedback.value = null
            try {
                crossListService.createEbayInventoryLocation(
                    merchantLocationKey = merchantLocationKey,
                    locationName = locationName,
                    city = city,
                    stateOrProvince = stateOrProvince,
                    postalCode = postalCode,
                    country = country,
                    overrideOAuthToken = overrideOAuthToken,
                ).fold(
                    onSuccess = { created ->
                        _ebayLocationFeedback.value =
                            "Created inventory location \"${created.merchantLocationKey}\". Copy it to EBAY_MERCHANT_LOCATION_KEY in AI Studio Secrets."
                        val current = (_ebayPoliciesState.value as? UiState.Success)?.data
                        if (current != null) {
                            val updatedLocations: List<EbayInventoryLocationEntry> =
                                listOf(created) + current.inventoryLocations.filterNot {
                                    it.merchantLocationKey == created.merchantLocationKey
                                }
                            _ebayPoliciesState.value = UiState.Success(
                                current.copy(inventoryLocations = updatedLocations)
                            )
                        } else {
                            _ebayPoliciesState.value = UiState.Success(
                                EbayBusinessPoliciesLookup(
                                    inventoryLocations = listOf(created),
                                )
                            )
                        }
                    },
                    onFailure = { err ->
                        _ebayLocationFeedback.value =
                            err.localizedMessage ?: "Unable to create eBay inventory location."
                    },
                )
            } finally {
                _isCreatingEbayLocation.value = false
            }
        }
    }

    fun clearEbayBusinessPolicies() {
        _ebayPoliciesState.value = null
        _ebayLocationFeedback.value = null
    }

    private fun unwrapFirestoreError(error: Throwable): Throwable {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        return firestoreError ?: error
    }

    private fun parseDollarListToCents(raw: String): List<Long> =
        raw.split("\n", ";", " ")
            .flatMap { segment ->
                // Preserve thousands separators like "1,250.00" while still splitting comma-separated comps.
                val trimmed = segment.trim().trimEnd(',')
                if (Regex("^\\$?\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?$").matches(trimmed)) {
                    listOf(trimmed)
                } else {
                    segment.split(",")
                }
            }
            .mapNotNull { token ->
                val cleaned = token.trim().removePrefix("$").replace(",", "")
                if (cleaned.isBlank()) {
                    null
                } else {
                    cleaned.toDoubleOrNull()
                        ?.takeIf { it.isFinite() && it > 0.0 }
                        ?.let { Math.round(it * 100.0).coerceIn(1L, 1_000_000_000L) }
                }
            }

    private fun parseDollarToCents(raw: String): Long =
        raw.trim().removePrefix("$").replace(",", "")
            .toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { Math.round(it * 100.0).coerceIn(1L, 1_000_000_000L) }
            ?: 0L
}
