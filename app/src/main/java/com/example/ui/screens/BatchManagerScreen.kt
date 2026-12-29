package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.listing.CardPhotoPairer
import com.example.listing.PairedCardPhoto
import com.example.model.BatchCardItem
import com.example.model.BatchFilter
import com.example.model.BatchLaunchAction
import com.example.model.BatchUploadUiState
import com.example.model.MarketplacePlatform
import com.example.network.ApiCredentialsConfig
import com.example.ui.batch.BatchPhotoStager
import com.example.ui.theme.AmberGold
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import java.io.File

private const val MAX_PICKER_PHOTOS = 25

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchManagerScreen(
    state: BatchUploadUiState,
    initialLaunchAction: BatchLaunchAction,
    onLaunchActionConsumed: () -> Unit,
    onClose: () -> Unit,
    onEnqueuePhotos: (List<String>) -> Unit,
    onRetryItem: (itemId: String, reprocessImage: Boolean, forceReanalyzeAi: Boolean) -> Unit,
    onRetryAllFailed: () -> Unit,
    onReframeItemPadding: (itemId: String, paddingFraction: Float) -> Unit,
    onPollLivePrices: () -> Unit,
    onToggleItemSelected: (String) -> Unit,
    onSelectAllReady: (Boolean) -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearPublished: () -> Unit,
    onClearAll: () -> Unit,
    onOpenItemEditor: (String?) -> Unit,
    onUpdateEditingItem: (String, (BatchCardItem) -> BatchCardItem) -> Unit,
    onRegenerateItemDescription: (String) -> Unit,
    onApplyQuickPrice: (priceRaw: String, overwriteExisting: Boolean) -> Unit,
    onMatchMedianPrice: () -> Unit,
    onTogglePlatform: (String) -> Unit,
    onSetFilter: (BatchFilter) -> Unit,
    onToggleRapidSnap: (Boolean) -> Unit,
    onPublishSelected: () -> Unit,
    onOpenSpreadsheet: () -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenPhotoVault: () -> Unit = {},
    onEnqueuePairedPhotos: ((List<PairedCardPhoto>) -> Unit)? = null,
    onAttachBackPhoto: (itemId: String, backUriString: String, backDisplayName: String) -> Unit = { _, _, _ -> },
    onClearBackPhoto: (itemId: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latestRapidSnap by rememberUpdatedState(state.rapidSnapEnabled)
    val latestOnEnqueue by rememberUpdatedState(onEnqueuePhotos)
    val latestOnEnqueuePaired by rememberUpdatedState(onEnqueuePairedPhotos)
    val latestOnMessage by rememberUpdatedState(onShowMessage)

    var pendingCameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var showHighResCamera by rememberSaveable { mutableStateOf(false) }
    var sessionCapturedCount by rememberSaveable { mutableIntStateOf(0) }
    var sessionLastCapturedPath by rememberSaveable { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showQuickPriceDialog by remember { mutableStateOf(false) }

    val cameraUnavailableMsg = stringResource(R.string.batch_camera_unavailable)
    val pickerUnavailableMsg = stringResource(R.string.batch_picker_unavailable)
    val stagingErrorMsg = stringResource(R.string.batch_staging_error)

    val launchCameraRef = remember { mutableStateOf<() -> Unit>({}) }

    // Zero-permission multi-photo Android Photo Picker (preserves filenames to pair front/back photos)
    val multiPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_PICKER_PHOTOS),
        onResult = { uris ->
            if (uris.isNotEmpty()) {
                scope.launch {
                    val staged = BatchPhotoStager.stagePickedUrisNamed(context, uris)
                    if (staged.isNotEmpty()) {
                        val pairedCallback = latestOnEnqueuePaired
                        if (pairedCallback != null) {
                            pairedCallback(CardPhotoPairer.pairByDisplayName(staged))
                        } else {
                            latestOnEnqueue(staged.map { it.uriString })
                        }
                    }
                    if (staged.size < uris.size) {
                        latestOnMessage(stagingErrorMsg)
                    }
                }
            }
        },
    )

    // Zero-permission system camera intent via FileProvider (supports continuous Rapid-Snap)
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
        onResult = { success ->
            val capturedPath = pendingCameraFilePath
            pendingCameraFilePath = null
            if (success && !capturedPath.isNullOrBlank()) {
                val file = File(capturedPath)
                if (file.exists() && file.length() > 0L) {
                    latestOnEnqueue(listOf(Uri.fromFile(file).toString()))
                }
                if (latestRapidSnap) {
                    launchCameraRef.value()
                }
            } else if (!capturedPath.isNullOrBlank()) {
                runCatching { File(capturedPath).delete() }
            }
        },
    )

    val launchSystemCamera: () -> Unit = {
        try {
            val (file, uri) = BatchPhotoStager.createCameraCaptureFile(context)
            pendingCameraFilePath = file.absolutePath
            cameraLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingCameraFilePath = null
            latestOnMessage(cameraUnavailableMsg)
        } catch (_: SecurityException) {
            pendingCameraFilePath = null
            latestOnMessage(cameraUnavailableMsg)
        }
    }
    launchCameraRef.value = launchSystemCamera

    val launchCamera: () -> Unit = {
        sessionCapturedCount = 0
        sessionLastCapturedPath = null
        showHighResCamera = true
    }

    val launchMultiPicker: () -> Unit = {
        try {
            multiPhotoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (_: ActivityNotFoundException) {
            latestOnMessage(pickerUnavailableMsg)
        } catch (_: SecurityException) {
            latestOnMessage(pickerUnavailableMsg)
        }
    }

    LaunchedEffect(initialLaunchAction) {
        when (initialLaunchAction) {
            BatchLaunchAction.SNAP_BATCH -> {
                onLaunchActionConsumed()
                launchCamera()
            }
            BatchLaunchAction.PICK_MULTIPLE -> {
                onLaunchActionConsumed()
                launchMultiPicker()
            }
            BatchLaunchAction.NONE -> Unit
        }
    }

    val visibleItems = remember(state.items, state.activeFilter) { state.filteredItems() }
    val orderedPlatforms = remember {
        MarketplacePlatform.entries.sortedByDescending { it.supportsDirectApi }
    }
    val hasLivePricing = remember {
        ApiCredentialsConfig.isEbayConfigured() || ApiCredentialsConfig.isTcgPlayerConfigured()
    }
    val selectedDirectCount = remember(state.selectedPlatforms) {
        state.selectedPlatforms.count { code ->
            MarketplacePlatform.fromCode(code)?.supportsDirectApi == true
        }
    }

    val topSubtitle = when {
        state.totalCount == 0 -> stringResource(R.string.batch_subtitle_idle)
        state.inFlightCount > 0 -> pluralStringResource(R.plurals.batch_subtitle_processing, state.inFlightCount, state.inFlightCount, state.readyCount)
        state.isAllPublished -> pluralStringResource(R.plurals.batch_subtitle_published, state.publishedCount, state.publishedCount)
        else -> pluralStringResource(R.plurals.batch_subtitle_counts, state.totalCount, state.totalCount, state.readyCount)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            navigationIcon = {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("batch_back_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_batch_back),
                    )
                }
            },
            title = {
                Column {
                    Text(
                        text = stringResource(R.string.batch_title),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = topSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                if (state.publishedCount > 0 && !state.isAllPublished && !state.isPublishing) {
                    TextButton(
                        onClick = onClearPublished,
                        modifier = Modifier.testTag("batch_clear_done_button"),
                    ) {
                        Text(stringResource(R.string.batch_action_clear_done))
                    }
                }
                if (state.hasActiveBatch && !state.isPublishing) {
                    IconButton(
                        onClick = { showClearConfirm = true },
                        modifier = Modifier.testTag("batch_clear_all_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = stringResource(R.string.cd_batch_clear),
                        )
                    }
                }
            },
        )

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("batch_review_grid"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!state.hasActiveBatch) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "empty_dropzone") {
                    BatchEmptyDropzone(
                        onSnapBatch = launchCamera,
                        onUploadMultiple = launchMultiPicker,
                        onOpenPhotoVault = onOpenPhotoVault,
                    )
                }
            } else {
                // Capture & live parallel progress dock
                item(span = { GridItemSpan(maxLineSpan) }, key = "capture_dock") {
                    BatchCaptureDock(
                        state = state,
                        hasLivePricingCredentials = hasLivePricing,
                        onSnapBatch = launchCamera,
                        onUploadMultiple = launchMultiPicker,
                        onToggleRapidSnap = onToggleRapidSnap,
                        onRetryAllFailed = onRetryAllFailed,
                        onPollPrices = onPollLivePrices,
                        onOpenPhotoVault = onOpenPhotoVault,
                    )
                }
            }

            // Publish destinations strip
            item(span = { GridItemSpan(maxLineSpan) }, key = "destinations_strip") {
                PublishDestinationsCard(
                    platforms = orderedPlatforms,
                    selectedCodes = state.selectedPlatforms,
                    selectedDirectCount = selectedDirectCount,
                    onTogglePlatform = onTogglePlatform,
                )
            }

            if (state.hasActiveBatch) {
                // Filter pills + batch selection / quick-price controls
                item(span = { GridItemSpan(maxLineSpan) }, key = "filter_controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(BatchFilter.entries, key = { it.name }) { filter ->
                                val count = when (filter) {
                                    BatchFilter.ALL -> state.totalCount
                                    BatchFilter.READY -> state.readyCount
                                    BatchFilter.PROCESSING -> state.inFlightCount + state.publishingCount
                                    BatchFilter.FAILED -> state.failedCount
                                    BatchFilter.PUBLISHED -> state.publishedCount
                                }
                                FilterChip(
                                    selected = state.activeFilter == filter,
                                    onClick = { onSetFilter(filter) },
                                    label = {
                                        Text(
                                            text = "${filter.label} ($count)",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    },
                                    modifier = Modifier.testTag("batch_filter_${filter.name.lowercase()}"),
                                )
                            }
                        }

                        if (state.readyCount > 0) {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                item(key = "chip_select_all") {
                                    val allSelected = state.selectedReadyCount == state.readyCount
                                    AssistChip(
                                        onClick = { onSelectAllReady(!allSelected) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = if (allSelected) {
                                                    stringResource(R.string.batch_action_deselect_all)
                                                } else {
                                                    stringResource(R.string.batch_action_select_all)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        },
                                        modifier = Modifier.testTag("batch_toggle_select_all_chip"),
                                    )
                                }

                                if (state.selectedReadyCount > 0) {
                                    item(key = "chip_quick_price") {
                                        AssistChip(
                                            onClick = { showQuickPriceDialog = true },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.LocalOffer,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = stringResource(R.string.batch_action_quick_price),
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            },
                                            modifier = Modifier.testTag("batch_quick_price_chip"),
                                        )
                                    }
                                }

                                item(key = "chip_review_report") {
                                    val reportErrorMsg = stringResource(R.string.batch_report_export_error)
                                    AssistChip(
                                        onClick = {
                                            CsvAndShareExporter.exportBatchReviewReportJson(context, state.items)
                                                .onSuccess { intent -> runCatching { context.startActivity(intent) } }
                                                .onFailure { onShowMessage(it.localizedMessage ?: reportErrorMsg) }
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Description,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(R.string.batch_action_review_report),
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        },
                                        modifier = Modifier.testTag("batch_review_report_chip"),
                                    )
                                }
                            }
                        }
                    }
                }

                if (visibleItems.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "filter_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.batch_filter_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(visibleItems, key = { it.id }) { item ->
                        BatchCardGridTile(
                            item = item,
                            onToggleSelect = { onToggleItemSelected(item.id) },
                            onOpenEditor = { onOpenItemEditor(item.id) },
                            onRetry = { onRetryItem(item.id, false, false) },
                            onRemove = { onRemoveItem(item.id) },
                        )
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }, key = "bottom_spacer") {
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        if (state.hasActiveBatch) {
            BatchStickyPublishBar(
                state = state,
                onPublishSelected = onPublishSelected,
                onOpenSpreadsheet = onOpenSpreadsheet,
            )
        }
    }

    val editing = state.editingItem
    if (editing != null) {
        BatchItemReviewSheet(
            item = editing,
            onDismiss = { onOpenItemEditor(null) },
            onUpdateItem = { transform -> onUpdateEditingItem(editing.id, transform) },
            onRegenerateDescription = { onRegenerateItemDescription(editing.id) },
            onReframePadding = { padding -> onReframeItemPadding(editing.id, padding) },
            onRerunAi = {
                onOpenItemEditor(null)
                onRetryItem(editing.id, false, true)
            },
            onRemove = { onRemoveItem(editing.id) },
            onAttachBackPhoto = { backUriString, backDisplayName ->
                onAttachBackPhoto(editing.id, backUriString, backDisplayName)
            },
            onClearBackPhoto = { onClearBackPhoto(editing.id) },
        )
    }

    if (showQuickPriceDialog) {
        BatchQuickPriceDialog(
            selectedCount = state.selectedReadyCount,
            onDismiss = { showQuickPriceDialog = false },
            onApply = onApplyQuickPrice,
            onMatchMedian = onMatchMedianPrice,
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.batch_clear_dialog_title)) },
            text = { Text(stringResource(R.string.batch_clear_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        onClearAll()
                    },
                    modifier = Modifier.testTag("batch_clear_confirm_button"),
                ) {
                    Text(stringResource(R.string.batch_action_clear_all))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.batch_action_cancel))
                }
            },
        )
    }

    if (showHighResCamera) {
        HighResCardCameraScreen(
            isBatchMode = true,
            rapidSnapEnabled = state.rapidSnapEnabled,
            capturedCount = sessionCapturedCount,
            lastCapturedPath = sessionLastCapturedPath,
            onToggleRapidSnap = onToggleRapidSnap,
            onPhotoCaptured = { file, _ ->
                sessionCapturedCount += 1
                sessionLastCapturedPath = file.absolutePath
                latestOnEnqueue(listOf(Uri.fromFile(file).toString()))
                if (!latestRapidSnap) {
                    showHighResCamera = false
                }
            },
            onUseSystemCamera = {
                showHighResCamera = false
                launchSystemCamera()
            },
            onClose = { showHighResCamera = false },
            onShowMessage = latestOnMessage,
        )
    }
}

@Composable
private fun PublishDestinationsCard(
    platforms: List<MarketplacePlatform>,
    selectedCodes: Set<String>,
    selectedDirectCount: Int,
    onTogglePlatform: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.batch_destinations_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.batch_destinations_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = stringResource(R.string.batch_destinations_api_count, selectedDirectCount),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(platforms, key = { it.code }) { platform ->
                    val isConfigured = remember(platform) {
                        platform.supportsDirectApi && ApiCredentialsConfig.isPlatformApiConfigured(platform)
                    }
                    FilterChip(
                        selected = platform.code in selectedCodes,
                        onClick = { onTogglePlatform(platform.code) },
                        leadingIcon = if (platform.supportsDirectApi) {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (isConfigured) EmeraldGain else AmberGold),
                                )
                            }
                        } else {
                            null
                        },
                        label = {
                            Text(
                                text = if (platform.supportsDirectApi) {
                                    "${platform.displayName} • API"
                                } else {
                                    platform.displayName
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        modifier = Modifier.testTag("batch_platform_${platform.code.lowercase()}"),
                    )
                }
            }
        }
    }
}
