package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.TorchState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.export.CsvAndShareExporter
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.SafeFileReader
import com.example.vision.CameraResolutionAnalytics
import com.example.vision.ParsedSlabCert
import com.example.vision.SlabCertParser
import com.example.vision.SlabGrader
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private fun buildSlabScannerOptions(): BarcodeScannerOptions =
    BarcodeScannerOptions.Builder()
        .setBarcodeFormats(
            Barcode.FORMAT_QR_CODE,
            Barcode.FORMAT_CODE_128,
            Barcode.FORMAT_CODE_39,
            Barcode.FORMAT_EAN_13,
            Barcode.FORMAT_EAN_8,
            Barcode.FORMAT_UPC_A,
            Barcode.FORMAT_DATA_MATRIX,
            Barcode.FORMAT_PDF417,
        )
        .build()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SlabScannerDialog(
    onCertApplied: (ParsedSlabCert) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Camera, 1 = Manual
    var detectedCert by remember { mutableStateOf<ParsedSlabCert?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isScanningPhoto by remember { mutableStateOf(false) }

    var manualGrader by rememberSaveable { mutableStateOf(SlabGrader.PSA) }
    var manualInput by rememberSaveable { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedPermission by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            hasRequestedPermission = true
            hasCameraPermission = granted
        },
    )

    val photoNotFoundMsg = stringResource(R.string.slab_photo_not_found)
    val manualErrorMsg = stringResource(R.string.slab_manual_error)

    val photoScanner = remember { BarcodeScanning.getClient(buildSlabScannerOptions()) }
    DisposableEffect(Unit) {
        onDispose { photoScanner.close() }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            isScanningPhoto = true
            statusMessage = null
            coroutineScope.launch {
                val decodedBitmap = withContext(Dispatchers.IO) {
                    SafeFileReader.decodeOrientedBitmapBounded(context, uri, maxDim = 2048)
                }
                if (decodedBitmap == null) {
                    isScanningPhoto = false
                    statusMessage = photoNotFoundMsg
                    return@launch
                }
                val inputImage = runCatching { InputImage.fromBitmap(decodedBitmap, 0) }.getOrNull()
                if (inputImage == null) {
                    if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
                    isScanningPhoto = false
                    statusMessage = photoNotFoundMsg
                    return@launch
                }
                photoScanner.process(inputImage)
                    .addOnSuccessListener { barcodes ->
                        isScanningPhoto = false
                        var parsedMatch: ParsedSlabCert? = null
                        var rawFallback: String? = null
                        for (code in barcodes) {
                            val raw = code.rawValue ?: code.displayValue ?: continue
                            if (rawFallback == null) rawFallback = raw
                            val candidate = SlabCertParser.parse(raw)
                            if (candidate != null) {
                                parsedMatch = candidate
                                break
                            }
                        }
                        when {
                            parsedMatch != null -> {
                                detectedCert = parsedMatch
                                statusMessage = null
                            }
                            rawFallback != null -> {
                                manualInput = rawFallback
                                selectedTab = 1
                                statusMessage = context.getString(
                                    R.string.slab_barcode_unrecognized,
                                    rawFallback.take(36),
                                )
                            }
                            else -> {
                                statusMessage = photoNotFoundMsg
                            }
                        }
                    }
                    .addOnFailureListener {
                        isScanningPhoto = false
                        statusMessage = photoNotFoundMsg
                    }
                    .addOnCompleteListener {
                        if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
                    }
            }
        },
    )

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 0 && !hasCameraPermission && !hasRequestedPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler(onBack = onClose)
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("slab_scanner_close_button"),
                    ) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_slab_close),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.slab_scanner_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.slab_scanner_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !isScanningPhoto,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("slab_scan_photo_button"),
                    ) {
                        if (isScanningPhoto) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.slab_pick_photo))
                    }
                }

                // Mode Switch
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                    ) {
                        SegmentedButton(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            modifier = Modifier.testTag("slab_tab_camera"),
                        ) {
                            Text(stringResource(R.string.slab_tab_camera))
                        }
                        SegmentedButton(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            modifier = Modifier.testTag("slab_tab_manual"),
                        ) {
                            Text(stringResource(R.string.slab_tab_manual))
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Main Content
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (selectedTab == 0) {
                        if (hasCameraPermission) {
                            SlabLiveCameraView(
                                pauseScanning = detectedCert != null,
                                onBarcodeDetected = { raw ->
                                    val parsed = SlabCertParser.parse(raw)
                                    if (parsed != null) {
                                        detectedCert = parsed
                                        statusMessage = null
                                    } else {
                                        manualInput = raw
                                        selectedTab = 1
                                        statusMessage = context.getString(
                                            R.string.slab_barcode_unrecognized,
                                            raw.take(36),
                                        )
                                    }
                                },
                                onSwitchToManual = { selectedTab = 1 },
                                modifier = Modifier
                                    .widthIn(max = 560.dp)
                                    .fillMaxSize(),
                            )
                        } else {
                            SlabCameraPermissionCard(
                                isDeniedAfterRequest = hasRequestedPermission,
                                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                onOpenSettings = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                    runCatching { context.startActivity(intent) }
                                },
                                onSwitchToManual = { selectedTab = 1 },
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 560.dp)
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = "Select Grading Company",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        SlabGrader.entries.forEach { grader ->
                                            FilterChip(
                                                selected = manualGrader == grader,
                                                onClick = {
                                                    manualGrader = grader
                                                    manualError = null
                                                },
                                                label = { Text(grader.displayName) },
                                                modifier = Modifier.testTag("slab_grader_${grader.tag}"),
                                            )
                                        }
                                    }
                                    OutlinedTextField(
                                        value = manualInput,
                                        onValueChange = {
                                            manualInput = it
                                            manualError = null
                                        },
                                        label = { Text(stringResource(R.string.slab_manual_label)) },
                                        placeholder = { Text(stringResource(R.string.slab_manual_hint)) },
                                        isError = manualError != null,
                                        supportingText = manualError?.let { msg -> { Text(msg) } },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("slab_manual_cert_input"),
                                    )
                                    Button(
                                        onClick = {
                                            val parsed = SlabCertParser.fromManualEntry(manualGrader, manualInput)
                                            if (parsed != null) {
                                                detectedCert = parsed
                                                manualError = null
                                                statusMessage = null
                                            } else {
                                                manualError = manualErrorMsg
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("slab_manual_lookup_button"),
                                    ) {
                                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.slab_manual_lookup))
                                    }
                                }
                            }
                        }
                    }
                }

                // Status banner or Detected Slab Result Panel
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cert = detectedCert
                    if (cert != null) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, EmeraldGain.copy(alpha = 0.7f)),
                            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Verified,
                                        contentDescription = null,
                                        tint = EmeraldGain,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = cert.displayLabel,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                        )
                                        Text(
                                            text = "SKU: ${cert.suggestedSku} • ${cert.grader.displayName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(onClick = { detectedCert = null }) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.slab_rescan))
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.slab_detected_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { CsvAndShareExporter.openExternalUrl(context, cert.verifyUrl) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("slab_open_cert_button"),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.slab_open_cert))
                                    }
                                    Button(
                                        onClick = { onCertApplied(cert) },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1.3f)
                                            .height(48.dp)
                                            .testTag("slab_apply_button"),
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.slab_apply_button))
                                    }
                                }
                            }
                        }
                    } else if (!statusMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                        ) {
                            Text(
                                text = statusMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun SlabLiveCameraView(
    pauseScanning: Boolean,
    onBarcodeDetected: (String) -> Unit,
    onSwitchToManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val latestPaused by rememberUpdatedState(pauseScanning)
    val latestCallback by rememberUpdatedState(onBarcodeDetected)
    var torchEnabled by remember { mutableStateOf(false) }
    var isStreaming by remember { mutableStateOf(false) }
    var cameraUnavailable by remember { mutableStateOf(false) }
    var retryAttempt by remember { mutableIntStateOf(0) }

    val previewView = remember(context, retryAttempt) {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    val scanner = remember { BarcodeScanning.getClient(buildSlabScannerOptions()) }
    DisposableEffect(scanner) {
        onDispose { scanner.close() }
    }

    val controller = remember(context) {
        val analysisSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1920, 1440),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                )
            )
            .build()
        LifecycleCameraController(context).apply {
            cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisResolutionSelector = analysisSelector
            isPinchToZoomEnabled = true
            isTapToFocusEnabled = true
        }
    }

    LaunchedEffect(retryAttempt, isStreaming, cameraUnavailable) {
        if (!isStreaming && !cameraUnavailable) {
            delay(6000L)
            if (!isStreaming && !cameraUnavailable) {
                CameraResolutionAnalytics.recordWarning("SLAB", "Slab scanner preview did not start within 6s.")
                cameraUnavailable = true
            }
        }
    }

    DisposableEffect(lifecycleOwner, controller, scanner, previewView, retryAttempt, cameraUnavailable) {
        if (cameraUnavailable) {
            return@DisposableEffect onDispose {}
        }

        var disposed = false
        var lastDispatchedRaw: String? = null
        var cameraStateObserver: Observer<CameraState>? = null
        var observedInfo: androidx.camera.core.CameraInfo? = null
        val streamObserver = Observer<PreviewView.StreamState> { state ->
            if (state == PreviewView.StreamState.STREAMING) {
                isStreaming = true
            }
        }
        val torchObserver = Observer<Int> { ts ->
            torchEnabled = ts == TorchState.ON
        }

        previewView.controller = controller
        previewView.previewStreamState.observe(lifecycleOwner, streamObserver)
        controller.torchState.observe(lifecycleOwner, torchObserver)
        controller.setImageAnalysisAnalyzer(
            mainExecutor,
            MlKitAnalyzer(
                listOf(scanner),
                ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED,
                mainExecutor,
            ) { result ->
                if (latestPaused) return@MlKitAnalyzer
                val barcodes = result?.getValue(scanner) ?: return@MlKitAnalyzer
                for (code in barcodes) {
                    val raw = code.rawValue ?: code.displayValue ?: continue
                    if (raw == lastDispatchedRaw) continue
                    lastDispatchedRaw = raw
                    latestCallback(raw)
                    break
                }
            },
        )
        runCatching {
            controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            controller.bindToLifecycle(lifecycleOwner)
        }.onFailure { err ->
            CameraResolutionAnalytics.recordWarning("SLAB", "Slab scanner bind failed: ${err.localizedMessage ?: err.javaClass.simpleName}")
            cameraUnavailable = true
        }
        controller.initializationFuture.addListener(
            {
                if (disposed || cameraUnavailable) return@addListener
                runCatching {
                    val info = controller.cameraInfo ?: run {
                        cameraUnavailable = true
                        return@runCatching
                    }
                    observedInfo = info
                    cameraStateObserver = Observer<CameraState> { state ->
                        val error = state.error ?: return@Observer
                        CameraResolutionAnalytics.recordWarning("SLAB", "Slab camera error (${error.code}, ${error.type})")
                        if (error.type == CameraState.ErrorType.CRITICAL || !isStreaming) {
                            cameraUnavailable = true
                        }
                    }.also { info.cameraState.observe(lifecycleOwner, it) }

                    val map = Camera2CameraInfo.from(info)
                        .getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    val bestYuv = map?.getOutputSizes(ImageFormat.YUV_420_888)
                        ?.minByOrNull { size ->
                            abs(size.width.toLong() * size.height.toLong() - 1920L * 1440L)
                        }
                    CameraResolutionAnalytics.recordSlabScannerBound(
                        analysisWidth = bestYuv?.width ?: 1920,
                        analysisHeight = bestYuv?.height ?: 1440,
                    )
                }.onFailure {
                    cameraUnavailable = true
                }
            },
            mainExecutor,
        )
        onDispose {
            disposed = true
            previewView.previewStreamState.removeObserver(streamObserver)
            controller.torchState.removeObserver(torchObserver)
            cameraStateObserver?.let { observedInfo?.cameraState?.removeObserver(it) }
            runCatching { controller.clearImageAnalysisAnalyzer() }
            runCatching { controller.enableTorch(false) }
            runCatching { controller.unbind() }
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.inverseSurface),
    ) {
        if (cameraUnavailable) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.VideocamOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.camera_unavailable_title),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.slab_ios_notice_compact),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            isStreaming = false
                            cameraUnavailable = false
                            retryAttempt += 1
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("slab_camera_retry_button"),
                    ) {
                        Text(stringResource(R.string.camera_action_retry))
                    }
                    Button(
                        onClick = onSwitchToManual,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("slab_camera_manual_fallback_button"),
                    ) {
                        Text(stringResource(R.string.slab_tab_manual))
                    }
                }
            }
        } else {
            androidx.compose.runtime.key(retryAttempt) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Targeting frame overlay
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    2.dp,
                    if (pauseScanning) EmeraldGain else MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.85f),
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.78f)
                    .height(170.dp),
            ) {}

            // Hint pill
            Surface(
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.78f),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp),
            ) {
                Text(
                    text = stringResource(R.string.slab_camera_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }

            // Torch toggle
            IconButton(
                onClick = {
                    val next = !torchEnabled
                    torchEnabled = next
                    runCatching { controller.enableTorch(next) }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .background(
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(999.dp),
                    )
                    .testTag("slab_torch_toggle_button"),
            ) {
                Icon(
                    imageVector = if (torchEnabled) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                    contentDescription = stringResource(R.string.cd_slab_torch),
                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}

@Composable
private fun SlabCameraPermissionCard(
    isDeniedAfterRequest: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchToManual: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Rounded.QrCodeScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.slab_camera_permission_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.slab_camera_permission_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = if (isDeniedAfterRequest) onOpenSettings else onRequestPermission,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text(
                    stringResource(
                        if (isDeniedAfterRequest) R.string.slab_camera_permission_settings
                        else R.string.slab_camera_permission_grant
                    )
                )
            }
            OutlinedButton(
                onClick = onSwitchToManual,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text(stringResource(R.string.slab_tab_manual))
            }
        }
    }
}
