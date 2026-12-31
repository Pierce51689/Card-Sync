package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.network.ApiCredentialsConfig
import com.example.network.EbayBusinessPoliciesLookup
import com.example.network.EbayBusinessPolicyEntry
import com.example.network.EbayInventoryLocationEntry
import com.example.ui.UiState
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily

private val EBAY_MARKETPLACE_IDS = listOf("EBAY_US", "EBAY_GB", "EBAY_CA", "EBAY_AU", "EBAY_DE")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EbaySetupDialog(
    state: UiState<EbayBusinessPoliciesLookup>?,
    isCreatingLocation: Boolean,
    locationFeedback: String?,
    onFetchSetup: (marketplaceId: String, sessionOAuthToken: String?) -> Unit,
    onCreateLocation: (
        merchantLocationKey: String,
        locationName: String,
        city: String,
        stateOrProvince: String,
        postalCode: String,
        country: String,
        sessionOAuthToken: String?,
    ) -> Unit,
    onCopyValue: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var selectedMarketplace by remember { mutableStateOf("EBAY_US") }
    // Ephemeral in-memory only; never persisted to disk, SavedStateHandle, or Firestore.
    var sessionOAuthToken by remember { mutableStateOf("") }
    var showCreateLocation by remember { mutableStateOf(false) }

    var locationKeyInput by remember { mutableStateOf("cardsync-us-1") }
    var locationNameInput by remember { mutableStateOf("CardSync Store") }
    var cityInput by remember { mutableStateOf("") }
    var stateInput by remember { mutableStateOf("") }
    var postalCodeInput by remember { mutableStateOf("") }
    var countryInput by remember { mutableStateOf("US") }

    val effectiveTokenOverride = sessionOAuthToken.trim().takeIf { it.isNotEmpty() }
    val isLoadingLookup = state is UiState.Loading

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ebay_policy_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ebay_setup_checklist_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = CobaltPrimary,
                        )
                        Text(
                            text = stringResource(R.string.ebay_setup_checklist_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "Scopes: sell.account & sell.inventory • Endpoint: api.ebay.com",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    CsvAndShareExporter.openExternalUrl(context, "https://www.ebay.com/sellerhub")
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = stringResource(R.string.cd_open_ebay_seller_hub),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ebay_seller_hub_button))
                            }
                            OutlinedButton(
                                onClick = {
                                    CsvAndShareExporter.openExternalUrl(context, "https://developer.ebay.com/my/keys")
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = stringResource(R.string.cd_open_ebay_dev_portal),
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ebay_dev_portal_button))
                            }
                        }
                    }
                }

                // Marketplace selector for Account API queries
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EBAY_MARKETPLACE_IDS.forEach { marketId ->
                        FilterChip(
                            selected = selectedMarketplace == marketId,
                            onClick = { selectedMarketplace = marketId },
                            label = {
                                Text(
                                    text = marketId,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                )
                            },
                        )
                    }
                }

                OutlinedTextField(
                    value = sessionOAuthToken,
                    onValueChange = { sessionOAuthToken = it },
                    label = { Text(stringResource(R.string.ebay_session_token_label)) },
                    placeholder = {
                        Text(
                            if (ApiCredentialsConfig.isEbayConfigured()) {
                                stringResource(R.string.ebay_session_token_hint)
                            } else {
                                "Paste User OAuth access token (v^1.1#...)"
                            }
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ebay_session_token_input"),
                )

                Button(
                    onClick = { onFetchSetup(selectedMarketplace, effectiveTokenOverride) },
                    enabled = !isLoadingLookup,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("ebay_fetch_setup_button"),
                ) {
                    if (isLoadingLookup) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Rounded.Policy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.ebay_fetch_ids_action))
                }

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
                        LocationSection(
                            locations = lookup.inventoryLocations,
                            onCopy = onCopyValue,
                        )
                        PolicySection(
                            heading = "EBAY_FULFILLMENT_POLICY_ID",
                            marketplaceId = lookup.marketplaceId,
                            entries = lookup.fulfillmentPolicies,
                            onCopy = onCopyValue,
                        )
                        PolicySection(
                            heading = "EBAY_PAYMENT_POLICY_ID",
                            marketplaceId = lookup.marketplaceId,
                            entries = lookup.paymentPolicies,
                            onCopy = onCopyValue,
                        )
                        PolicySection(
                            heading = "EBAY_RETURN_POLICY_ID",
                            marketplaceId = lookup.marketplaceId,
                            entries = lookup.returnPolicies,
                            onCopy = onCopyValue,
                        )
                        lookup.partialError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    UiState.Loading, null -> Unit
                }

                // Expandable Create Inventory Location section (Step 4)
                OutlinedButton(
                    onClick = { showCreateLocation = !showCreateLocation },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("ebay_toggle_create_location_button"),
                ) {
                    Icon(Icons.Rounded.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.ebay_create_location_toggle),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Icon(
                        imageVector = if (showCreateLocation) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                    )
                }

                AnimatedVisibility(visible = showCreateLocation) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = locationKeyInput,
                            onValueChange = { locationKeyInput = it },
                            label = { Text("merchantLocationKey (e.g., cardsync-us-1)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = locationNameInput,
                            onValueChange = { locationNameInput = it },
                            label = { Text("Location Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = cityInput,
                                onValueChange = { cityInput = it },
                                label = { Text("City") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = stateInput,
                                onValueChange = { stateInput = it },
                                label = { Text("State") },
                                singleLine = true,
                                modifier = Modifier.weight(0.7f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = postalCodeInput,
                                onValueChange = { postalCodeInput = it },
                                label = { Text("Postal Code") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = countryInput,
                                onValueChange = { countryInput = it.uppercase().take(2) },
                                label = { Text("Country") },
                                singleLine = true,
                                modifier = Modifier.weight(0.7f),
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                onCreateLocation(
                                    locationKeyInput,
                                    locationNameInput,
                                    cityInput,
                                    stateInput,
                                    postalCodeInput,
                                    countryInput,
                                    effectiveTokenOverride,
                                )
                            },
                            enabled = !isCreatingLocation,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("ebay_create_location_button"),
                        ) {
                            if (isCreatingLocation) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Rounded.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.ebay_create_location_button))
                        }
                    }
                }

                locationFeedback?.let { feedback ->
                    val isSuccess = feedback.startsWith("Created", ignoreCase = true)
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSuccess) EmeraldGain else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("ebay_policies_dialog_close"),
            ) {
                Text(stringResource(R.string.batch_action_done))
            }
        },
    )
}

@Composable
private fun LocationSection(
    locations: List<EbayInventoryLocationEntry>,
    onCopy: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "EBAY_MERCHANT_LOCATION_KEY",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
            ),
            color = CobaltPrimary,
        )
        if (locations.isEmpty()) {
            Text(
                text = stringResource(R.string.ebay_locations_none_found),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            locations.forEach { loc ->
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
                                text = "${loc.name} (${loc.status})",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            )
                            Text(
                                text = loc.merchantLocationKey,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = if (loc.isEnabled) EmeraldGain else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (loc.addressSummary.isNotBlank()) {
                                Text(
                                    text = loc.addressSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = { onCopy(loc.merchantLocationKey) }) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cd_ebay_policy_copy, loc.merchantLocationKey),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PolicySection(
    heading: String,
    marketplaceId: String,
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
                text = stringResource(R.string.ebay_policy_none_found, marketplaceId),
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
