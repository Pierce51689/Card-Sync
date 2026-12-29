package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BurstMode
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.example.R
import com.example.model.BatchCardItem
import com.example.model.BatchItemStage
import com.example.model.BatchUploadUiState
import com.example.model.formatUsdCents
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CobaltPrimary
import com.example.ui.theme.CoralLoss
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioWhite
import java.io.File

@Composable
fun BatchCaptureDock(
    state: BatchUploadUiState,
    hasLivePricingCredentials: Boolean,
    onSnapBatch: () -> Unit,
    onUploadMultiple: () -> Unit,
    onToggleRapidSnap: (Boolean) -> Unit,
    onRetryAllFailed: () -> Unit,
    onPollPrices: () -> Unit,
    onOpenPhotoVault: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onSnapBatch,
                    enabled = !state.isPublishing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_snap_button"),
                ) {
                    Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.batch_action_snap), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onUploadMultiple,
                    enabled = !state.isPublishing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_upload_button"),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.batch_action_upload_photos), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            OutlinedButton(
                onClick = onOpenPhotoVault,
                enabled = !state.isPublishing,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("batch_open_photo_vault_button"),
            ) {
                Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.photo_vault_button), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = state.rapidSnapEnabled,
                    onClick = { onToggleRapidSnap(!state.rapidSnapEnabled) },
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
                    modifier = Modifier.testTag("batch_rapid_snap_chip"),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.failedCount > 0 && !state.isPublishing) {
                        TextButton(
                            onClick = onRetryAllFailed,
                            modifier = Modifier.testTag("batch_retry_failed_button"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.batch_action_retry_failed, state.failedCount),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    } else if (hasLivePricingCredentials && state.readyCount > 0 && state.inFlightCount == 0 && !state.isPublishing) {
                        TextButton(
                            onClick = onPollPrices,
                            modifier = Modifier.testTag("batch_poll_prices_button"),
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.batch_action_poll_prices),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            if (state.totalCount > 0 && (state.inFlightCount > 0 || state.isPublishing)) {
                val targetProgress = if (state.isPublishing && state.publishTotalCount > 0) {
                    state.publishCompletedCount.toFloat() / state.publishTotalCount.toFloat()
                } else {
                    state.processedFraction
                }
                val animatedProgress by animateFloatAsState(
                    targetValue = targetProgress.coerceIn(0.04f, 1f),
                    animationSpec = spring(stiffness = Spring.StiffnessLow),
                    label = "batch_pipeline_progress",
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (state.isPublishing) {
                                    stringResource(
                                        R.string.batch_action_publishing,
                                        state.publishCompletedCount,
                                        state.publishTotalCount,
                                    )
                                } else {
                                    stringResource(
                                        R.string.batch_telemetry_summary,
                                        state.bgCount,
                                        state.aiCount,
                                        state.readyCount + state.publishedCount,
                                        state.totalCount,
                                    )
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = "${(animatedProgress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
            }
        }
    }
}

@Composable
fun BatchEmptyDropzone(
    onSnapBatch: () -> Unit,
    onUploadMultiple: () -> Unit,
    onOpenPhotoVault: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val dashColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val surfaceGrad = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
            MaterialTheme.colorScheme.surface,
        )
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(surfaceGrad)
            .drawBehind {
                drawRoundRect(
                    color = dashColor,
                    cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f), 0f),
                    ),
                )
            }
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.BurstMode,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.batch_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.batch_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepPill(stringResource(R.string.batch_step_1))
                StepPill(stringResource(R.string.batch_step_2))
                StepPill(stringResource(R.string.batch_step_3))
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onUploadMultiple,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("batch_empty_upload_button"),
            ) {
                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.batch_action_upload_photos))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onSnapBatch,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("batch_empty_snap_button"),
            ) {
                Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.batch_action_snap))
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenPhotoVault,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("batch_empty_photo_vault_button"),
            ) {
                Icon(Icons.Rounded.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.photo_vault_button))
            }
        }
    }
}

