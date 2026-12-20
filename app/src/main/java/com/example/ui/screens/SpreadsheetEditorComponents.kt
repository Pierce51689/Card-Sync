package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddAPhoto
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SheetColumnFormat
import com.example.model.SheetWorkspaceConfig
import com.example.model.TradingCard
import com.example.spreadsheet.QUICK_FORMULA_TEMPLATES
import com.example.ui.components.CardWhiteStudioThumbnail
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.util.Locale

@Composable
fun SpreadsheetFormulaBar(
    cellRefLabel: String,
    columnHeader: String,
    draftValue: String,
    isEditable: Boolean,
    isDirty: Boolean,
    activeRowNumber: Int,
    lastDataRow: Int,
    onDraftChange: (String) -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    onExpandEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var fxMenuOpen by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.widthIn(min = 52.dp),
            ) {
                Text(
                    text = cellRefLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                )
            }

            Box {
                IconButton(
                    onClick = { fxMenuOpen = true },
                    enabled = isEditable,
                    modifier = Modifier.testTag("formula_bar_fx_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Functions,
                        contentDescription = stringResource(R.string.cd_sheet_insert_formula),
                        tint = if (draftValue.trim().startsWith("=")) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                DropdownMenu(
                    expanded = fxMenuOpen,
                    onDismissRequest = { fxMenuOpen = false },
                    modifier = Modifier.heightIn(max = 360.dp),
                ) {
                    QUICK_FORMULA_TEMPLATES.forEach { tpl ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(tpl.label, style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        tpl.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                fxMenuOpen = false
                                onDraftChange(tpl.buildFormula(activeRowNumber, lastDataRow.coerceAtLeast(2)))
                            },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = draftValue,
                onValueChange = onDraftChange,
                enabled = isEditable,
                singleLine = true,
                placeholder = {
                    Text(
                        text = if (isEditable) "Edit $columnHeader or enter =formula…" else "Tap any cell to edit or enter =formula",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = if (draftValue.trim().startsWith("=")) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (isDirty) onCommit() }),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("formula_bar_input"),
            )

            if (isEditable && !isDirty) {
                IconButton(
                    onClick = onExpandEditor,
                    modifier = Modifier.testTag("formula_bar_expand_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = stringResource(R.string.cd_sheet_expand_editor),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (isDirty && isEditable) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("formula_bar_cancel_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.batch_action_cancel),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                IconButton(
                    onClick = onCommit,
                    modifier = Modifier.testTag("formula_bar_apply_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.batch_action_apply),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCustomColumnDialog(
    onDismiss: () -> Unit,
    onConfirm: (label: String, format: SheetColumnFormat) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var format by remember { mutableStateOf(SheetColumnFormat.TEXT) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sheet_add_column_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(40) },
                    label = { Text(stringResource(R.string.sheet_column_name_label)) },
                    placeholder = { Text("e.g. PSA Grade, Binder Slot, Profit 2") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.sheet_column_format_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetColumnFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = format == fmt,
                            onClick = { format = fmt },
                            label = { Text(fmt.label) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(label, format) },
                enabled = label.isNotBlank(),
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

@Composable
fun NamedVariablesDialog(
    currentVariables: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, String>) -> Unit,
) {
    val editable = remember(currentVariables) {
        mutableStateMapOf<String, String>().apply { putAll(currentVariables) }
    }
    var newKey by remember { mutableStateOf("") }
    var newVal by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sheet_variables_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Reference any variable inside Excel/Sheets formulas (plus built-in row aliases: QTY, COST, MEDIAN, ASK, FEES, PROFIT, PI, E).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                editable.entries.sortedBy { it.key }.forEach { (k, v) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = k,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            modifier = Modifier.weight(0.46f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedTextField(
                            value = v,
                            onValueChange = { editable[k] = it.take(120) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier.weight(0.42f),
                        )
                        if (k !in SheetWorkspaceConfig.DEFAULT_VARIABLES) {
                            IconButton(onClick = { editable.remove(k) }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.batch_action_remove),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            Spacer(Modifier.width(48.dp))
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                Text(
                    text = stringResource(R.string.sheet_add_variable_label),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = newKey,
                        onValueChange = { newKey = it.uppercase(Locale.US).replace(Regex("[^A-Z0-9_]"), "_").take(28) },
                        placeholder = { Text("NAME") },
                        singleLine = true,
                        modifier = Modifier.weight(0.48f),
                    )
                    OutlinedTextField(
                        value = newVal,
                        onValueChange = { newVal = it.take(120) },
                        placeholder = { Text("Value") },
                        singleLine = true,
                        modifier = Modifier.weight(0.36f),
                    )
                    IconButton(
                        onClick = {
                            val k = newKey.trim()
                            val v = newVal.trim()
                            if (k.isNotEmpty() && k.first().isLetter() && v.isNotEmpty()) {
                                editable[k] = v
                                newKey = ""
                                newVal = ""
                            }
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.sheet_add_variable_label))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(editable.toMap()) }) {
                Text(stringResource(R.string.sheet_save_variables))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.batch_action_cancel))
            }
        },
    )
}

@Composable
fun ImportGoogleSheetUrlDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sheet_import_url_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste a shared Google Sheets link (anyone with link can view / published to web as CSV) or any public CSV URL. Row 1 should contain column headers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.take(600) },
                    label = { Text("Google Sheets or CSV URL") },
                    placeholder = { Text("https://docs.google.com/spreadsheets/d/...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImport(url.trim()) },
                enabled = url.trim().startsWith("http://", true) || url.trim().startsWith("https://", true),
            ) {
                Text(stringResource(R.string.sheet_action_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.batch_action_cancel)) }
        },
    )
}

@Composable
fun CellPhotoPickerDialog(
    card: TradingCard,
    currentImageFormula: String,
    onDismiss: () -> Unit,
    onPickGallery: () -> Unit,
    onSnapCamera: () -> Unit,
    onApplyImageUrl: (String) -> Unit,
) {
    var urlInput by remember(currentImageFormula) { mutableStateOf(currentImageFormula) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cell Photo • ${card.title.take(28)}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CardWhiteStudioThumbnail(
                    localPath = card.imageLocalPath,
                    thumbnailBase64 = card.thumbnailBase64,
                    modifier = Modifier.width(110.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onPickGallery,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Gallery", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onSnapCamera,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.AddAPhoto, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("HD Cam", maxLines = 1)
                    }
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it.take(500) },
                    label = { Text("Or =IMAGE() HTTPS URL") },
                    placeholder = { Text("https://example.com/card.jpg") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = urlInput.trim()
                    val formula = if (trimmed.startsWith("=IMAGE(", true)) trimmed
                    else if (trimmed.isNotBlank()) "=IMAGE(\"$trimmed\")"
                    else ""
                    onApplyImageUrl(formula)
                },
                enabled = urlInput.isNotBlank() || currentImageFormula.isNotBlank(),
            ) {
                Text(if (urlInput.isBlank()) "Clear URL" else "Set URL")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.batch_action_done)) }
        },
    )
}

@Composable
fun ExpandedCellEditorDialog(
    cellRef: String,
    header: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$cellRef • $header") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(1200) },
                minLines = 5,
                maxLines = 12,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = if (text.trim().startsWith("=")) JetBrainsMonoFontFamily else MaterialTheme.typography.bodyMedium.fontFamily,
                ),
                placeholder = { Text("Enter card listing description, value, or =formula...") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onSave(text) }) { Text(stringResource(R.string.batch_action_apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.batch_action_cancel)) }
        },
    )
}
