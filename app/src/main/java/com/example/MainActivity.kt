package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.AgentContextSnapshot
import com.example.ai.CardAiAnalyzer
import com.example.ai.MultiLlmAgentOrchestrator
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.CardRepository
import com.example.data.PhotoVaultRepository
import com.example.data.SpreadsheetRepository
import com.example.firebase.FirebaseBootstrap
import com.example.firebase.configureAppCheck
import com.example.model.BatchLaunchAction
import com.example.model.PhotoCloudProvider
import com.example.network.CloudPhotoSyncService
import com.example.network.MarketPriceService
import com.example.network.MarketplaceCrossListService
import com.example.network.UrlInventorySyncService
import com.example.spreadsheet.parseCellRef
import com.example.ui.AiAgentViewModel
import com.example.ui.CardSyncViewModel
import com.example.ui.PhotoVaultViewModel
import com.example.ui.SpreadsheetViewModel
import com.example.ui.UiState
import com.example.ui.batch.AndroidBatchImagePipeline
import com.example.ui.batch.BatchManagerViewModel
import com.example.ui.batch.BatchPhotoStager
import com.example.ui.batch.DefaultBatchPricePipeline
import com.example.ui.batch.FirebaseBatchAiPipeline
import com.example.ui.batch.FirestoreBatchInventoryGateway
import com.example.ui.dispatchAgentAction
import com.example.ui.screens.AiAgentDashPanel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.MissingFirebaseConfigScreen
import com.example.ui.screens.BatchManagerScreen
import com.example.ui.screens.CollectionScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.InventorySpreadsheetScreen
import com.example.ui.screens.PhotoVaultDialog
import com.example.ui.screens.PlatformsScreen
import com.example.ui.screens.ScanAndListScreen
import com.example.ui.theme.CardSyncTheme
import com.example.vision.CardImageProcessor
import com.example.worker.DailyPriceSyncWorker
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

private enum class MainTab(
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    DASHBOARD(R.string.nav_dashboard, Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
    COLLECTION(R.string.nav_collection, Icons.Rounded.CollectionsBookmark, Icons.Outlined.CollectionsBookmark, "nav_collection"),
    SCAN(R.string.nav_scan, Icons.Rounded.AddAPhoto, Icons.Outlined.AddAPhoto, "nav_scan"),
    SPREADSHEET(R.string.nav_inventory, Icons.Rounded.TableChart, Icons.Outlined.TableChart, "nav_spreadsheet"),
    PLATFORMS(R.string.nav_platforms, Icons.Rounded.Storefront, Icons.Outlined.Storefront, "nav_platforms"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Step 1: Initialize Firebase (safe when google-services.json is absent) and App Check
        val firebaseReady = FirebaseBootstrap.ensureInitialized(this)
        if (firebaseReady) {
            configureAppCheck(this, intent)
        }

        enableEdgeToEdge()
        setContent {
            CardSyncTheme {
                if (firebaseReady) {
                    AppRoot()
                } else {
                    MissingFirebaseConfigScreen()
                }
            }
        }
    }
}

@Composable
private fun AppRoot(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedAppShell(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                displayName = user.displayName.orEmpty(),
            )
        }
    }
}

