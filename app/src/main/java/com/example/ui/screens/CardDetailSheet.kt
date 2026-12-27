package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import com.example.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.export.CsvAndShareExporter
import com.example.model.CardCategory
import com.example.model.CrossListingRecord
import com.example.model.ListingStatus
import com.example.model.MarketplacePlatform
import com.example.model.PriceSnapshot
import com.example.model.TradingCard
import com.example.model.formatUsdCents
import com.example.network.ApiCredentialsConfig
import com.example.ui.UiState
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.components.ChartPoint
import com.example.ui.components.PriceGrowthChart
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoralLoss
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardDetailPane(
    card: TradingCard,
    priceHistoryState: UiState<List<PriceSnapshot>>,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onRefreshLiveComps: () -> Unit,
    onSubmitManualComps: (ebayRaw: String, tcgRaw: String) -> Unit,
    onCrossListPlatform: (MarketplacePlatform) -> Unit,
    onUpdateStatus: (ListingStatus) -> Unit,
    onDeleteCard: () -> Unit,
    crossListingRecords: List<CrossListingRecord> = emptyList(),
    isCrossListing: Boolean = false,
    onOneClickCrossListAll: () -> Unit = {},
    onTagClick: (String) -> Unit = {},
    onOpenPhotoVault: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (showBackButton) {
        BackHandler(onBack = onBack)
    }

    val context = LocalContext.current
    var showCompsDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val historySnapshots = (priceHistoryState as? UiState.Success)?.data.orEmpty()
    val chartPoints = remember(card, historySnapshots) {
        if (historySnapshots.isNotEmpty()) {
            historySnapshots.map { ChartPoint(it.dateKey, it.medianPriceCents) }
        } else if (card.recentHistoryDates.size == card.recentHistoryCents.size && card.recentHistoryDates.isNotEmpty()) {
            card.recentHistoryDates.mapIndexed { idx, d -> ChartPoint(d, card.recentHistoryCents[idx]) }
        } else if (card.medianPriceCents > 0L) {
            listOf(ChartPoint("Current", card.medianPriceCents))
        } else {
            emptyList()
        }
    }

    val latestSnapshot = historySnapshots.lastOrNull()
    val isSports = card.category == CardCategory.SPORTS.label

    Column(modifier = modifier.fillMaxSize()) {
        if (showBackButton) {
            TopAppBar(
                title = { Text(card.title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("detail_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showDeleteConfirm = true }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete card", tint = CoralLoss)
                    }
                }
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Card Hero on Pure White Studio Frame + Standardized Description
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        CardWhiteStudioThumbnail(
                            localPath = card.imageLocalPath,
                            thumbnailBase64 = card.thumbnailBase64,
                            modifier = Modifier.width(120.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = card.title,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = card.formattedDescription,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = formatUsdCents(card.medianPriceCents),
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = EmeraldGain,
                            )
                            Text(
                                text = if (isSports) "eBay Last-10 Sold Median" else "5 eBay + 5 TCGPlayer Sold Median",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ListingStatus.entries.forEach { st ->
                                    FilterChip(
                                        selected = card.listingStatus == st.name,
                                        onClick = { onUpdateStatus(st) },
                                        label = { Text(st.name, style = MaterialTheme.typography.labelMedium) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = onOpenPhotoVault,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("detail_open_photo_vault_button"),
                            ) {
                                Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.photo_vault_button), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            // Tags
            if (card.tags.isNotEmpty()) {
                item {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        card.tags.forEach { tag ->
                            AssistChip(
                                onClick = { onTagClick(tag) },
                                label = { Text("#$tag", style = MaterialTheme.typography.labelMedium) },
                            )
                        }
                    }
                }
            }

            // Historical Price Growth Chart + Comp Controls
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
                                Text("Price Trend & Sold Comps", style = MaterialTheme.typography.titleMedium)
                                val delta = card.totalHistoryChangePercent()
                                Text(
                                    text = String.format(Locale.US, "Historical Δ %+.1f%%", delta),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (delta >= 0) EmeraldGain else CoralLoss,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showCompsDialog = true },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Log Comps", style = MaterialTheme.typography.labelMedium)
                                }
                                Button(
                                    onClick = onRefreshLiveComps,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Poll APIs", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        PriceGrowthChart(points = chartPoints, heightDp = 175)

                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = if (isSports) "eBay (Last 10)" else "eBay (Last 5)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = formatUsdCents(card.ebayMedianCents),
                                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    )
                                    if (latestSnapshot != null && latestSnapshot.ebaySalesCents.isNotEmpty()) {
                                        Text(
                                            text = latestSnapshot.ebaySalesCents.joinToString(", ") { formatUsdCents(it) },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            if (!isSports) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "TCGPlayer (Last 5)",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = formatUsdCents(card.tcgPlayerMedianCents),
                                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        )
                                        if (latestSnapshot != null && latestSnapshot.tcgPlayerSalesCents.isNotEmpty()) {
                                            Text(
                                                text = latestSnapshot.tcgPlayerSalesCents.joinToString(", ") { formatUsdCents(it) },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 12-Platform Cross-Listing Matrix
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("1-Click Direct API Cross-Listing", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Publish automatically to TCGPlayer, eBay, Mercari, Facebook Marketplace & Shopify in one click, or share to other apps",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))

                        Button(
                            onClick = onOneClickCrossListAll,
                            enabled = !isCrossListing,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("one_click_cross_list_all_button"),
                        ) {
                            if (isCrossListing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Publishing to Marketplaces...")
                            } else {
                                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (isSports) {
                                        "1-Click Cross-List (eBay, Mercari, FB & Shopify)"
                                    } else {
                                        "1-Click Cross-List (TCGPlayer, eBay, Mercari, FB)"
                                    }
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        val eligiblePlatforms = MarketplacePlatform.entries.filter {
                            if (isSports) it.supportsSports else it.supportsTcg
                        }
                        val recordsByPlatform = remember(crossListingRecords) {
                            crossListingRecords.associateBy { it.platform }
                        }

                        eligiblePlatforms.forEach { platform ->
                            val record = recordsByPlatform[platform.code]
                            val isListed = (platform.code in card.listedPlatforms) || (record?.status == "SYNCED")
                            val apiConfigured = platform.supportsDirectApi && ApiCredentialsConfig.isPlatformApiConfigured(platform)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    if (isListed) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Listed",
                                            tint = EmeraldGain,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(platform.displayName, style = MaterialTheme.typography.titleSmall)
                                            if (platform.supportsDirectApi) {
                                                Surface(
                                                    color = if (apiConfigured) EmeraldGain.copy(alpha = 0.14f) else CobaltPrimary.copy(alpha = 0.12f),
                                                    shape = RoundedCornerShape(6.dp),
                                                ) {
                                                    Text(
                                                        text = if (apiConfigured) "API Ready" else "API Secret",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (apiConfigured) EmeraldGain else CobaltPrimary,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = if (record != null && record.externalListingId.isNotBlank()) {
                                                "${record.status} • ID #${record.externalListingId}"
                                            } else {
                                                platform.subtitle
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (record?.status == "ERROR") CoralLoss else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            val extUrl = record?.externalUrl?.takeIf { it.isNotBlank() }
                                            if (extUrl == null || !CsvAndShareExporter.openExternalUrl(context, extUrl)) {
                                                CsvAndShareExporter.openExternalUrl(context, platform.webUrl)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "Open ${platform.displayName}",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            onCrossListPlatform(platform)
                                            if (!platform.supportsDirectApi) {
                                                runCatching {
                                                    context.startActivity(
                                                        CsvAndShareExporter.buildPlatformListingShareIntent(context, card, platform)
                                                    )
                                                }
                                            }
                                        },
                                        enabled = !isCrossListing,
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("crosslist_btn_${platform.code.lowercase()}"),
                                    ) {
                                        Icon(
                                            imageVector = if (platform.supportsDirectApi) Icons.Rounded.AutoAwesome else Icons.Rounded.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = when {
                                                platform.supportsDirectApi && isListed -> "Re-Sync"
                                                platform.supportsDirectApi -> "1-Click List"
                                                isListed -> "Re-Share"
                                                else -> "Share"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(48.dp)) }
        }
    }

    if (showCompsDialog) {
        ManualCompsDialog(
            isSports = isSports,
            onDismiss = { showCompsDialog = false },
            onSubmit = { ebay, tcg ->
                showCompsDialog = false
                onSubmitManualComps(ebay, tcg)
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Card") },
            text = { Text("Remove \"${card.title}\" and its historical price snapshots?") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDeleteCard()
                }) {
                    Text("Delete", color = CoralLoss)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ManualCompsDialog(
    isSports: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (ebayRaw: String, tcgRaw: String) -> Unit,
) {
    var ebayInput by remember { mutableStateOf("") }
    var tcgInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Calculate Exact Sold Median") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (isSports) {
                        "Enter up to 10 recent eBay sold prices (comma-separated) for this Sports card."
                    } else {
                        "Enter the last 5 eBay sold prices & last 5 TCGPlayer sold prices to compute the 10-transaction median."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = ebayInput,
                    onValueChange = { ebayInput = it },
                    label = { Text(if (isSports) "eBay Sold Prices (up to 10)" else "eBay Last 5 Sold ($)") },
                    placeholder = { Text("42.50, 44.00, 41.00, 45.00, 43.25") },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isSports) {
                    OutlinedTextField(
                        value = tcgInput,
                        onValueChange = { tcgInput = it },
                        label = { Text("TCGPlayer Last 5 Sold ($)") },
                        placeholder = { Text("39.99, 41.50, 40.00, 42.00, 41.25") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(ebayInput, tcgInput) }) {
                Text("Save Median Snapshot")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
