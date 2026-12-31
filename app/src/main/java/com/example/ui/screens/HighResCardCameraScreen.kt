package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.batch.BatchPhotoStager
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.StudioWhite
import com.example.vision.CameraResolutionAnalytics
import com.example.vision.CardImageGeometry
import kotlinx.coroutines.delay
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "HighResCardCamera"

/**
 * Full-screen in-app CameraX capture studio tuned for the sensor's highest still resolution and
 * sharpest detail (`CAPTURE_MODE_MAXIMIZE_QUALITY`, JPEG quality 100, uncropped 4:3 sensor frame,
 * `HIGHEST_AVAILABLE_STRATEGY` + `PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE` with automatic fallback).
 */
@Composable
fun HighResCardCameraScreen(
    isBatchMode: Boolean,
    rapidSnapEnabled: Boolean = false,
    capturedCount: Int = 0,
    lastCapturedPath: String? = null,
    onToggleRapidSnap: (Boolean) -> Unit = {},
    onPhotoCaptured: (file: File, uri: Uri) -> Unit,
    onUseSystemCamera: () -> Unit,
    onClose: () -> Unit,
    onShowMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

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

    // Re-check permission if the user granted it in Android App Settings and returned.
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

    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !hasRequestedPermission) {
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
        if (!hasCameraPermission) {
            CameraPermissionRationaleScreen(
                isDeniedAfterRequest = hasRequestedPermission,
                onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                onOpenSettings = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    runCatching { context.startActivity(intent) }
                },
                onUseSystemCamera = onUseSystemCamera,
                onClose = onClose,
            )
        } else {
            HighResCameraViewfinder(
                isBatchMode = isBatchMode,
                rapidSnapEnabled = rapidSnapEnabled,
                capturedCount = capturedCount,
                lastCapturedPath = lastCapturedPath,
                onToggleRapidSnap = onToggleRapidSnap,
                onPhotoCaptured = onPhotoCaptured,
                onUseSystemCamera = onUseSystemCamera,
                onClose = onClose,
                onShowMessage = onShowMessage,
            )
        }
    }
}

