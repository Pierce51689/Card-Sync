package com.example.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.model.CardCategory
import com.example.model.TradingCard
import com.example.model.formatUsdCents
import com.example.ui.UiState
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.InkMuted
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioWhite
import com.example.util.SafeFileReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class CollectionSummary(
    val totalValueCents: Long,
    val totalCostBasisCents: Long,
    val totalCardCount: Long,
    val uniqueCount: Int,
    val averageValueCents: Long,
) {
    val netGainCents: Long get() = totalValueCents - totalCostBasisCents
    val hasCostBasis: Boolean get() = totalCostBasisCents > 0L

    companion object {
        fun compute(cards: List<TradingCard>): CollectionSummary {
            var totalVal = 0L
            var totalCost = 0L
            var totalQty = 0L
            for (card in cards) {
                val qty = card.quantity.coerceAtLeast(1L)
                val unitPrice = card.displayUnitPriceCents()
                totalVal += unitPrice * qty
                totalCost += card.costBasisCents.coerceAtLeast(0L) * qty
                totalQty += qty
            }
            val avg = if (totalQty > 0L) totalVal / totalQty else 0L
            return CollectionSummary(
                totalValueCents = totalVal,
                totalCostBasisCents = totalCost,
                totalCardCount = totalQty,
                uniqueCount = cards.size,
                averageValueCents = avg,
            )
        }
    }
}

fun TradingCard.displayUnitPriceCents(): Long =
    listedPriceCents.takeIf { it > 0L } ?: medianPriceCents.coerceAtLeast(0L)

private enum class CollectionSort(val label: String) {
    NEWEST("Newest"),
    HIGHEST("Highest $"),
    LOWEST("Lowest $"),
    NAME("A–Z"),
}

