package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.StudioWhite
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class FocusReticleStatus {
    FOCUSING,
    FOCUSED,
    FAILED,
}

data class FocusReticleState(
    val id: Long,
    val xPx: Float,
    val yPx: Float,
    val status: FocusReticleStatus,
)

data class ExposureUiState(
    val isSupported: Boolean = false,
    val minIndex: Int = 0,
    val maxIndex: Int = 0,
    val currentIndex: Int = 0,
    val stepEv: Float = 0f,
) {
    val currentEv: Float get() = currentIndex * stepEv
}

@Composable
internal fun CardAlignmentGuideOverlay(
    statusHint: String,
    previewAspectRatio: Float? = null,
    modifier: Modifier = Modifier,
) {
    val scrimColor = ObsidianBg.copy(alpha = 0.52f)
    val guideLineColor = StudioWhite.copy(alpha = 0.36f)
    val bracketColor = StudioWhite

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 0f || size.height <= 0f) return@Canvas
            val targetPreviewAspect = previewAspectRatio?.takeIf { it > 0.2f }
            val viewportW: Float
            val viewportH: Float
            if (targetPreviewAspect != null) {
                if (size.width / size.height > targetPreviewAspect) {
                    viewportH = size.height
                    viewportW = size.height * targetPreviewAspect
                } else {
                    viewportW = size.width
                    viewportH = size.width / targetPreviewAspect
                }
            } else {
                viewportW = size.width
                viewportH = size.height
            }

            val cardAspect = 5f / 7f
            val maxW = viewportW * 0.80f
            val maxH = viewportH * 0.80f
            val frameW: Float
            val frameH: Float
            if (maxW / maxH > cardAspect) {
                frameH = maxH
                frameW = maxH * cardAspect
            } else {
                frameW = maxW
                frameH = maxW / cardAspect
            }

            val left = (size.width - frameW) / 2f
            val top = (size.height - frameH) / 2f
            val cornerRadius = min(frameW, frameH) * 0.045f

            val cutoutPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(Offset(left, top), Size(frameW, frameH)),
                        cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                    )
                )
            }

            clipPath(cutoutPath, clipOp = ClipOp.Difference) {
                drawRect(color = scrimColor)
            }

            // Subtle inner guide outline
            drawRoundRect(
                color = guideLineColor,
                topLeft = Offset(left, top),
                size = Size(frameW, frameH),
                cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                style = Stroke(width = 1.dp.toPx()),
            )

            // Crisp corner alignment brackets
            val bracketLen = min(frameW, frameH) * 0.11f
            val strokePx = 3.dp.toPx()
            val right = left + frameW
            val bottom = top + frameH

            // Top-left
            drawLine(bracketColor, Offset(left, top + bracketLen), Offset(left, top), strokePx, StrokeCap.Round)
            drawLine(bracketColor, Offset(left, top), Offset(left + bracketLen, top), strokePx, StrokeCap.Round)
            // Top-right
            drawLine(bracketColor, Offset(right - bracketLen, top), Offset(right, top), strokePx, StrokeCap.Round)
            drawLine(bracketColor, Offset(right, top), Offset(right, top + bracketLen), strokePx, StrokeCap.Round)
            // Bottom-left
            drawLine(bracketColor, Offset(left, bottom - bracketLen), Offset(left, bottom), strokePx, StrokeCap.Round)
            drawLine(bracketColor, Offset(left, bottom), Offset(left + bracketLen, bottom), strokePx, StrokeCap.Round)
            // Bottom-right
            drawLine(bracketColor, Offset(right - bracketLen, bottom), Offset(right, bottom), strokePx, StrokeCap.Round)
            drawLine(bracketColor, Offset(right, bottom), Offset(right, bottom - bracketLen), strokePx, StrokeCap.Round)
        }

        Surface(
            color = ObsidianBg.copy(alpha = 0.72f),
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.16f)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp, start = 16.dp, end = 16.dp),
        ) {
            Text(
                text = statusHint,
                style = MaterialTheme.typography.labelMedium,
                color = StudioWhite,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun FocusReticleOverlay(
    focusState: FocusReticleState?,
    modifier: Modifier = Modifier,
) {
    if (focusState == null) return
    val targetScale = when (focusState.status) {
        FocusReticleStatus.FOCUSING -> 1.18f
        FocusReticleStatus.FOCUSED -> 0.92f
        FocusReticleStatus.FAILED -> 1.04f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "focus_reticle_scale",
    )
    val reticleColor by animateColorAsState(
        targetValue = when (focusState.status) {
            FocusReticleStatus.FOCUSING -> StudioWhite
            FocusReticleStatus.FOCUSED -> EmeraldGain
            FocusReticleStatus.FAILED -> AmberGold
        },
        label = "focus_reticle_color",
    )

    val baseSizeDp = 72.dp
    val halfPx = with(LocalDensity.current) { (baseSizeDp / 2f).toPx() }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (focusState.xPx - halfPx).roundToInt(),
                        y = (focusState.yPx - halfPx).roundToInt(),
                    )
                }
                .size(baseSizeDp),
        ) {
            val side = size.minDimension * scale.coerceAtMost(1.2f)
            val inset = (size.minDimension - side) / 2f
            drawRoundRect(
                color = reticleColor,
                topLeft = Offset(inset, inset),
                size = Size(side, side),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(width = 2.dp.toPx()),
            )
            val tick = 7.dp.toPx()
            val mid = size.minDimension / 2f
            drawLine(reticleColor, Offset(mid, inset), Offset(mid, inset + tick), 1.8.dp.toPx(), StrokeCap.Round)
            drawLine(reticleColor, Offset(mid, inset + side), Offset(mid, inset + side - tick), 1.8.dp.toPx(), StrokeCap.Round)
            drawLine(reticleColor, Offset(inset, mid), Offset(inset + tick, mid), 1.8.dp.toPx(), StrokeCap.Round)
            drawLine(reticleColor, Offset(inset + side, mid), Offset(inset + side - tick, mid), 1.8.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun ExposureSliderRail(
    exposure: ExposureUiState,
    onExposureIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ObsidianBg.copy(alpha = 0.86f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.16f)),
        modifier = modifier
            .widthIn(max = 360.dp)
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.camera_ev_label, exposure.currentEv),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = StudioWhite,
                modifier = Modifier.width(64.dp),
            )
            Slider(
                value = exposure.currentIndex.toFloat(),
                onValueChange = { onExposureIndexChange(it.roundToInt()) },
                valueRange = exposure.minIndex.toFloat()..exposure.maxIndex.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = StudioWhite,
                    activeTrackColor = CobaltPrimary,
                    inactiveTrackColor = StudioWhite.copy(alpha = 0.28f),
                ),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onExposureIndexChange(0) },
                enabled = exposure.currentIndex != 0,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = StudioWhite,
                    disabledContentColor = StudioWhite.copy(alpha = 0.35f),
                ),
            ) {
                Text(stringResource(R.string.camera_action_reset_ev), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun ZoomQuickPills(
    minZoom: Float,
    maxZoom: Float,
    currentZoom: Float,
    onSelectZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stops = listOf(1f, 1.5f, 2f).filter { it >= minZoom - 0.01f && it <= maxZoom + 0.01f }
    if (stops.size <= 1) return

    Surface(
        color = ObsidianBg.copy(alpha = 0.72f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.16f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            stops.forEach { stop ->
                val isSelected = abs(currentZoom - stop) < 0.12f
                val label = if (stop == 1.5f) {
                    "1.5×"
                } else {
                    String.format(Locale.US, "%.0f×", stop)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(width = 48.dp, height = 40.dp)
                        .clip(CircleShape)
                        .clickable { onSelectZoom(stop.coerceIn(minZoom, maxZoom)) }
                        .testTag("hd_camera_zoom_${stop.toString().replace('.', '_')}"),
                ) {
                    Surface(
                        color = if (isSelected) StudioWhite else Color.Transparent,
                        shape = CircleShape,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = if (isSelected) ObsidianBg else StudioWhite,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CameraPermissionRationaleScreen(
    isDeniedAfterRequest: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onUseSystemCamera: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp),
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopStart)
                .testTag("hd_camera_rationale_close_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_camera_close),
                tint = StudioWhite,
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 380.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ObsidianBorder),
                modifier = Modifier.size(72.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        tint = StudioWhite,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.camera_permission_title),
                style = MaterialTheme.typography.headlineSmall,
                color = StudioWhite,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(
                    if (isDeniedAfterRequest) R.string.camera_permission_denied_body
                    else R.string.camera_permission_body
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = StudioWhite.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = if (isDeniedAfterRequest) onOpenSettings else onRequestPermission,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = StudioWhite,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("hd_camera_grant_permission_button"),
            ) {
                Icon(
                    imageVector = if (isDeniedAfterRequest) Icons.Rounded.Settings else Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(
                        if (isDeniedAfterRequest) R.string.camera_action_open_settings
                        else R.string.camera_action_grant
                    )
                )
            }
            if (isDeniedAfterRequest) {
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = onRequestPermission,
                    colors = ButtonDefaults.textButtonColors(contentColor = StudioWhite),
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(stringResource(R.string.camera_action_grant))
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onUseSystemCamera,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.35f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioWhite),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("hd_camera_rationale_system_button"),
            ) {
                Text(stringResource(R.string.camera_action_use_system))
            }
        }
    }
}

@Composable
internal fun CameraUnavailableOverlay(
    unavailableReason: String? = null,
    onRetry: () -> Unit = {},
    onUseSystemCamera: () -> Unit,
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 400.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Rounded.VideocamOff,
                contentDescription = null,
                tint = StudioWhite.copy(alpha = 0.65f),
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.camera_unavailable_title),
                style = MaterialTheme.typography.titleLarge,
                color = StudioWhite,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = unavailableReason ?: stringResource(R.string.camera_unavailable_body),
                style = MaterialTheme.typography.bodyMedium,
                color = StudioWhite.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hd_camera_ios_notice_card"),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = AmberGold,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.camera_ios_notice_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = StudioWhite,
                        )
                        Text(
                            text = stringResource(R.string.camera_ios_notice_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioWhite.copy(alpha = 0.80f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onUseSystemCamera,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CobaltPrimary,
                    contentColor = StudioWhite,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("hd_camera_unavailable_system_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.camera_action_use_system))
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.35f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioWhite),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("hd_camera_unavailable_retry_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.camera_action_retry))
            }
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = onClose,
                colors = ButtonDefaults.textButtonColors(contentColor = StudioWhite.copy(alpha = 0.86f)),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("hd_camera_unavailable_close_button"),
            ) {
                Text(stringResource(R.string.camera_action_upload_instead))
            }
        }
    }
}
