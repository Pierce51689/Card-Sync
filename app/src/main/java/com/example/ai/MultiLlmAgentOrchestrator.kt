package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.network.UrlInventorySyncService
import com.example.spreadsheet.parseCellRef
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.util.Locale
import java.util.UUID

private const val TAG = "MultiLlmOrchestrator"
private const val GEMINI_PRIMARY_MODEL = "gemini-4-hydrogen"
private const val GEMINI_FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val GEMINI_PRIMARY_TIMEOUT_MS = 25_000L
private const val GEMINI_FALLBACK_TIMEOUT_MS = 35_000L
private const val GEMINI_DEEP_PRIMARY_TIMEOUT_MS = 50_000L
private const val GEMINI_DEEP_FALLBACK_TIMEOUT_MS = 30_000L
private const val GEMINI_MAX_OUTPUT_TOKENS = 8192
private const val GEMINI_DEEP_MAX_OUTPUT_TOKENS = 65_536
private const val GEMINI_DEEP_FALLBACK_MAX_TOKENS = 16_384
private const val MAX_PARSED_ACTIONS = 5

private val TRANSIENT_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)
private val ACTIONS_BLOCK_REGEX = Regex("```cardsync_actions\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

private const val ACTION_PROTOCOL_SPEC = """
When (and only when) it genuinely helps the user execute a concrete change inside CardSync, append ONE fenced JSON array at the very end of your reply:
```cardsync_actions
[
  {"type":"set_cell_formula","cellRef":"O2","formula":"=ROUND(N2*0.95,2)","label":"Set O2 = 95% Median"},
  {"type":"update_description","description":"Pikachu 1999 Jungle edition in Mint condition..."},
  {"type":"update_pricing","askDollars":24.99,"costDollars":10.00,"medianDollars":26.00},
  {"type":"add_card","title":"Pikachu 60/64","character":"Pikachu","cardSet":"Jungle","year":1999,"cardNumber":"60/64","condition":"Mint","game":"Pokemon","category":"TCG","description":"Pikachu 1999 Jungle edition in Mint condition","askDollars":12.00,"costDollars":4.00,"qty":1,"tags":["pokemon","jungle","1999"]},
  {"type":"add_linked_url","label":"My Store Sheet","url":"https://docs.google.com/spreadsheets/d/..."},
  {"type":"run_price_sync"},
  {"type":"export_xlsx"},
  {"type":"navigate_tab","tab":"SPREADSHEET"},
  {"type":"open_batch_manager"}
]
```
Rules for actions:
- Only include actions relevant to the user's request (max 5). Omit the block entirely if no app action is needed.
- For update_pricing, omit any field you do not want to change.
- For navigate_tab, valid tabs are DASHBOARD, SPREADSHEET, SCAN, PLATFORMS.
- For add_linked_url, only emit real public https:// or http:// URLs explicitly provided by the user.
- Never invent live marketplace prices you did not see in the context or user message.
"""

data class OrchestrationResult(
    val displayText: String,
    val providerReplies: List<ProviderReply>,
    val synthesizedModel: String?,
    val totalTokens: Int,
    val latencyMs: Long,
    val actions: List<AgentAction>,
    val notice: String? = null,
    val groundingSources: List<GroundingSource> = emptyList(),
    val searchQueries: List<String> = emptyList(),
)

/**
 * Coordinates Gemini (via keyless Firebase AI Logic + App Check) alongside optional ChatGPT,
 * Claude, and Grok REST APIs in parallel, with optional Gemini ensemble synthesis and
 * structured CardSync app action parsing.
 */
class MultiLlmAgentOrchestrator(
    private val externalClients: ExternalLlmClients = ExternalLlmClients(),
) {

    private fun buildGeminiModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.45f
                maxOutputTokens = GEMINI_MAX_OUTPUT_TOKENS
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryGemini by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL; LOW balances quality and speed.
        buildGeminiModel(GEMINI_PRIMARY_MODEL, ThinkingLevel.LOW)
    }

    private val fallbackGemini by lazy {
        buildGeminiModel(GEMINI_FALLBACK_MODEL, ThinkingLevel.MINIMAL)
    }

    private val deepResearchGemini by lazy {
        Firebase.ai.generativeModel(
            modelName = GEMINI_PRIMARY_MODEL,
            generationConfig = generationConfig {
                temperature = 0.35f
                maxOutputTokens = GEMINI_DEEP_MAX_OUTPUT_TOKENS
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.HIGH
                }
            },
            tools = listOf(Tool.googleSearch()),
        )
    }

    private val deepResearchFallback by lazy {
        Firebase.ai.generativeModel(
            modelName = GEMINI_FALLBACK_MODEL,
            generationConfig = generationConfig {
                temperature = 0.35f
                maxOutputTokens = GEMINI_DEEP_FALLBACK_MAX_TOKENS
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            },
            tools = listOf(Tool.googleSearch()),
        )
    }

    suspend fun runPipeline(
        userPrompt: String,
        skill: AiAgentSkill,
        mode: AiPipelineMode,
        enabledProviders: Set<AiProvider>,
        history: List<ChatHistoryTurn>,
        contextSnapshot: AgentContextSnapshot,
        attachedBitmap: Bitmap? = null,
        attachedImageBase64: String? = null,
        onStatus: (String) -> Unit = {},
        onStreamChunk: (String) -> Unit = {},
    ): OrchestrationResult {
        val started = System.currentTimeMillis()
        val systemPrompt = buildSystemPrompt(skill)
        val contextualUserPrompt = buildContextualUserPrompt(contextSnapshot, userPrompt)

        if (mode == AiPipelineMode.FAST_SINGLE || mode == AiPipelineMode.DEEP_RESEARCH) {
            val deepMode = mode == AiPipelineMode.DEEP_RESEARCH
            onStatus(
                if (deepMode) "Deep Search via ${AiProvider.GEMINI.displayName} (High thinking + Google Search)…"
                else "Streaming ${AiProvider.GEMINI.displayName}…"
            )
            val reply = queryGemini(
                systemPrompt = systemPrompt,
                history = history,
                userPrompt = contextualUserPrompt,
                bitmap = attachedBitmap,
                deepSearch = deepMode,
                onChunk = onStreamChunk,
            )
            val latency = System.currentTimeMillis() - started
            val (cleanText, actions) = if (reply.isSuccess) {
                parseActions(reply.text)
            } else {
                (reply.error ?: "Gemini was unable to respond. Please retry.") to emptyList()
            }
            return OrchestrationResult(
                displayText = cleanText,
                providerReplies = listOf(reply.copy(text = if (reply.isSuccess) cleanText else reply.text)),
                synthesizedModel = null,
                totalTokens = reply.totalTokens,
                latencyMs = latency,
                actions = actions,
                groundingSources = reply.groundingSources,
                searchQueries = reply.searchQueries,
            )
        }

        val requested = if (enabledProviders.isEmpty()) setOf(AiProvider.GEMINI) else enabledProviders
        val configured = AiProvider.entries.filter { it in requested && it.isConfigured() }
        val unconfigured = AiProvider.entries.filter { it in requested && !it.isConfigured() }
        val activeProviders = configured.ifEmpty { listOf(AiProvider.GEMINI) }

        val notice = buildString {
            if (unconfigured.isNotEmpty()) {
                val names = unconfigured.joinToString(", ") { "${it.displayName} (${it.secretKeyName})" }
                append("Skipped unconfigured: $names. Add keys in AI Studio Secrets.")
            }
        }.takeIf { it.isNotBlank() }

        val activeLabel = activeProviders.joinToString(" + ") { it.displayName }
        onStatus("Querying $activeLabel in parallel…")

        val streamGeminiLive = activeProviders.size == 1 && activeProviders.first() == AiProvider.GEMINI
        val replies = coroutineScope {
            activeProviders.map { provider ->
                async {
                    val reply = when (provider) {
                        AiProvider.GEMINI -> queryGemini(
                            systemPrompt = systemPrompt,
                            history = history,
                            userPrompt = contextualUserPrompt,
                            bitmap = attachedBitmap,
                            onChunk = if (streamGeminiLive) onStreamChunk else null,
                        )
                        AiProvider.CHATGPT -> externalClients.queryOpenAi(
                            systemPrompt = systemPrompt,
                            history = history,
                            userPrompt = contextualUserPrompt,
                            imageBase64Jpeg = attachedImageBase64,
                        )
                        AiProvider.CLAUDE -> externalClients.queryAnthropic(
                            systemPrompt = systemPrompt,
                            history = history,
                            userPrompt = contextualUserPrompt,
                            imageBase64Jpeg = attachedImageBase64,
                        )
                        AiProvider.GROK -> externalClients.queryGrok(
                            systemPrompt = systemPrompt,
                            history = history,
                            userPrompt = contextualUserPrompt,
                            imageBase64Jpeg = attachedImageBase64,
                        )
                    }
                    onStatus(
                        if (reply.isSuccess) "${provider.displayName} done (${reply.totalTokens} tok)…"
                        else "${provider.displayName} returned an error…"
                    )
                    reply
                }
            }.awaitAll()
        }

        val successful = replies.filter { it.isSuccess }
        val cleanedReplies = replies.map { r ->
            if (r.isSuccess) r.copy(text = stripActionsBlock(r.text)) else r
        }
        val providerTokenSum = replies.sumOf { it.totalTokens }

        if (successful.isEmpty()) {
            val summary = replies.joinToString("\n") { "• ${it.provider.displayName}: ${it.error ?: "Failed"}" }
            return OrchestrationResult(
                displayText = "No active AI provider could complete this request:\n$summary",
                providerReplies = cleanedReplies,
                synthesizedModel = null,
                totalTokens = providerTokenSum,
                latencyMs = System.currentTimeMillis() - started,
                actions = emptyList(),
                notice = notice,
            )
        }

        if (mode == AiPipelineMode.ENSEMBLE_SYNTHESIS && successful.size >= 2) {
            onStatus("Synthesizing ${successful.size} replies with Gemini…")
            val synthPrompt = buildSynthesisPrompt(
                userPrompt = userPrompt,
                skill = skill,
                contextSnapshot = contextSnapshot,
                successfulReplies = successful,
            )
            val synthReply = queryGemini(
                systemPrompt = "You are the CardSync Ensemble Synthesizer. Combine the strengths of " +
                    "multiple specialist LLM replies into one clear, accurate, thorough, non-repetitive " +
                    "final answer. Resolve contradictions explicitly using math/facts from the user's " +
                    "workspace context, never fabricate figures, and preserve up to 5 highest-value " +
                    "deduplicated CardSync actions in the cardsync_actions JSON fence when appropriate.\n" +
                    ACTION_PROTOCOL_SPEC,
                history = emptyList(),
                userPrompt = synthPrompt,
                bitmap = null,
                onChunk = onStreamChunk,
            )
            if (synthReply.isSuccess) {
                val (cleanSynth, actions) = parseActions(synthReply.text)
                return OrchestrationResult(
                    displayText = cleanSynth,
                    providerReplies = cleanedReplies,
                    synthesizedModel = synthReply.modelId,
                    totalTokens = providerTokenSum + synthReply.totalTokens,
                    latencyMs = System.currentTimeMillis() - started,
                    actions = actions,
                    notice = notice,
                )
            }
            // If synthesis pass fails, fall back cleanly to the first successful reply without throwing away data.
            val primary = successful.first()
            val (cleanPrimary, actions) = parseActions(primary.text)
            val fallbackNotice = listOfNotNull(
                notice,
                "Ensemble synthesis skipped (${synthReply.error ?: "timeout"}); showing ${primary.provider.displayName}.",
            ).joinToString(" ")
            return OrchestrationResult(
                displayText = cleanPrimary,
                providerReplies = cleanedReplies,
                synthesizedModel = null,
                totalTokens = providerTokenSum,
                latencyMs = System.currentTimeMillis() - started,
                actions = actions,
                notice = fallbackNotice,
            )
        }

        // Single successful provider OR PARALLEL_COMPARE mode
        val primary = successful.firstOrNull { it.provider == AiProvider.GEMINI } ?: successful.first()
        val (cleanPrimary, actions) = parseActions(primary.text)
        val display = if (mode == AiPipelineMode.PARALLEL_COMPARE && successful.size > 1) {
            "Compared ${successful.size} models in parallel — showing ${primary.provider.displayName} below. " +
                "Switch tabs underneath to inspect every model's full response.\n\n$cleanPrimary"
        } else {
            cleanPrimary
        }

        return OrchestrationResult(
            displayText = display,
            providerReplies = cleanedReplies,
            synthesizedModel = null,
            totalTokens = providerTokenSum,
            latencyMs = System.currentTimeMillis() - started,
            actions = actions,
            notice = notice,
        )
    }

    private suspend fun queryGemini(
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        bitmap: Bitmap?,
        deepSearch: Boolean = false,
        onChunk: ((String) -> Unit)?,
    ): ProviderReply {
        val started = System.currentTimeMillis()
        val combinedPrompt = buildString {
            appendLine("<system_instructions>")
            appendLine(systemPrompt)
            appendLine("</system_instructions>")
            val bounded = history.takeLast(8)
            if (bounded.isNotEmpty()) {
                appendLine("<conversation_history>")
                for (turn in bounded) {
                    val role = if (turn.isUser) "User" else "Assistant"
                    appendLine("$role: ${turn.text.trim().take(2000)}")
                }
                appendLine("</conversation_history>")
            }
            appendLine(userPrompt)
        }

        val input = content {
            if (bitmap != null) image(bitmap)
            text(combinedPrompt)
        }

        return try {
            val output = runGeminiWithFallback(deepSearch = deepSearch) { model, modelName ->
                val sb = StringBuilder()
                val sourcesByUri = linkedMapOf<String, GroundingSource>()
                val queriesSet = linkedSetOf<String>()
                var pTok = 0
                var cTok = 0
                var tTok = 0
                model.generateContentStream(input).collect { chunk ->
                    val piece = chunk.text.orEmpty()
                    if (piece.isNotEmpty()) {
                        sb.append(piece)
                        onChunk?.invoke(stripPartialActionFence(sb.toString()))
                    }
                    chunk.usageMetadata?.let { usage ->
                        pTok = usage.promptTokenCount
                        cTok = usage.candidatesTokenCount ?: 0
                        tTok = usage.totalTokenCount
                    }
                    val grounding = chunk.candidates.firstOrNull()?.groundingMetadata
                    if (grounding != null) {
                        grounding.webSearchQueries.forEach { q ->
                            val cleanQ = q.trim()
                            if (cleanQ.isNotEmpty()) queriesSet.add(cleanQ)
                        }
                        grounding.groundingChunks.forEach { gChunk ->
                            val web = gChunk.web ?: return@forEach
                            val uri = web.uri?.trim().orEmpty()
                            if (uri.startsWith("https://", ignoreCase = true) ||
                                uri.startsWith("http://", ignoreCase = true)
                            ) {
                                val title = web.title?.trim().orEmpty().ifBlank { uri }
                                sourcesByUri.putIfAbsent(uri, GroundingSource(title = title, uri = uri))
                            }
                        }
                    }
                }
                GeminiStreamOutput(
                    modelName = modelName,
                    text = sb.toString().trim(),
                    promptTokens = pTok,
                    completionTokens = cTok,
                    totalTokens = if (tTok > 0) tTok else pTok + cTok,
                    groundingSources = sourcesByUri.values.toList(),
                    searchQueries = queriesSet.toList(),
                )
            }
            ProviderReply(
                provider = AiProvider.GEMINI,
                modelId = output.modelName,
                text = output.text,
                promptTokens = output.promptTokens,
                completionTokens = output.completionTokens,
                totalTokens = output.totalTokens,
                latencyMs = System.currentTimeMillis() - started,
                error = if (output.text.isBlank()) "Gemini returned an empty response." else null,
                groundingSources = output.groundingSources,
                searchQueries = output.searchQueries,
            )
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Gemini timed out after fallback", e)
            ProviderReply(
                provider = AiProvider.GEMINI,
                modelId = GEMINI_PRIMARY_MODEL,
                text = "",
                latencyMs = System.currentTimeMillis() - started,
                error = "Gemini timed out. Please retry.",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gemini request failed", e)
            ProviderReply(
                provider = AiProvider.GEMINI,
                modelId = GEMINI_PRIMARY_MODEL,
                text = "",
                latencyMs = System.currentTimeMillis() - started,
                error = e.localizedMessage?.take(220) ?: "Gemini request failed.",
            )
        }
    }

    private data class GeminiStreamOutput(
        val modelName: String,
        val text: String,
        val promptTokens: Int,
        val completionTokens: Int,
        val totalTokens: Int,
        val groundingSources: List<GroundingSource> = emptyList(),
        val searchQueries: List<String> = emptyList(),
    )

    private suspend fun runGeminiWithFallback(
        deepSearch: Boolean = false,
        block: suspend (GenerativeModel, String) -> GeminiStreamOutput,
    ): GeminiStreamOutput {
        val primaryModel = if (deepSearch) deepResearchGemini else primaryGemini
        val fallbackModel = if (deepSearch) deepResearchFallback else fallbackGemini
        val primaryTimeout = if (deepSearch) GEMINI_DEEP_PRIMARY_TIMEOUT_MS else GEMINI_PRIMARY_TIMEOUT_MS
        val fallbackTimeout = if (deepSearch) GEMINI_DEEP_FALLBACK_TIMEOUT_MS else GEMINI_FALLBACK_TIMEOUT_MS
        try {
            return withTimeout(primaryTimeout) { block(primaryModel, GEMINI_PRIMARY_MODEL) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini timed out; failing over to $GEMINI_FALLBACK_MODEL")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary Gemini transient error; failing over to $GEMINI_FALLBACK_MODEL")
        }
        return withTimeout(fallbackTimeout) { block(fallbackModel, GEMINI_FALLBACK_MODEL) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase(Locale.US)
            if ("app check" in msg || NON_TRANSIENT_STATUS_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_STATUS_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun buildSystemPrompt(skill: AiAgentSkill): String = buildString {
        appendLine("You are the CardSync AI Agent, embedded inside the CardSync trading card inventory & spreadsheet Android app.")
        appendLine("Active specialist skill: ${skill.label}.")
        appendLine(skill.systemDirective)
        appendLine("Guidelines: Give concrete, accurate, well-structured answers tailored to CardSync. Use plain readable formatting (short headings, bullets, formulas). Never fabricate user data or live prices not shown in context.")
        appendLine(ACTION_PROTOCOL_SPEC.trim())
    }.trim()

    private fun buildContextualUserPrompt(snapshot: AgentContextSnapshot, userPrompt: String): String = buildString {
        appendLine("<workspace_context>")
        appendLine(snapshot.toPromptBlock())
        appendLine("</workspace_context>")
        appendLine("<user_request>")
        appendLine(userPrompt.trim())
        appendLine("</user_request>")
    }.trim()

    private fun buildSynthesisPrompt(
        userPrompt: String,
        skill: AiAgentSkill,
        contextSnapshot: AgentContextSnapshot,
        successfulReplies: List<ProviderReply>,
    ): String = buildString {
        appendLine("Skill focus: ${skill.label}")
        appendLine("Workspace context:\n${contextSnapshot.toPromptBlock()}")
        appendLine("\nOriginal user request:\n${userPrompt.trim()}")
        appendLine("\nIndependent LLM responses to synthesize:")
        for (reply in successfulReplies) {
            appendLine("\n--- ${reply.provider.displayName} (${reply.modelId}) ---")
            appendLine(reply.text.take(6000))
        }
        appendLine("\nProduce the single strongest, verified, unified answer.")
    }

    private fun stripActionsBlock(raw: String): String =
        ACTIONS_BLOCK_REGEX.replace(raw, "").trim()

    private fun stripPartialActionFence(raw: String): String {
        val idx = raw.indexOf("```cardsync_actions", ignoreCase = true)
        return if (idx >= 0) raw.substring(0, idx).trimEnd() else raw
    }

    internal fun parseActions(raw: String): Pair<String, List<AgentAction>> {
        val match = ACTIONS_BLOCK_REGEX.find(raw) ?: return raw.trim() to emptyList()
        val jsonText = match.groupValues[1].trim()
        val cleanText = stripActionsBlock(raw)
        val actions = runCatching {
            val arr = JSONArray(jsonText)
            buildList {
                for (i in 0 until minOf(arr.length(), MAX_PARSED_ACTIONS)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = "act_${UUID.randomUUID().toString().take(8)}_$i"
                    val type = obj.optString("type").trim().lowercase(Locale.US)
                    val parsed: AgentAction? = when (type) {
                        "set_cell_formula" -> {
                            val cellRef = obj.optString("cellRef").trim().uppercase(Locale.US)
                            val formula = obj.optString("formula").trim().take(500)
                            val label = obj.optString("label").trim().take(48)
                            if (parseCellRef(cellRef) != null && formula.isNotBlank()) {
                                AgentAction.SetCellFormula(id, cellRef, formula, label)
                            } else null
                        }
                        "update_description" -> {
                            val desc = obj.optString("description").trim().take(1200)
                            if (desc.isNotBlank()) AgentAction.UpdateCardDescription(id, desc) else null
                        }
                        "update_pricing" -> {
                            val ask = optBoundedDouble(obj, "askDollars")
                            val cost = optBoundedDouble(obj, "costDollars")
                            val med = optBoundedDouble(obj, "medianDollars")
                            if (ask != null || cost != null || med != null) {
                                AgentAction.UpdateCardPricing(id, ask, cost, med)
                            } else null
                        }
                        "add_card" -> {
                            val title = obj.optString("title").trim().take(160)
                            val character = obj.optString("character").trim().take(120).ifBlank { title }
                            val cardSet = obj.optString("cardSet").trim().take(120).ifBlank { "Unknown Set" }
                            val year = obj.optLong("year", 2025L).coerceIn(1850L, 2100L)
                            val cardNumber = obj.optString("cardNumber").trim().take(40)
                            val condition = obj.optString("condition").trim().take(32).ifBlank { "Near Mint" }
                            val game = obj.optString("game").trim().take(40).ifBlank { "Pokemon" }
                            val category = obj.optString("category").trim().take(16).ifBlank { "TCG" }
                            val desc = obj.optString("description").trim().take(1200)
                                .ifBlank { "$character $year $cardSet edition in $condition condition" }
                            val ask = optBoundedDouble(obj, "askDollars") ?: 0.0
                            val cost = optBoundedDouble(obj, "costDollars") ?: 0.0
                            val qty = obj.optLong("qty", 1L).coerceIn(1L, 99_999L)
                            val tagsArr = obj.optJSONArray("tags")
                            val tags = buildList {
                                if (tagsArr != null) {
                                    for (t in 0 until minOf(tagsArr.length(), 12)) {
                                        val s = tagsArr.optString(t).trim().lowercase(Locale.US).take(32)
                                        if (s.isNotBlank() && s !in this) add(s)
                                    }
                                }
                            }
                            if (title.isNotBlank()) {
                                AgentAction.AddCardRow(
                                    id = id,
                                    title = title,
                                    character = character,
                                    cardSet = cardSet,
                                    year = year,
                                    cardNumber = cardNumber,
                                    condition = condition,
                                    game = game,
                                    category = category,
                                    description = desc,
                                    askDollars = ask,
                                    costDollars = cost,
                                    qty = qty,
                                    tags = tags,
                                )
                            } else null
                        }
                        "add_linked_url" -> {
                            val rawUrl = obj.optString("url").trim()
                            val label = obj.optString("label").trim().take(80)
                            val validUrl = UrlInventorySyncService.validatePublicHttpUrl(rawUrl).getOrNull()
                            if (validUrl != null) {
                                AgentAction.AddLinkedUrl(
                                    id = id,
                                    label = label.ifBlank { UrlInventorySyncService.detectPlatformHint(validUrl) },
                                    url = validUrl,
                                )
                            } else null
                        }
                        "run_price_sync" -> AgentAction.RunPriceSync(id)
                        "export_xlsx" -> AgentAction.ExportXlsx(id)
                        "navigate_tab" -> {
                            val tab = obj.optString("tab").trim().uppercase(Locale.US)
                            if (tab in setOf("DASHBOARD", "SPREADSHEET", "SCAN", "PLATFORMS")) {
                                AgentAction.NavigateTab(id, tab)
                            } else null
                        }
                        "open_batch_manager" -> AgentAction.OpenBatchManager(id)
                        else -> null
                    }
                    if (parsed != null) add(parsed)
                }
            }
        }.getOrDefault(emptyList())
        return cleanText to actions
    }

    private fun optBoundedDouble(obj: org.json.JSONObject, key: String): Double? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val v = obj.optDouble(key, Double.NaN)
        if (!v.isFinite() || v < 0.0 || v > 10_000_000.0) return null
        return v
    }
}
