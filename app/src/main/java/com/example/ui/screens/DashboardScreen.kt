package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BatchLaunchAction
import com.example.model.BatchUploadUiState
import com.example.model.ListingStatus
import com.example.model.TradingCard
import com.example.model.formatUsdCents
import com.example.network.ApiCredentialsConfig
import com.example.ui.UiState
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.components.ChartPoint
import com.example.ui.components.MiniSparkline
import com.example.ui.components.PriceGrowthChart
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoralLoss
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale
import kotlin.math.abs

@Composable
fun DashboardScreen(
    cardsState: UiState<List<TradingCard>>,
    isBusySync: Boolean,
    onRunPriceSync: () -> Unit,
    onNavigateToScan: () -> Unit,
    onNavigateToSpreadsheet: () -> Unit,
    onSelectCard: (TradingCard) -> Unit,
    batchState: BatchUploadUiState = BatchUploadUiState(),
    onOpenBatchManager: (BatchLaunchAction) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedRangeDays by remember { mutableIntStateOf(30) }

    when (cardsState) {
        is UiState.Loading -> {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is UiState.Error -> {
            Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(16.dp),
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
            val cards = cardsState.data
            if (cards.isEmpty()) {
                EmptyDashboardState(
                    batchState = batchState,
                    onNavigateToScan = onNavigateToScan,
                    onOpenBatchManager = onOpenBatchManager,
                    modifier = modifier,
                )
                return
            }

            val metrics = remember(cards, selectedRangeDays) {
                computePortfolioMetrics(cards, selectedRangeDays)
            }

            LazyColumn(
                modifier = modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Portfolio Pulse",
                                style = MaterialTheme.typography.headlineMedium,
                            )
                            Text(
                                text = "Live 5+5 eBay & TCGPlayer median engine",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onRunPriceSync,
                            enabled = !isBusySync,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("dashboard_sync_prices_button"),
                        ) {
                            if (isBusySync) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Sync,
                                    contentDescription = "Sync daily prices",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Prices")
                        }
                    }
                }

                // Bulk Upload & Cross-Listing Batch Manager Card
                item(key = "dashboard_batch_manager_card") {
                    BatchManagerDashboardCard(
                        batchState = batchState,
                        onOpenBatchManager = onOpenBatchManager,
                    )
                }

                // Bento Metrics Grid
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KpiBentoCard(
                            label = "Portfolio Median",
                            value = formatUsdCents(metrics.totalPortfolioCents),
                            deltaText = String.format(
                                Locale.US,
                                "%+.1f%% today",
                                metrics.dailyChangePercent,
                            ),
                            isPositive = metrics.dailyChangePercent >= 0.0,
                            modifier = Modifier.weight(1f),
                        )
                        KpiBentoCard(
                            label = "Cross-Listings",
                            value = "${metrics.totalPlatformListings}",
                            deltaText = "${metrics.activeCardsCount} active cards",
                            isPositive = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Portfolio Historical Growth Chart
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        text = "Historical Growth",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "Daily aggregated median valuation",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(7 to "7D", 30 to "30D", 365 to "ALL").forEach { (days, label) ->
                                        FilterChip(
                                            selected = selectedRangeDays == days,
                                            onClick = { selectedRangeDays = days },
                                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            PriceGrowthChart(
                                points = metrics.chartPoints,
                                heightDp = 190,
                            )
                        }
                    }
                }

                // API & Daily Automation Status Strip
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = CobaltPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = buildString {
                                        append("AI Studio Ready • ")
                                        val liveApis = buildList {
                                            if (ApiCredentialsConfig.isEbayConfigured()) add("eBay")
                                            if (ApiCredentialsConfig.isTcgPlayerConfigured()) add("TCGPlayer")
                                            if (ApiCredentialsConfig.isMercariConfigured()) add("Mercari")
                                            if (ApiCredentialsConfig.isFacebookMarketplaceConfigured()) add("FB Marketplace")
                                            if (ApiCredentialsConfig.isShopifyConfigured()) add("Shopify")
                                        }
                                        if (liveApis.isEmpty()) {
                                            append("Add API keys in Secrets for live scraping")
                                        } else {
                                            append("Connected: ${liveApis.joinToString(", ")}")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onNavigateToSpreadsheet,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Spreadsheet", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // Top Movers Row
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Top Cards & Market Movers",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "${cards.size} total",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                item {
                    val topMovers = remember(cards) {
                        cards.sortedByDescending { abs(it.dailyChangePercent()) * 1000.0 + it.medianPriceCents }
                            .take(10)
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(topMovers, key = { it.id }) { card ->
                            TopMoverCard(
                                card = card,
                                onClick = { onSelectCard(card) },
                            )
                        }
                    }
                }

                // Recent Inventory Quick List
                item {
                    Text(
                        text = "Recent Studio Uploads",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                items(cards.take(6), key = { "recent_${it.id}" }) { card ->
                    RecentCardRow(
                        card = card,
                        onClick = { onSelectCard(card) },
                    )
                }

                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }
}

@Composable
private fun BatchManagerDashboardCard(
    batchState: BatchUploadUiState,
    onOpenBatchManager: (BatchLaunchAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            MaterialTheme.colorScheme.surface,
        )
    )
    val isActive = batchState.hasActiveBatch
    val isRunning = batchState.inFlightCount > 0 || batchState.isPublishing

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = if (isActive) 0.45f else 0.22f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable { onOpenBatchManager(BatchLaunchAction.NONE) }
            .testTag("dashboard_batch_manager_card"),
    ) {
        Column(
            modifier = Modifier
                .background(gradient)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.BurstMode,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.batch_dashboard_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isActive) {
                                when {
                                    batchState.isPublishing -> stringResource(
                                        R.string.batch_action_publishing,
                                        batchState.publishCompletedCount,
                                        batchState.publishTotalCount,
                                    )
                                    batchState.inFlightCount > 0 -> pluralStringResource(
                                        R.plurals.batch_subtitle_processing,
                                        batchState.inFlightCount,
                                        batchState.inFlightCount,
                                        batchState.readyCount,
                                    )
                                    batchState.isAllPublished -> pluralStringResource(
                                        R.plurals.batch_subtitle_published,
                                        batchState.publishedCount,
                                        batchState.publishedCount,
                                    )
                                    else -> pluralStringResource(
                                        R.plurals.batch_subtitle_counts,
                                        batchState.totalCount,
                                        batchState.totalCount,
                                        batchState.readyCount,
                                    )
                                }
                            } else {
                                stringResource(R.string.batch_dashboard_subtitle)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (isActive) {
                    val previews = remember(batchState.items) {
                        batchState.items.filter { it.isImageProcessed }.take(4)
                    }
                    if (previews.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        val stackWidth = 28.dp + ((previews.size - 1) * 14).dp
                        Box(
                            modifier = Modifier
                                .width(stackWidth)
                                .height(38.dp),
                        ) {
                            previews.forEachIndexed { index, item ->
                                CardWhiteStudioThumbnail(
                                    localPath = item.localStudioPath,
                                    thumbnailBase64 = item.thumbnailBase64,
                                    modifier = Modifier
                                        .width(28.dp)
                                        .offset(x = (index * 14).dp),
                                )
                            }
                        }
                    }
                }
            }

            if (isRunning) {
                val progress = if (batchState.isPublishing && batchState.publishTotalCount > 0) {
                    batchState.publishCompletedCount.toFloat() / batchState.publishTotalCount.toFloat()
                } else {
                    batchState.processedFraction
                }
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isActive) {
                    Button(
                        onClick = { onOpenBatchManager(BatchLaunchAction.NONE) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(48.dp)
                            .testTag("dashboard_review_batch_button"),
                    ) {
                        Icon(Icons.Rounded.BurstMode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.batch_action_review_count, batchState.totalCount),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalButton(
                        onClick = { onOpenBatchManager(BatchLaunchAction.PICK_MULTIPLE) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(0.9f)
                            .height(48.dp)
                            .testTag("dashboard_batch_add_more_button"),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.batch_action_add_more),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Button(
                        onClick = { onOpenBatchManager(BatchLaunchAction.SNAP_BATCH) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dashboard_snap_batch_button"),
                    ) {
                        Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.batch_action_snap),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalButton(
                        onClick = { onOpenBatchManager(BatchLaunchAction.PICK_MULTIPLE) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dashboard_upload_batch_button"),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.batch_action_upload_multi),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDashboardState(
    batchState: BatchUploadUiState,
    onNavigateToScan: () -> Unit,
    onOpenBatchManager: (BatchLaunchAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_empty_vault),
                    contentDescription = stringResource(R.string.cd_empty_vault),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Fit,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Your Card Vault Is Ready",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Snap or upload your first card. CardSync crops it onto pure white, writes the description with Gemini AI, prices it via eBay & TCGPlayer medians, and prepares cross-listings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = onNavigateToScan,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("empty_dashboard_scan_button"),
                ) {
                    Icon(Icons.Rounded.AddAPhoto, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan or Upload First Card")
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = { onOpenBatchManager(BatchLaunchAction.NONE) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("empty_dashboard_batch_button"),
                ) {
                    Icon(Icons.Rounded.BurstMode, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (batchState.hasActiveBatch) {
                            stringResource(R.string.batch_action_review_count, batchState.totalCount)
                        } else {
                            stringResource(R.string.batch_action_open_empty)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun KpiBentoCard(
    label: String,
    value: String,
    deltaText: String,
    isPositive: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isPositive) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                    contentDescription = null,
                    tint = if (isPositive) EmeraldGain else CoralLoss,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isPositive) EmeraldGain else CoralLoss,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TopMoverCard(
    card: TradingCard,
    onClick: () -> Unit,
) {
    val pct = card.dailyChangePercent()
    val isUp = pct >= 0.0
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .width(172.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CardWhiteStudioThumbnail(
                    localPath = card.imageLocalPath,
                    thumbnailBase64 = card.thumbnailBase64,
                    modifier = Modifier.width(46.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = card.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${card.releaseYear} ${card.cardSet}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            MiniSparkline(
                values = card.recentHistoryCents.ifEmpty { listOf(card.medianPriceCents) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatUsdCents(card.medianPriceCents),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = String.format(Locale.US, "%+.1f%%", pct),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isUp) EmeraldGain else CoralLoss,
                )
            }
        }
    }
}

@Composable
private fun RecentCardRow(
    card: TradingCard,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardWhiteStudioThumbnail(
                localPath = card.imageLocalPath,
                thumbnailBase64 = card.thumbnailBase64,
                modifier = Modifier.width(48.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.formattedDescription.ifBlank { card.title },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = card.category,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = "${card.listedPlatforms.size} platforms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatUsdCents(card.medianPriceCents),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = "Ask ${formatUsdCents(card.listedPriceCents)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class PortfolioMetrics(
    val totalPortfolioCents: Long,
    val dailyChangePercent: Double,
    val totalPlatformListings: Int,
    val activeCardsCount: Int,
    val chartPoints: List<ChartPoint>,
)

private fun computePortfolioMetrics(cards: List<TradingCard>, rangeDays: Int): PortfolioMetrics {
    val active = cards.filter { it.listingStatus != ListingStatus.SOLD.name }
    val totalCents = active.sumOf { it.medianPriceCents * it.quantity.coerceAtLeast(1L) }
    val prevCents = active.sumOf {
        val prev = if (it.previousMedianCents > 0L) it.previousMedianCents else it.medianPriceCents
        prev * it.quantity.coerceAtLeast(1L)
    }
    val deltaPct = if (prevCents > 0L) ((totalCents - prevCents).toDouble() / prevCents.toDouble()) * 100.0 else 0.0
    val totalListings = cards.sumOf { it.listedPlatforms.size }

    // Aggregate daily history across cards by dateKey
    val dateTotals = sortedMapOf<String, Long>()
    for (card in active) {
        val qty = card.quantity.coerceAtLeast(1L)
        if (card.recentHistoryDates.isNotEmpty() && card.recentHistoryDates.size == card.recentHistoryCents.size) {
            card.recentHistoryDates.forEachIndexed { idx, date ->
                dateTotals[date] = (dateTotals[date] ?: 0L) + (card.recentHistoryCents[idx] * qty)
            }
        }
    }

    val allPoints = if (dateTotals.isNotEmpty()) {
        dateTotals.entries.map { ChartPoint(it.key, it.value) }
    } else {
        listOf(ChartPoint("Today", totalCents))
    }

    val sliced = if (allPoints.size > rangeDays) allPoints.takeLast(rangeDays) else allPoints

    return PortfolioMetrics(
        totalPortfolioCents = totalCents,
        dailyChangePercent = deltaPct,
        totalPlatformListings = totalListings,
        activeCardsCount = active.size,
        chartPoints = sliced,
    )
}
