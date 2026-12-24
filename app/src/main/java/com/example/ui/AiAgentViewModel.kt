package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.graphics.scale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AgentContextSnapshot
import com.example.ai.AgentMessage
import com.example.ai.AiAgentSkill
import com.example.ai.AiPipelineMode
import com.example.ai.AiProvider
import com.example.ai.ChatHistoryTurn
import com.example.ai.MultiLlmAgentOrchestrator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

private const val MAX_ATTACHMENT_SIDE_PX = 1536
private const val ATTACHMENT_JPEG_QUALITY = 86

data class AiAgentUiState(
    val messages: List<AgentMessage> = emptyList(),
    val enabledProviders: Set<AiProvider> = AiProvider.entries.filter { it.isConfigured() }.toSet()
        .ifEmpty { setOf(AiProvider.GEMINI) },
    val pipelineMode: AiPipelineMode = AiPipelineMode.ENSEMBLE_SYNTHESIS,
    val selectedSkill: AiAgentSkill = AiAgentSkill.ALL_AROUND,
    val isRunning: Boolean = false,
    val streamingPreview: String = "",
    val activeStatusLine: String = "",
    val attachedPhotoUri: Uri? = null,
    val sessionTotalTokens: Int = 0,
    val configHintProvider: AiProvider? = null,
)

