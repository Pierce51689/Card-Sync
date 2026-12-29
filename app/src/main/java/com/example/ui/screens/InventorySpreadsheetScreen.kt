package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.export.MIME_XLSX
import com.example.model.CardCategory
import com.example.model.CrossListingRecord
import com.example.model.LinkedInventoryUrl
import com.example.model.ListingStatus
import com.example.model.MarketplacePlatform
import com.example.model.PriceSnapshot
import com.example.model.SheetColumnFormat
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.spreadsheet.BuiltInSheetColumn
import com.example.spreadsheet.CellCoord
import com.example.spreadsheet.EvaluatedCell
import com.example.spreadsheet.EvaluatedRow
import com.example.spreadsheet.ResolvedColumn
import com.example.spreadsheet.SheetValue
import com.example.spreadsheet.WorkbookEvaluator
import com.example.spreadsheet.extractHyperlinkInfo
import com.example.spreadsheet.extractImageFormulaUrl
import com.example.ui.InventoryFilterState
import com.example.ui.InventorySortOrder
import com.example.ui.UiState
import com.example.ui.batch.BatchPhotoStager
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.theme.CoralLoss
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun InventorySpreadsheetScreen(
    allCardsState: UiState<List<TradingCard>>,
    filteredCards: List<TradingCard>,
    filterState: InventoryFilterState,
    selectedCard: TradingCard?,
    selectedCardHistoryState: UiState<List<PriceSnapshot>>,
    sheetConfig: SheetWorkspaceConfig = SheetWorkspaceConfig(),
    linkedUrls: List<LinkedInventoryUrl> = emptyList(),
    syncingUrlIds: Set<String> = emptySet(),
    isBusySheet: Boolean = false,
    onSearchChange: (String) -> Unit,
    onToggleCategory: (CardCategory?) -> Unit,
    onToggleTag: (String?) -> Unit,
    onTogglePlatform: (MarketplacePlatform?) -> Unit,
    onUpdateSort: (InventorySortOrder) -> Unit,
    onClearFilters: () -> Unit,
    onSelectCard: (TradingCard?) -> Unit,
    onActiveCellChanged: (String?) -> Unit = {},
    onRefreshLiveComps: (TradingCard) -> Unit,
    onSubmitManualComps: (TradingCard, String, String) -> Unit,
    onCrossListPlatform: (TradingCard, MarketplacePlatform) -> Unit,
    onUpdateStatus: (TradingCard, ListingStatus) -> Unit,
    onDeleteCard: (String) -> Unit,
    onAddBlankRow: () -> Unit = {},
    onCommitCellEdit: (TradingCard, ResolvedColumn, Int, String) -> Unit = { _, _, _, _ -> },
    onUpdateCardPhoto: (TradingCard, Uri) -> Unit = { _, _ -> },
    onAddCustomColumn: (String, SheetColumnFormat) -> Unit = { _, _ -> },
    onSaveVariables: (Map<String, String>) -> Unit = {},
    onImportFileUri: (Uri) -> Unit = {},
    onImportSheetUrl: (String) -> Unit = {},
    onAddLinkedUrl: (String, String, Long, Long, String) -> Unit = { _, _, _, _, _ -> },
    onSyncLinkedUrl: (LinkedInventoryUrl, Boolean) -> Unit = { _, _ -> },
    onDeleteLinkedUrl: (String) -> Unit = {},
    onNotifyMessage: (String) -> Unit = {},
    crossListingsState: UiState<List<CrossListingRecord>> = UiState.Success(emptyList()),
    selectedCardCrossListingsState: UiState<List<CrossListingRecord>>? = null,
    crossListingCardIds: Set<String> = emptySet(),
    isBusyBatchCrossList: Boolean = false,
    hasMoreCards: Boolean = false,
    isLoadingMoreCards: Boolean = false,
    onLoadMoreCards: () -> Unit = {},
    onOneClickCrossListCard: (TradingCard) -> Unit = {},
    onOneClickCrossListBatch: (List<TradingCard>) -> Unit = {},
    onOpenPhotoVault: () -> Unit = {},
    hasMoreLinkedUrls: Boolean = false,
    isLoadingMoreLinkedUrls: Boolean = false,
    onLoadMoreLinkedUrls: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allCards = (allCardsState as? UiState.Success)?.data.orEmpty()
    val allCrossListings = (crossListingsState as? UiState.Success)?.data.orEmpty()
    val scopedCardCrossListings = (selectedCardCrossListingsState as? UiState.Success)?.data

    val workbook by remember(filteredCards, sheetConfig) {
        derivedStateOf { WorkbookEvaluator.evaluate(filteredCards, sheetConfig) }
    }
    val topTags by remember(allCards) {
        derivedStateOf {
            allCards.asSequence()
                .flatMap { it.tags.asSequence() }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(18)
                .map { it.key }
        }
    }

    var activeCoord by remember { mutableStateOf<CellCoord?>(null) }
    var formulaDraft by remember { mutableStateOf("") }
    var originalDraft by remember { mutableStateOf("") }
    var showDetailOnCompact by remember { mutableStateOf(false) }
    var showAddColumn by remember { mutableStateOf(false) }
    var showVariables by remember { mutableStateOf(false) }
    var showLinkedUrls by remember { mutableStateOf(false) }
    var showImportUrl by remember { mutableStateOf(false) }
    var showExpandEditor by remember { mutableStateOf(false) }
    var photoTargetCard by remember { mutableStateOf<Pair<TradingCard, Int>?>(null) }
    var showHdCamera by remember { mutableStateOf(false) }
    var pendingSystemCameraUri by remember { mutableStateOf<Uri?>(null) }

    val activeCol = activeCoord?.let { workbook.columns.getOrNull(it.col) }
    val activeRow = activeCoord?.let { c -> workbook.rows.getOrNull(c.row - 2) }
    val activeCell = activeCoord?.let { workbook.getCell(it) }
    val isEditableCell = activeCol != null && activeCol.editable && activeRow != null

    LaunchedEffect(activeCoord, activeCell?.raw) {
        val raw = activeCell?.raw.orEmpty()
        formulaDraft = raw
        originalDraft = raw
        onActiveCellChanged(activeCoord?.toA1())
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val target = photoTargetCard?.first
        photoTargetCard = null
        if (uri != null && target != null) {
            onUpdateCardPhoto(target, uri)
        }
    }
    val systemCameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val target = photoTargetCard?.first
        val uri = pendingSystemCameraUri
        pendingSystemCameraUri = null
        photoTargetCard = null
        if (ok && uri != null && target != null) {
            onUpdateCardPhoto(target, uri)
        }
    }
    val openSheetFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportFileUri(uri)
    }
    val saveXlsxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_XLSX)) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    CsvAndShareExporter.writeInventoryXlsxToUri(context, uri, filteredCards, sheetConfig, linkedUrls)
                }
                onNotifyMessage(
                    if (res.isSuccess) "Saved Excel/Sheets workbook (.xlsx)."
                    else res.exceptionOrNull()?.localizedMessage ?: "Export failed."
                )
            }
        }
    }
    val saveCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    CsvAndShareExporter.writeInventoryCsvToUri(context, uri, filteredCards, sheetConfig, includeFormulas = false)
                }
                onNotifyMessage(
                    if (res.isSuccess) "Saved CSV spreadsheet."
                    else res.exceptionOrNull()?.localizedMessage ?: "CSV export failed."
                )
            }
        }
    }

    val commitActive: () -> Unit = {
        val row = activeRow
        val col = activeCol
        if (row != null && col != null && col.editable && formulaDraft != originalDraft) {
            onCommitCellEdit(row.card, col, row.rowNumber, formulaDraft)
            originalDraft = formulaDraft
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isExpandedPane = maxWidth >= 920.dp

        val mainContent: @Composable (Modifier) -> Unit = { colMod ->
            SpreadsheetWorkspaceColumn(
                allCardsState = allCardsState,
                workbook = workbook,
                topTags = topTags,
                filterState = filterState,
                linkedUrlCount = linkedUrls.size,
                activeCoord = activeCoord,
                formulaDraft = formulaDraft,
                originalDraft = originalDraft,
                isEditableCell = isEditableCell,
                isBusySheet = isBusySheet,
                crossListingCardIds = crossListingCardIds,
                isBusyBatchCrossList = isBusyBatchCrossList,
                hasMoreCards = hasMoreCards,
                isLoadingMoreCards = isLoadingMoreCards,
                onLoadMoreCards = onLoadMoreCards,
                onSearchChange = onSearchChange,
                onToggleCategory = onToggleCategory,
                onToggleTag = onToggleTag,
                onUpdateSort = onUpdateSort,
                onClearFilters = onClearFilters,
                onFormulaDraftChange = { formulaDraft = it },
                onCommitFormula = commitActive,
                onCancelFormula = { formulaDraft = originalDraft },
                onExpandEditor = { showExpandEditor = true },
                onSelectCell = { coord, card ->
                    if (formulaDraft != originalDraft) commitActive()
                    activeCoord = coord
                    if (card != null) onSelectCard(card)
                },
                onInspectRow = { card ->
                    onSelectCard(card)
                    showDetailOnCompact = true
                },
                onTapPhotoCell = { card, rowNum ->
                    photoTargetCard = card to rowNum
                },
                onOpenUrl = { url ->
                    if (!CsvAndShareExporter.openExternalUrl(context, url)) {
                        onNotifyMessage("Unable to open link. Only valid http:// or https:// URLs are supported.")
                    }
                },
                onAddRow = onAddBlankRow,
                onAddColumn = { showAddColumn = true },
                onOpenVariables = { showVariables = true },
                onOpenLinkedUrls = { showLinkedUrls = true },
                onImportFile = {
                    openSheetFileLauncher.launch(
                        arrayOf(
                            MIME_XLSX,
                            "text/csv",
                            "text/comma-separated-values",
                            "application/vnd.ms-excel",
                            "*/*",
                        )
                    )
                },
                onImportUrl = { showImportUrl = true },
                onShareXlsx = {
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            CsvAndShareExporter.exportInventoryXlsxShareIntent(context, filteredCards, sheetConfig, linkedUrls)
                        }
                        res.fold(
                            onSuccess = { intent -> runCatching { context.startActivity(intent) } },
                            onFailure = { onNotifyMessage(it.localizedMessage ?: "Export failed.") },
                        )
                    }
                },
                onSaveXlsx = { saveXlsxLauncher.launch("cardsync_inventory.xlsx") },
                onShareCsv = {
                    CsvAndShareExporter.exportInventoryCsv(context, filteredCards, sheetConfig, includeFormulas = true)
                        .onSuccess { intent -> runCatching { context.startActivity(intent) } }
                },
                onSaveCsv = { saveCsvLauncher.launch("cardsync_inventory.csv") },
                onOneClickCrossListCard = onOneClickCrossListCard,
                onOneClickCrossListBatch = { onOneClickCrossListBatch(filteredCards) },
                modifier = colMod,
            )
        }

        if (isExpandedPane && selectedCard != null) {
            Row(modifier = Modifier.fillMaxSize()) {
                mainContent(Modifier.weight(0.66f).fillMaxHeight())
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(0.34f).fillMaxHeight(),
                ) {
                    CardDetailPane(
                        card = selectedCard,
                        priceHistoryState = selectedCardHistoryState,
                        showBackButton = true,
                        onBack = { onSelectCard(null) },
                        onRefreshLiveComps = { onRefreshLiveComps(selectedCard) },
                        onSubmitManualComps = { e, t -> onSubmitManualComps(selectedCard, e, t) },
                        onCrossListPlatform = { p -> onCrossListPlatform(selectedCard, p) },
                        onUpdateStatus = { s -> onUpdateStatus(selectedCard, s) },
                        onDeleteCard = { onDeleteCard(selectedCard.id) },
                        crossListingRecords = scopedCardCrossListings
                            ?: allCrossListings.filter { it.cardId == selectedCard.id },
                        isCrossListing = selectedCard.id in crossListingCardIds,
                        onOneClickCrossListAll = { onOneClickCrossListCard(selectedCard) },
                        onTagClick = { tag -> onToggleTag(tag) },
                        onOpenPhotoVault = onOpenPhotoVault,
                    )
                }
            }
        } else if (!isExpandedPane && showDetailOnCompact && selectedCard != null) {
            CardDetailPane(
                card = selectedCard,
                priceHistoryState = selectedCardHistoryState,
                showBackButton = true,
                onBack = { showDetailOnCompact = false },
                onRefreshLiveComps = { onRefreshLiveComps(selectedCard) },
                onSubmitManualComps = { e, t -> onSubmitManualComps(selectedCard, e, t) },
                onCrossListPlatform = { p -> onCrossListPlatform(selectedCard, p) },
                onUpdateStatus = { s -> onUpdateStatus(selectedCard, s) },
                onDeleteCard = {
                    showDetailOnCompact = false
                    onDeleteCard(selectedCard.id)
                },
                crossListingRecords = scopedCardCrossListings
                    ?: allCrossListings.filter { it.cardId == selectedCard.id },
                isCrossListing = selectedCard.id in crossListingCardIds,
                onOneClickCrossListAll = { onOneClickCrossListCard(selectedCard) },
                onTagClick = { tag ->
                    onToggleTag(tag)
                    showDetailOnCompact = false
                },
                onOpenPhotoVault = onOpenPhotoVault,
            )
        } else {
            mainContent(Modifier.fillMaxSize())
        }
    }

    if (showAddColumn) {
        AddCustomColumnDialog(
            onDismiss = { showAddColumn = false },
            onConfirm = { label, fmt ->
                showAddColumn = false
                onAddCustomColumn(label, fmt)
            },
        )
    }
    if (showVariables) {
        NamedVariablesDialog(
            currentVariables = sheetConfig.effectiveVariables(),
            onDismiss = { showVariables = false },
            onSave = { vars ->
                showVariables = false
                onSaveVariables(vars)
            },
        )
    }
    if (showLinkedUrls) {
        LinkedUrlsTrackerDialog(
            linkedUrls = linkedUrls,
            syncingUrlIds = syncingUrlIds,
            hasMoreUrls = hasMoreLinkedUrls,
            isLoadingMore = isLoadingMoreLinkedUrls,
            onLoadMore = onLoadMoreLinkedUrls,
            onDismiss = { showLinkedUrls = false },
            onAddUrl = onAddLinkedUrl,
            onSyncUrl = onSyncLinkedUrl,
            onDeleteUrl = onDeleteLinkedUrl,
        )
    }
    if (showImportUrl) {
        ImportGoogleSheetUrlDialog(
            onDismiss = { showImportUrl = false },
            onImport = { url ->
                showImportUrl = false
                onImportSheetUrl(url)
            },
        )
    }
    val expandCoord = activeCoord
    if (showExpandEditor && expandCoord != null && activeCol != null && activeRow != null) {
        ExpandedCellEditorDialog(
            cellRef = expandCoord.toA1(),
            header = activeCol.header,
            initialValue = formulaDraft,
            onDismiss = { showExpandEditor = false },
            onSave = { updated ->
                showExpandEditor = false
                formulaDraft = updated
                onCommitCellEdit(activeRow.card, activeCol, activeRow.rowNumber, updated)
                originalDraft = updated
            },
        )
    }
    val photoTarget = photoTargetCard
    if (photoTarget != null && !showHdCamera) {
        val (card, rowNum) = photoTarget
        val photoCol = workbook.columns.first()
        val existingUrl = card.cellFormulas[BuiltInSheetColumn.PHOTO.key].orEmpty()
        CellPhotoPickerDialog(
            card = card,
            currentImageFormula = existingUrl,
            onDismiss = { photoTargetCard = null },
            onPickGallery = {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onSnapCamera = { showHdCamera = true },
            onApplyImageUrl = { formula ->
                photoTargetCard = null
                onCommitCellEdit(card, photoCol, rowNum, formula)
            },
        )
    }
    if (showHdCamera && photoTarget != null) {
        val targetCard = photoTarget.first
        HighResCardCameraScreen(
            isBatchMode = false,
            onPhotoCaptured = { _, uri ->
                showHdCamera = false
                photoTargetCard = null
                onUpdateCardPhoto(targetCard, uri)
            },
            onUseSystemCamera = {
                showHdCamera = false
                runCatching {
                    val (_, uri) = BatchPhotoStager.createCameraCaptureFile(context)
                    pendingSystemCameraUri = uri
                    systemCameraLauncher.launch(uri)
                }.onFailure {
                    photoTargetCard = null
                    onNotifyMessage("No camera app available.")
                }
            },
            onClose = {
                showHdCamera = false
                photoTargetCard = null
            },
            onShowMessage = onNotifyMessage,
        )
    }
}

