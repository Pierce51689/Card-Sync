package com.example.ui.screens

import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.model.PhotoCloudProvider
import com.example.model.TradingCard
import com.example.network.CloudPhotoSyncService
import com.example.ui.PhotoVaultViewModel
import com.example.ui.theme.EmeraldGain
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoVaultDialog(
    viewModel: PhotoVaultViewModel,
    cards: List<TradingCard>,
    activeDraftStudioPath: String?,
    activeDraftTitle: String?,
    selectedCard: TradingCard?,
    onDismiss: () -> Unit,
    onSendSingleToScan: (android.net.Uri) -> Unit,
    onSendToBatch: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val vaultAssets by viewModel.vaultAssets.collectAsStateWithLifecycle()
    val hasMoreAssets by viewModel.hasMoreAssets.collectAsStateWithLifecycle()
    val isLoadingMoreAssets by viewModel.isLoadingMoreAssets.collectAsStateWithLifecycle()

    val targetCard = remember(cards, selectedCard, uiState.selectedCardId) {
        cards.firstOrNull { it.id == uiState.selectedCardId && it.imageLocalPath.isNotBlank() }
            ?: selectedCard?.takeIf { it.imageLocalPath.isNotBlank() }
            ?: cards.firstOrNull { it.imageLocalPath.isNotBlank() }
    }
    val effectiveLocalPath = remember(activeDraftStudioPath, targetCard) {
        activeDraftStudioPath?.takeIf { File(it).exists() }
            ?: targetCard?.imageLocalPath?.takeIf { it.isNotBlank() && File(it).exists() }
            ?: ""
    }
    val effectiveCardId = if (!activeDraftStudioPath.isNullOrBlank()) "" else targetCard?.id.orEmpty()
    val effectiveCardTitle = when {
        !activeDraftStudioPath.isNullOrBlank() -> activeDraftTitle?.ifBlank { "Studio Scan Card" } ?: "Studio Scan Card"
        targetCard != null -> targetCard.title.ifBlank { targetCard.characterOrPlayer }
        else -> ""
    }

    // Google Photos OAuth Consent Launcher (Identity AuthorizationClient)
    val googleAuthLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
        onResult = { activityResult ->
            if (activityResult.resultCode == Activity.RESULT_OK && activityResult.data != null) {
                runCatching {
                    val authResult = Identity.getAuthorizationClient(context)
                        .getAuthorizationResultFromIntent(activityResult.data)
                    authResult.accessToken?.let { viewModel.updateGoogleAccessToken(it) }
                }.onFailure { err ->
                    viewModel.setError(err.localizedMessage ?: "Google Photos authorization failed.")
                }
            }
        },
    )

    val launchGooglePhotosAuth: () -> Unit = {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(
                listOf(
                    Scope("https://www.googleapis.com/auth/photoslibrary.appendonly"),
                    Scope("https://www.googleapis.com/auth/photoslibrary.readonly.appcreateddata"),
                )
            )
            .build()
        Identity.getAuthorizationClient(context)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    result.pendingIntent?.intentSender?.let { sender ->
                        googleAuthLauncher.launch(IntentSenderRequest.Builder(sender).build())
                    }
                } else {
                    result.accessToken?.let { viewModel.updateGoogleAccessToken(it) }
                }
            }
            .addOnFailureListener { err ->
                viewModel.setError(
                    err.localizedMessage
                        ?: "Google Photos consent unavailable. Paste a Bearer token or set GOOGLE_PHOTOS_ACCESS_TOKEN."
                )
            }
    }

    // Zero-permission Device Photo Picker
    val devicePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25),
        onResult = { uris ->
            if (uris.isNotEmpty()) {
                viewModel.importSafOrPickerUris(
                    context = context,
                    provider = PhotoCloudProvider.DEVICE_PHOTOS,
                    uris = uris,
                    sendToBatch = uris.size > 1,
                    onSendSingleToScan = { uri ->
                        onDismiss()
                        onSendSingleToScan(uri)
                    },
                    onEnqueueBatch = { paths ->
                        onDismiss()
                        onSendToBatch(paths)
                    },
                )
            }
        },
    )

    // SAF Multi-Document Picker (Google Photos / Drive / iCloud Drive / OneDrive Providers)
    val safImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            if (uris.isNotEmpty()) {
                viewModel.importSafOrPickerUris(
                    context = context,
                    provider = uiState.activeProvider,
                    uris = uris,
                    sendToBatch = uris.size > 1,
                    onSendSingleToScan = { uri ->
                        onDismiss()
                        onSendSingleToScan(uri)
                    },
                    onEnqueueBatch = { paths ->
                        onDismiss()
                        onSendToBatch(paths)
                    },
                )
            }
        },
    )

    // SAF CreateDocument Export (iCloud Drive / OneDrive / Android <= 9 fallback)
    val safExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png"),
        onResult = { destUri ->
            if (destUri != null && effectiveLocalPath.isNotBlank()) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            File(effectiveLocalPath).inputStream().use { input -> input.copyTo(out) }
                        } ?: throw IllegalStateException("Unable to write to chosen cloud folder.")
                    }.onSuccess {
                        viewModel.recordSafSavedExport(
                            provider = uiState.activeProvider,
                            destUri = destUri,
                            sourcePath = effectiveLocalPath,
                            cardId = effectiveCardId,
                            cardTitle = effectiveCardTitle,
                        )
                    }.onFailure { err ->
                        viewModel.setError(err.localizedMessage ?: "Failed exporting photo.")
                    }
                }
            }
        },
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxSize(0.90f)
                .testTag("photo_vault_dialog"),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.CloudSync, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.photo_vault_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = stringResource(R.string.photo_vault_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("photo_vault_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_photo_vault_close),
                        )
                    }
                }

                // Provider Tabs
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(PhotoCloudProvider.entries, key = { it.code }) { provider ->
                        FilterChip(
                            selected = uiState.activeProvider == provider,
                            onClick = { viewModel.selectProvider(provider) },
                            label = { Text(provider.displayName) },
                            modifier = Modifier.testTag("photo_vault_tab_${provider.code.lowercase()}"),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Optional Card selector when multiple studio cards exist & no draft override
                    val cardsWithPhotos = cards.filter { it.imageLocalPath.isNotBlank() }
                    if (activeDraftStudioPath.isNullOrBlank() && cardsWithPhotos.size > 1) {
                        item(key = "card_target_picker") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(cardsWithPhotos.take(10), key = { it.id }) { card ->
                                    FilterChip(
                                        selected = card.id == effectiveCardId,
                                        onClick = { viewModel.selectCardToStore(card.id) },
                                        label = { Text(card.title.take(22)) },
                                    )
                                }
                            }
                        }
                    }

                    // Status & Error Banners
                    uiState.statusMessage?.let { msg ->
                        item(key = "status_banner") {
                            Surface(
                                color = EmeraldGain.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }
                    uiState.errorMessage?.let { err ->
                        item(key = "error_banner") {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }

                    // Active Provider Controls
                    item(key = "provider_controls") {
                        ProviderControlsCard(
                            provider = uiState.activeProvider,
                            state = uiState,
                            hasStudioPhoto = effectiveLocalPath.isNotBlank(),
                            studioTitle = effectiveCardTitle,
                            onAuthorizeGooglePhotos = launchGooglePhotosAuth,
                            onGoogleTokenChange = viewModel::updateGoogleAccessToken,
                            onOneDriveTokenChange = viewModel::updateOneDriveAccessToken,
                            onICloudAlbumChange = viewModel::updateICloudAlbumInput,
                            onBrowseRemote = { viewModel.fetchRemotePhotos(uiState.activeProvider) },
                            onPickDeviceGallery = {
                                devicePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onPickSafFiles = { safImportLauncher.launch(arrayOf("image/*")) },
                            onStoreStudioDirect = {
                                if (uiState.activeProvider == PhotoCloudProvider.DEVICE_PHOTOS &&
                                    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                                ) {
                                    val name = CloudPhotoSyncService.sanitizeFileName(effectiveCardTitle, "png")
                                    safExportLauncher.launch(name)
                                } else {
                                    viewModel.storeStudioImage(
                                        context = context,
                                        provider = uiState.activeProvider,
                                        localPath = effectiveLocalPath,
                                        cardId = effectiveCardId,
                                        cardTitle = effectiveCardTitle,
                                    )
                                }
                            },
                            onSaveStudioViaSaf = {
                                val name = CloudPhotoSyncService.sanitizeFileName(effectiveCardTitle, "png")
                                safExportLauncher.launch(name)
                            },
                            onOpenICloudWeb = {
                                CsvAndShareExporter.openExternalUrl(context, "https://www.icloud.com/photos/")
                            },
                        )
                    }

                    // Remote Photos Preview Grid & Import Bar
                    val remotePhotos = uiState.activeRemotePhotos
                    if (remotePhotos.isNotEmpty()) {
                        item(key = "remote_actions_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${uiState.activeProvider.displayName} (${remotePhotos.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                TextButton(
                                    onClick = {
                                        val allSelected = uiState.selectedRemoteIds.size == remotePhotos.size
                                        viewModel.selectAllRemote(!allSelected)
                                    },
                                ) {
                                    Icon(Icons.Rounded.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (uiState.selectedRemoteIds.size == remotePhotos.size) "Clear" else "Select All")
                                }
                            }
                        }
                        item(key = "remote_photos_grid") {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                maxItemsInEachRow = 3,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                remotePhotos.forEach { photo ->
                                    RemotePhotoTile(
                                        photo = photo,
                                        selected = photo.remoteItemId in uiState.selectedRemoteIds,
                                        onToggleSelect = { viewModel.toggleRemoteSelection(photo.remoteItemId) },
                                        modifier = Modifier.fillMaxWidth(0.315f),
                                    )
                                }
                            }
                        }
                        if (uiState.selectedRemoteIds.isNotEmpty()) {
                            item(key = "remote_import_cta") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (uiState.selectedRemoteIds.size == 1) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.importSelectedRemotePhotos(
                                                    context = context,
                                                    sendToBatch = false,
                                                    onSendSingleToScan = { uri ->
                                                        onDismiss()
                                                        onSendSingleToScan(uri)
                                                    },
                                                    onEnqueueBatch = { paths ->
                                                        onDismiss()
                                                        onSendToBatch(paths)
                                                    },
                                                )
                                            },
                                            enabled = !uiState.isSyncing,
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("photo_vault_import_scan_button"),
                                        ) {
                                            Text(stringResource(R.string.photo_vault_import_scan))
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            viewModel.importSelectedRemotePhotos(
                                                context = context,
                                                sendToBatch = true,
                                                onSendSingleToScan = { uri ->
                                                    onDismiss()
                                                    onSendSingleToScan(uri)
                                                },
                                                onEnqueueBatch = { paths ->
                                                    onDismiss()
                                                    onSendToBatch(paths)
                                                },
                                            )
                                        },
                                        enabled = !uiState.isSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("photo_vault_import_batch_button"),
                                    ) {
                                        if (uiState.isSyncing) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(stringResource(R.string.photo_vault_import_batch, uiState.selectedRemoteIds.size))
                                    }
                                }
                            }
                        }
                    }

                    // Firestore Photo Sync History
                    item(key = "history_heading") {
                        Text(
                            text = stringResource(R.string.photo_vault_history_heading),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    if (vaultAssets.isEmpty()) {
                        item(key = "history_empty") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.photo_vault_history_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                    } else {
                        items(vaultAssets, key = { it.id }) { asset ->
                            VaultHistoryRow(
                                asset = asset,
                                onOpenRemoteUrl = { url -> CsvAndShareExporter.openExternalUrl(context, url) },
                                onDelete = { viewModel.deleteAsset(asset.id) },
                            )
                        }
                    }
                    if (hasMoreAssets) {
                        item(key = "history_load_more") {
                            OutlinedButton(
                                onClick = viewModel::loadMoreAssets,
                                enabled = !isLoadingMoreAssets,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("photo_vault_load_more_button"),
                            ) {
                                if (isLoadingMoreAssets) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(stringResource(R.string.photo_vault_load_more))
                            }
                        }
                    }
                }
            }
        }
    }
}