@Composable
fun CollectionScreen(
    cardsState: UiState<List<TradingCard>>,
    hasMoreCards: Boolean,
    isLoadingMoreCards: Boolean,
    onLoadMoreCards: () -> Unit,
    onNavigateToScan: () -> Unit,
    onOpenInSpreadsheet: (TradingCard) -> Unit,
    onDeleteCard: (String) -> Unit,
    onNotifyMessage: (String) -> Unit,
    serverTotalCards: Long? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSortName by rememberSaveable { mutableStateOf(CollectionSort.NEWEST.name) }
    var previewCard by remember { mutableStateOf<TradingCard?>(null) }

    val selectedSort = remember(selectedSortName) {
        CollectionSort.entries.firstOrNull { it.name == selectedSortName } ?: CollectionSort.NEWEST
    }

    val allCards = remember(cardsState) {
        (cardsState as? UiState.Success)?.data.orEmpty()
    }
    val summary = remember(allCards) { CollectionSummary.compute(allCards) }

    val displayedCards = remember(allCards, searchQuery, selectedCategory, selectedSort) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val filtered = allCards.filter { card ->
            val matchesCat = selectedCategory == null || card.category.equals(selectedCategory, ignoreCase = true)
            if (!matchesCat) return@filter false
            if (q.isEmpty()) return@filter true
            card.title.lowercase(Locale.US).contains(q) ||
                card.characterOrPlayer.lowercase(Locale.US).contains(q) ||
                card.cardSet.lowercase(Locale.US).contains(q) ||
                card.formattedDescription.lowercase(Locale.US).contains(q) ||
                card.sku.lowercase(Locale.US).contains(q) ||
                card.tags.any { it.lowercase(Locale.US).contains(q) }
        }
        when (selectedSort) {
            CollectionSort.NEWEST -> filtered
            CollectionSort.HIGHEST -> filtered.sortedByDescending { it.displayUnitPriceCents() }
            CollectionSort.LOWEST -> filtered.sortedBy { it.displayUnitPriceCents() }
            CollectionSort.NAME -> filtered.sortedBy { it.title.lowercase(Locale.US) }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 164.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .widthIn(max = 1200.dp)
                .fillMaxSize()
                .testTag("collection_grid"),
        ) {
            // Header
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.collection_title),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = stringResource(R.string.collection_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (allCards.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        CsvAndShareExporter.exportInventoryXlsxShareIntent(
                                            context = context,
                                            cards = allCards,
                                        )
                                    }
                                    res.fold(
                                        onSuccess = { intent -> runCatching { context.startActivity(intent) } },
                                        onFailure = { err ->
                                            onNotifyMessage(err.localizedMessage ?: "Export failed.")
                                        },
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("collection_export_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileDownload,
                                contentDescription = stringResource(R.string.cd_collection_export),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.collection_export_all))
                        }
                    }
                }
            }

            // Total Collection Value Hero Card
            item(span = { GridItemSpan(maxLineSpan) }) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primary,
                    tonalElevation = 4.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collection_total_card"),
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primary,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.84f),
                                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.72f),
                                    ),
                                ),
                            )
                            .padding(20.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column {
                                    Text(
                                        text = stringResource(R.string.collection_total_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = formatUsdCents(summary.totalValueCents),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.testTag("collection_total_value_text"),
                                    )
                                }
                                Surface(
                                    onClick = onNavigateToScan,
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f)),
                                    modifier = Modifier.testTag("collection_add_card_button"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AddAPhoto,
                                            contentDescription = stringResource(R.string.cd_collection_add_card),
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Snap",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CollectionHeroStat(
                                    label = stringResource(R.string.collection_stat_cards),
                                    value = summary.totalCardCount.toString(),
                                    modifier = Modifier.weight(1f),
                                )
                                CollectionHeroStat(
                                    label = stringResource(R.string.collection_stat_unique),
                                    value = (serverTotalCards?.coerceAtLeast(summary.uniqueCount.toLong())
                                        ?: summary.uniqueCount.toLong()).toString(),
                                    modifier = Modifier.weight(1f),
                                )
                                CollectionHeroStat(
                                    label = stringResource(R.string.collection_stat_average),
                                    value = formatUsdCents(summary.averageValueCents),
                                    modifier = Modifier.weight(1.2f),
                                )
                                if (summary.hasCostBasis) {
                                    val sign = if (summary.netGainCents >= 0L) "+" else ""
                                    CollectionHeroStat(
                                        label = stringResource(R.string.collection_stat_gain),
                                        value = "$sign${formatUsdCents(summary.netGainCents)}",
                                        modifier = Modifier.weight(1.2f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Loading / Error / Empty / Controls
            when (cardsState) {
                is UiState.Loading -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
                is UiState.Error -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = cardsState.message,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
                is UiState.Success -> {
                    if (allCards.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CollectionsBookmark,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(48.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.collection_empty_title),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = stringResource(R.string.collection_empty_body),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Button(
                                        onClick = onNavigateToScan,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .height(50.dp)
                                            .testTag("collection_empty_snap_button"),
                                    ) {
                                        Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.collection_empty_cta))
                                    }
                                }
                            }
                        }
                    } else {
                        // Search & Filters
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(stringResource(R.string.collection_search_hint)) },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("collection_search_input"),
                                )

                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    item {
                                        FilterChip(
                                            selected = selectedCategory == null,
                                            onClick = { selectedCategory = null },
                                            label = { Text("All") },
                                        )
                                    }
                                    items(CardCategory.entries) { cat ->
                                        FilterChip(
                                            selected = selectedCategory == cat.label,
                                            onClick = {
                                                selectedCategory = if (selectedCategory == cat.label) null else cat.label
                                            },
                                            label = { Text(cat.label) },
                                        )
                                    }
                                    items(CollectionSort.entries) { sort ->
                                        FilterChip(
                                            selected = selectedSort == sort,
                                            onClick = { selectedSortName = sort.name },
                                            label = { Text(sort.label) },
                                        )
                                    }
                                }
                            }
                        }

                        if (displayedCards.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = stringResource(R.string.collection_filter_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 24.dp),
                                )
                            }
                        } else {
                            items(displayedCards, key = { it.id }) { card ->
                                CollectionCardTile(
                                    card = card,
                                    onClick = { previewCard = card },
                                    onShare = {
                                        val intent = CsvAndShareExporter.buildListingPackageShareIntent(
                                            context = context,
                                            title = card.title,
                                            priceCents = card.displayUnitPriceCents(),
                                            condition = card.condition,
                                            description = card.formattedDescription,
                                            tags = card.tags,
                                            imageLocalPath = card.imageLocalPath,
                                        )
                                        runCatching { context.startActivity(intent) }
                                    },
                                )
                            }
                        }

                        if (hasMoreCards) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OutlinedButton(
                                        onClick = onLoadMoreCards,
                                        enabled = !isLoadingMoreCards,
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        if (isLoadingMoreCards) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        Text(stringResource(R.string.collection_load_more))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    previewCard?.let { card ->
        CollectionCardDetailDialog(
            card = card,
            onDismiss = { previewCard = null },
            onShare = {
                val intent = CsvAndShareExporter.buildListingPackageShareIntent(
                    context = context,
                    title = card.title,
                    priceCents = card.displayUnitPriceCents(),
                    condition = card.condition,
                    description = card.formattedDescription,
                    tags = card.tags,
                    imageLocalPath = card.imageLocalPath,
                )
                runCatching { context.startActivity(intent) }
            },
            onSavePhoto = {
                scope.launch {
                    val file = card.imageLocalPath.takeIf { it.isNotBlank() }?.let(::File)
                    if (file == null || !file.exists()) {
                        onNotifyMessage("Local studio photo file is not stored on this device.")
                        return@launch
                    }
                    val slug = card.characterOrPlayer.ifBlank { "card" }
                        .replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_').take(32)
                    val res = withContext(Dispatchers.IO) {
                        SafeFileReader.saveImageToDevicePhotos(
                            context = context,
                            sourceFile = file,
                            displayName = "CardSync_${slug}_${System.currentTimeMillis()}.png",
                            mimeType = "image/png",
                        )
                    }
                    res.fold(
                        onSuccess = { onNotifyMessage("Saved photo to Photos/CardSync") },
                        onFailure = { onNotifyMessage(it.localizedMessage ?: "Unable to save photo.") },
                    )
                }
            },
            onOpenInSpreadsheet = {
                previewCard = null
                onOpenInSpreadsheet(card)
            },
            onDelete = {
                previewCard = null
                onDeleteCard(card.id)
            },
        )
    }
}

