package com.example.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CardRepository
import com.example.data.SpreadsheetRepository
import com.example.export.CsvAndShareExporter
import com.example.export.ExcelXlsxWorkbook
import com.example.export.ImportedWorkbookData
import com.example.model.LinkedInventoryUrl
import com.example.model.LinkedUrlStatus
import com.example.model.ListingStatus
import com.example.model.SheetColumnFormat
import com.example.model.SheetColumnSpec
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.network.UrlInventorySyncService
import com.example.network.UrlSyncResult
import com.example.spreadsheet.BuiltInSheetColumn
import com.example.spreadsheet.ResolvedColumn
import com.example.spreadsheet.WorkbookEvaluator
import com.example.util.SafeFileReader
import com.example.vision.CardImageProcessor
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.data.LinkedUrlsWindow
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import java.util.Locale

private const val SHEET_STOP_TIMEOUT_MS = 5000L

/**
 * Coordinates spreadsheet workspace config (custom columns & named variables), inline cell &
 * formula edits, in-cell photo capture/imports, .xlsx/.csv import/export, and linked URL sync.
 */
class SpreadsheetViewModel(
    private val cardRepository: CardRepository,
    private val sheetRepository: SpreadsheetRepository,
    private val imageProcessor: CardImageProcessor,
    private val urlSyncService: UrlInventorySyncService,
    private val currentUserId: String,
) : ViewModel() {

    val sheetConfig: StateFlow<SheetWorkspaceConfig> = sheetRepository.observeSheetConfig(currentUserId)
        .catch { error ->
            unwrapError(error)
            emit(SheetWorkspaceConfig(id = SheetWorkspaceConfig.DEFAULT_DOC_ID, userId = currentUserId))
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SHEET_STOP_TIMEOUT_MS),
            SheetWorkspaceConfig(id = SheetWorkspaceConfig.DEFAULT_DOC_ID, userId = currentUserId),
        )

    private val extraPagedUrls = MutableStateFlow<List<LinkedInventoryUrl>>(emptyList())
    private var nextUrlsCursor: DocumentSnapshot? = null

    private val _hasMoreLinkedUrls = MutableStateFlow(false)
    val hasMoreLinkedUrls: StateFlow<Boolean> = _hasMoreLinkedUrls.asStateFlow()

    private val _isLoadingMoreLinkedUrls = MutableStateFlow(false)
    val isLoadingMoreLinkedUrls: StateFlow<Boolean> = _isLoadingMoreLinkedUrls.asStateFlow()

    private val linkedUrlsWindow: StateFlow<LinkedUrlsWindow> = sheetRepository.observeLinkedUrlsWindow(currentUserId)
        .onEach { window ->
            if (extraPagedUrls.value.isEmpty()) {
                nextUrlsCursor = window.lastSnapshot
                _hasMoreLinkedUrls.value = window.hasMore && window.lastSnapshot != null
            }
        }
        .catch { error ->
            unwrapError(error)
            emit(LinkedUrlsWindow())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SHEET_STOP_TIMEOUT_MS), LinkedUrlsWindow())

    val linkedUrls: StateFlow<List<LinkedInventoryUrl>> = combine(linkedUrlsWindow, extraPagedUrls) { window, extra ->
        (window.urls + extra).distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SHEET_STOP_TIMEOUT_MS), emptyList())

    fun loadMoreLinkedUrls() {
        if (_isLoadingMoreLinkedUrls.value || !_hasMoreLinkedUrls.value) return
        val cursor = nextUrlsCursor ?: linkedUrlsWindow.value.lastSnapshot ?: run {
            _hasMoreLinkedUrls.value = false
            return
        }
        viewModelScope.launch {
            _isLoadingMoreLinkedUrls.value = true
            try {
                sheetRepository.fetchMoreLinkedUrls(currentUserId, cursor).fold(
                    onSuccess = { page ->
                        nextUrlsCursor = page.lastSnapshot ?: cursor
                        _hasMoreLinkedUrls.value = page.hasMore && page.lastSnapshot != null
                        if (page.urls.isNotEmpty()) {
                            extraPagedUrls.update { existing -> (existing + page.urls).distinctBy { it.id } }
                        }
                    },
                    onFailure = { err ->
                        _bannerMessage.value = err.localizedMessage ?: "Failed to load more linked URLs."
                    },
                )
            } finally {
                _isLoadingMoreLinkedUrls.value = false
            }
        }
    }

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _syncingUrlIds = MutableStateFlow<Set<String>>(emptySet())
    val syncingUrlIds: StateFlow<Set<String>> = _syncingUrlIds.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun addBlankRow(onCreated: (String) -> Unit = {}) {
        viewModelScope.launch {
            val newCard = TradingCard(
                userId = currentUserId,
                title = "New Trading Card",
                characterOrPlayer = "New Card",
                cardSet = "Base Set",
                releaseYear = 2025L,
                sportOrGame = "Pokemon",
                formattedDescription = "New Card 2025 Base Set edition in Near Mint condition",
                quantity = 1L,
                listingStatus = ListingStatus.DRAFT.name,
            )
            cardRepository.addCard(newCard).fold(
                onSuccess = { id ->
                    _bannerMessage.value = "Added new row to spreadsheet."
                    onCreated(id)
                },
                onFailure = { err ->
                    _bannerMessage.value = err.localizedMessage ?: "Failed to add row."
                }
            )
        }
    }

    fun addCardFromAgent(card: TradingCard) {
        viewModelScope.launch {
            cardRepository.addCard(card.copy(userId = currentUserId)).fold(
                onSuccess = { _bannerMessage.value = "Added \"${card.title}\" to spreadsheet." },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to add card." },
            )
        }
    }

    fun updateCardFromAgent(
        card: TradingCard,
        title: String? = null,
        description: String? = null,
        costCents: Long? = null,
        askCents: Long? = null,
        medianCents: Long? = null,
        listingUrl: String? = null,
        successMessage: String = "Updated ${card.title}.",
    ) {
        viewModelScope.launch {
            sheetRepository.updateCardSpreadsheetFields(
                card = card,
                title = title,
                formattedDescription = description,
                costBasisCents = costCents,
                listedPriceCents = askCents,
                medianPriceCents = medianCents,
                listingUrl = listingUrl,
            ).fold(
                onSuccess = { _bannerMessage.value = successMessage },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to update card." },
            )
        }
    }

    fun commitCellEdit(
        card: TradingCard,
        column: ResolvedColumn,
        rowNumber: Int,
        newRawInput: String,
    ) {
        val trimmed = newRawInput.trim()
        viewModelScope.launch {
            if (column.isCustom) {
                val nextCustom = card.customCells.toMutableMap()
                if (trimmed.isEmpty()) nextCustom.remove(column.key) else nextCustom[column.key] = trimmed.take(500)
                val nextFormulas = card.cellFormulas.toMutableMap().apply { remove(column.key) }
                val res = sheetRepository.updateCardSpreadsheetFields(
                    card = card,
                    customCells = nextCustom,
                    cellFormulas = nextFormulas,
                )
                if (res.isFailure) _bannerMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Cell update failed."
                return@launch
            }

            val bCol = column.builtIn ?: return@launch
            val nextFormulas = card.cellFormulas.toMutableMap()

            if (trimmed.startsWith("=")) {
                val defaultF = WorkbookEvaluator.defaultFormulaFor(bCol, rowNumber)
                if (defaultF != null && trimmed.equals(defaultF, ignoreCase = true)) {
                    nextFormulas.remove(bCol.key)
                } else {
                    nextFormulas[bCol.key] = trimmed.take(500)
                }
                val res = sheetRepository.updateCardSpreadsheetFields(card = card, cellFormulas = nextFormulas)
                if (res.isFailure) _bannerMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Formula update failed."
                return@launch
            }

            // Clearing or entering a literal removes any prior formula override on this cell
            nextFormulas.remove(bCol.key)
            val result = when (bCol) {
                BuiltInSheetColumn.TITLE -> sheetRepository.updateCardSpreadsheetFields(card, title = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.CHARACTER -> sheetRepository.updateCardSpreadsheetFields(card, characterOrPlayer = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.SET -> sheetRepository.updateCardSpreadsheetFields(card, cardSet = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.YEAR -> sheetRepository.updateCardSpreadsheetFields(card, releaseYear = trimmed.toLongOrNull() ?: card.releaseYear, cellFormulas = nextFormulas)
                BuiltInSheetColumn.NUMBER -> sheetRepository.updateCardSpreadsheetFields(card, cardNumber = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.CONDITION -> sheetRepository.updateCardSpreadsheetFields(card, condition = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.CATEGORY -> sheetRepository.updateCardSpreadsheetFields(card, category = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.GAME -> sheetRepository.updateCardSpreadsheetFields(card, sportOrGame = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.DESCRIPTION -> sheetRepository.updateCardSpreadsheetFields(card, formattedDescription = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.SKU -> sheetRepository.updateCardSpreadsheetFields(card, sku = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.QTY -> sheetRepository.updateCardSpreadsheetFields(card, quantity = trimmed.toDoubleOrNull()?.toLong()?.coerceAtLeast(0L) ?: 0L, cellFormulas = nextFormulas)
                BuiltInSheetColumn.COST -> sheetRepository.updateCardSpreadsheetFields(card, costBasisCents = parseCents(trimmed), cellFormulas = nextFormulas)
                BuiltInSheetColumn.MEDIAN -> sheetRepository.updateCardSpreadsheetFields(card, medianPriceCents = parseCents(trimmed), cellFormulas = nextFormulas)
                BuiltInSheetColumn.ASK -> sheetRepository.updateCardSpreadsheetFields(card, listedPriceCents = parseCents(trimmed), cellFormulas = nextFormulas)
                BuiltInSheetColumn.URL -> sheetRepository.updateCardSpreadsheetFields(card, listingUrl = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.TAGS -> sheetRepository.updateCardSpreadsheetFields(
                    card,
                    tags = trimmed.split(",", ";").map { it.trim().removePrefix("#") }.filter { it.isNotBlank() },
                    cellFormulas = nextFormulas,
                )
                BuiltInSheetColumn.STATUS -> sheetRepository.updateCardSpreadsheetFields(card, listingStatus = trimmed, cellFormulas = nextFormulas)
                BuiltInSheetColumn.TOTAL_COST,
                BuiltInSheetColumn.EST_FEES,
                BuiltInSheetColumn.NET_PROFIT,
                BuiltInSheetColumn.ROI,
                BuiltInSheetColumn.MARGIN -> {
                    if (trimmed.isNotEmpty()) {
                        nextFormulas[bCol.key] = trimmed
                    }
                    sheetRepository.updateCardSpreadsheetFields(card, cellFormulas = nextFormulas)
                }
                BuiltInSheetColumn.PHOTO -> sheetRepository.updateCardSpreadsheetFields(card, cellFormulas = nextFormulas)
                BuiltInSheetColumn.ACTION -> Result.success(Unit)
            }
            if (result.isFailure) {
                _bannerMessage.value = result.exceptionOrNull()?.localizedMessage ?: "Unable to save cell."
            }
        }
    }

    fun updateCardPhotoFromUri(card: TradingCard, uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            imageProcessor.processCardUri(uri).fold(
                onSuccess = { processed ->
                    val path = processed.localPath
                    val thumb = processed.thumbnailBase64
                    if (!processed.studioBitmap.isRecycled) processed.studioBitmap.recycle()
                    sheetRepository.updateCardSpreadsheetFields(
                        card = card,
                        imageLocalPath = path,
                        thumbnailBase64 = thumb,
                    ).fold(
                        onSuccess = { _bannerMessage.value = "Updated photo for ${card.title}." },
                        onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to save photo." },
                    )
                },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to process card photo." },
            )
            _isBusy.value = false
        }
    }

    fun addCustomColumn(label: String, format: SheetColumnFormat) {
        val clean = label.trim().take(40)
        if (clean.isBlank()) return
        val cfg = sheetConfig.value
        val existing = cfg.parsedCustomColumns()
        if (existing.size >= 20) {
            _bannerMessage.value = "Maximum of 20 custom columns reached."
            return
        }
        val baseId = "col_" + clean.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(20)
            .ifBlank { (existing.size + 1).toString() }
        var uniqueId = baseId
        var suffix = 2
        while (existing.any { it.id == uniqueId }) {
            uniqueId = "${baseId}_${suffix++}"
        }
        val next = (existing + SheetColumnSpec(id = uniqueId, label = clean, format = format)).map { it.encode() }
        viewModelScope.launch {
            sheetRepository.saveSheetConfig(next, cfg.effectiveVariables()).fold(
                onSuccess = { _bannerMessage.value = "Added column \"$clean\"." },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to add column." },
            )
        }
    }

    fun removeCustomColumn(columnId: String) {
        val cfg = sheetConfig.value
        val next = cfg.parsedCustomColumns().filterNot { it.id == columnId }.map { it.encode() }
        viewModelScope.launch {
            sheetRepository.saveSheetConfig(next, cfg.effectiveVariables())
        }
    }

    fun saveNamedVariables(variables: Map<String, String>) {
        val cfg = sheetConfig.value
        viewModelScope.launch {
            sheetRepository.saveSheetConfig(cfg.customColumns, variables).fold(
                onSuccess = { _bannerMessage.value = "Saved spreadsheet variables." },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to save variables." },
            )
        }
    }

    fun importSpreadsheetFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
                    val displayName = SafeFileReader.getDisplayName(context, uri).orEmpty().lowercase(Locale.US)
                    val path = uri.toString().lowercase(Locale.US)
                    val bytes = SafeFileReader.readBytesBounded(
                        context = context,
                        uri = uri,
                        maxBytes = 16 * 1024 * 1024,
                        preferredMimePrefixes = SafeFileReader.SPREADSHEET_MIME_PREFS,
                    ).getOrThrow()
                    val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
                    if (isZip || mime.contains("spreadsheetml") || displayName.endsWith(".xlsx") || path.endsWith(".xlsx")) {
                        ExcelXlsxWorkbook.readWorkbook(bytes.inputStream(), currentUserId).getOrThrow()
                    } else {
                        val csvText = SafeFileReader.decodeTextBytes(bytes)
                        CsvAndShareExporter.parseCsvToWorkbook(csvText, currentUserId)
                    }
                }
            }
            parsed.fold(
                onSuccess = { data -> persistImportedWorkbook(context, data, sourceLabel = "file") },
                onFailure = { err -> _bannerMessage.value = err.localizedMessage ?: "Import failed." },
            )
            _isBusy.value = false
        }
    }

    fun importGoogleSheetOrCsvUrl(context: Context, rawUrl: String) {
        viewModelScope.launch {
            _isBusy.value = true
            urlSyncService.fetchAndInspect(rawUrl, currentUserId).fold(
                onSuccess = { result ->
                    when (result) {
                        is UrlSyncResult.CsvFeed -> {
                            persistImportedWorkbook(context, result.imported, sourceLabel = "URL")
                        }
                        is UrlSyncResult.PageSnapshot -> {
                            _bannerMessage.value = "That URL returned a web page, not a CSV/Google Sheet. Save it in Linked URLs to track price & stock."
                        }
                    }
                },
                onFailure = { err -> _bannerMessage.value = err.localizedMessage ?: "Unable to fetch sheet URL." },
            )
            _isBusy.value = false
        }
    }

    private suspend fun persistImportedWorkbook(context: Context, data: ImportedWorkbookData, sourceLabel: String) {
        if (data.cards.isEmpty() && data.variables.isEmpty() && data.linkedUrls.isEmpty()) {
            _bannerMessage.value = "No card rows found in imported $sourceLabel. Ensure row 1 has column headers."
            return
        }
        val cfg = sheetConfig.value
        val mergedCols = (cfg.parsedCustomColumns() + data.customColumns).distinctBy { it.id }.take(20)
        val mergedVars = cfg.effectiveVariables() + data.variables
        if (data.customColumns.isNotEmpty() || data.variables.isNotEmpty()) {
            sheetRepository.saveSheetConfig(mergedCols.map { it.encode() }, mergedVars)
        }
        val cardsToInsert = mutableListOf<TradingCard>()
        for (row in data.cards) {
            var card = row.card
            val imgBytes = row.embeddedImageBytes
            if (imgBytes != null) {
                val saved = withContext(Dispatchers.IO) { CsvAndShareExporter.saveImportedCardImage(context, imgBytes) }
                if (saved != null) {
                    card = card.copy(imageLocalPath = saved.first, thumbnailBase64 = saved.second)
                }
            }
            cardsToInsert.add(card)
        }
        val added = cardRepository.addCardsBatch(cardsToInsert)
            .map { it.size }
            .getOrDefault(0)
        sheetRepository.upsertLinkedUrlsBatch(data.linkedUrls.take(50))
        _bannerMessage.value = "Imported $added card(s) from $sourceLabel."
    }

    fun addOrUpdateLinkedUrl(
        existingId: String = "",
        label: String,
        url: String,
        notes: String = "",
        quantity: Long = 0L,
        priceCents: Long = 0L,
        linkedCardId: String = "",
    ) {
        val valid = UrlInventorySyncService.validatePublicHttpUrl(url)
        if (valid.isFailure) {
            _bannerMessage.value = valid.exceptionOrNull()?.localizedMessage ?: "Invalid URL."
            return
        }
        val cleanUrl = valid.getOrThrow()
        val hint = UrlInventorySyncService.detectPlatformHint(cleanUrl)
        viewModelScope.launch {
            sheetRepository.upsertLinkedUrl(
                LinkedInventoryUrl(
                    id = existingId,
                    userId = currentUserId,
                    label = label.trim().ifBlank { hint },
                    url = cleanUrl,
                    platformHint = hint,
                    notes = notes,
                    linkedCardId = linkedCardId,
                    trackedQuantity = quantity,
                    trackedPriceCents = priceCents,
                )
            ).fold(
                onSuccess = { _bannerMessage.value = "Saved linked URL ($hint)." },
                onFailure = { _bannerMessage.value = it.localizedMessage ?: "Failed to save URL." },
            )
        }
    }

    fun syncLinkedUrl(context: Context, item: LinkedInventoryUrl, importCsvRows: Boolean = false) {
        viewModelScope.launch {
            _syncingUrlIds.update { it + item.id }
            try {
                urlSyncService.fetchAndInspect(item.url, currentUserId).fold(
                    onSuccess = { result ->
                        when (result) {
                            is UrlSyncResult.CsvFeed -> {
                                sheetRepository.recordLinkedUrlCheck(
                                    linkId = item.id,
                                    status = LinkedUrlStatus.SYNCED,
                                    summary = result.summary,
                                    detectedQuantity = result.imported.cards.sumOf { it.card.quantity },
                                )
                                if (importCsvRows) {
                                    persistImportedWorkbook(context, result.imported, sourceLabel = item.label)
                                } else {
                                    _bannerMessage.value = "${item.label}: ${result.summary}"
                                }
                            }
                            is UrlSyncResult.PageSnapshot -> {
                                sheetRepository.recordLinkedUrlCheck(
                                    linkId = item.id,
                                    status = LinkedUrlStatus.SYNCED,
                                    summary = result.summary,
                                    detectedPriceCents = result.priceCents,
                                    detectedQuantity = result.quantityHint,
                                )
                                _bannerMessage.value = "${item.label}: ${result.summary}"
                            }
                        }
                    },
                    onFailure = { err ->
                        val msg = err.localizedMessage ?: "Sync check failed."
                        sheetRepository.recordLinkedUrlCheck(
                            linkId = item.id,
                            status = LinkedUrlStatus.ERROR,
                            summary = msg.take(240),
                        )
                        _bannerMessage.value = "${item.label}: $msg"
                    },
                )
            } finally {
                _syncingUrlIds.update { it - item.id }
            }
        }
    }

    fun deleteLinkedUrl(linkId: String) {
        viewModelScope.launch {
            sheetRepository.deleteLinkedUrl(linkId).onSuccess {
                extraPagedUrls.update { existing -> existing.filterNot { it.id == linkId } }
            }
        }
    }

    fun notifyMessage(message: String) {
        _bannerMessage.value = message
    }

    private fun parseCents(raw: String): Long =
        raw.trim().replace("$", "").replace(",", "").toDoubleOrNull()
            ?.let { Math.round(it * 100.0) }
            ?.coerceIn(0L, 1_000_000_000L)
            ?: 0L

    private fun unwrapError(error: Throwable) {
        val fsErr = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (fsErr == null && error is CancellationException) throw error
    }
}