@Composable
private fun StepPill(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun BatchCardGridTile(
    item: BatchCardItem,
    onToggleSelect: () -> Unit,
    onOpenEditor: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSelectedReady = item.stage == BatchItemStage.READY && item.isSelected
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelectedReady -> MaterialTheme.colorScheme.primary
            item.stage == BatchItemStage.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
            item.stage == BatchItemStage.PUBLISHED -> EmeraldGain.copy(alpha = 0.65f)
            else -> MaterialTheme.colorScheme.outline
        },
        label = "batch_tile_border",
    )
    val borderWidth = if (isSelectedReady) 2.dp else 1.dp
    val priceCents = item.parsedAskingCents()
    val canTapEdit = item.stage == BatchItemStage.READY || item.stage == BatchItemStage.FAILED

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = canTapEdit, onClick = onOpenEditor)
            .testTag("batch_tile_${item.id}"),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            // Pure-white studio preview frame (5:7 card aspect ratio)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.76f),
            ) {
                if (item.isImageProcessed) {
                    CardWhiteStudioThumbnail(
                        localPath = item.localStudioPath,
                        thumbnailBase64 = item.thumbnailBase64,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val sourceModel = remember(item.sourceUriString) {
                        val uri = item.sourceUriString.toUri()
                        val path = uri.path
                        if (uri.scheme == "file" && !path.isNullOrBlank()) File(path) else uri
                    }
                    Surface(
                        color = StudioWhite,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        AsyncImage(
                            model = sourceModel,
                            contentDescription = stringResource(R.string.cd_batch_source_preview),
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }

                // Scrim + spinner while processing or publishing
                if (item.stage.isInFlight || item.stage == BatchItemStage.PUBLISHING) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(InkPrimary.copy(alpha = 0.36f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            shape = RoundedCornerShape(12.dp),
                            tonalElevation = 4.dp,
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.5.dp,
                                )
                                Text(
                                    text = stageLabel(item),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                // Top-left selection toggle (48dp IconButton wrapping compact 26dp circle badge)
                if (item.stage == BatchItemStage.READY) {
                    IconButton(
                        onClick = onToggleSelect,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .testTag("batch_select_${item.id}"),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (isSelectedReady) CobaltPrimary else StudioWhite.copy(alpha = 0.92f),
                            border = BorderStroke(
                                width = 1.5.dp,
                                color = if (isSelectedReady) CobaltPrimary else StudioBorder,
                            ),
                            modifier = Modifier.size(26.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(R.string.cd_batch_select_item),
                                    tint = if (isSelectedReady) StudioWhite else Color.Transparent,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                } else if (item.stage == BatchItemStage.PUBLISHED) {
                    Surface(
                        shape = CircleShape,
                        color = EmeraldGain,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .size(26.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = StudioWhite,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                // Top-right remove button (48dp IconButton wrapping 26dp dark translucent badge)
                if (item.stage != BatchItemStage.PUBLISHING) {
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .testTag("batch_remove_${item.id}"),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = InkPrimary.copy(alpha = 0.62f),
                            modifier = Modifier.size(26.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_batch_remove_item),
                                    tint = StudioWhite,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }

                // Bottom-left status badge for settled states
                if (!item.stage.isInFlight && item.stage != BatchItemStage.PUBLISHING) {
                    val (badgeBg, badgeFg, badgeIcon) = when {
                        item.stage == BatchItemStage.FAILED -> Triple(CoralLoss, StudioWhite, Icons.Rounded.ErrorOutline)
                        item.stage == BatchItemStage.PUBLISHED && item.failedPlatformCount > 0 && item.syncedPlatforms.isEmpty() ->
                            Triple(AmberGold, StudioWhite, Icons.Rounded.CheckCircle)
                        item.stage == BatchItemStage.PUBLISHED -> Triple(EmeraldGain, StudioWhite, Icons.Rounded.CheckCircle)
                        priceCents <= 0L -> Triple(AmberGold, StudioWhite, null)
                        else -> Triple(EmeraldGain, StudioWhite, Icons.Rounded.Check)
                    }
                    Surface(
                        color = badgeBg.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            if (badgeIcon != null) {
                                Icon(
                                    imageVector = badgeIcon,
                                    contentDescription = null,
                                    tint = badgeFg,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                            Text(
                                text = stageLabel(item),
                                style = MaterialTheme.typography.labelMedium,
                                color = badgeFg,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Bottom-right Front + Back indicator for paired items
                if (item.hasBackPhoto) {
                    Surface(
                        color = CobaltPrimary.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.back_photo_paired_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioWhite,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Title & set metadata
            val headline = when {
                item.title.isNotBlank() -> item.title
                item.characterOrPlayer.isNotBlank() -> item.characterOrPlayer
                item.stage == BatchItemStage.FAILED -> stringResource(R.string.batch_stage_failed)
                else -> stringResource(R.string.batch_placeholder_identifying)
            }
            Text(
                text = headline,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            val subtitle = when {
                item.stage == BatchItemStage.FAILED && !item.errorMessage.isNullOrBlank() -> item.errorMessage
                item.stage == BatchItemStage.PUBLISHED && !item.publishSummary.isNullOrBlank() -> item.publishSummary
                item.cardSet.isNotBlank() -> "${item.releaseYear} • ${item.cardSet}"
                else -> stringResource(R.string.batch_placeholder_waiting)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (item.stage == BatchItemStage.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(6.dp))

            // Footer: condition + price / retry button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.stage == BatchItemStage.FAILED) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("batch_retry_${item.id}"),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.batch_action_retry), style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = onOpenEditor,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text(stringResource(R.string.batch_action_edit), style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = shortConditionCode(item.condition.label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = formatUsdCents(priceCents),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = if (priceCents > 0L) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            AmberGold
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun BatchStickyPublishBar(
    state: BatchUploadUiState,
    onPublishSelected: () -> Unit,
    onOpenSpreadsheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 10.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            state.isPublishing -> stringResource(
                                R.string.batch_action_publishing,
                                state.publishCompletedCount,
                                state.publishTotalCount,
                            )
                            state.isAllPublished -> pluralStringResource(
                                R.plurals.batch_bottom_all_published,
                                state.publishedCount,
                                state.publishedCount,
                            )
                            else -> pluralStringResource(
                                R.plurals.batch_bottom_selected,
                                state.readyCount,
                                state.selectedReadyCount,
                                state.readyCount,
                            )
                        },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.batch_bottom_total,
                            state.selectedPlatforms.size,
                            formatUsdCents(state.selectedEstimatedTotalCents),
                            state.selectedPlatforms.size,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(12.dp))

                if (state.isAllPublished) {
                    Button(
                        onClick = onOpenSpreadsheet,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("batch_open_spreadsheet_button"),
                    ) {
                        Icon(Icons.Rounded.TableChart, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.batch_action_open_spreadsheet))
                    }
                } else {
                    val hasPlatforms = state.selectedPlatforms.isNotEmpty()
                    Button(
                        onClick = onPublishSelected,
                        enabled = state.selectedReadyCount > 0 && !state.isPublishing,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("batch_publish_button"),
                    ) {
                        if (state.isPublishing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(
                                    R.string.batch_action_publishing,
                                    state.publishCompletedCount,
                                    state.publishTotalCount,
                                )
                            )
                        } else {
                            Icon(
                                imageVector = if (hasPlatforms) Icons.Rounded.RocketLaunch else Icons.Rounded.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (hasPlatforms) {
                                    stringResource(R.string.batch_action_publish, state.selectedReadyCount)
                                } else {
                                    stringResource(R.string.batch_action_save_drafts, state.selectedReadyCount)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun stageLabel(item: BatchCardItem): String = when (item.stage) {
    BatchItemStage.QUEUED -> stringResource(R.string.batch_stage_queued)
    BatchItemStage.REMOVING_BACKGROUND -> stringResource(R.string.batch_stage_bg)
    BatchItemStage.IDENTIFYING_AI -> stringResource(R.string.batch_stage_ai)
    BatchItemStage.PRICING -> stringResource(R.string.batch_stage_pricing)
    BatchItemStage.READY -> if (item.parsedAskingCents() > 0L) {
        stringResource(R.string.batch_stage_ready)
    } else {
        stringResource(R.string.batch_stage_set_price)
    }
    BatchItemStage.FAILED -> stringResource(R.string.batch_stage_failed)
    BatchItemStage.PUBLISHING -> stringResource(R.string.batch_stage_publishing)
    BatchItemStage.PUBLISHED -> if (item.syncedPlatforms.isNotEmpty()) {
        stringResource(R.string.batch_stage_published)
    } else {
        stringResource(R.string.batch_stage_saved)
    }
}

private fun shortConditionCode(label: String): String = when (label.lowercase()) {
    "mint" -> "M"
    "near mint" -> "NM"
    "lightly played" -> "LP"
    "moderately played" -> "MP"
    "heavily played" -> "HP"
    "damaged" -> "DMG"
    else -> label.take(3).uppercase()
}