class AiAgentViewModel(
    private val orchestrator: MultiLlmAgentOrchestrator = MultiLlmAgentOrchestrator(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiAgentUiState())
    val uiState: StateFlow<AiAgentUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null

    fun toggleProvider(provider: AiProvider) {
        if (!provider.isConfigured()) {
            _uiState.update {
                it.copy(configHintProvider = if (it.configHintProvider == provider) null else provider)
            }
            return
        }
        _uiState.update { state ->
            val next = state.enabledProviders.toMutableSet()
            if (provider in next) {
                if (next.size > 1) next.remove(provider)
            } else {
                next.add(provider)
            }
            state.copy(enabledProviders = next, configHintProvider = null)
        }
    }

    fun dismissConfigHint() {
        _uiState.update { it.copy(configHintProvider = null) }
    }

    fun setPipelineMode(mode: AiPipelineMode) {
        _uiState.update { it.copy(pipelineMode = mode) }
    }

    fun selectSkill(skill: AiAgentSkill) {
        _uiState.update { it.copy(selectedSkill = skill) }
    }

    fun attachPhotoUri(uri: Uri?) {
        _uiState.update { it.copy(attachedPhotoUri = uri) }
    }

    fun clearAttachedPhoto() {
        _uiState.update { it.copy(attachedPhotoUri = null) }
    }

    fun clearChat() {
        stopGeneration()
        _uiState.update {
            it.copy(
                messages = emptyList(),
                streamingPreview = "",
                activeStatusLine = "",
                sessionTotalTokens = 0,
            )
        }
    }

    fun stopGeneration() {
        activeJob?.cancel()
        activeJob = null
        _uiState.update { it.copy(isRunning = false, activeStatusLine = "", streamingPreview = "") }
    }

    fun markActionExecuted(messageId: String, actionId: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    if (msg.id == messageId) msg.copy(executedActionIds = msg.executedActionIds + actionId)
                    else msg
                }
            )
        }
    }

    fun sendPrompt(
        context: Context,
        rawPrompt: String,
        snapshot: AgentContextSnapshot,
    ) {
        val current = _uiState.value
        if (current.isRunning) return
        val prompt = rawPrompt.trim()
        val photoUri = current.attachedPhotoUri
        if (prompt.isEmpty() && photoUri == null) return

        val effectivePrompt = prompt.ifEmpty {
            "Analyze this attached card photo, inspect condition details, and suggest pricing and spreadsheet details."
        }
        val appContext = context.applicationContext
        val priorHistory = current.messages.takeLast(8).map { ChatHistoryTurn(it.isUser, it.text) }
        val skill = current.selectedSkill
        val mode = current.pipelineMode
        val providers = current.enabledProviders

        val userMsgId = "usr_${UUID.randomUUID().toString().take(8)}"
        val optimisticUserMsg = AgentMessage(
            id = userMsgId,
            isUser = true,
            text = effectivePrompt,
            attachedImagePath = photoUri?.toString(),
            skill = skill,
            pipelineMode = mode,
        )

        _uiState.update {
            it.copy(
                messages = it.messages + optimisticUserMsg,
                attachedPhotoUri = null,
                isRunning = true,
                streamingPreview = "",
                activeStatusLine = if (photoUri != null) "Preparing high-res photo…" else "Starting AI pipeline…",
                configHintProvider = null,
            )
        }

        activeJob = viewModelScope.launch {
            var prepared: EncodedAttachment? = null
            try {
                if (photoUri != null) {
                    prepared = withContext(Dispatchers.IO) { encodeAttachment(appContext, photoUri) }
                    if (prepared == null) {
                        appendAssistantMessage(
                            AgentMessage(
                                id = "err_${UUID.randomUUID().toString().take(8)}",
                                isUser = false,
                                text = "Could not read the attached photo. Please pick another image or snap again.",
                                skill = skill,
                                pipelineMode = mode,
                            ),
                            addedTokens = 0,
                        )
                        return@launch
                    }
                    val savedPath = prepared.localPreviewPath
                    _uiState.update { state ->
                        state.copy(
                            messages = state.messages.map { m ->
                                if (m.id == userMsgId) m.copy(attachedImagePath = savedPath) else m
                            }
                        )
                    }
                }

                val result = orchestrator.runPipeline(
                    userPrompt = effectivePrompt,
                    skill = skill,
                    mode = mode,
                    enabledProviders = providers,
                    history = priorHistory,
                    contextSnapshot = snapshot,
                    attachedBitmap = prepared?.bitmap,
                    attachedImageBase64 = prepared?.base64Jpeg,
                    onStatus = { status ->
                        _uiState.update { it.copy(activeStatusLine = status) }
                    },
                    onStreamChunk = { partial ->
                        _uiState.update { it.copy(streamingPreview = partial) }
                    },
                )

                appendAssistantMessage(
                    AgentMessage(
                        id = "ai_${UUID.randomUUID().toString().take(8)}",
                        isUser = false,
                        text = result.displayText,
                        skill = skill,
                        pipelineMode = mode,
                        providerReplies = result.providerReplies,
                        synthesizedModel = result.synthesizedModel,
                        totalTokens = result.totalTokens,
                        latencyMs = result.latencyMs,
                        actions = result.actions,
                        notice = result.notice,
                        groundingSources = result.groundingSources,
                        searchQueries = result.searchQueries,
                    ),
                    addedTokens = result.totalTokens,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                appendAssistantMessage(
                    AgentMessage(
                        id = "err_${UUID.randomUUID().toString().take(8)}",
                        isUser = false,
                        text = e.localizedMessage?.take(260) ?: "AI pipeline interrupted. Please retry.",
                        skill = skill,
                        pipelineMode = mode,
                    ),
                    addedTokens = 0,
                )
            } finally {
                prepared?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                activeJob = null
                _uiState.update { it.copy(isRunning = false, activeStatusLine = "", streamingPreview = "") }
            }
        }
    }

    private fun appendAssistantMessage(message: AgentMessage, addedTokens: Int) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages + message,
                sessionTotalTokens = state.sessionTotalTokens + addedTokens.coerceAtLeast(0),
                isRunning = false,
                streamingPreview = "",
                activeStatusLine = "",
            )
        }
    }

    private data class EncodedAttachment(
        val bitmap: Bitmap,
        val base64Jpeg: String,
        val localPreviewPath: String,
    )

    private fun encodeAttachment(context: Context, uri: Uri): EncodedAttachment? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            ?: return null
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sample = 1
        while (max(srcW / sample, srcH / sample) > MAX_ATTACHMENT_SIDE_PX * 2) {
            sample *= 2
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val scale = min(
            MAX_ATTACHMENT_SIDE_PX.toFloat() / decoded.width,
            MAX_ATTACHMENT_SIDE_PX.toFloat() / decoded.height,
        )
        val finalBitmap = if (scale < 1f) {
            decoded.scale(
                width = (decoded.width * scale).toInt().coerceAtLeast(1),
                height = (decoded.height * scale).toInt().coerceAtLeast(1),
            ).also { if (it != decoded && !decoded.isRecycled) decoded.recycle() }
        } else {
            decoded
        }

        val baos = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, ATTACHMENT_JPEG_QUALITY, baos)
        val jpegBytes = baos.toByteArray()
        val base64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)

        val dir = File(context.cacheDir, "ai_attachments").apply { if (!exists()) mkdirs() }
        val file = File(dir, "att_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { it.write(jpegBytes) }

        EncodedAttachment(
            bitmap = finalBitmap,
            base64Jpeg = base64,
            localPreviewPath = file.absolutePath,
        )
    }.getOrNull()
}
