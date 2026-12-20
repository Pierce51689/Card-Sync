package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Exposure
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.OpenInNew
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import androidx.lifecycle.compose.LocalLifecycleOwner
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
    val focusLockedHint = stringResource(R.string.camera_focus_locked)
    val focusRetryHint = stringResource(R.string.camera_focus_retry)
    val torchHint = stringResource(R.string.camera_torch_active)
    val captureErrorMsg = stringResource(R.string.camera_capture_error)

    val previewView = remember(context) {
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

    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var isCameraUnavailable by remember { mutableStateOf(false) }

    var resolutionBadge by remember { mutableStateOf(initBadge) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var flashMode by rememberSaveable { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var isTorchOn by remember { mutableStateOf(false) }
    var minZoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var currentZoom by remember { mutableFloatStateOf(1f) }
    var exposureUi by remember { mutableStateOf(ExposureUiState()) }
    var showExposureSlider by remember { mutableStateOf(false) }

    var currentRotation by remember { mutableIntStateOf(Surface.ROTATION_0) }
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
    DisposableEffect(lifecycleOwner, previewView) {
        var disposed = false
        var localProvider: ProcessCameraProvider? = null
        var localCamera: Camera? = null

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
                        isCameraUnavailable = true
                        return@addListener
                    }

                    val previewSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setAllowedResolutionMode(ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION)
                        .build()
                    val preview = Preview.Builder()
                        .setResolutionSelector(previewSelector)
                        .setTargetRotation(currentRotation)
                        .build()
                        .also { it.surfaceProvider = previewView.surfaceProvider }

                    val (camera, capture) = bindWithHighestResolutionFallback(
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

                    val updateResBadge = {
                        val res = capture.resolutionInfo?.resolution
                        if (res != null) {
                            resolutionBadge = CardImageGeometry.formatResolutionBadge(
                                width = res.width,
                                height = res.height,
                                suffix = maxHdSuffix,
                            )
                        }
                    }
                    updateResBadge()
                    previewView.post { updateResBadge() }

                    val info = camera.cameraInfo
                    hasFlashUnit = info.hasFlashUnit()
                    info.zoomState.observe(lifecycleOwner) { zs ->
                        if (zs != null) {
                            minZoom = zs.minZoomRatio
                            maxZoom = zs.maxZoomRatio
                            currentZoom = zs.zoomRatio
                        }
                    }
                    info.torchState.observe(lifecycleOwner) { ts ->
                        isTorchOn = ts == TorchState.ON
                    }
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
                    isCameraUnavailable = true
                }
            },
            mainExecutor,
        )

        onDispose {
            disposed = true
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
            showShutterFlash = true
            try {
                val (file, uri) = BatchPhotoStager.createCameraCaptureFile(context)
                val outputOptions = ImageCapture.OutputFileOptions.Builder(file).build()
                capture.targetRotation = currentRotation
                capture.flashMode = if (isTorchOn) ImageCapture.FLASH_MODE_OFF else flashMode
                capture.takePicture(
                    outputOptions,
                    cameraExecutor,
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            mainExecutor.execute {
                                isCapturing = false
                                if (file.exists() && file.length() > 0L) {
                                    latestOnPhotoCaptured(file, uri)
                                } else {
                                    runCatching { file.delete() }
                                    latestOnShowMessage(captureErrorMsg)
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            Log.e(TAG, "High-res image capture failed", exception)
                            runCatching { file.delete() }
                            mainExecutor.execute {
                                isCapturing = false
                                latestOnShowMessage(captureErrorMsg)
                            }
                        }
                    },
                )
            } catch (e: Exception) {
                Log.e(TAG, "Unable to create capture output file", e)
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

            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.16f)),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(horizontal = 4.dp),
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
                            .background(if (boundCamera != null) EmeraldGain else AmberGold),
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
                CameraUnavailableOverlay(onUseSystemCamera = handleUseSystemCamera)
            } else {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize(),
                )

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

                CardAlignmentGuideOverlay(statusHint = statusHint)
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
                            imageVector = Icons.Rounded.OpenInNew,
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
                                imageVector = Icons.Rounded.OpenInNew,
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
}

private fun bindWithHighestResolutionFallback(
    provider: ProcessCameraProvider,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner,
    selector: CameraSelector,
    preview: Preview,
    rotation: Int,
    flashMode: Int,
): Pair<Camera, ImageCapture> {
    val preferredCapture = buildMaxQualityImageCapture(
        preferHigherResolution = true,
        rotation = rotation,
        flashMode = flashMode,
    )
    return try {
        provider.unbindAll()
        val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, preferredCapture)
        camera to preferredCapture
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "High-res still + preview combination unsupported; retrying with standard capture-rate mode", e)
        provider.unbindAll()
        val fallbackCapture = buildMaxQualityImageCapture(
            preferHigherResolution = false,
            rotation = rotation,
            flashMode = flashMode,
        )
        val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, fallbackCapture)
        camera to fallbackCapture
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