@Composable
private fun CollectionHeroStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.onPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CollectionCardTile(
    card: TradingCard,
    onClick: () -> Unit,
    onShare: () -> Unit,
) {
    val unitPriceCents = card.displayUnitPriceCents()
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("collection_card_${card.id}"),
    ) {
        Column {
            // Perfect White-BG Studio Photo + Price Overlay Badge
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.82f)
                    .background(StudioWhite),
                contentAlignment = Alignment.Center,
            ) {
                CollectionCardImage(
                    imageLocalPath = card.imageLocalPath,
                    thumbnailBase64 = card.thumbnailBase64,
                    contentDescription = card.title,
                    modifier = Modifier.fillMaxSize().padding(6.dp),
                )

                // Price pill pinned bottom-left
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = EmeraldGain,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                ) {
                    Text(
                        text = formatUsdCents(unitPriceCents),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = StudioWhite,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }

                // Qty badge if > 1
                if (card.quantity > 1L) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = "×${card.quantity}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            // Embedded Title + Description + Share Icon
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = card.title.ifBlank { card.characterOrPlayer.ifBlank { "Trading Card" } },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = card.formattedDescription.ifBlank {
                        "${card.characterOrPlayer} ${card.releaseYear} ${card.cardSet} • ${card.condition}".trim()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = card.condition,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.testTag("collection_share_${card.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.cd_collection_share_card),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionCardImage(
    imageLocalPath: String,
    thumbnailBase64: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val localFile = remember(imageLocalPath) {
        imageLocalPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
    }
    if (localFile != null) {
        AsyncImage(
            model = localFile,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.High,
            modifier = modifier,
        )
    } else {
        val decodedThumb = remember(thumbnailBase64) {
            if (thumbnailBase64.isBlank()) null
            else runCatching {
                val bytes = Base64.decode(thumbnailBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        if (decodedThumb != null) {
            Image(
                bitmap = decodedThumb,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = modifier,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.CollectionsBookmark,
                contentDescription = contentDescription,
                tint = InkMuted,
                modifier = Modifier.size(40.dp),
            )
        }
    }
}

@Composable
private fun CollectionCardDetailDialog(
    card: TradingCard,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSavePhoto: () -> Unit,
    onOpenInSpreadsheet: () -> Unit,
    onDelete: () -> Unit,
) {
    val unitPrice = card.displayUnitPriceCents()
    val totalLineValue = unitPrice * card.quantity.coerceAtLeast(1L)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.92f)
                .testTag("collection_detail_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = card.title.ifBlank { card.characterOrPlayer },
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StudioWhite,
                    border = BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.9f)
                        .clip(RoundedCornerShape(16.dp)),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(12.dp)) {
                        CollectionCardImage(
                            imageLocalPath = card.imageLocalPath,
                            thumbnailBase64 = card.thumbnailBase64,
                            contentDescription = card.title,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = formatUsdCents(unitPrice),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = EmeraldGain,
                        )
                        if (card.quantity > 1L) {
                            Text(
                                text = "Qty ${card.quantity} • Total ${formatUsdCents(totalLineValue)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = "${card.condition} • ${card.category}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                AnimatedVisibility(visible = card.formattedDescription.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = card.formattedDescription,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onShare,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                    OutlinedButton(
                        onClick = onSavePhoto,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Photo")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onOpenInSpreadsheet) {
                        Icon(Icons.Rounded.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open in Sheet")
                    }
                    TextButton(onClick = onDelete) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Remove", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
