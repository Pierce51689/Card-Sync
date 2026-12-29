package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.listing.ListingExpertInput
import com.example.listing.ListingExpertRules
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.MarketplacePlatform
import com.example.model.formatUsdCents
import com.example.ui.ScanDraftState
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioWhite
import com.example.vision.ParsedSlabCert
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanAndListScreen(
    draft: ScanDraftState,
    onImageSelected: (Uri) -> Unit,
    onPaddingChanged: (Float) -> Unit,
    onUpdateDraft: ((ScanDraftState) -> ScanDraftState) -> Unit,
    onRegenerateDescription: () -> Unit,
    onFetchLivePrice: () -> Unit,
    onCalculateManualMedian: () -> Unit,
    onTogglePlatform: (String) -> Unit,
    onSaveToSpreadsheet: () -> Unit,
    onSaveToCollection: () -> Unit = {},
    onSavePhotoToDevice: () -> Unit = {},
    onViewCollection: () -> Unit = {},
    onResetDraft: () -> Unit,
    onViewInSpreadsheet: () -> Unit,
    onApplySlabCert: (ParsedSlabCert) -> Unit = {},
    onClearSlabCert: () -> Unit = {},
    onOpenPhotoVault: () -> Unit = {},
    onBackImageSelected: (Uri) -> Unit = {},
    onClearBackImage: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingBackCameraUri by remember { mutableStateOf<Uri?>(null) }
    var showHighResCamera by rememberSaveable { mutableStateOf(false) }
    var showSlabScanner by rememberSaveable { mutableStateOf(false) }
    val cameraUnavailableMsg = stringResource(R.string.batch_camera_unavailable)

    // Zero-permission Android Photo Picker
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                onImageSelected(uri)
            }
        }
    )

    // Zero-permission Android Photo Picker for card back photo
    val backPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                onBackImageSelected(uri)
            }
        }
    )

    // Zero-permission system camera fallback via FileProvider
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
        onResult = { success ->
            val captured = pendingCameraUri
            if (success && captured != null) {
                onImageSelected(captured)
            }
        }
    )

    // Zero-permission system camera capture for card back photo via FileProvider
    val backCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
        onResult = { success ->
            val captured = pendingBackCameraUri
            pendingBackCameraUri = null
            if (success && captured != null) {
                onBackImageSelected(captured)
            }
        }
    )

    val launchSystemCamera: () -> Unit = {
        try {
            val camDir = File(context.cacheDir, "camera").apply { if (!exists()) mkdirs() }
            val tempFile = File(camDir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                tempFile,
            )
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingCameraUri = null
            onUpdateDraft { it.copy(errorMessage = cameraUnavailableMsg) }
        } catch (_: SecurityException) {
            pendingCameraUri = null
            onUpdateDraft { it.copy(errorMessage = cameraUnavailableMsg) }
        }
    }

    val launchBackCamera: () -> Unit = {
        try {
            val camDir = File(context.cacheDir, "camera").apply { if (!exists()) mkdirs() }
            val tempFile = File(camDir, "capture_back_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                tempFile,
            )
            pendingBackCameraUri = uri
            backCameraLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingBackCameraUri = null
            onUpdateDraft { it.copy(errorMessage = cameraUnavailableMsg) }
        } catch (_: SecurityException) {
            pendingBackCameraUri = null
            onUpdateDraft { it.copy(errorMessage = cameraUnavailableMsg) }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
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
                        Text("AI Card Studio & Lister", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "Auto-crops on pure white • AI formats & tags • Cross-lists everywhere",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (draft.processedImage != null || draft.characterOrPlayer.isNotBlank()) {
                        TextButton(onClick = onResetDraft) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New")
                        }
                    }
                }
            }

            // Capture / Upload Controls + Centered White Studio Preview
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { showHighResCamera = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("take_card_photo_button"),
                            ) {
                                Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Take Photo")
                            }

                            OutlinedButton(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("upload_card_photo_button"),
                            ) {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Upload Photo")
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = { showSlabScanner = true },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("scan_slab_button"),
                        ) {
                            Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.slab_scan_button))
                        }

                        Spacer(Modifier.height(8.dp))

                        OutlinedButton(
                            onClick = onOpenPhotoVault,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("scan_open_photo_vault_button"),
                        ) {
                            Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.photo_vault_button))
                        }

                        draft.detectedSlab?.let { slab ->
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                color = EmeraldGain.copy(alpha = 0.1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, EmeraldGain.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detected_slab_card"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Verified,
                                            contentDescription = null,
                                            tint = EmeraldGain,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${stringResource(R.string.slab_detected_title)}: ${slab.displayLabel}",
                                                style = MaterialTheme.typography.titleSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                ),
                                            )
                                            Text(
                                                text = "SKU ${slab.suggestedSku} • ${slab.grader.displayName}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        androidx.compose.material3.IconButton(
                                            onClick = onClearSlabCert,
                                            modifier = Modifier.testTag("detected_slab_remove_icon_button"),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = stringResource(R.string.cd_slab_remove),
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TextButton(
                                            onClick = { CsvAndShareExporter.openExternalUrl(context, slab.verifyUrl) },
                                            modifier = Modifier.testTag("detected_slab_open_cert_button"),
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.OpenInNew,
                                                contentDescription = stringResource(R.string.cd_slab_open_cert),
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.slab_open_cert))
                                        }
                                        TextButton(
                                            onClick = onClearSlabCert,
                                            modifier = Modifier.testTag("detected_slab_clear_button"),
                                        ) {
                                            Text(stringResource(R.string.slab_clear_button))
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        // Standardized White Studio Frame Preview
                        Surface(
                            color = StudioWhite,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, StudioBorder),
                            modifier = Modifier
                                .widthIn(max = 260.dp)
                                .fillMaxWidth()
                                .aspectRatio(0.74f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(StudioWhite),
                                contentAlignment = Alignment.Center,
                            ) {
                                val processed = draft.processedImage
                                when {
                                    draft.isProcessingImage -> {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                "Framing on white...",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = InkSecondary,
                                            )
                                        }
                                    }
                                    processed != null -> {
                                        val studioFile = remember(processed.localPath) { File(processed.localPath) }
                                        AsyncImage(
                                            model = studioFile,
                                            contentDescription = stringResource(R.string.cd_card_thumbnail),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(14.dp)),
                                            contentScale = ContentScale.Fit,
                                            filterQuality = FilterQuality.High,
                                        )
                                    }
                                    else -> {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.padding(20.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Crop,
                                                contentDescription = null,
                                                tint = InkMuted,
                                                modifier = Modifier.size(36.dp),
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                text = "White Studio Frame\nAuto-crops card edges & centers on #FFFFFF",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = InkSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val processedInfo = draft.processedImage
                        if (processedInfo != null) {
                            if (processedInfo.outputWidth > 0 && processedInfo.outputHeight > 0) {
                                Spacer(Modifier.height(10.dp))
                                val sourceMp = if (processedInfo.sourceWidth > 0 && processedInfo.sourceHeight > 0) {
                                    (processedInfo.sourceWidth.toLong() * processedInfo.sourceHeight.toLong()) / 1_000_000.0
                                } else {
                                    0.0
                                }
                                val resText = if (sourceMp >= 0.95) {
                                    stringResource(
                                        R.string.scan_resolution_badge_with_source,
                                        processedInfo.outputWidth,
                                        processedInfo.outputHeight,
                                        String.format(Locale.US, "%.1f", sourceMp),
                                    )
                                } else {
                                    stringResource(
                                        R.string.scan_resolution_badge,
                                        processedInfo.outputWidth,
                                        processedInfo.outputHeight,
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.HighQuality,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = resText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                            ),
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.testTag("scan_output_resolution_badge"),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            var sliderPadding by remember(draft.cropPaddingFraction) {
                                mutableFloatStateOf(draft.cropPaddingFraction)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "White Margin",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(10.dp))
                                Slider(
                                    value = sliderPadding,
                                    onValueChange = { sliderPadding = it },
                                    onValueChangeFinished = { onPaddingChanged(sliderPadding) },
                                    valueRange = 0.03f..0.15f,
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            Spacer(Modifier.height(10.dp))
                            val backProcessed = draft.backProcessedImage
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FlipToBack,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.back_photo_heading),
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                        }
                                        if (backProcessed != null) {
                                            Surface(
                                                color = EmeraldGain.copy(alpha = 0.14f),
                                                shape = RoundedCornerShape(999.dp),
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.back_photo_paired_badge),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.SemiBold,
                                                    ),
                                                    color = EmeraldGain,
                                                    modifier = Modifier
                                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                                        .testTag("front_back_paired_badge"),
                                                )
                                            }
                                        }
                                    }

                                    when {
                                        draft.isProcessingBackImage -> {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                                Text(
                                                    text = stringResource(R.string.back_photo_framing),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        backProcessed != null -> {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Surface(
                                                    color = StudioWhite,
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(1.dp, StudioBorder),
                                                    modifier = Modifier
                                                        .width(68.dp)
                                                        .aspectRatio(0.72f),
                                                ) {
                                                    AsyncImage(
                                                        model = File(backProcessed.localPath),
                                                        contentDescription = stringResource(R.string.cd_back_photo_preview),
                                                        contentScale = ContentScale.Fit,
                                                        filterQuality = FilterQuality.High,
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(4.dp),
                                                    )
                                                }
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        OutlinedButton(
                                                            onClick = {
                                                                backPhotoPickerLauncher.launch(
                                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                                )
                                                            },
                                                            shape = RoundedCornerShape(10.dp),
                                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .height(48.dp)
                                                                .testTag("replace_back_photo_button"),
                                                        ) {
                                                            Text(
                                                                text = stringResource(R.string.back_photo_replace),
                                                                style = MaterialTheme.typography.labelMedium,
                                                                maxLines = 1,
                                                            )
                                                        }
                                                        OutlinedButton(
                                                            onClick = onClearBackImage,
                                                            shape = RoundedCornerShape(10.dp),
                                                            contentPadding = PaddingValues(horizontal = 10.dp),
                                                            modifier = Modifier
                                                                .height(48.dp)
                                                                .testTag("remove_back_photo_button"),
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.DeleteOutline,
                                                                contentDescription = stringResource(R.string.back_photo_remove),
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        else -> {
                                            Text(
                                                text = stringResource(R.string.back_photo_hint),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                OutlinedButton(
                                                    onClick = {
                                                        backPhotoPickerLauncher.launch(
                                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                        )
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("add_back_photo_button"),
                                                ) {
                                                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(stringResource(R.string.back_photo_add), maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = launchBackCamera,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp)
                                                        .testTag("take_back_photo_button"),
                                                ) {
                                                    Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(stringResource(R.string.back_photo_take), maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (draft.isAnalyzingAi) {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = draft.aiStatusMessage ?: "Analyzing with Gemini AI...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CobaltPrimary,
                                )
                            }
                        } else if (draft.aiStatusMessage != null) {
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                color = EmeraldGain.copy(alpha = 0.1f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = EmeraldGain,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = draft.aiStatusMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        if (draft.errorMessage != null) {
                            Spacer(Modifier.height(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = draft.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Instant Appraisal, Listing & Quick Save / Export Card
            if (draft.processedImage != null &&
                (draft.computedValuation != null || draft.askingPriceDollars.isNotBlank() || draft.formattedDescription.isNotBlank())
            ) {
                item {
                    val estCents = draft.askingPriceDollars.trim().removePrefix("$").toDoubleOrNull()
                        ?.let { Math.round(it * 100.0) }?.takeIf { it > 0L }
                        ?: draft.computedValuation?.medianPriceCents
                        ?: 0L
                    val sourceLabel = when (draft.computedValuation?.sourceLabel) {
                        "MANUAL_COMPS" -> stringResource(R.string.instant_source_manual)
                        "AI_ESTIMATE" -> stringResource(R.string.instant_source_ai)
                        null -> stringResource(R.string.instant_source_ai)
                        else -> stringResource(R.string.instant_source_live)
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.5.dp, EmeraldGain.copy(alpha = 0.65f)),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("instant_appraisal_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.instant_card_heading),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = EmeraldGain,
                                    )
                                    Text(
                                        text = if (estCents > 0L) formatUsdCents(estCents) else "Enter Price",
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.testTag("instant_price_text"),
                                    )
                                    if (draft.estimatedLowCents > 0L && draft.estimatedHighCents > 0L) {
                                        Text(
                                            text = stringResource(
                                                R.string.instant_range_format,
                                                formatUsdCents(draft.estimatedLowCents),
                                                formatUsdCents(draft.estimatedHighCents),
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Surface(
                                        color = EmeraldGain.copy(alpha = 0.14f),
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(
                                            text = sourceLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = EmeraldGain,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                    if (draft.priceConfidence.isNotBlank()) {
                                        Text(
                                            text = stringResource(R.string.instant_confidence_format, draft.priceConfidence),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            if (draft.title.isNotBlank()) {
                                Text(
                                    text = draft.title,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                            }
                            val expertInput = remember(
                                draft.characterOrPlayer, draft.cardSet, draft.releaseYear, draft.cardNumber,
                                draft.category, draft.sportOrGame, draft.condition, draft.rarity, draft.variant,
                                draft.language, draft.gradingCompany, draft.gradeScore, draft.detectedSlab,
                                draft.team, draft.isRookieOrAuto, estCents, draft.priceConfidence,
                            ) {
                                ListingExpertInput(
                                    name = draft.characterOrPlayer,
                                    cardSet = draft.cardSet,
                                    releaseYear = draft.releaseYear.toIntOrNull(),
                                    cardNumber = draft.cardNumber,
                                    category = draft.category,
                                    sportOrGame = draft.sportOrGame,
                                    condition = draft.condition,
                                    rarity = draft.rarity,
                                    variantOrParallel = draft.variant,
                                    language = draft.language,
                                    gradingCompany = draft.detectedSlab?.grader?.code ?: draft.gradingCompany,
                                    gradeScore = draft.gradeScore,
                                    certNumber = draft.detectedSlab?.certNumber.orEmpty(),
                                    team = draft.team,
                                    isRookieOrAuto = draft.isRookieOrAuto,
                                    estimatedPriceCents = estCents,
                                    priceConfidence = draft.priceConfidence,
                                )
                            }
                            val routing = remember(expertInput) { ListingExpertRules.recommendPlatform(expertInput) }
                            val missingFields = remember(expertInput) { ListingExpertRules.findMissingCriticalFields(expertInput) }
                            val condNote = remember(expertInput) { ListingExpertRules.conditionNote(expertInput) }

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.listing_expert_route_format, routing.channel.label),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        TextButton(
                                            onClick = {
                                                val optimized = ListingExpertRules.buildOptimizedTitle(expertInput)
                                                if (optimized.isNotBlank()) {
                                                    onUpdateDraft { it.copy(title = optimized) }
                                                }
                                            },
                                            modifier = Modifier.testTag("instant_optimize_title_button"),
                                        ) {
                                            Text(stringResource(R.string.listing_expert_optimize_title))
                                        }
                                    }
                                    Text(
                                        text = routing.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        text = "${stringResource(R.string.listing_expert_condition_notes)}: $condNote",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            if (missingFields.isNotEmpty()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.listing_expert_needs_review, missingFields.joinToString(", ")),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }

                            if (draft.formattedDescription.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = draft.formattedDescription,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }

                            Button(
                                onClick = if (draft.savedCardId != null) onViewCollection else onSaveToCollection,
                                enabled = !draft.isSaving,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("instant_save_collection_button"),
                            ) {
                                Icon(
                                    imageVector = if (draft.savedCardId != null) Icons.Rounded.CheckCircle
                                    else Icons.Rounded.CollectionsBookmark,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (draft.savedCardId != null) stringResource(R.string.instant_action_view_collection)
                                    else stringResource(R.string.instant_action_save_collection)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onSavePhotoToDevice,
                                    enabled = !draft.isSavingPhoto,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("instant_save_photo_button"),
                                ) {
                                    if (draft.isSavingPhoto) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.instant_action_save_photo), maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val tagsList = draft.tagsInput.split(",")
                                            .map { it.trim() }
                                            .filter { it.isNotBlank() }
                                        val intent = CsvAndShareExporter.buildListingPackageShareIntent(
                                            context = context,
                                            title = draft.title.ifBlank { draft.characterOrPlayer },
                                            priceCents = estCents,
                                            condition = draft.condition.label,
                                            description = draft.formattedDescription,
                                            tags = tagsList,
                                            imageLocalPath = draft.processedImage.localPath,
                                            backImageLocalPath = draft.backProcessedImage?.localPath.orEmpty(),
                                        )
                                        runCatching { context.startActivity(intent) }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("instant_export_button"),
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.instant_action_export), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // AI Metadata & Standardized Description Form
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Card Details & Standardized Copy", style = MaterialTheme.typography.titleMedium)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CardCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = draft.category == cat,
                                    onClick = { onUpdateDraft { it.copy(category = cat) } },
                                    label = { Text("${cat.label} Card") },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draft.characterOrPlayer,
                            onValueChange = { v -> onUpdateDraft { it.copy(characterOrPlayer = v) } },
                            label = { Text("Character or Player Name") },
                            placeholder = { Text("e.g. Pikachu or Michael Jordan") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("scan_character_input"),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = draft.cardSet,
                                onValueChange = { v -> onUpdateDraft { it.copy(cardSet = v) } },
                                label = { Text("Set / Edition") },
                                placeholder = { Text("e.g. Jungle") },
                                singleLine = true,
                                modifier = Modifier.weight(1.4f),
                            )
                            OutlinedTextField(
                                value = draft.releaseYear,
                                onValueChange = { v -> onUpdateDraft { it.copy(releaseYear = v.filter(Char::isDigit).take(4)) } },
                                label = { Text("Year") },
                                placeholder = { Text("1999") },
                                singleLine = true,
                                modifier = Modifier.weight(0.7f),
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = draft.sportOrGame,
                                onValueChange = { v -> onUpdateDraft { it.copy(sportOrGame = v) } },
                                label = { Text("Game / Sport") },
                                placeholder = { Text("Pokemon / Baseball") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = draft.cardNumber,
                                onValueChange = { v -> onUpdateDraft { it.copy(cardNumber = v) } },
                                label = { Text("Card #") },
                                placeholder = { Text("60/64") },
                                singleLine = true,
                                modifier = Modifier.weight(0.8f),
                            )
                        }

                        Text("Condition", style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CardCondition.entries.forEach { cond ->
                                FilterChip(
                                    selected = draft.condition == cond,
                                    onClick = {
                                        onUpdateDraft { it.copy(condition = cond) }
                                        onRegenerateDescription()
                                    },
                                    label = { Text(cond.label, style = MaterialTheme.typography.labelMedium) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draft.formattedDescription,
                            onValueChange = { v -> onUpdateDraft { it.copy(formattedDescription = v) } },
                            label = { Text("Standardized Short Description") },
                            placeholder = { Text("Pikachu 1999 Jungle edition in Mint condition") },
                            trailingIcon = {
                                TextButton(onClick = onRegenerateDescription) { Text("Format") }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("scan_description_input"),
                        )

                        OutlinedTextField(
                            value = draft.tagsInput,
                            onValueChange = { v -> onUpdateDraft { it.copy(tagsInput = v) } },
                            label = { Text("Spreadsheet Tags (comma-separated)") },
                            placeholder = { Text("pokemon, jungle, 1999, mint, wotc") },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = draft.listingUrl,
                            onValueChange = { v -> onUpdateDraft { it.copy(listingUrl = v) } },
                            label = { Text(stringResource(R.string.slab_listing_url_label)) },
                            placeholder = { Text("https://www.psacard.com/cert/...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("scan_listing_url_input"),
                        )
                    }
                }
            }

            // Market Price Engine (Last 5 eBay + 5 TCGPlayer or 10 eBay Sports)
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Median Market Valuation", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (draft.category == CardCategory.SPORTS) {
                                        "Sports rule: Median of last 10 eBay sold sales"
                                    } else {
                                        "TCG rule: Median of last 5 eBay + 5 TCGPlayer sales"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = onFetchLivePrice,
                                enabled = !draft.isFetchingMarketPrice,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                if (draft.isFetchingMarketPrice) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                                Text("Poll APIs", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (draft.marketStatusMessage != null) {
                            Text(
                                text = draft.marketStatusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = CobaltPrimary,
                            )
                        }

                        OutlinedTextField(
                            value = draft.ebayCompsInput,
                            onValueChange = { v -> onUpdateDraft { it.copy(ebayCompsInput = v) } },
                            label = {
                                Text(
                                    if (draft.category == CardCategory.SPORTS) {
                                        "eBay Last 10 Sold Prices ($)"
                                    } else {
                                        "eBay Last 5 Sold Prices ($)"
                                    }
                                )
                            },
                            placeholder = { Text("42.00, 44.50, 41.25, 45.00, 43.00") },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (draft.category == CardCategory.TCG) {
                            OutlinedTextField(
                                value = draft.tcgPlayerCompsInput,
                                onValueChange = { v -> onUpdateDraft { it.copy(tcgPlayerCompsInput = v) } },
                                label = { Text("TCGPlayer Last 5 Sold Prices ($)") },
                                placeholder = { Text("39.99, 41.00, 40.50, 42.00, 41.75") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = onCalculateManualMedian,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Rounded.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Compute Median")
                            }

                            draft.computedValuation?.let { valRes ->
                                Text(
                                    text = "Median: ${formatUsdCents(valRes.medianPriceCents)}",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    color = EmeraldGain,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = draft.askingPriceDollars,
                                onValueChange = { v -> onUpdateDraft { it.copy(askingPriceDollars = v) } },
                                label = { Text("Asking Price ($)") },
                                placeholder = { Text("42.50") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = draft.quantity,
                                onValueChange = { v -> onUpdateDraft { it.copy(quantity = v.filter(Char::isDigit)) } },
                                label = { Text("Qty") },
                                singleLine = true,
                                modifier = Modifier.weight(0.55f),
                            )
                            OutlinedTextField(
                                value = draft.sku,
                                onValueChange = { v -> onUpdateDraft { it.copy(sku = v) } },
                                label = { Text("SKU") },
                                singleLine = true,
                                modifier = Modifier.weight(0.9f),
                            )
                        }
                    }
                }
            }

            // Cross-List Platform Selection + Save CTA
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Cross-List To Platforms", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Direct APIs (TCGPlayer, eBay, Mercari, FB Marketplace & Shopify) publish automatically on save.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MarketplacePlatform.entries.filter {
                                if (draft.category == CardCategory.SPORTS) it.supportsSports else it.supportsTcg
                            }.forEach { platform ->
                                FilterChip(
                                    selected = platform.code in draft.selectedPlatforms,
                                    onClick = { onTogglePlatform(platform.code) },
                                    label = {
                                        Text(
                                            if (platform.supportsDirectApi) "${platform.displayName} • API"
                                            else platform.displayName
                                        )
                                    },
                                )
                            }
                        }

                        val eligiblePlatforms = MarketplacePlatform.entries.filter {
                            if (draft.category == CardCategory.SPORTS) it.supportsSports else it.supportsTcg
                        }
                        val directSelectedCount = eligiblePlatforms.count {
                            it.supportsDirectApi && it.code in draft.selectedPlatforms
                        }

                        Button(
                            onClick = onSaveToSpreadsheet,
                            enabled = !draft.isSaving,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("save_card_spreadsheet_button"),
                        ) {
                            if (draft.isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.5.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.scan_action_saving))
                            } else {
                                Icon(Icons.Rounded.Save, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (directSelectedCount > 0) {
                                        stringResource(R.string.scan_action_save_and_post, directSelectedCount)
                                    } else {
                                        stringResource(R.string.scan_action_save_only)
                                    }
                                )
                            }
                        }

                        if (draft.savedCardId != null) {
                            Surface(
                                color = EmeraldGain.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = EmeraldGain)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "Saved & formatted in spreadsheet!",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                    }
                                    TextButton(onClick = onViewInSpreadsheet) {
                                        Text("View Row")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showHighResCamera) {
        HighResCardCameraScreen(
            isBatchMode = false,
            onPhotoCaptured = { _, uri ->
                showHighResCamera = false
                onImageSelected(uri)
            },
            onUseSystemCamera = {
                showHighResCamera = false
                launchSystemCamera()
            },
            onClose = { showHighResCamera = false },
            onShowMessage = { msg ->
                onUpdateDraft { it.copy(errorMessage = msg) }
            },
        )
    }

    if (showSlabScanner) {
        SlabScannerDialog(
            onCertApplied = { cert ->
                showSlabScanner = false
                onApplySlabCert(cert)
            },
            onClose = { showSlabScanner = false },
        )
    }
}
