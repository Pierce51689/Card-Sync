package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.model.CrossListingRecord
import com.example.model.MarketplacePlatform
import com.example.model.PhotoCloudProvider
import com.example.model.TradingCard
import com.example.model.UserProfile
import com.example.network.ApiCredentialsConfig
import com.example.network.EbayBusinessPoliciesLookup
import com.example.network.EbayBusinessPolicyEntry
import com.example.ui.UiState
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlatformsScreen(
    cardsState: UiState<List<TradingCard>>,
    crossListingsState: UiState<List<CrossListingRecord>>,
    userProfileState: UiState<UserProfile?>,
    userEmail: String,
    isBusySync: Boolean,
    onImportFromShopify: () -> Unit,
    onToggleDailySync: (Boolean) -> Unit,
    onFilterByPlatform: (MarketplacePlatform) -> Unit,
    onSignOut: () -> Unit,
    onCrossListAllInventory: (List<TradingCard>) -> Unit = {},
    ebayPoliciesState: UiState<EbayBusinessPoliciesLookup>? = null,
    onFetchEbayPolicies: () -> Unit = {},
    onDismissEbayPolicies: () -> Unit = {},
    onNotifyMessage: (String) -> Unit = {},
    onOpenPhotoVault: (PhotoCloudProvider) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cards = (cardsState as? UiState.Success)?.data.orEmpty()
    val crossListings = (crossListingsState as? UiState.Success)?.data.orEmpty()
    val profile = (userProfileState as? UiState.Success)?.data
    val dailyEnabled = profile?.dailySyncEnabled ?: true
    val ebayPoliciesConfigured = ApiCredentialsConfig.isConfiguredPolicyId(ApiCredentialsConfig.ebayFulfillmentPolicyId) &&
        ApiCredentialsConfig.isConfiguredPolicyId(ApiCredentialsConfig.ebayPaymentPolicyId) &&
        ApiCredentialsConfig.isConfiguredPolicyId(ApiCredentialsConfig.ebayReturnPolicyId)

    LazyColumn(
        modifier = modifier
            .widthIn(max = 820.dp)
            .fillMaxSize(),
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
                    Text("Store & Marketplaces", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = userEmail.ifBlank { "Authenticated Seller" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("sign_out_button"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sign Out")
                }
            }
        }

        // Shopify Store Sync Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Storefront, contentDescription = null, tint = EmeraldGain)
                        Spacer(Modifier.width(8.dp))
                        Text("Shopify Store Bridge", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = if (ApiCredentialsConfig.isShopifyConfigured()) {
                            "Connected to ${ApiCredentialsConfig.shopifyDomain}. Pull store products into your CardSync spreadsheet or push new scans directly."
                        } else {
                            "Set SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN in AI Studio Secrets to import products directly from your Shopify store and push cross-listed cards."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onImportFromShopify,
                        enabled = !isBusySync,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("import_shopify_button"),
                    ) {
                        if (isBusySync) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Import Inventory from Shopify Store")
                    }
                    OutlinedButton(
                        onClick = { onCrossListAllInventory(cards) },
                        enabled = !isBusySync && cards.isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("platforms_bulk_crosslist_button"),
                    ) {
                        Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("1-Click Cross-List Inventory to All Direct APIs")
                    }
                }
            }
        }

        // Daily Price Sync + Secrets Status
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = CobaltPrimary)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Daily Auto-Price Trend Sync", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Background daily refresh of last 5 eBay + 5 TCGPlayer (or 10 eBay Sports) sold medians",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = dailyEnabled,
                            onCheckedChange = onToggleDailySync,
                        )
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("API Secrets Status (Configured via AI Studio Secrets)", style = MaterialTheme.typography.labelLarge)
                            }
                            ApiStatusLine("Firebase AI Logic (Gemini 3.8 Flash)", true)
                            ApiStatusLine("Shopify Admin API", ApiCredentialsConfig.isShopifyConfigured())
                            ApiStatusLine("eBay Browse & Sell Inventory API", ApiCredentialsConfig.isEbayConfigured())
                            ApiStatusLine(
                                label = stringResource(R.string.ebay_policy_status_label),
                                connected = ebayPoliciesConfigured,
                                fallbackText = stringResource(R.string.ebay_policy_status_auto),
                            )
                            ApiStatusLine("TCGPlayer Store Inventory API", ApiCredentialsConfig.isTcgPlayerConfigured())
                            ApiStatusLine("Mercari Direct Listing API", ApiCredentialsConfig.isMercariConfigured())
                            ApiStatusLine("Facebook Marketplace Catalog API", ApiCredentialsConfig.isFacebookMarketplaceConfigured())
                            ApiStatusLine(
                                label = "Google Photos Library API",
                                connected = ApiCredentialsConfig.isGooglePhotosConfigured(),
                                fallbackText = "Authorize in Sync",
                            )
                            ApiStatusLine(
                                label = "OneDrive Photos (Microsoft Graph)",
                                connected = ApiCredentialsConfig.isOnedriveConfigured(),
                                fallbackText = "Token / Files",
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.ebay_policy_help_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onFetchEbayPolicies,
                                    enabled = ebayPoliciesState !is UiState.Loading,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("fetch_ebay_policies_button"),
                                ) {
                                    if (ebayPoliciesState is UiState.Loading) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(6.dp))
                                    } else {
                                        Icon(Icons.Rounded.Policy, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(stringResource(R.string.ebay_policy_fetch_button), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { CsvAndShareExporter.openExternalUrl(context, "https://www.ebay.com/sellerhub") },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("open_ebay_seller_hub_button"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_ebay_seller_hub),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.ebay_seller_hub_button), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { CsvAndShareExporter.openExternalUrl(context, "https://www.facebook.com/marketplace") },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("open_fb_marketplace_button"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_fb_marketplace),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.quick_link_fb_marketplace), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { CsvAndShareExporter.openExternalUrl(context, "https://claude.ai") },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("open_claude_portal_button"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_claude_portal),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.quick_link_claude), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { CsvAndShareExporter.openExternalUrl(context, "https://grok.com") },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("open_grok_portal_button"),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = stringResource(R.string.cd_open_grok_portal),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.quick_link_grok), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cloud & Device Photos Hub (Google Photos, Device Photos, iCloud, OneDrive)
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CloudSync, contentDescription = null, tint = CobaltPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.photo_vault_title), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = stringResource(R.string.photo_vault_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PhotoCloudProvider.entries.forEach { provider ->
                            OutlinedButton(
                                onClick = { onOpenPhotoVault(provider) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("platforms_open_photo_${provider.code.lowercase()}"),
                            ) {
                                Text(provider.displayName)
                            }
                        }
                    }
                }
            }
        }

        // 12 Supported Trading Card Platforms Directory
        item {
            Text(
                text = "12 Supported Trading Card Platforms (${crossListings.size} total cross-lists)",
                style = MaterialTheme.typography.titleMedium,
            )
        }

        items(MarketplacePlatform.entries, key = { it.code }) { platform ->
            val countOnPlatform = cards.count { platform.code in it.listedPlatforms }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(platform.displayName, style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = if (platform.supportsDirectApi) {
                                    CobaltPrimary.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = if (platform.supportsDirectApi) "REST API" else "Share & Link",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (platform.supportsDirectApi) CobaltPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = "${platform.subtitle} • $countOnPlatform card(s) listed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (countOnPlatform > 0) {
                            OutlinedButton(
                                onClick = { onFilterByPlatform(platform) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "$countOnPlatform",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            onClick = {
                                if (!CsvAndShareExporter.openExternalUrl(context, platform.webUrl)) {
                                    onNotifyMessage("No browser available to open ${platform.displayName}.")
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = "Open ${platform.displayName}",
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }

    if (ebayPoliciesState != null && ebayPoliciesState !is UiState.Loading) {
        val copiedMsgTemplate = stringResource(R.string.ebay_policy_copied)
        EbayPoliciesDialog(
            state = ebayPoliciesState,
            onCopyPolicyId = { id ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("eBay Policy ID", id))
                onNotifyMessage(String.format(copiedMsgTemplate, id))
            },
            onDismiss = onDismissEbayPolicies,
        )
    }
}

@Composable
private fun ApiStatusLine(
    label: String,
    connected: Boolean,
    fallbackText: String = "Set in Secrets",
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (connected) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "Connected",
                    tint = EmeraldGain,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Ready", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = EmeraldGain)
            } else {
                Text(
                    fallbackText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EbayPoliciesDialog(
    state: UiState<EbayBusinessPoliciesLookup>,
    onCopyPolicyId: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ebay_policy_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state) {
                    is UiState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    is UiState.Success -> {
                        val lookup = state.data
                        PolicySection(
                            heading = "EBAY_FULFILLMENT_POLICY_ID",
                            entries = lookup.fulfillmentPolicies,
                            onCopy = onCopyPolicyId,
                        )
                        PolicySection(
                            heading = "EBAY_PAYMENT_POLICY_ID",
                            entries = lookup.paymentPolicies,
                            onCopy = onCopyPolicyId,
                        )
                        PolicySection(
                            heading = "EBAY_RETURN_POLICY_ID",
                            entries = lookup.returnPolicies,
                            onCopy = onCopyPolicyId,
                        )
                        lookup.partialError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    UiState.Loading -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("ebay_policies_dialog_close"),
            ) {
                Text(stringResource(R.string.batch_action_done))
            }
        },
    )
}

@Composable
private fun PolicySection(
    heading: String,
    entries: List<EbayBusinessPolicyEntry>,
    onCopy: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = heading,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
            ),
            color = CobaltPrimary,
        )
        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.ebay_policy_none_found),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            entries.forEach { policy ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (policy.isDefault) "${policy.name} (Default)" else policy.name,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            )
                            Text(
                                text = policy.id,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onCopy(policy.id) }) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cd_ebay_policy_copy, policy.id),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
