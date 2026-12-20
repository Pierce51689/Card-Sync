package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.AgentAction
import com.example.ai.AgentContextSnapshot
import com.example.ai.AgentMessage
import com.example.ai.AiAgentSkill
import com.example.ai.AiPipelineMode
import com.example.ai.AiProvider
import com.example.ui.AiAgentUiState
import com.example.ui.batch.BatchPhotoStager
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun AiAgentDashPanel(
    state: AiAgentUiState,
    contextSnapshot: AgentContextSnapshot,
    onClose: () -> Unit,
    onClearChat: () -> Unit,
    onToggleProvider: (AiProvider) -> Unit,
    onDismissConfigHint: () -> Unit,
    onSelectMode: (AiPipelineMode) -> Unit,
    onSelectSkill: (AiAgentSkill) -> Unit,
    onAttachPhoto: (Uri?) -> Unit,
    onClearPhoto: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onExecuteAction: (AgentMessage, AgentAction) -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var draftPrompt by rememberSaveable { mutableStateOf("") }
    var controlsExpanded by rememberSaveable { mutableStateOf(true) }
    var showHdCamera by remember { mutableStateOf(false) }
    var pendingSystemCameraUri by remember { mutableStateOf<Uri?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> if (uri != null) onAttachPhoto(uri) },
    )
    val systemCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
        onResult = { success ->
            val uri = pendingSystemCameraUri
            pendingSystemCameraUri = null
            if (success && uri != null) onAttachPhoto(uri)
        },
    )

    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.isRunning) {
        val total = state.messages.size + if (state.isRunning) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    val submitCurrent: () -> Unit = {
        val trimmed = draftPrompt.trim()
        if (!state.isRunning && (trimmed.isNotEmpty() || state.attachedPhotoUri != null)) {
            draftPrompt = ""
            onSendPrompt(trimmed)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .imePadding()
            .testTag("ai_agent_dash_panel"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ai_dash_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (state.sessionTotalTokens > 0) {
                        stringResource(R.string.ai_dash_tokens_short, formatTokenCount(state.sessionTotalTokens))
                    } else {
                        "${state.enabledProviders.size} active • ${state.pipelineMode.label}"
                    },
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = { controlsExpanded = !controlsExpanded },
                modifier = Modifier.testTag("ai_dash_toggle_controls"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = stringResource(R.string.cd_ai_dash_toggle_controls),
                    tint = if (controlsExpanded) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.messages.isNotEmpty()) {
                IconButton(
                    onClick = onClearChat,
                    modifier = Modifier.testTag("ai_dash_clear_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_ai_dash_clear),
                    )
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("ai_dash_close_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_ai_dash_close),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        AnimatedVisibility(visible = controlsExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ProviderSelectorRow(
                    enabledProviders = state.enabledProviders,
                    onToggleProvider = onToggleProvider,
                )
                state.configHintProvider?.let { hintProvider ->
                    ProviderSecretHintBanner(
                        provider = hintProvider,
                        onDismiss = onDismissConfigHint,
                    )
                }
                PipelineModeRow(
                    selectedMode = state.pipelineMode,
                    onSelectMode = onSelectMode,
                )
                SkillSelectorRow(
                    selectedSkill = state.selectedSkill,
                    onSelectSkill = onSelectSkill,
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = contextSnapshot.summaryPillText(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = state.selectedSkill.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.messages.isEmpty() && !state.isRunning) {
                item(key = "empty_state") {
                    AgentEmptyState(
                        selectedSkill = state.selectedSkill,
                        onPickPrompt = { starter ->
                            draftPrompt = ""
                            onSendPrompt(starter)
                        },
                    )
                }
            }
            items(state.messages, key = { it.id }) { msg ->
                AgentMessageBubble(
                    message = msg,
                    onExecuteAction = onExecuteAction,
                    onCopiedNotice = onNotifyMessage,
                )
            }
            if (state.isRunning) {
                item(key = "streaming_card") {
                    AgentStreamingCard(
                        statusLine = state.activeStatusLine,
                        previewText = state.streamingPreview,
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        val attachedUri = state.attachedPhotoUri
        if (attachedUri != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = attachedUri,
                        contentDescription = stringResource(R.string.cd_ai_dash_attached_preview),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.ai_dash_photo_attached),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClearPhoto) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_ai_dash_remove_photo),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    enabled = !state.isRunning,
                    modifier = Modifier.testTag("ai_dash_gallery_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = stringResource(R.string.cd_ai_dash_attach_gallery),
                    )
                }
                IconButton(
                    onClick = { showHdCamera = true },
                    enabled = !state.isRunning,
                    modifier = Modifier.testTag("ai_dash_camera_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoCamera,
                        contentDescription = stringResource(R.string.cd_ai_dash_attach_camera),
                    )
                }
                OutlinedTextField(
                    value = draftPrompt,
                    onValueChange = { draftPrompt = it.take(4000) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_dash_prompt_input"),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.ai_dash_composer_hint),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrent() }),
                )
                Spacer(Modifier.width(2.dp))
                if (state.isRunning) {
                    FilledIconButton(
                        onClick = onStopGeneration,
                        modifier = Modifier.testTag("ai_dash_stop_button"),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = stringResource(R.string.cd_ai_dash_stop),
                        )
                    }
                } else {
                    val canSend = draftPrompt.isNotBlank() || state.attachedPhotoUri != null
                    FilledIconButton(
                        onClick = submitCurrent,
                        enabled = canSend,
                        modifier = Modifier.testTag("ai_dash_send_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = stringResource(R.string.cd_ai_dash_send),
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }

    if (showHdCamera) {
        HighResCardCameraScreen(
            isBatchMode = false,
            onPhotoCaptured = { _, uri ->
                showHdCamera = false
                onAttachPhoto(uri)
            },
            onUseSystemCamera = {
                showHdCamera = false
                runCatching {
                    val (_, uri) = BatchPhotoStager.createCameraCaptureFile(context)
                    pendingSystemCameraUri = uri
                    systemCameraLauncher.launch(uri)
                }.onFailure {
                    onNotifyMessage(context.getString(R.string.batch_camera_unavailable))
                }
            },
            onClose = { showHdCamera = false },
            onShowMessage = onNotifyMessage,
        )
    }
}