@Composable
private fun AuthenticatedAppShell(
    currentUserId: String,
    userEmail: String,
    displayName: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: CardSyncViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                CardSyncViewModel(
                    repository = CardRepository(db),
                    imageProcessor = CardImageProcessor(app),
                    aiAnalyzer = CardAiAnalyzer(),
                    priceService = MarketPriceService(),
                    currentUserId = currentUserId,
                    displayName = displayName,
                )
            }
        }
    )

    val batchViewModel: BatchManagerViewModel = viewModel(
        key = "batch_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val repository = CardRepository(db)
                val imageProcessor = CardImageProcessor(app)
                val aiAnalyzer = CardAiAnalyzer()
                val priceService = MarketPriceService()
                val crossListService = MarketplaceCrossListService(priceService)
                BatchManagerViewModel(
                    currentUserId = currentUserId,
                    imagePipeline = AndroidBatchImagePipeline(imageProcessor),
                    aiPipeline = FirebaseBatchAiPipeline(imageProcessor, aiAnalyzer),
                    pricePipeline = DefaultBatchPricePipeline(priceService),
                    inventoryGateway = FirestoreBatchInventoryGateway(repository, crossListService),
                    onSourceDiscarded = { sourceUri ->
                        BatchPhotoStager.cleanupStagedSourceIfCached(app, sourceUri)
                    },
                )
            }
        }
    )

    val sheetViewModel: SpreadsheetViewModel = viewModel(
        key = "sheet_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                SpreadsheetViewModel(
                    cardRepository = CardRepository(db),
                    sheetRepository = SpreadsheetRepository(db),
                    imageProcessor = CardImageProcessor(app),
                    urlSyncService = UrlInventorySyncService(),
                    currentUserId = currentUserId,
                )
            }
        }
    )

    val agentViewModel: AiAgentViewModel = viewModel(
        key = "agent_$currentUserId",
        factory = viewModelFactory {
            initializer {
                AiAgentViewModel(orchestrator = MultiLlmAgentOrchestrator())
            }
        }
    )

    val photoVaultViewModel: PhotoVaultViewModel = viewModel(
        key = "photos_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                PhotoVaultViewModel(
                    repository = PhotoVaultRepository(db),
                    syncService = CloudPhotoSyncService(),
                    currentUserId = currentUserId,
                )
            }
        }
    )

    val userProfileState by viewModel.userProfileState.collectAsStateWithLifecycle()
    val cardsState by viewModel.cardsState.collectAsStateWithLifecycle()
    val filteredCards by viewModel.filteredCards.collectAsStateWithLifecycle()
    val filterState by viewModel.filterState.collectAsStateWithLifecycle()
    val selectedCardId by viewModel.selectedCardId.collectAsStateWithLifecycle()
    val selectedCardCrossListingsState by viewModel.selectedCardCrossListings.collectAsStateWithLifecycle()
    val selectedCardHistoryState by viewModel.selectedCardPriceHistory.collectAsStateWithLifecycle()
    val hasMoreCards by viewModel.hasMoreCards.collectAsStateWithLifecycle()
    val isLoadingMoreCards by viewModel.isLoadingMoreCards.collectAsStateWithLifecycle()
    val totalCardCount by viewModel.totalCardCount.collectAsStateWithLifecycle()
    val scanDraft by viewModel.scanDraft.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val isBusyGlobalSync by viewModel.isBusyGlobalSync.collectAsStateWithLifecycle()
    val crossListingCardIds by viewModel.crossListingCardIds.collectAsStateWithLifecycle()
    val ebayPoliciesState by viewModel.ebayPoliciesState.collectAsStateWithLifecycle()
    val isCreatingEbayLocation by viewModel.isCreatingEbayLocation.collectAsStateWithLifecycle()
    val ebayLocationFeedback by viewModel.ebayLocationFeedback.collectAsStateWithLifecycle()
    val batchState by batchViewModel.uiState.collectAsStateWithLifecycle()

    val sheetConfig by sheetViewModel.sheetConfig.collectAsStateWithLifecycle()
    val linkedUrls by sheetViewModel.linkedUrls.collectAsStateWithLifecycle()
    val hasMoreLinkedUrls by sheetViewModel.hasMoreLinkedUrls.collectAsStateWithLifecycle()
    val isLoadingMoreLinkedUrls by sheetViewModel.isLoadingMoreLinkedUrls.collectAsStateWithLifecycle()
    val syncingUrlIds by sheetViewModel.syncingUrlIds.collectAsStateWithLifecycle()
    val isBusySheet by sheetViewModel.isBusy.collectAsStateWithLifecycle()
    val sheetBanner by sheetViewModel.bannerMessage.collectAsStateWithLifecycle()
    val agentState by agentViewModel.uiState.collectAsStateWithLifecycle()

    val allCards = remember(cardsState) {
        (cardsState as? UiState.Success)?.data.orEmpty()
    }
    val selectedCard = remember(allCards, selectedCardId) {
        allCards.firstOrNull { it.id == selectedCardId }
    }

    val dailySyncEnabled = (userProfileState as? UiState.Success)?.data?.dailySyncEnabled ?: true
    LaunchedEffect(dailySyncEnabled) {
        DailyPriceSyncWorker.scheduleDaily(context, dailySyncEnabled)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }
    LaunchedEffect(sheetBanner) {
        val msg = sheetBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            sheetViewModel.clearBanner()
        }
    }
    LaunchedEffect(batchState.bannerMessage) {
        val msg = batchState.bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            batchViewModel.coordinator.clearBanner()
        }
    }

    var currentTab by rememberSaveable { mutableStateOf(MainTab.DASHBOARD) }
    var showBatchManager by rememberSaveable { mutableStateOf(false) }
    var batchLaunchAction by rememberSaveable { mutableStateOf(BatchLaunchAction.NONE) }
    var showAiDash by rememberSaveable { mutableStateOf(false) }
    var showPhotoVault by rememberSaveable { mutableStateOf(false) }
    var activeSheetCellRef by rememberSaveable { mutableStateOf<String?>(null) }

    val openPhotoVault: (PhotoCloudProvider) -> Unit = { provider ->
        photoVaultViewModel.selectProvider(provider)
        showPhotoVault = true
    }

    val agentContextSnapshot = remember(
        currentTab,
        allCards,
        linkedUrls.size,
        selectedCard,
        activeSheetCellRef,
        sheetConfig,
    ) {
        val totalAsk = allCards.sumOf { it.listedPriceCents * it.quantity.coerceAtLeast(1L) }
        val totalCost = allCards.sumOf { it.costBasisCents * it.quantity.coerceAtLeast(1L) }
        AgentContextSnapshot(
            currentTab = currentTab.name,
            totalCards = allCards.size,
            totalAskValueCents = totalAsk,
            totalCostCents = totalCost,
            linkedUrlCount = linkedUrls.size,
            selectedCard = selectedCard,
            activeCellRef = activeSheetCellRef,
            activeRowNumber = activeSheetCellRef?.let { parseCellRef(it)?.row },
            variables = sheetConfig.effectiveVariables(),
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp
        val dockAiDash = maxWidth >= 960.dp

        val renderAiPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            AiAgentDashPanel(
                state = agentState,
                contextSnapshot = agentContextSnapshot,
                onClose = { showAiDash = false },
                onClearChat = agentViewModel::clearChat,
                onToggleProvider = agentViewModel::toggleProvider,
                onDismissConfigHint = agentViewModel::dismissConfigHint,
                onSelectMode = agentViewModel::setPipelineMode,
                onSelectSkill = agentViewModel::selectSkill,
                onAttachPhoto = agentViewModel::attachPhotoUri,
                onClearPhoto = agentViewModel::clearAttachedPhoto,
                onSendPrompt = { prompt ->
                    agentViewModel.sendPrompt(context, prompt, agentContextSnapshot)
                },
                onStopGeneration = agentViewModel::stopGeneration,
                onExecuteAction = { message, action ->
                    val executed = dispatchAgentAction(
                        action = action,
                        context = context,
                        scope = scope,
                        currentUserId = currentUserId,
                        allCards = allCards,
                        filteredCards = filteredCards,
                        selectedCard = selectedCard,
                        sheetConfig = sheetConfig,
                        linkedUrls = linkedUrls,
                        cardSyncViewModel = viewModel,
                        sheetViewModel = sheetViewModel,
                        onNavigateTabName = { tabName ->
                            val target = MainTab.entries.firstOrNull { it.name == tabName }
                            if (target != null) {
                                showBatchManager = false
                                if (!dockAiDash) showAiDash = false
                                currentTab = target
                                true
                            } else false
                        },
                        onOpenBatchManager = {
                            showBatchManager = true
                            if (!dockAiDash) showAiDash = false
                        },
                    )
                    if (executed) agentViewModel.markActionExecuted(message.id, action.id)
                },
                onNotifyMessage = sheetViewModel::notifyMessage,
                modifier = panelModifier,
            )
        }

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail && !showBatchManager) {
                    NavigationBar {
                        MainTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.titleRes),
                                    )
                                },
                                label = { Text(stringResource(tab.titleRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavRail) {
                        NavigationRail {
                            MainTab.entries.forEach { tab ->
                                val selected = !showBatchManager && currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        showBatchManager = false
                                        currentTab = tab
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.titleRes),
                                        )
                                    },
                                    label = { Text(stringResource(tab.titleRes)) },
                                    modifier = Modifier.testTag(tab.testTag),
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            NavigationRailItem(
                                selected = showAiDash,
                                onClick = { showAiDash = !showAiDash },
                                icon = {
                                    Icon(
                                        imageVector = if (showAiDash) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome,
                                        contentDescription = stringResource(
                                            if (showAiDash) R.string.cd_ai_dash_close else R.string.cd_ai_dash_open
                                        ),
                                    )
                                },
                                label = { Text(stringResource(R.string.ai_dash_nav_label)) },
                                modifier = Modifier.testTag("ai_dash_toggle_button"),
                            )
                            Spacer(Modifier.size(8.dp))
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        if (showBatchManager) {
                            val coordinator = batchViewModel.coordinator
                            BatchManagerScreen(
                                state = batchState,
                                initialLaunchAction = batchLaunchAction,
                                onLaunchActionConsumed = { batchLaunchAction = BatchLaunchAction.NONE },
                                onClose = { showBatchManager = false },
                                onEnqueuePhotos = coordinator::enqueuePhotos,
                                onRetryItem = coordinator::retryItem,
                                onRetryAllFailed = coordinator::retryAllFailed,
                                onReframeItemPadding = coordinator::reframeItemPadding,
                                onPollLivePrices = coordinator::pollLivePricesForReadyItems,
                                onToggleItemSelected = coordinator::toggleItemSelected,
                                onSelectAllReady = coordinator::selectAllReady,
                                onRemoveItem = coordinator::removeItem,
                                onClearPublished = coordinator::clearPublishedItems,
                                onClearAll = coordinator::clearAllItems,
                                onOpenItemEditor = coordinator::openItemEditor,
                                onUpdateEditingItem = coordinator::updateEditingItem,
                                onRegenerateItemDescription = coordinator::regenerateItemDescription,
                                onApplyQuickPrice = coordinator::applyQuickPriceToSelected,
                                onMatchMedianPrice = coordinator::matchMedianPriceForSelected,
                                onTogglePlatform = coordinator::togglePlatform,
                                onSetFilter = coordinator::setFilter,
                                onToggleRapidSnap = coordinator::setRapidSnapEnabled,
                                onPublishSelected = coordinator::publishSelected,
                                onOpenSpreadsheet = {
                                    batchState.lastPublishedCardId?.let { viewModel.selectCard(it) }
                                    showBatchManager = false
                                    currentTab = MainTab.SPREADSHEET
                                },
                                onShowMessage = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                },
                                onOpenPhotoVault = { openPhotoVault(PhotoCloudProvider.GOOGLE_PHOTOS) },
                                onEnqueuePairedPhotos = coordinator::enqueuePairedPhotos,
                                onAttachBackPhoto = coordinator::attachBackPhotoToItem,
                                onClearBackPhoto = coordinator::clearBackPhotoFromItem,
                            )
                        } else {
                            when (currentTab) {
                                MainTab.DASHBOARD -> {
                                    DashboardScreen(
                                        cardsState = cardsState,
                                        isBusySync = isBusyGlobalSync,
                                        onRunPriceSync = { viewModel.runGlobalMarketPriceSync() },
                                        onNavigateToScan = { currentTab = MainTab.SCAN },
                                        onNavigateToSpreadsheet = { currentTab = MainTab.SPREADSHEET },
                                        onSelectCard = { card ->
                                            viewModel.selectCard(card.id)
                                            currentTab = MainTab.SPREADSHEET
                                        },
                                        batchState = batchState,
                                        onOpenBatchManager = { action ->
                                            batchLaunchAction = action
                                            showBatchManager = true
                                        },
                                    )
                                }
                                MainTab.COLLECTION -> {
                                    CollectionScreen(
                                        cardsState = cardsState,
                                        hasMoreCards = hasMoreCards,
                                        isLoadingMoreCards = isLoadingMoreCards,
                                        onLoadMoreCards = viewModel::loadMoreCards,
                                        onNavigateToScan = { currentTab = MainTab.SCAN },
                                        onOpenInSpreadsheet = { card ->
                                            viewModel.selectCard(card.id)
                                            currentTab = MainTab.SPREADSHEET
                                        },
                                        onDeleteCard = viewModel::deleteCard,
                                        onNotifyMessage = { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        },
                                        serverTotalCards = totalCardCount,
                                    )
                                }
                                MainTab.SPREADSHEET -> {
                                    val crossListingsState by viewModel.crossListingsState.collectAsStateWithLifecycle()
                                    InventorySpreadsheetScreen(
                                        allCardsState = cardsState,
                                        filteredCards = filteredCards,
                                        filterState = filterState,
                                        selectedCard = selectedCard,
                                        selectedCardHistoryState = selectedCardHistoryState,
                                        sheetConfig = sheetConfig,
                                        linkedUrls = linkedUrls,
                                        syncingUrlIds = syncingUrlIds,
                                        isBusySheet = isBusySheet,
                                        onSearchChange = viewModel::updateSearchQuery,
                                        onToggleCategory = viewModel::toggleCategoryFilter,
                                        onToggleTag = viewModel::toggleTagFilter,
                                        onTogglePlatform = viewModel::togglePlatformFilter,
                                        onUpdateSort = viewModel::updateSortOrder,
                                        onClearFilters = viewModel::clearAllFilters,
                                        onSelectCard = { card -> viewModel.selectCard(card?.id) },
                                        onActiveCellChanged = { ref -> activeSheetCellRef = ref },
                                        onRefreshLiveComps = viewModel::refreshLivePriceForCard,
                                        onSubmitManualComps = viewModel::submitManualCompsForCard,
                                        onCrossListPlatform = viewModel::markCrossListed,
                                        onUpdateStatus = viewModel::updateCardStatus,
                                        onDeleteCard = viewModel::deleteCard,
                                        onAddBlankRow = {
                                            sheetViewModel.addBlankRow { newId -> viewModel.selectCard(newId) }
                                        },
                                        onCommitCellEdit = sheetViewModel::commitCellEdit,
                                        onUpdateCardPhoto = sheetViewModel::updateCardPhotoFromUri,
                                        onAddCustomColumn = sheetViewModel::addCustomColumn,
                                        onSaveVariables = sheetViewModel::saveNamedVariables,
                                        onImportFileUri = { uri -> sheetViewModel.importSpreadsheetFromUri(context, uri) },
                                        onImportSheetUrl = { url -> sheetViewModel.importGoogleSheetOrCsvUrl(context, url) },
                                        onAddLinkedUrl = { label, url, qty, priceCents, notes ->
                                            sheetViewModel.addOrUpdateLinkedUrl(
                                                label = label,
                                                url = url,
                                                notes = notes,
                                                quantity = qty,
                                                priceCents = priceCents,
                                            )
                                        },
                                        onSyncLinkedUrl = { item, importCsv ->
                                            sheetViewModel.syncLinkedUrl(context, item, importCsvRows = importCsv)
                                        },
                                        onDeleteLinkedUrl = sheetViewModel::deleteLinkedUrl,
                                        onNotifyMessage = sheetViewModel::notifyMessage,
                                        crossListingsState = crossListingsState,
                                        selectedCardCrossListingsState = selectedCardCrossListingsState,
                                        crossListingCardIds = crossListingCardIds,
                                        isBusyBatchCrossList = isBusyGlobalSync,
                                        hasMoreCards = hasMoreCards,
                                        isLoadingMoreCards = isLoadingMoreCards,
                                        onLoadMoreCards = viewModel::loadMoreCards,
                                        onOneClickCrossListCard = viewModel::oneClickCrossListCard,
                                        onOneClickCrossListBatch = viewModel::oneClickCrossListBatch,
                                        onOpenPhotoVault = { openPhotoVault(PhotoCloudProvider.DEVICE_PHOTOS) },
                                        hasMoreLinkedUrls = hasMoreLinkedUrls,
                                        isLoadingMoreLinkedUrls = isLoadingMoreLinkedUrls,
                                        onLoadMoreLinkedUrls = sheetViewModel::loadMoreLinkedUrls,
                                    )
                                }
                                MainTab.SCAN -> {
                                    ScanAndListScreen(
                                        draft = scanDraft,
                                        onImageSelected = { uri -> viewModel.processUploadedCardPhoto(uri, context) },
                                        onPaddingChanged = viewModel::reprocessPadding,
                                        onUpdateDraft = viewModel::updateDraftField,
                                        onRegenerateDescription = viewModel::regenerateStandardDescription,
                                        onFetchLivePrice = viewModel::fetchLiveMarketPriceForDraft,
                                        onCalculateManualMedian = viewModel::recalculateDraftMedianFromManualComps,
                                        onTogglePlatform = viewModel::toggleDraftPlatform,
                                        onSaveToSpreadsheet = viewModel::saveDraftToInventoryAndAutoCrossList,
                                        onSaveToCollection = viewModel::saveDraftToCollection,
                                        onSavePhotoToDevice = { viewModel.saveDraftPhotoToDevice(context) },
                                        onViewCollection = { currentTab = MainTab.COLLECTION },
                                        onResetDraft = viewModel::resetScanDraft,
                                        onApplySlabCert = viewModel::applySlabCert,
                                        onClearSlabCert = viewModel::clearSlabCert,
                                        onViewInSpreadsheet = {
                                            scanDraft.savedCardId?.let { viewModel.selectCard(it) }
                                            currentTab = MainTab.SPREADSHEET
                                        },
                                        onOpenPhotoVault = { openPhotoVault(PhotoCloudProvider.GOOGLE_PHOTOS) },
                                        onBackImageSelected = { uri -> viewModel.processBackCardPhoto(uri, context) },
                                        onClearBackImage = viewModel::clearBackCardPhoto,
                                    )
                                }
                                MainTab.PLATFORMS -> {
                                    val crossListingsState by viewModel.crossListingsState.collectAsStateWithLifecycle()
                                    PlatformsScreen(
                                        cardsState = cardsState,
                                        crossListingsState = crossListingsState,
                                        userProfileState = userProfileState,
                                        userEmail = userEmail,
                                        isBusySync = isBusyGlobalSync,
                                        onImportFromShopify = viewModel::importFromShopifyStore,
                                        onToggleDailySync = { enabled ->
                                            viewModel.setDailySyncEnabled(enabled)
                                            DailyPriceSyncWorker.scheduleDaily(context, enabled)
                                        },
                                        onFilterByPlatform = { platform ->
                                            viewModel.togglePlatformFilter(platform)
                                            currentTab = MainTab.SPREADSHEET
                                        },
                                        onSignOut = {
                                            signOutUser(credentialManager, scope)
                                        },
                                        onCrossListAllInventory = viewModel::oneClickCrossListBatch,
                                        ebayPoliciesState = ebayPoliciesState,
                                        isCreatingEbayLocation = isCreatingEbayLocation,
                                        ebayLocationFeedback = ebayLocationFeedback,
                                        onFetchEbayPolicies = { marketplaceId, token ->
                                            viewModel.fetchEbayBusinessPolicies(marketplaceId, token)
                                        },
                                        onCreateEbayLocation = { key, name, city, state, postal, country, token ->
                                            viewModel.createEbayInventoryLocation(
                                                merchantLocationKey = key,
                                                locationName = name,
                                                city = city,
                                                stateOrProvince = state,
                                                postalCode = postal,
                                                country = country,
                                                overrideOAuthToken = token,
                                            )
                                        },
                                        onDismissEbayPolicies = viewModel::clearEbayBusinessPolicies,
                                        onNotifyMessage = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                                        onOpenPhotoVault = openPhotoVault,
                                    )
                                }
                            }
                        }

                        if (!useNavRail && !showAiDash && !showBatchManager) {
                            val bottomClearance = if (currentTab == MainTab.SPREADSHEET) 54.dp else 14.dp
                            Surface(
                                onClick = { showAiDash = true },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 12.dp, bottom = bottomClearance)
                                    .heightIn(min = 48.dp)
                                    .testTag("ai_dash_toggle_button"),
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                shadowElevation = 6.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = stringResource(R.string.cd_ai_dash_open),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.ai_dash_toggle_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    if (dockAiDash && showAiDash) {
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        renderAiPanel(Modifier.width(390.dp).fillMaxHeight())
                    }
                }

                if (!dockAiDash) {
                    AnimatedVisibility(
                        visible = showAiDash,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f))
                                .clickable(interactionSource = interaction, indication = null) {
                                    showAiDash = false
                                }
                        )
                    }
                    AnimatedVisibility(
                        visible = showAiDash,
                        enter = slideInHorizontally(initialOffsetX = { it }),
                        exit = slideOutHorizontally(targetOffsetX = { it }),
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        Surface(
                            shadowElevation = 12.dp,
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(0.94f)
                                .widthIn(max = 420.dp),
                        ) {
                            renderAiPanel(Modifier.fillMaxSize())
                        }
                    }
                    // Registered after underlying screen BackHandlers so Back closes the top-most drawer first.
                    if (showAiDash) {
                        BackHandler { showAiDash = false }
                    }
                }
            }

            if (showPhotoVault) {
                PhotoVaultDialog(
                    viewModel = photoVaultViewModel,
                    cards = allCards,
                    activeDraftStudioPath = if (currentTab == MainTab.SCAN) scanDraft.processedImage?.localPath else null,
                    activeDraftTitle = if (currentTab == MainTab.SCAN) scanDraft.characterOrPlayer else null,
                    selectedCard = selectedCard,
                    onDismiss = { showPhotoVault = false },
                    onSendSingleToScan = { uri ->
                        showBatchManager = false
                        currentTab = MainTab.SCAN
                        viewModel.processUploadedCardPhoto(uri, context)
                    },
                    onSendToBatch = { paths ->
                        batchViewModel.coordinator.enqueuePhotos(paths)
                        showBatchManager = true
                    },
                )
            }
        }
    }
}