@Composable
private fun HighResCameraViewfinder(
    isBatchMode: Boolean,
    rapidSnapEnabled: Boolean,
    capturedCount: Int,
    lastCapturedPath: String?,
    onToggleRapidSnap: (Boolean) -> Unit,
    onPhotoCaptured: (file: File, uri: Uri) -> Unit,
    onUseSystemCamera: () -> Unit,
    onClose: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose { cameraExecutor.shutdown() }
    }

    val latestOnPhotoCaptured by rememberUpdatedState(onPhotoCaptured)
    val latestOnShowMessage by rememberUpdatedState(onShowMessage)

    val initBadge = stringResource(R.string.camera_badge_initializing)
    val maxHdSuffix = stringResource(R.string.camera_badge_max_hd)
    val defaultHint = stringResource(R.string.camera_guide_hint)
    val capturingHint = stringResource(R.string.camera_capturing_hold_steady)
    val focusLockedHint = stringResource(R.string.camera_focus_locked)
    val focusRetryHint = stringResource(R.string.camera_focus_retry)
    val torchHint = stringResource(R.string.camera_torch_active)
    val captureErrorMsg = stringResource(R.string.camera_capture_error)
    val reasonInUse = stringResource(R.string.camera_unavailable_reason_in_use)
    val reasonDisabled = stringResource(R.string.camera_unavailable_reason_disabled)
    val reasonTimeout = stringResource(R.string.camera_unavailable_reason_timeout)

    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isCameraUnavailable by remember { mutableStateOf(false) }
    var unavailableReason by remember { mutableStateOf<String?>(null) }
    var isPreviewStreaming by remember { mutableStateOf(false) }
    var retryAttempt by remember { mutableIntStateOf(0) }

    val previewView = remember(context, retryAttempt) {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            // COMPATIBLE ensures reliable Compose overlay compositing inside a full-screen Dialog;
            // it affects only the live preview and does not alter full-resolution ImageCapture output.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.BLACK)
        }
    }

    var resolutionBadge by remember { mutableStateOf(initBadge) }
    var previewAspectRatio by remember { mutableStateOf<Float?>(null) }
    var showAnalyticsDialog by remember { mutableStateOf(false) }
    val analyticsSnapshot by CameraResolutionAnalytics.snapshot.collectAsStateWithLifecycle()
    var hasFlashUnit by remember { mutableStateOf(false) }
    var flashMode by rememberSaveable { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var isTorchOn by remember { mutableStateOf(false) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var exposureUi by remember { mutableStateOf(ExposureUiState()) }
    var showExposureSlider by remember { mutableStateOf(false) }

    val displayRotation = view.display?.rotation ?: Surface.ROTATION_0
    var currentRotation by remember { mutableIntStateOf(displayRotation) }
    var focusState by remember { mutableStateOf<FocusReticleState?>(null) }
    var isCapturing by remember { mutableStateOf(false) }
    var showShutterFlash by remember { mutableStateOf(false) }

    LaunchedEffect(focusState?.id, focusState?.status) {
        val current = focusState ?: return@LaunchedEffect
        if (current.status != FocusReticleStatus.FOCUSING) {
            delay(1100L)
            if (focusState?.id == current.id) {
                focusState = null
            }
        }
    }

    LaunchedEffect(showShutterFlash) {
        if (showShutterFlash) {
            delay(110L)
            showShutterFlash = false
        }
    }

    // Surface clear fallback UI (including iPhone/iOS notice) if a remote preview or virtual
    // camera stays stuck on a black frame without throwing a synchronous bind exception.
    LaunchedEffect(retryAttempt, isPreviewStreaming, isCameraUnavailable) {
        if (!isPreviewStreaming && !isCameraUnavailable) {
            delay(6000L)
            if (!isPreviewStreaming && !isCameraUnavailable) {
                CameraResolutionAnalytics.recordWarning(
                    category = "STREAM",
                    message = "Camera preview did not reach STREAMING state within 6s.",
                )
                unavailableReason = reasonTimeout
                isCameraUnavailable = true
            }
        }
    }

    // Track physical device orientation for crisp upright EXIF tags on captured JPEGs.
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45 until 135 -> Surface.ROTATION_270
                    in 135 until 225 -> Surface.ROTATION_180
                    in 225 until 315 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                if (rotation != currentRotation) {
                    currentRotation = rotation
                    imageCapture?.targetRotation = rotation
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose { listener.disable() }
    }

    // Bind CameraX Preview + maximum-resolution ImageCapture.
    // Including isCameraUnavailable in the key guarantees onDispose releases camera hardware
    // immediately on async errors or stream timeouts.
    DisposableEffect(lifecycleOwner, previewView, retryAttempt, isCameraUnavailable) {
        if (isCameraUnavailable) {
            return@DisposableEffect onDispose {}
        }

        var disposed = false
        var localProvider: ProcessCameraProvider? = null
        var localCamera: Camera? = null
        var streamObserver: Observer<PreviewView.StreamState>? = null
        var cameraStateObserver: Observer<CameraState>? = null
        var zoomObserver: Observer<ZoomState>? = null
        var torchObserver: Observer<Int>? = null

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (disposed) return@addListener
                try {
                    val provider = future.get()
                    localProvider = provider
                    cameraProvider = provider

                    val selector = when {
                        provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> null
                    }
                    if (selector == null) {
                        CameraResolutionAnalytics.recordWarning("BIND", "No hardware back or front camera available.")
                        unavailableReason = reasonTimeout
                        isCameraUnavailable = true
                        return@addListener
                    }

                    val previewRotation = view.display?.rotation ?: currentRotation
                    val previewSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setAllowedResolutionMode(ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION)
                        .build()
                    val preview = Preview.Builder()
                        .setResolutionSelector(previewSelector)
                        .setTargetRotation(previewRotation)
                        .build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }

                    val (camera, capture, bindTierLabel) = bindWithHighestResolutionFallback(
                        provider = provider,
                        lifecycleOwner = lifecycleOwner,
                        selector = selector,
                        preview = preview,
                        rotation = currentRotation,
                        flashMode = flashMode,
                    )
                    localCamera = camera
                    boundCamera = camera
                    imageCapture = capture
                    isCameraUnavailable = false

                    var lastReportedCaptureRes: android.util.Size? = null
                    val updateResolutionAndAnalytics = {
                        val capRes = capture.resolutionInfo?.resolution
                        val prevInfo = preview.resolutionInfo
                        val prevRes = prevInfo?.resolution
                        if (prevInfo != null && prevRes != null && prevRes.width > 0 && prevRes.height > 0) {
                            val rot = prevInfo.rotationDegrees
                            previewAspectRatio = if (rot == 90 || rot == 270) {
                                prevRes.height.toFloat() / prevRes.width.toFloat()
                            } else {
                                prevRes.width.toFloat() / prevRes.height.toFloat()
                            }
                        }
                        if (capRes != null) {
                            resolutionBadge = CardImageGeometry.formatResolutionBadge(
                                width = capRes.width,
                                height = capRes.height,
                                suffix = maxHdSuffix,
                            )
                        }
                        if (capRes != null && capRes != lastReportedCaptureRes) {
                            lastReportedCaptureRes = capRes
                            CameraResolutionAnalytics.recordCameraBound(
                                cameraInfo = camera.cameraInfo,
                                modeLabel = if (isBatchMode) "Batch HD" else "Single HD",
                                bindTierLabel = bindTierLabel,
                                previewResolution = prevRes,
                                captureResolution = capRes,
                            )
                        }
                    }
                    updateResolutionAndAnalytics()

                    streamObserver = Observer<PreviewView.StreamState> { streamState ->
                        if (streamState == PreviewView.StreamState.STREAMING) {
                            isPreviewStreaming = true
                            updateResolutionAndAnalytics()
                        }
                    }.also { previewView.previewStreamState.observe(lifecycleOwner, it) }

                    val info = camera.cameraInfo
                    hasFlashUnit = info.hasFlashUnit()

                    cameraStateObserver = Observer<CameraState> { state ->
                        val error = state.error ?: return@Observer
                        CameraResolutionAnalytics.recordWarning(
                            category = "CAMERA_STATE",
                            message = "CameraX state error (${error.code}, ${error.type}): ${error.cause?.localizedMessage ?: "unknown"}",
                        )
                        if (error.type == CameraState.ErrorType.CRITICAL || !isPreviewStreaming) {
                            unavailableReason = when (error.code) {
                                CameraState.ERROR_CAMERA_IN_USE,
                                CameraState.ERROR_MAX_CAMERAS_IN_USE,
                                -> reasonInUse
                                CameraState.ERROR_CAMERA_DISABLED -> reasonDisabled
                                else -> context.getString(R.string.camera_unavailable_reason_generic, error.code)
                            }
                            isPreviewStreaming = false
                            isCameraUnavailable = true
                        }
                    }.also { info.cameraState.observe(lifecycleOwner, it) }

                    zoomObserver = Observer<ZoomState> { zs ->
                        minZoom = zs.minZoomRatio
                        maxZoom = zs.maxZoomRatio
                        currentZoom = zs.zoomRatio
                    }.also { info.zoomState.observe(lifecycleOwner, it) }

                    torchObserver = Observer<Int> { ts ->
                        isTorchOn = ts == TorchState.ON
                    }.also { info.torchState.observe(lifecycleOwner, it) }

                    val exp = info.exposureState
                    exposureUi = ExposureUiState(
                        isSupported = exp.isExposureCompensationSupported,
                        minIndex = exp.exposureCompensationRange.lower,
                        maxIndex = exp.exposureCompensationRange.upper,
                        currentIndex = exp.exposureCompensationIndex,
                        stepEv = exp.exposureCompensationStep.toFloat(),
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to bind high-resolution CameraX use cases", e)
                    CameraResolutionAnalytics.recordWarning(
                        category = "BIND",
                        message = "CameraX bind failed: ${e.localizedMessage ?: e.javaClass.simpleName}",
                    )
                    unavailableReason = null
                    isCameraUnavailable = true
                }
            },
            mainExecutor,
        )

        onDispose {
            disposed = true
            streamObserver?.let { previewView.previewStreamState.removeObserver(it) }
            cameraStateObserver?.let { localCamera?.cameraInfo?.cameraState?.removeObserver(it) }
            zoomObserver?.let { localCamera?.cameraInfo?.zoomState?.removeObserver(it) }
            torchObserver?.let { localCamera?.cameraInfo?.torchState?.removeObserver(it) }
            runCatching { localCamera?.cameraControl?.enableTorch(false) }
            runCatching { localProvider?.unbindAll() }
            boundCamera = null
            imageCapture = null
            cameraProvider = null
        }
    }

    val handleUseSystemCamera: () -> Unit = {
        runCatching { boundCamera?.cameraControl?.enableTorch(false) }
        runCatching { cameraProvider?.unbindAll() }
        onUseSystemCamera()
    }

    val triggerCapture: () -> Unit = {
        val capture = imageCapture
        if (capture != null && !isCapturing) {
            isCapturing = true
            val captureStartMs = SystemClock.elapsedRealtime()
            var captureStartedFired = false
            try {
                val (file, uri) = BatchPhotoStager.createCameraCaptureFile(context)
                val outputOptions = ImageCapture.OutputFileOptions.Builder(file).build()
                capture.targetRotation = currentRotation
                capture.flashMode = if (isTorchOn) ImageCapture.FLASH_MODE_OFF else flashMode
                capture.takePicture(
                    outputOptions,
                    cameraExecutor,
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onCaptureStarted() {
                            captureStartedFired = true
                            mainExecutor.execute {
                                showShutterFlash = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }

                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            val latencyMs = (SystemClock.elapsedRealtime() - captureStartMs).coerceAtLeast(0L)
                            val validFile = file.exists() && file.length() > 0L
                            if (validFile) {
                                CameraResolutionAnalytics.recordCaptureFile(file = file, latencyMs = latencyMs)
                            }
                            mainExecutor.execute {
                                if (!captureStartedFired) {
                                    showShutterFlash = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                isCapturing = false
                                if (validFile) {
                                    latestOnPhotoCaptured(file, uri)
                                } else {
                                    runCatching { file.delete() }
                                    CameraResolutionAnalytics.recordWarning("CAPTURE", "Saved JPEG file was empty.")
                                    latestOnShowMessage(captureErrorMsg)
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.e(TAG, "High-res image capture failed", exception)
                            runCatching { file.delete() }
                            CameraResolutionAnalytics.recordWarning(
                                category = "CAPTURE",
                                message = "Still capture error (${exception.imageCaptureError}): ${exception.localizedMessage ?: "unknown"}",
                            )
                            mainExecutor.execute {
                                isCapturing = false
                                latestOnShowMessage(captureErrorMsg)
                            }
                        }
                    },
                )
            } catch (e: Exception) {
                Log.e(TAG, "Unable to create capture output file", e)
                CameraResolutionAnalytics.recordWarning("CAPTURE", "Failed to open capture output: ${e.localizedMessage}")
                isCapturing = false
                latestOnShowMessage(captureErrorMsg)
            }
        }
    }

    val shutterScale by animateFloatAsState(
        targetValue = if (isCapturing) 0.86f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "shutter_scale",
    )
    val flashPulseAlpha by animateFloatAsState(
        targetValue = if (showShutterFlash) 0.35f else 0f,
        animationSpec = tween(durationMillis = 100),
        label = "shutter_flash_alpha",
    )

    val statusHint = when {
        isCapturing -> capturingHint
        focusState?.status == FocusReticleStatus.FOCUSED -> focusLockedHint
        focusState?.status == FocusReticleStatus.FAILED -> focusRetryHint
        isTorchOn -> torchHint
        else -> defaultHint
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Top bar: close, live bound hardware resolution readout, and lighting/EV controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianBg.copy(alpha = 0.94f))
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("hd_camera_close_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_camera_close),
                    tint = StudioWhite,
                )
            }

            val analyticsCd = stringResource(R.string.cd_camera_resolution_analytics)
            val badgeDotColor = when {
                boundCamera == null -> AmberGold
                analyticsSnapshot.warnings.isNotEmpty() -> AmberGold
                else -> EmeraldGain
            }
            Surface(
                onClick = { showAnalyticsDialog = true },
                color = ObsidianCard,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.16f)),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 4.dp)
                    .semantics { contentDescription = analyticsCd }
                    .testTag("hd_camera_resolution_badge_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(badgeDotColor),
                    )
                    Text(
                        text = resolutionBadge,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = StudioWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("hd_camera_resolution_badge"),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Analytics,
                        contentDescription = null,
                        tint = StudioWhite.copy(alpha = 0.72f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasFlashUnit) {
                    IconButton(
                        onClick = {
                            val next = when (flashMode) {
                                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                                else -> ImageCapture.FLASH_MODE_OFF
                            }
                            flashMode = next
                            imageCapture?.flashMode = next
                            if (next != ImageCapture.FLASH_MODE_OFF && isTorchOn) {
                                boundCamera?.cameraControl?.enableTorch(false)
                            }
                        },
                        modifier = Modifier.testTag("hd_camera_flash_button"),
                    ) {
                        val (icon, cd) = when (flashMode) {
                            ImageCapture.FLASH_MODE_AUTO -> Icons.Rounded.FlashAuto to R.string.cd_camera_flash_auto
                            ImageCapture.FLASH_MODE_ON -> Icons.Rounded.FlashOn to R.string.cd_camera_flash_on
                            else -> Icons.Rounded.FlashOff to R.string.cd_camera_flash_off
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = stringResource(cd),
                            tint = if (flashMode == ImageCapture.FLASH_MODE_OFF) StudioWhite.copy(alpha = 0.72f) else AmberGold,
                        )
                    }

                    IconButton(
                        onClick = {
                            val enable = !isTorchOn
                            if (enable && flashMode != ImageCapture.FLASH_MODE_OFF) {
                                flashMode = ImageCapture.FLASH_MODE_OFF
                                imageCapture?.flashMode = ImageCapture.FLASH_MODE_OFF
                            }
                            boundCamera?.cameraControl?.enableTorch(enable)
                        },
                        modifier = Modifier.testTag("hd_camera_torch_button"),
                    ) {
                        Icon(
                            imageVector = if (isTorchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                            contentDescription = stringResource(R.string.cd_camera_torch_toggle),
                            tint = if (isTorchOn) AmberGold else StudioWhite.copy(alpha = 0.72f),
                        )
                    }
                }

                if (exposureUi.isSupported) {
                    IconButton(
                        onClick = { showExposureSlider = !showExposureSlider },
                        modifier = Modifier.testTag("hd_camera_exposure_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Exposure,
                            contentDescription = stringResource(R.string.cd_camera_exposure_toggle),
                            tint = if (showExposureSlider || exposureUi.currentIndex != 0) CobaltPrimary else StudioWhite.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        }

        // Uncropped 4:3 viewfinder + gestures + alignment guide + zoom/EV overlays
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black),
        ) {
            if (isCameraUnavailable) {
                CameraUnavailableOverlay(
                    unavailableReason = unavailableReason,
                    onRetry = {
                        unavailableReason = null
                        isPreviewStreaming = false
                        isCameraUnavailable = false
                        retryAttempt += 1
                    },
                    onUseSystemCamera = handleUseSystemCamera,
                    onClose = onClose,
                )
            } else {
                androidx.compose.runtime.key(retryAttempt) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Separate pointerInput modifiers so tap-to-focus and pinch-to-zoom both respond smoothly.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(boundCamera, previewView) {
                            detectTapGestures { offset ->
                                val camera = boundCamera ?: return@detectTapGestures
                                val id = System.nanoTime()
                                focusState = FocusReticleState(
                                    id = id,
                                    xPx = offset.x,
                                    yPx = offset.y,
                                    status = FocusReticleStatus.FOCUSING,
                                )
                                val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                                val action = FocusMeteringAction.Builder(
                                    point,
                                    FocusMeteringAction.FLAG_AF or
                                        FocusMeteringAction.FLAG_AE or
                                        FocusMeteringAction.FLAG_AWB,
                                )
                                    .setAutoCancelDuration(5, TimeUnit.SECONDS)
                                    .build()
                                val focusFuture = camera.cameraControl.startFocusAndMetering(action)
                                focusFuture.addListener(
                                    {
                                        val ok = runCatching { focusFuture.get().isFocusSuccessful }.getOrDefault(false)
                                        if (focusState?.id == id) {
                                            focusState = focusState?.copy(
                                                status = if (ok) FocusReticleStatus.FOCUSED else FocusReticleStatus.FAILED,
                                            )
                                        }
                                    },
                                    mainExecutor,
                                )
                            }
                        }
                        .pointerInput(boundCamera, minZoom, maxZoom) {
                            detectTransformGestures { _, _, zoom, _ ->
                                val camera = boundCamera ?: return@detectTransformGestures
                                if (zoom != 1f && maxZoom > minZoom) {
                                    val next = (currentZoom * zoom).coerceIn(minZoom, maxZoom)
                                    currentZoom = next
                                    camera.cameraControl.setZoomRatio(next)
                                }
                            }
                        },
                )

                CardAlignmentGuideOverlay(
                    statusHint = statusHint,
                    previewAspectRatio = previewAspectRatio,
                )
                FocusReticleOverlay(focusState = focusState)

                if (flashPulseAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(StudioWhite.copy(alpha = flashPulseAlpha)),
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AnimatedVisibility(visible = showExposureSlider && exposureUi.isSupported) {
                        ExposureSliderRail(
                            exposure = exposureUi,
                            onExposureIndexChange = { idx ->
                                val clamped = idx.coerceIn(exposureUi.minIndex, exposureUi.maxIndex)
                                exposureUi = exposureUi.copy(currentIndex = clamped)
                                boundCamera?.cameraControl?.setExposureCompensationIndex(clamped)
                            },
                        )
                    }
                    ZoomQuickPills(
                        minZoom = minZoom,
                        maxZoom = maxZoom,
                        currentZoom = currentZoom,
                        onSelectZoom = { target ->
                            currentZoom = target
                            boundCamera?.cameraControl?.setZoomRatio(target)
                        },
                    )
                }
            }
        }

        // Bottom capture control dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianBg.copy(alpha = 0.96f))
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isBatchMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = rapidSnapEnabled,
                        onClick = { onToggleRapidSnap(!rapidSnapEnabled) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.BurstMode,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.batch_action_rapid_snap),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = ObsidianCard,
                            labelColor = StudioWhite.copy(alpha = 0.85f),
                            iconColor = StudioWhite.copy(alpha = 0.85f),
                            selectedContainerColor = CobaltPrimary,
                            selectedLabelColor = StudioWhite,
                            selectedLeadingIconColor = StudioWhite,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = rapidSnapEnabled,
                            borderColor = StudioWhite.copy(alpha = 0.22f),
                        ),
                        modifier = Modifier.testTag("hd_camera_rapid_snap_chip"),
                    )

                    TextButton(
                        onClick = handleUseSystemCamera,
                        colors = ButtonDefaults.textButtonColors(contentColor = StudioWhite.copy(alpha = 0.8f)),
                        modifier = Modifier.testTag("hd_camera_system_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = stringResource(R.string.cd_camera_system_fallback),
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.camera_action_system), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left slot: batch last-capture thumbnail (or empty balance spacer)
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (isBatchMode && !lastCapturedPath.isNullOrBlank()) {
                        val thumbFile = remember(lastCapturedPath) { File(lastCapturedPath) }
                        Box(modifier = Modifier.size(52.dp)) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.5.dp, StudioWhite.copy(alpha = 0.8f)),
                                color = ObsidianCard,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                AsyncImage(
                                    model = thumbFile,
                                    contentDescription = stringResource(R.string.cd_camera_last_capture),
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.High,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (capturedCount > 0) {
                                Surface(
                                    color = EmeraldGain,
                                    shape = CircleShape,
                                    modifier = Modifier.align(Alignment.TopEnd),
                                ) {
                                    Text(
                                        text = capturedCount.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = StudioWhite,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Center slot: precision shutter button
                val shutterCd = stringResource(R.string.cd_camera_shutter)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .semantics { contentDescription = shutterCd }
                        .clickable(
                            enabled = boundCamera != null && !isCapturing && !isCameraUnavailable,
                            role = Role.Button,
                            onClick = triggerCapture,
                        )
                        .testTag("hd_camera_shutter_button"),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(3.5.dp, StudioWhite),
                        modifier = Modifier.fillMaxSize(),
                    ) {}
                    Surface(
                        shape = CircleShape,
                        color = if (boundCamera != null && !isCameraUnavailable) StudioWhite else StudioWhite.copy(alpha = 0.35f),
                        modifier = Modifier
                            .size(58.dp)
                            .scale(shutterScale),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isCapturing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(26.dp),
                                    strokeWidth = 2.5.dp,
                                    color = ObsidianBg,
                                )
                            }
                        }
                    }
                }

                // Right slot: Done button in batch mode, or System Camera fallback in single mode
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    if (isBatchMode) {
                        Button(
                            onClick = onClose,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (capturedCount > 0) EmeraldGain else ObsidianCard,
                                contentColor = StudioWhite,
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("hd_camera_done_button"),
                        ) {
                            Text(
                                text = if (capturedCount > 0) {
                                    stringResource(R.string.camera_action_done_count, capturedCount)
                                } else {
                                    stringResource(R.string.camera_action_done)
                                },
                                maxLines = 1,
                            )
                        }
                    } else {
                        TextButton(
                            onClick = handleUseSystemCamera,
                            colors = ButtonDefaults.textButtonColors(contentColor = StudioWhite.copy(alpha = 0.85f)),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("hd_camera_system_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.cd_camera_system_fallback),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.camera_action_system), maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    if (showAnalyticsDialog) {
        CameraAnalyticsDialog(
            snapshot = analyticsSnapshot,
            onClearLog = CameraResolutionAnalytics::clearLog,
            onDismiss = { showAnalyticsDialog = false },
        )
    }
}

private fun bindWithHighestResolutionFallback(
    provider: ProcessCameraProvider,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    selector: CameraSelector,
    preview: Preview,
    rotation: Int,
    flashMode: Int,
): Triple<Camera, ImageCapture, String> {
    val preferredCapture = buildMaxQualityImageCapture(
        preferHigherResolution = true,
        rotation = rotation,
        flashMode = flashMode,
    )
    return try {
        provider.unbindAll()
        val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, preferredCapture)
        Triple(camera, preferredCapture, "MAX_QUALITY_HIGHEST_RES")
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "High-res still + preview combination unsupported; retrying with standard capture-rate mode", e)
        try {
            provider.unbindAll()
            val fallbackCapture = buildMaxQualityImageCapture(
                preferHigherResolution = false,
                rotation = rotation,
                flashMode = flashMode,
            )
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, fallbackCapture)
            Triple(camera, fallbackCapture, "MAX_QUALITY_FALLBACK_RATE")
        } catch (e2: IllegalArgumentException) {
            Log.w(TAG, "Max quality fallback rejected; binding safe latency compatibility stream", e2)
            provider.unbindAll()
            val safeSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()
            val safeCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(98)
                .setResolutionSelector(safeSelector)
                .setTargetRotation(rotation)
                .setFlashMode(flashMode)
                .build()
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, safeCapture)
            Triple(camera, safeCapture, "SAFE_COMPATIBILITY_FALLBACK")
        }
    }
}

private fun buildMaxQualityImageCapture(
    preferHigherResolution: Boolean,
    rotation: Int,
    flashMode: Int,
): ImageCapture {
    val resolutionSelector = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
        .setAllowedResolutionMode(
            if (preferHigherResolution) {
                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
            } else {
                ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
            }
        )
        .build()

    return ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        .setJpegQuality(100)
        .setResolutionSelector(resolutionSelector)
        .setTargetRotation(rotation)
        .setFlashMode(flashMode)
        .build()
}