@Composable
private fun SpreadsheetWorkspaceColumn(
    allCardsState: UiState<List<TradingCard>>,
    workbook: com.example.spreadsheet.EvaluatedWorkbook,
    topTags: List<String>,
    filterState: InventoryFilterState,
    linkedUrlCount: Int,
    activeCoord: CellCoord?,
    formulaDraft: String,
    originalDraft: String,
    isEditableCell: Boolean,
    isBusySheet: Boolean,
    crossListingCardIds: Set<String>,
    isBusyBatchCrossList: Boolean,
    hasMoreCards: Boolean,
    isLoadingMoreCards: Boolean,
    onLoadMoreCards: () -> Unit,
    onSearchChange: (String) -> Unit,
    onToggleCategory: (CardCategory?) -> Unit,
    onToggleTag: (String?) -> Unit,
    onUpdateSort: (InventorySortOrder) -> Unit,
    onClearFilters: () -> Unit,
    onFormulaDraftChange: (String) -> Unit,
    onCommitFormula: () -> Unit,
    onCancelFormula: () -> Unit,
    onExpandEditor: () -> Unit,
    onSelectCell: (CellCoord, TradingCard?) -> Unit,
    onInspectRow: (TradingCard) -> Unit,
    onTapPhotoCell: (TradingCard, Int) -> Unit,
    onOpenUrl: (String) -> Unit,
    onAddRow: () -> Unit,
    onAddColumn: () -> Unit,
    onOpenVariables: () -> Unit,
    onOpenLinkedUrls: () -> Unit,
    onImportFile: () -> Unit,
    onImportUrl: () -> Unit,
    onShareXlsx: () -> Unit,
    onSaveXlsx: () -> Unit,
    onShareCsv: () -> Unit,
    onSaveCsv: () -> Unit,
    onOneClickCrossListCard: (TradingCard) -> Unit,
    onOneClickCrossListBatch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sortMenu by remember { mutableStateOf(false) }
    var importMenu by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    val hScroll = rememberScrollState()

    Column(modifier = modifier.padding(top = 8.dp)) {
        // Header + Busy Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.sheet_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${workbook.rows.size} row(s) • Excel & Google Sheets compatible • Tap cell or row #",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onOneClickCrossListBatch,
                enabled = workbook.rows.isNotEmpty() && !isBusyBatchCrossList,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("bulk_crosslist_button"),
            ) {
                if (isBusyBatchCrossList) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(5.dp))
                Text("Cross-List", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (isBusySheet) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        } else {
            Spacer(Modifier.height(6.dp))
        }

        // Scrollable Spreadsheet Toolbar
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                OutlinedButton(
                    onClick = onAddRow,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("sheet_add_row_button"),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Row", style = MaterialTheme.typography.labelMedium)
                }
            }
            item {
                OutlinedButton(
                    onClick = onAddColumn,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("sheet_add_col_button"),
                ) {
                    Icon(Icons.Rounded.ViewColumn, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Col", style = MaterialTheme.typography.labelMedium)
                }
            }
            item {
                OutlinedButton(
                    onClick = onOpenVariables,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("sheet_variables_button"),
                ) {
                    Icon(Icons.Rounded.Functions, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Vars", style = MaterialTheme.typography.labelMedium)
                }
            }
            item {
                OutlinedButton(
                    onClick = onOpenLinkedUrls,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("sheet_linked_urls_button"),
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("URLs ($linkedUrlCount)", style = MaterialTheme.typography.labelMedium)
                }
            }
            item {
                Box {
                    OutlinedButton(
                        onClick = { importMenu = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("sheet_import_button"),
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import", style = MaterialTheme.typography.labelMedium)
                    }
                    DropdownMenu(expanded = importMenu, onDismissRequest = { importMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Import Excel (.xlsx) or CSV file") },
                            onClick = { importMenu = false; onImportFile() },
                        )
                        DropdownMenuItem(
                            text = { Text("Import from Google Sheets / CSV URL") },
                            onClick = { importMenu = false; onImportUrl() },
                        )
                    }
                }
            }
            item {
                Box {
                    OutlinedButton(
                        onClick = { exportMenu = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("sheet_export_button"),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export", style = MaterialTheme.typography.labelMedium)
                    }
                    DropdownMenu(expanded = exportMenu, onDismissRequest = { exportMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Share / Open in Excel & Sheets (.xlsx)") },
                            onClick = { exportMenu = false; onShareXlsx() },
                        )
                        DropdownMenuItem(
                            text = { Text("Save Excel Workbook (.xlsx)") },
                            onClick = { exportMenu = false; onSaveXlsx() },
                        )
                        DropdownMenuItem(
                            text = { Text("Share CSV with formulas (.csv)") },
                            onClick = { exportMenu = false; onShareCsv() },
                        )
                        DropdownMenuItem(
                            text = { Text("Save plain CSV values (.csv)") },
                            onClick = { exportMenu = false; onSaveCsv() },
                        )
                    }
                }
            }
            item {
                Box {
                    OutlinedButton(
                        onClick = { sortMenu = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sort", style = MaterialTheme.typography.labelMedium)
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        InventorySortOrder.entries.forEach { order ->
                            DropdownMenuItem(
                                text = { Text(order.label) },
                                onClick = { sortMenu = false; onUpdateSort(order) },
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Compact Search + Category/Tag Filters
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = filterState.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Filter cards, sets, SKU, #tag…", style = MaterialTheme.typography.bodySmall) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (filterState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("spreadsheet_search_input"),
            )
        }

        if (topTags.isNotEmpty() || filterState.categoryFilter != null || filterState.selectedTag != null) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item {
                    FilterChip(
                        selected = filterState.categoryFilter == CardCategory.TCG,
                        onClick = { onToggleCategory(CardCategory.TCG) },
                        label = { Text("TCG") },
                    )
                }
                item {
                    FilterChip(
                        selected = filterState.categoryFilter == CardCategory.SPORTS,
                        onClick = { onToggleCategory(CardCategory.SPORTS) },
                        label = { Text("Sports") },
                    )
                }
                items(topTags, key = { "t_$it" }) { tag ->
                    FilterChip(
                        selected = filterState.selectedTag == tag,
                        onClick = { onToggleTag(tag) },
                        label = { Text("#$tag") },
                    )
                }
                if (filterState.selectedTag != null || filterState.categoryFilter != null || filterState.selectedPlatform != null || filterState.searchQuery.isNotBlank()) {
                    item {
                        TextButton(onClick = onClearFilters) {
                            Icon(Icons.Rounded.FilterList, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reset")
                        }
                    }
                }
            }
        } else {
            Spacer(Modifier.height(4.dp))
        }

        // Formula Bar (fx)
        val colName = activeCoord?.let { workbook.columns.getOrNull(it.col)?.header }.orEmpty()
        SpreadsheetFormulaBar(
            cellRefLabel = activeCoord?.toA1() ?: "—",
            columnHeader = colName,
            draftValue = formulaDraft,
            isEditable = isEditableCell,
            isDirty = formulaDraft != originalDraft,
            activeRowNumber = (activeCoord?.row ?: 2).coerceAtLeast(2),
            lastDataRow = (workbook.rows.size + 1).coerceAtLeast(2),
            onDraftChange = onFormulaDraftChange,
            onCommit = onCommitFormula,
            onCancel = onCancelFormula,
            onExpandEditor = onExpandEditor,
            modifier = Modifier.padding(horizontal = 14.dp),
        )

        Spacer(Modifier.height(6.dp))

        when (allCardsState) {
            is UiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is UiState.Error -> Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(allCardsState.message, color = MaterialTheme.colorScheme.error)
            }
            is UiState.Success -> {
                if (workbook.rows.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (allCardsState.data.isEmpty()) {
                                    "Your spreadsheet is empty. Add a row, import an Excel/CSV/Google Sheet, or scan a card."
                                } else {
                                    "No rows match your current filter."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onAddRow) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add Row")
                                }
                                OutlinedButton(onClick = onImportFile) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Import .xlsx")
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Sticky Column Letter + Header Row (Row 1)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .horizontalScroll(hScroll),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(48.dp)
                                        .height(48.dp)
                                        .border(0.5.dp, MaterialTheme.colorScheme.outline),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "#",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                workbook.columns.forEach { col ->
                                    val isColSelected = activeCoord?.col == col.index
                                    Column(
                                        modifier = Modifier
                                            .width(col.widthDp.dp)
                                            .height(48.dp)
                                            .background(
                                                if (isColSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                                else MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = if (col.isComputedDefault) "${col.letter} • fx" else col.letter,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            color = if (isColSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = col.header,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            // Virtualized Data Rows (Rows 2..N+1)
                            LazyColumn(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(bottom = 16.dp),
                            ) {
                                items(workbook.rows, key = { it.card.id }) { row ->
                                    SpreadsheetDataRow(
                                        row = row,
                                        columns = workbook.columns,
                                        activeCoord = activeCoord,
                                        hScroll = hScroll,
                                        isCrossListing = row.card.id in crossListingCardIds,
                                        onInspectRow = { onInspectRow(row.card) },
                                        onSelectCell = { coord -> onSelectCell(coord, row.card) },
                                        onTapPhoto = { onTapPhotoCell(row.card, row.rowNumber) },
                                        onOpenUrl = onOpenUrl,
                                        onOneClickCrossList = { onOneClickCrossListCard(row.card) },
                                    )
                                }
                                if (hasMoreCards) {
                                    item(key = "load_more_cards_footer") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 10.dp, horizontal = 14.dp),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            OutlinedButton(
                                                onClick = onLoadMoreCards,
                                                enabled = !isLoadingMoreCards,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.testTag("sheet_load_more_cards_button"),
                                            ) {
                                                if (isLoadingMoreCards) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                }
                                                Text(
                                                    text = stringResource(
                                                        if (isLoadingMoreCards) R.string.sheet_loading_more_cards
                                                        else R.string.sheet_load_more_cards
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Sticky Totals Footer Row (Σ)
                            HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.outline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f))
                                    .horizontalScroll(hScroll),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(48.dp)
                                        .height(48.dp)
                                        .border(0.5.dp, MaterialTheme.colorScheme.outline),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "Σ",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                workbook.columns.forEach { col ->
                                    val totCell = workbook.totals.getOrNull(col.index)
                                    val text = totCell?.value?.formatForDisplay(col.format).orEmpty()
                                    val isProfit = col.builtIn == BuiltInSheetColumn.NET_PROFIT || col.builtIn == BuiltInSheetColumn.ROI
                                    val sign = (totCell?.value as? SheetValue.NumberVal)?.value?.signum() ?: 0
                                    Box(
                                        modifier = Modifier
                                            .width(col.widthDp.dp)
                                            .height(48.dp)
                                            .border(0.5.dp, MaterialTheme.colorScheme.outline)
                                            .clickable {
                                                if (totCell != null) onSelectCell(totCell.coord, null)
                                            }
                                            .padding(horizontal = 6.dp),
                                        contentAlignment = if (col.format == SheetColumnFormat.TEXT || col.format == SheetColumnFormat.URL) {
                                            Alignment.CenterStart
                                        } else {
                                            Alignment.CenterEnd
                                        },
                                    ) {
                                        Text(
                                            text = text,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = if (col.format != SheetColumnFormat.TEXT) JetBrainsMonoFontFamily else MaterialTheme.typography.labelSmall.fontFamily,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            color = when {
                                                totCell?.value is SheetValue.ErrorVal -> CoralLoss
                                                isProfit && sign > 0 -> EmeraldGain
                                                isProfit && sign < 0 -> CoralLoss
                                                else -> MaterialTheme.colorScheme.onSurface
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpreadsheetDataRow(
    row: EvaluatedRow,
    columns: List<ResolvedColumn>,
    activeCoord: CellCoord?,
    hScroll: androidx.compose.foundation.ScrollState,
    isCrossListing: Boolean,
    onInspectRow: () -> Unit,
    onSelectCell: (CellCoord) -> Unit,
    onTapPhoto: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOneClickCrossList: () -> Unit,
) {
    val isRowSelected = activeCoord?.row == row.rowNumber
    val rowHeight = 56.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isRowSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surface
            )
            .horizontalScroll(hScroll)
            .testTag("spreadsheet_row_${row.card.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Row number button (48dp touch target) — opens CardDetailPane
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(rowHeight)
                .background(
                    if (isRowSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                )
                .border(0.5.dp, MaterialTheme.colorScheme.outline)
                .clickable(onClick = onInspectRow)
                .testTag("spreadsheet_row_inspect_${row.card.id}"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.rowNumber.toString(),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        columns.forEach { col ->
            val cell = row.cells[col.index]
            val selected = activeCoord == cell.coord
            val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
            val borderWidth = if (selected) 2.dp else 0.5.dp

            when (col.builtIn) {
                BuiltInSheetColumn.PHOTO -> {
                    val remoteImg = extractImageFormulaUrl(row.card.cellFormulas[BuiltInSheetColumn.PHOTO.key].orEmpty())
                    Box(
                        modifier = Modifier
                            .width(col.widthDp.dp)
                            .height(rowHeight)
                            .border(borderWidth, borderColor)
                            .clickable(onClick = onTapPhoto)
                            .padding(4.dp)
                            .testTag("spreadsheet_photo_${row.card.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (remoteImg != null) {
                            AsyncImage(
                                model = remoteImg,
                                contentDescription = stringResource(R.string.cd_card_thumbnail),
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.High,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp)),
                            )
                        } else {
                            CardWhiteStudioThumbnail(
                                localPath = row.card.imageLocalPath,
                                thumbnailBase64 = row.card.thumbnailBase64,
                                modifier = Modifier.width(34.dp),
                            )
                        }
                    }
                }
                BuiltInSheetColumn.ACTION -> {
                    Box(
                        modifier = Modifier
                            .width(col.widthDp.dp)
                            .height(rowHeight)
                            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        OutlinedButton(
                            onClick = onOneClickCrossList,
                            enabled = !isCrossListing,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("spreadsheet_crosslist_${row.card.id}"),
                        ) {
                            if (isCrossListing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(if (isCrossListing) "…" else "List", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                else -> {
                    SpreadsheetValueCell(
                        cell = cell,
                        col = col,
                        selected = selected,
                        onSelect = { onSelectCell(cell.coord) },
                        onOpenUrl = onOpenUrl,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpreadsheetValueCell(
    cell: EvaluatedCell,
    col: ResolvedColumn,
    selected: Boolean,
    onSelect: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val display = cell.value.formatForDisplay(col.format)
    val linkInfo = if (col.format == SheetColumnFormat.URL || cell.raw.trim().startsWith("=HYPERLINK(", true)) {
        extractHyperlinkInfo(cell.raw, cell.value)
    } else null
    val isNumeric = col.format == SheetColumnFormat.NUMBER ||
        col.format == SheetColumnFormat.CURRENCY ||
        col.format == SheetColumnFormat.PERCENT ||
        cell.value is SheetValue.NumberVal
    val isProfitCol = col.builtIn == BuiltInSheetColumn.NET_PROFIT ||
        col.builtIn == BuiltInSheetColumn.ROI ||
        col.builtIn == BuiltInSheetColumn.MARGIN
    val sign = (cell.value as? SheetValue.NumberVal)?.value?.signum() ?: 0

    Box(
        modifier = Modifier
            .width(col.widthDp.dp)
            .height(56.dp)
            .background(
                when {
                    selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    col.isComputedDefault && !cell.isCustomOverride -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
                    else -> MaterialTheme.colorScheme.surface
                }
            )
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        if (linkInfo != null) {
            Row(
                modifier = Modifier.align(Alignment.CenterStart).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = linkInfo.second,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onOpenUrl(linkInfo.first) }) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = stringResource(R.string.cd_sheet_open_url),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        } else {
            Text(
                text = display,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = if (isNumeric) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                    fontWeight = if (isProfitCol || col.builtIn == BuiltInSheetColumn.TITLE) FontWeight.Medium else FontWeight.Normal,
                ),
                color = when {
                    cell.value is SheetValue.ErrorVal -> CoralLoss
                    isProfitCol && sign > 0 -> EmeraldGain
                    isProfitCol && sign < 0 -> CoralLoss
                    else -> MaterialTheme.colorScheme.onSurface
                },
                maxLines = if (col.builtIn == BuiltInSheetColumn.DESCRIPTION) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isNumeric) TextAlign.End else TextAlign.Start,
                modifier = Modifier
                    .align(if (isNumeric) Alignment.CenterEnd else Alignment.CenterStart)
                    .fillMaxWidth(),
            )
        }

        if (cell.isCustomOverride) {
            Text(
                text = "fx",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}
