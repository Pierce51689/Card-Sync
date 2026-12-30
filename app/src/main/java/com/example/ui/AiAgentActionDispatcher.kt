package com.example.ui

import android.content.Context
import com.example.ai.AgentAction
import com.example.export.CsvAndShareExporter
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.LinkedInventoryUrl
import com.example.model.ListingStatus
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.spreadsheet.WorkbookEvaluator
import com.example.spreadsheet.parseCellRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Executes validated one-tap [AgentAction]s returned by the multi-LLM AI Agent Dash
 * against live CardSync state, Firestore-backed ViewModels, and native `.xlsx` exports.
 */
fun dispatchAgentAction(
    action: AgentAction,
    context: Context,
    scope: CoroutineScope,
    currentUserId: String,
    allCards: List<TradingCard>,
    filteredCards: List<TradingCard>,
    selectedCard: TradingCard?,
    sheetConfig: SheetWorkspaceConfig,
    linkedUrls: List<LinkedInventoryUrl>,
    cardSyncViewModel: CardSyncViewModel,
    sheetViewModel: SpreadsheetViewModel,
    onNavigateTabName: (String) -> Boolean,
    onOpenBatchManager: () -> Unit,
): Boolean = when (action) {
    is AgentAction.SetCellFormula -> {
        val coord = parseCellRef(action.cellRef)
        val columns = WorkbookEvaluator.buildColumns(sheetConfig)
        val col = coord?.let { columns.getOrNull(it.col) }
        if (coord != null && coord.row < 2) {
            sheetViewModel.notifyMessage("Row 1 is the header row. Choose row 2 or lower for ${action.cellRef}.")
            false
        } else {
            val targetCard = coord?.let { filteredCards.getOrNull(it.row - 2) } ?: selectedCard
            val rowNum = coord?.row ?: 2
            if (coord == null || col == null || targetCard == null) {
                sheetViewModel.notifyMessage("Add or select a card row in the Spreadsheet before setting ${action.cellRef}.")
                false
            } else {
                sheetViewModel.commitCellEdit(targetCard, col, rowNum, action.formula)
                sheetViewModel.notifyMessage("Applied ${action.formula} to ${action.cellRef}.")
                true
            }
        }
    }
    is AgentAction.UpdateCardDescription -> {
        if (selectedCard == null) {
            sheetViewModel.notifyMessage("Select a card first to apply the description.")
            false
        } else {
            sheetViewModel.updateCardFromAgent(
                card = selectedCard,
                description = action.description,
                successMessage = "Updated description for ${selectedCard.title}.",
            )
            true
        }
    }
    is AgentAction.UpdateCardPricing -> {
        if (selectedCard == null) {
            sheetViewModel.notifyMessage("Select a card first to update pricing.")
            false
        } else {
            sheetViewModel.updateCardFromAgent(
                card = selectedCard,
                askCents = action.askDollars?.toRoundedCents(),
                costCents = action.costDollars?.toRoundedCents(),
                medianCents = action.medianDollars?.toRoundedCents(),
                successMessage = "Updated pricing for ${selectedCard.title}.",
            )
            true
        }
    }
    is AgentAction.AddCardRow -> {
        val card = TradingCard(
            userId = currentUserId,
            title = action.title,
            characterOrPlayer = action.character,
            cardSet = action.cardSet,
            releaseYear = action.year.coerceIn(1850L, 2100L),
            cardNumber = action.cardNumber,
            condition = CardCondition.fromLabel(action.condition).label,
            category = CardCategory.fromLabel(action.category).label,
            sportOrGame = action.game,
            formattedDescription = action.description,
            tags = action.tags,
            quantity = action.qty.coerceIn(0L, 100_000L),
            costBasisCents = action.costDollars.toRoundedCents(),
            listedPriceCents = action.askDollars.toRoundedCents(),
            medianPriceCents = action.askDollars.toRoundedCents(),
            listingStatus = ListingStatus.DRAFT.name,
        )
        sheetViewModel.addCardFromAgent(card)
        true
    }
    is AgentAction.AddLinkedUrl -> {
        sheetViewModel.addOrUpdateLinkedUrl(label = action.label, url = action.url)
        true
    }
    is AgentAction.RunPriceSync -> {
        cardSyncViewModel.runGlobalMarketPriceSync()
        true
    }
    is AgentAction.ExportXlsx -> {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                CsvAndShareExporter.exportInventoryXlsxShareIntent(
                    context = context,
                    cards = allCards,
                    config = sheetConfig,
                    linkedUrls = linkedUrls,
                )
            }
            res.fold(
                onSuccess = { intent ->
                    runCatching { context.startActivity(intent) }
                        .onFailure { sheetViewModel.notifyMessage("No app available to share .xlsx file.") }
                },
                onFailure = { sheetViewModel.notifyMessage(it.localizedMessage ?: "Export failed.") },
            )
        }
        true
    }
    is AgentAction.NavigateTab -> onNavigateTabName(action.tabName)
    is AgentAction.OpenBatchManager -> {
        onOpenBatchManager()
        true
    }
}

private fun Double.toRoundedCents(): Long =
    if (!isFinite() || this <= 0.0) 0L else Math.round(this * 100.0).coerceIn(0L, 1_000_000_000L)
