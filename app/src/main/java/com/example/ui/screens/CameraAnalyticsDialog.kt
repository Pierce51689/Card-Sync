package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.ui.theme.AmberGold
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianBorder
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.StudioWhite
import com.example.vision.AnalyticsLevel
import com.example.vision.CameraAnalyticsSnapshot
import com.example.vision.CameraResolutionAnalytics
import kotlin.math.roundToInt

@Composable
internal fun CameraAnalyticsDialog(
    snapshot: CameraAnalyticsSnapshot,
    onClearLog: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, ObsidianBorder),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .testTag("camera_analytics_dialog"),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Analytics,
                        contentDescription = null,
                        tint = EmeraldGain,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(R.string.camera_analytics_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = StudioWhite,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (snapshot.warnings.isEmpty() && snapshot.boundCaptureWidth > 0) {
                        Surface(
                            color = EmeraldGain.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, EmeraldGain.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = EmeraldGain,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.camera_analytics_optimal),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = StudioWhite,
                                )
                            }
                        }
                    } else if (snapshot.warnings.isNotEmpty()) {
                        snapshot.warnings.forEach { warning ->
                            Surface(
                                color = AmberGold.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = AmberGold,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = warning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StudioWhite,
                                    )
                                }
                            }
                        }
                    }

                    // Pipeline Telemetry Card
                    Surface(
                        color = ObsidianCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StudioWhite.copy(alpha = 0.12f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MetricRow(
                                label = "Capture Stream",
                                value = if (snapshot.boundCaptureWidth > 0) {
                                    "${snapshot.boundCaptureWidth}×${snapshot.boundCaptureHeight} • " +
                                        "${CameraResolutionAnalytics.formatMegapixels(snapshot.boundCaptureWidth, snapshot.boundCaptureHeight)} MP"
                                } else {
                                    "—"
                                },
                            )
                            if (snapshot.bindTierLabel.isNotBlank()) {
                                MetricRow(label = "CameraX Mode", value = snapshot.bindTierLabel)
                            }
                            MetricRow(
                                label = "Preview Stream",
                                value = if (snapshot.boundPreviewWidth > 0) {
                                    "${snapshot.boundPreviewWidth}×${snapshot.boundPreviewHeight}"
                                } else {
                                    "—"
                                },
                            )
                            snapshot.sensorCapabilities?.let { sensor ->
                                MetricRow(
                                    label = "Sensor HAL",
                                    value = "${sensor.hardwareLevelLabel} • " +
                                        if (sensor.maxReportedJpegWidth > 0) {
                                            "${CameraResolutionAnalytics.formatMegapixels(sensor.maxReportedJpegWidth, sensor.maxReportedJpegHeight)} MP max JPEG"
                                        } else {
                                            "unknown max JPEG"
                                        },
                                )
                                val minFocusCm = sensor.minFocusDistanceCm
                                val focusLabel = when {
                                    sensor.hasFixedFocusLens -> "Fixed focus"
                                    minFocusCm != null -> "Min ~${minFocusCm.roundToInt()} cm"
                                    else -> if (sensor.supportsContinuousPictureAf) "Continuous AF" else "Standard AF"
                                }
                                MetricRow(label = "Lens Focus", value = focusLabel)
                            }
                            if (snapshot.lastCaptureWidth > 0) {
                                HorizontalDivider(color = StudioWhite.copy(alpha = 0.1f))
                                MetricRow(
                                    label = "Last JPEG",
                                    value = "${snapshot.lastCaptureWidth}×${snapshot.lastCaptureHeight} " +
                                        "(${CameraResolutionAnalytics.formatMegapixels(snapshot.lastCaptureWidth, snapshot.lastCaptureHeight)} MP) " +
                                        "• ${snapshot.lastCaptureLatencyMs} ms",
                                )
                            }
                            if (snapshot.lastStudioOutputWidth > 0) {
                                MetricRow(
                                    label = "Studio PNG",
                                    value = "${snapshot.lastStudioCropWidth}×${snapshot.lastStudioCropHeight} crop (x${snapshot.lastStudioSampleSize}) -> " +
                                        "${snapshot.lastStudioOutputWidth}×${snapshot.lastStudioOutputHeight}",
                                )
                            }
                            if (snapshot.slabAnalysisWidth > 0) {
                                MetricRow(
                                    label = "Slab Scanner",
                                    value = "${snapshot.slabAnalysisWidth}×${snapshot.slabAnalysisHeight}",
                                )
                            }
                        }
                    }

                    Text(
                        text = "Session Analytics Log (${snapshot.events.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = StudioWhite.copy(alpha = 0.78f),
                    )
                    if (snapshot.events.isEmpty()) {
                        Text(
                            text = stringResource(R.string.camera_analytics_log_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioWhite.copy(alpha = 0.56f),
                        )
                    } else {
                        snapshot.events.forEach { evt ->
                            val accent = if (evt.level == AnalyticsLevel.WARN) AmberGold else EmeraldGain
                            Surface(
                                color = ObsidianCard,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "${evt.formattedTime()} • ${evt.category}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = accent,
                                    )
                                    Text(
                                        text = evt.message,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                        ),
                                        color = StudioWhite.copy(alpha = 0.9f),
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (snapshot.events.isNotEmpty()) {
                        TextButton(
                            onClick = onClearLog,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("camera_analytics_clear_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.camera_analytics_clear),
                                color = StudioWhite.copy(alpha = 0.78f),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("camera_analytics_close_button"),
                    ) {
                        Text(stringResource(R.string.camera_analytics_close))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = StudioWhite.copy(alpha = 0.68f),
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
            ),
            color = StudioWhite,
        )
    }
}
