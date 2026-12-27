package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BatchCardItem
import com.example.model.BatchItemStage
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.vision.CameraResolutionAnalytics

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatchItemReviewSheet(
    item: BatchCardItem,
    onDismiss: () -> Unit,
    onUpdateItem: ((BatchCardItem) -> BatchCardItem) -> Unit,
    onRegenerateDescription: () -> Unit,
    onReframePadding: (Float) -> Unit,
    onRerunAi: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.batch_editor_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(
                    onClick = onRerunAi,
                    modifier = Modifier.testTag("batch_editor_rerun_ai_button"),
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.batch_action_rerun_ai))
                }
            }

            if (!item.errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = item.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Studio preview + margin adjuster
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.width(108.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CardWhiteStudioThumbnail(
                        localPath = item.localStudioPath,
                        thumbnailBase64 = item.thumbnailBase64,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (item.outputWidth > 0 && item.outputHeight > 0) {
                        val sourceMp = CameraResolutionAnalytics.computeMegapixels(item.sourceWidth, item.sourceHeight)
                        val resLabel = if (sourceMp >= 0.95) {
                            stringResource(
                                R.string.batch_editor_resolution_with_source,
                                item.outputWidth,
                                item.outputHeight,
                                CameraResolutionAnalytics.formatMegapixels(item.sourceWidth, item.sourceHeight),
                            )
                        } else {
                            stringResource(R.string.batch_editor_resolution, item.outputWidth, item.outputHeight)
                        }
                        Text(
                            text = resLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    var sliderValue by remember(item.id, item.cropPaddingFraction) {
                        mutableFloatStateOf(item.cropPaddingFraction)
                    }
                    Text(
                        text = stringResource(R.string.batch_editor_margin),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        onValueChangeFinished = { onReframePadding(sliderValue) },
                        valueRange = 0.03f..0.16f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (item.stage == BatchItemStage.READY) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.batch_editor_include),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = item.isSelected,
                                onCheckedChange = { checked -> onUpdateItem { it.copy(isSelected = checked) } },
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = item.category == cat,
                        onClick = { onUpdateItem { it.copy(category = cat) } },
                        label = { Text(cat.label) },
                    )
                }
            }

            OutlinedTextField(
                value = item.characterOrPlayer,
                onValueChange = { v ->
                    onUpdateItem {
                        it.copy(
                            characterOrPlayer = v,
                            title = if (it.cardNumber.isNotBlank()) "$v ${it.cardNumber}".trim() else v,
                        )
                    }
                },
                label = { Text(stringResource(R.string.batch_editor_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("batch_editor_name_input"),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = item.cardSet,
                    onValueChange = { v -> onUpdateItem { it.copy(cardSet = v) } },
                    label = { Text(stringResource(R.string.batch_editor_set)) },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f),
                )
                OutlinedTextField(
                    value = item.releaseYear,
                    onValueChange = { v -> onUpdateItem { it.copy(releaseYear = v.filter(Char::isDigit).take(4)) } },
                    label = { Text(stringResource(R.string.batch_editor_year)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.7f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = item.sportOrGame,
                    onValueChange = { v -> onUpdateItem { it.copy(sportOrGame = v) } },
                    label = { Text(stringResource(R.string.batch_editor_game)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = item.cardNumber,
                    onValueChange = { v -> onUpdateItem { it.copy(cardNumber = v) } },
                    label = { Text(stringResource(R.string.batch_editor_number)) },
                    singleLine = true,
                    modifier = Modifier.weight(0.8f),
                )
            }

            Text(
                text = stringResource(R.string.batch_editor_condition),
                style = MaterialTheme.typography.labelMedium,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CardCondition.entries.forEach { cond ->
                    FilterChip(
                        selected = item.condition == cond,
                        onClick = {
                            onUpdateItem { it.copy(condition = cond) }
                            onRegenerateDescription()
                        },
                        label = { Text(cond.label, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = item.askingPriceDollars,
                    onValueChange = { v -> onUpdateItem { it.copy(askingPriceDollars = v, priceNote = null) } },
                    label = { Text(stringResource(R.string.batch_editor_price)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("batch_editor_price_input"),
                )
                OutlinedTextField(
                    value = item.quantity,
                    onValueChange = { v -> onUpdateItem { it.copy(quantity = v.filter(Char::isDigit).take(5)) } },
                    label = { Text(stringResource(R.string.batch_editor_qty)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.55f),
                )
                OutlinedTextField(
                    value = item.sku,
                    onValueChange = { v -> onUpdateItem { it.copy(sku = v) } },
                    label = { Text(stringResource(R.string.batch_editor_sku)) },
                    singleLine = true,
                    modifier = Modifier.weight(0.85f),
                )
            }

            OutlinedTextField(
                value = item.formattedDescription,
                onValueChange = { v -> onUpdateItem { it.copy(formattedDescription = v) } },
                label = { Text(stringResource(R.string.batch_editor_description)) },
                trailingIcon = {
                    TextButton(onClick = onRegenerateDescription) {
                        Text(stringResource(R.string.batch_action_format))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = item.tagsInput,
                onValueChange = { v -> onUpdateItem { it.copy(tagsInput = v) } },
                label = { Text(stringResource(R.string.batch_editor_tags)) },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onRemove,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("batch_editor_remove_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.batch_action_remove),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("batch_editor_done_button"),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.batch_action_done))
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
fun BatchQuickPriceDialog(
    selectedCount: Int,
    onDismiss: () -> Unit,
    onApply: (priceRaw: String, overwriteExisting: Boolean) -> Unit,
    onMatchMedian: () -> Unit,
) {
    var priceInput by remember { mutableStateOf("") }
    var overwriteExisting by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_quick_price_title)) },
        text = {
            Column(
                modifier = Modifier.widthIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.batch_quick_price_hint, selectedCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { priceInput = it },
                    label = { Text(stringResource(R.string.batch_quick_price_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("batch_quick_price_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { overwriteExisting = !overwriteExisting },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = overwriteExisting,
                        onCheckedChange = { overwriteExisting = it },
                    )
                    Text(
                        text = stringResource(R.string.batch_quick_price_overwrite),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(
                    onClick = {
                        onMatchMedian()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.batch_action_match_median))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(priceInput, overwriteExisting)
                    onDismiss()
                },
                enabled = priceInput.trim().removePrefix("$").toDoubleOrNull()?.let { it > 0.0 } == true,
                modifier = Modifier.testTag("batch_quick_price_apply_button"),
            ) {
                Text(stringResource(R.string.batch_action_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.batch_action_cancel))
            }
        },
    )
}
