package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.ai.AgentAction
import com.example.ai.AgentMessage
import com.example.ai.AiAgentSkill
import com.example.ai.AiPipelineMode
import com.example.ai.AiProvider
import com.example.ai.ProviderReply
import com.example.export.CsvAndShareExporter
import com.example.ui.theme.EmeraldGain
import com.example.ui.theme.JetBrainsMonoFontFamily
import java.io.File
import java.text.NumberFormat
import java.util.Locale

internal fun formatTokenCount(tokens: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(tokens.coerceAtLeast(0))

internal fun formatLatencyMs(ms: Long): String = when {
    ms < 1000L -> "${ms}ms"
    else -> String.format(Locale.US, "%.1fs", ms / 1000.0)
}

@Composable
internal fun ProviderSelectorRow(
    enabledProviders: Set<AiProvider>,
    onToggleProvider: (AiProvider) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(AiProvider.entries, key = { it.name }) { provider ->
            val configured = remember(provider) { provider.isConfigured() }
            val selected = configured && provider in enabledProviders
            FilterChip(
                selected = selected,
                onClick = { onToggleProvider(provider) },
                modifier = Modifier.testTag("ai_provider_chip_${provider.name.lowercase(Locale.US)}"),
                leadingIcon = {
                    if (configured) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) EmeraldGain
                                    else MaterialTheme.colorScheme.outline
                                )
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = provider.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!configured) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.ai_dash_add_key_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
internal fun PipelineModeRow(
    selectedMode: AiPipelineMode,
    onSelectMode: (AiPipelineMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(AiPipelineMode.entries, key = { it.name }) { mode ->
            FilterChip(
                selected = mode == selectedMode,
                onClick = { onSelectMode(mode) },
                modifier = Modifier.testTag("ai_mode_chip_${mode.name.lowercase(Locale.US)}"),
                label = {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            )
        }
    }
}

@Composable
internal fun SkillSelectorRow(
    selectedSkill: AiAgentSkill,
    onSelectSkill: (AiAgentSkill) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.ai_dash_skills_heading).uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(AiAgentSkill.entries, key = { it.name }) { skill ->
                FilterChip(
                    selected = skill == selectedSkill,
                    onClick = { onSelectSkill(skill) },
                    modifier = Modifier.testTag("ai_skill_chip_${skill.name.lowercase(Locale.US)}"),
                    label = {
                        Text(
                            text = skill.label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun ProviderSecretHintBanner(
    provider: AiProvider,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    R.string.ai_dash_secret_hint,
                    provider.secretKeyName,
                    provider.displayName,
                    provider.modelId,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cd_ai_dash_dismiss_hint),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun AgentEmptyState(
    selectedSkill: AiAgentSkill,
    onPickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.ai_dash_empty_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = stringResource(R.string.ai_dash_empty_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            text = "${stringResource(R.string.ai_dash_try_prompt)} • ${selectedSkill.label}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )

        selectedSkill.starterPrompts.forEachIndexed { idx, prompt ->
            Surface(
                onClick = { onPickPrompt(prompt) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("ai_starter_prompt_$idx"),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentMessageBubble(
    message: AgentMessage,
    onExecuteAction: (AgentMessage, AgentAction) -> Unit,
    onCopiedNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    if (message.isUser) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.88f),
                shape = RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomStart = 14.dp, bottomEnd = 14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val imgPath = message.attachedImagePath
                    if (!imgPath.isNullOrBlank()) {
                        val previewUri = remember(imgPath) {
                            if (imgPath.startsWith("/")) Uri.fromFile(File(imgPath)) else Uri.parse(imgPath)
                        }
                        AsyncImage(
                            model = previewUri,
                            contentDescription = stringResource(R.string.cd_ai_dash_attached_preview),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        )
                    }
                    SelectionContainer {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Text(
                        text = message.skill.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                    )
                }
            }
        }
        return
    }

    val successReplies = message.providerReplies.filter { it.isSuccess }
    val copiedMsg = stringResource(R.string.ai_dash_copied)
    val defaultExpanded = message.pipelineMode == AiPipelineMode.PARALLEL_COMPARE && message.providerReplies.size > 1
    var showProviders by remember(message.id) { mutableStateOf(defaultExpanded) }
    var selectedProvider by remember(message.id) {
        mutableStateOf(
            successReplies.firstOrNull()?.provider ?: message.providerReplies.firstOrNull()?.provider
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val badgeText = when {
                    message.synthesizedModel != null ->
                        stringResource(R.string.ai_dash_synthesized_badge, successReplies.size)
                    message.providerReplies.size == 1 ->
                        message.providerReplies.first().provider.displayName
                    message.providerReplies.size > 1 ->
                        "${message.pipelineMode.label} • ${successReplies.size}/${message.providerReplies.size}"
                    else -> "CardSync AI"
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                val metrics = buildList {
                    if (message.totalTokens > 0) add("${formatTokenCount(message.totalTokens)} tok")
                    if (message.latencyMs > 0L) add(formatLatencyMs(message.latencyMs))
                }.joinToString(" • ")
                if (metrics.isNotEmpty()) {
                    Text(
                        text = metrics,
                        fontFamily = JetBrainsMonoFontFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("CardSync AI Reply", message.text))
                        onCopiedNotice(copiedMsg)
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_ai_dash_copy),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val notice = message.notice
            if (!notice.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                ) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }

            SelectionContainer {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (message.groundingSources.isNotEmpty() || message.searchQueries.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                if (message.searchQueries.isNotEmpty()) {
                    Text(
                        text = "Searched: ${message.searchQueries.take(3).joinToString(" • ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (message.groundingSources.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        message.groundingSources.take(6).forEach { source ->
                            AssistChip(
                                onClick = { CsvAndShareExporter.openExternalUrl(context, source.uri) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        text = source.title.take(28),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (message.actions.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    message.actions.forEach { action ->
                        val executed = action.id in message.executedActionIds
                        AssistChip(
                            onClick = { if (!executed) onExecuteAction(message, action) },
                            enabled = !executed,
                            modifier = Modifier.testTag("ai_action_chip_${action.id}"),
                            leadingIcon = {
                                Icon(
                                    imageVector = if (executed) Icons.Rounded.CheckCircle else Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = if (executed) EmeraldGain else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = if (executed) {
                                        "${stringResource(R.string.ai_dash_action_applied)}: ${action.buttonLabel}"
                                    } else {
                                        action.buttonLabel
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                labelColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }

            if (message.providerReplies.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { showProviders = !showProviders }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.ai_dash_model_responses,
                            successReplies.size,
                            message.providerReplies.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (showProviders) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(visible = showProviders) {
                    ProviderRepliesInspector(
                        replies = message.providerReplies,
                        selectedProvider = selectedProvider,
                        onSelectProvider = { selectedProvider = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderRepliesInspector(
    replies: List<ProviderReply>,
    selectedProvider: AiProvider?,
    onSelectProvider: (AiProvider) -> Unit,
) {
    val active = replies.firstOrNull { it.provider == selectedProvider } ?: replies.firstOrNull() ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(replies, key = { it.provider.name }) { reply ->
                FilterChip(
                    selected = reply.provider == active.provider,
                    onClick = { onSelectProvider(reply.provider) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (reply.isSuccess) Icons.Rounded.Check else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (reply.isSuccess) EmeraldGain else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    label = {
                        Text(
                            text = reply.provider.displayName,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val stats = buildString {
                    append(active.modelId)
                    if (active.totalTokens > 0) {
                        append(" • ${formatTokenCount(active.promptTokens)}in/${formatTokenCount(active.completionTokens)}out (${formatTokenCount(active.totalTokens)} tok)")
                    }
                    if (active.latencyMs > 0L) {
                        append(" • ${formatLatencyMs(active.latencyMs)}")
                    }
                }
                Text(
                    text = stats,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (active.isSuccess) {
                    SelectionContainer {
                        Text(
                            text = active.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Text(
                        text = active.error ?: "No response returned.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AgentStreamingCard(
    statusLine: String,
    previewText: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = statusLine.ifBlank { "Thinking…" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (previewText.isNotBlank()) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
