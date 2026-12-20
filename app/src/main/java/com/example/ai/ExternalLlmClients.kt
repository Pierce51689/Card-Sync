package com.example.ai

import com.example.network.ApiCredentialsConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

private const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
private const val ANTHROPIC_ENDPOINT = "https://api.anthropic.com/v1/messages"
private const val XAI_ENDPOINT = "https://api.x.ai/v1/chat/completions"
private const val ANTHROPIC_VERSION = "2023-06-01"
private const val MAX_HISTORY_TURNS = 8
private const val MAX_HISTORY_CHARS = 2500
private const val MAX_RESPONSE_BODY_BYTES = 2 * 1024 * 1024 // 2 MB
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * Direct REST clients for optional third-party LLM providers (ChatGPT, Claude, Grok).
 * Uses a dedicated OkHttpClient with NO logging interceptor so Authorization and x-api-key
 * headers are never emitted to logcat. Keys are supplied via AI Studio Secrets (BuildConfig).
 */
class ExternalLlmClients {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    suspend fun queryOpenAi(
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
    ): ProviderReply = queryOpenAiCompatible(
        provider = AiProvider.CHATGPT,
        endpoint = OPENAI_ENDPOINT,
        apiKey = ApiCredentialsConfig.openAiApiKey,
        isConfigured = ApiCredentialsConfig.isOpenAiConfigured(),
        maxTokensField = "max_completion_tokens",
        maxTokens = 12288,
        systemPrompt = systemPrompt,
        history = history,
        userPrompt = userPrompt,
        imageBase64Jpeg = imageBase64Jpeg,
    )

    suspend fun queryGrok(
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
    ): ProviderReply = queryOpenAiCompatible(
        provider = AiProvider.GROK,
        endpoint = XAI_ENDPOINT,
        apiKey = ApiCredentialsConfig.xAiApiKey,
        isConfigured = ApiCredentialsConfig.isXAiConfigured(),
        maxTokensField = "max_tokens",
        maxTokens = 8192,
        systemPrompt = systemPrompt,
        history = history,
        userPrompt = userPrompt,
        imageBase64Jpeg = imageBase64Jpeg,
    )

    suspend fun queryAnthropic(
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        imageBase64Jpeg: String? = null,
    ): ProviderReply = withContext(Dispatchers.IO) {
        val provider = AiProvider.CLAUDE
        if (!ApiCredentialsConfig.isAnthropicConfigured()) {
            return@withContext ProviderReply(
                provider = provider,
                modelId = provider.modelId,
                text = "",
                error = "Add ${provider.secretKeyName} in the Secrets panel in AI Studio to enable ${provider.displayName}.",
            )
        }
        val started = System.currentTimeMillis()
        try {
            val messages = JSONArray()
            val bounded = history.takeLast(MAX_HISTORY_TURNS)
            // Anthropic requires strictly alternating user/assistant messages starting with user.
            var lastRole: String? = null
            for (turn in bounded) {
                val role = if (turn.isUser) "user" else "assistant"
                val snippet = turn.text.trim().take(MAX_HISTORY_CHARS)
                if (snippet.isEmpty()) continue
                if (messages.length() == 0 && role != "user") continue
                if (role == lastRole && messages.length() > 0) {
                    val prev = messages.getJSONObject(messages.length() - 1)
                    prev.put("content", prev.optString("content") + "\n\n" + snippet)
                } else {
                    messages.put(JSONObject().put("role", role).put("content", snippet))
                    lastRole = role
                }
            }

            val userBlocks = JSONArray()
            if (!imageBase64Jpeg.isNullOrBlank()) {
                userBlocks.put(
                    JSONObject()
                        .put("type", "image")
                        .put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", imageBase64Jpeg),
                        )
                )
            }
            userBlocks.put(JSONObject().put("type", "text").put("text", userPrompt))

            if (lastRole == "user" && messages.length() > 0) {
                val prevText = messages.getJSONObject(messages.length() - 1).optString("content")
                messages.remove(messages.length() - 1)
                val merged = JSONArray()
                merged.put(JSONObject().put("type", "text").put("text", prevText))
                for (i in 0 until userBlocks.length()) merged.put(userBlocks.get(i))
                messages.put(JSONObject().put("role", "user").put("content", merged))
            } else {
                messages.put(JSONObject().put("role", "user").put("content", userBlocks))
            }

            val payload = JSONObject()
                .put("model", provider.modelId)
                .put("max_tokens", 8192)
                .put("system", systemPrompt)
                .put("messages", messages)

            val request = Request.Builder()
                .url(ANTHROPIC_ENDPOINT)
                .header("x-api-key", ApiCredentialsConfig.anthropicApiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val (code, bodyStr) = executeBounded(request)
            val latency = System.currentTimeMillis() - started
            if (code !in 200..299) {
                return@withContext ProviderReply(
                    provider = provider,
                    modelId = provider.modelId,
                    text = "",
                    latencyMs = latency,
                    error = extractErrorMessage(code, bodyStr),
                )
            }
            val json = JSONObject(bodyStr)
            val contentArr = json.optJSONArray("content") ?: JSONArray()
            val text = buildString {
                for (i in 0 until contentArr.length()) {
                    val block = contentArr.optJSONObject(i) ?: continue
                    if (block.optString("type") == "text") {
                        if (isNotEmpty()) append("\n")
                        append(block.optString("text"))
                    }
                }
            }.trim()

            val usage = json.optJSONObject("usage")
            val inputTokens = usage?.optInt("input_tokens", 0) ?: 0
            val outputTokens = usage?.optInt("output_tokens", 0) ?: 0
            ProviderReply(
                provider = provider,
                modelId = json.optString("model").ifBlank { provider.modelId },
                text = text,
                promptTokens = inputTokens,
                completionTokens = outputTokens,
                totalTokens = inputTokens + outputTokens,
                latencyMs = latency,
                error = if (text.isBlank()) "Provider returned an empty response." else null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderReply(
                provider = provider,
                modelId = provider.modelId,
                text = "",
                latencyMs = System.currentTimeMillis() - started,
                error = e.localizedMessage?.take(220) ?: "Request failed.",
            )
        }
    }

    private suspend fun queryOpenAiCompatible(
        provider: AiProvider,
        endpoint: String,
        apiKey: String,
        isConfigured: Boolean,
        maxTokensField: String,
        maxTokens: Int,
        systemPrompt: String,
        history: List<ChatHistoryTurn>,
        userPrompt: String,
        imageBase64Jpeg: String?,
    ): ProviderReply = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext ProviderReply(
                provider = provider,
                modelId = provider.modelId,
                text = "",
                error = "Add ${provider.secretKeyName} in the Secrets panel in AI Studio to enable ${provider.displayName}.",
            )
        }
        val started = System.currentTimeMillis()
        try {
            val messages = JSONArray()
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
            for (turn in history.takeLast(MAX_HISTORY_TURNS)) {
                val snippet = turn.text.trim().take(MAX_HISTORY_CHARS)
                if (snippet.isEmpty()) continue
                messages.put(
                    JSONObject()
                        .put("role", if (turn.isUser) "user" else "assistant")
                        .put("content", snippet)
                )
            }

            if (!imageBase64Jpeg.isNullOrBlank()) {
                val parts = JSONArray()
                    .put(JSONObject().put("type", "text").put("text", userPrompt))
                    .put(
                        JSONObject()
                            .put("type", "image_url")
                            .put(
                                "image_url",
                                JSONObject()
                                    .put("url", "data:image/jpeg;base64,$imageBase64Jpeg")
                                    .put("detail", "high"),
                            )
                    )
                messages.put(JSONObject().put("role", "user").put("content", parts))
            } else {
                messages.put(JSONObject().put("role", "user").put("content", userPrompt))
            }

            val payload = JSONObject()
                .put("model", provider.modelId)
                .put(maxTokensField, maxTokens)
                .put("messages", messages)

            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val (code, bodyStr) = executeBounded(request)
            val latency = System.currentTimeMillis() - started
            if (code !in 200..299) {
                return@withContext ProviderReply(
                    provider = provider,
                    modelId = provider.modelId,
                    text = "",
                    latencyMs = latency,
                    error = extractErrorMessage(code, bodyStr),
                )
            }

            val json = JSONObject(bodyStr)
            val firstChoice = json.optJSONArray("choices")?.optJSONObject(0)
            val messageObj = firstChoice?.optJSONObject("message")
            val rawContent = messageObj?.opt("content")
            val text = when (rawContent) {
                is String -> rawContent.trim()
                is JSONArray -> buildString {
                    for (i in 0 until rawContent.length()) {
                        val part = rawContent.optJSONObject(i) ?: continue
                        val partText = part.optString("text")
                        if (partText.isNotEmpty()) {
                            if (isNotEmpty()) append("\n")
                            append(partText)
                        }
                    }
                }.trim()
                else -> ""
            }

            val usage = json.optJSONObject("usage")
            val promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0
            val completionTokens = usage?.optInt("completion_tokens", 0) ?: 0
            val totalTokens = usage?.optInt("total_tokens", promptTokens + completionTokens)
                ?: (promptTokens + completionTokens)

            ProviderReply(
                provider = provider,
                modelId = json.optString("model").ifBlank { provider.modelId },
                text = text,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                totalTokens = totalTokens,
                latencyMs = latency,
                error = if (text.isBlank()) "Provider returned an empty response." else null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderReply(
                provider = provider,
                modelId = provider.modelId,
                text = "",
                latencyMs = System.currentTimeMillis() - started,
                error = e.localizedMessage?.take(220) ?: "Request failed.",
            )
        }
    }

    private fun executeBounded(request: Request): Pair<Int, String> {
        client.newCall(request).execute().use { response ->
            val stream = response.body?.byteStream() ?: return response.code to ""
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                val allowed = minOf(n, MAX_RESPONSE_BODY_BYTES - total)
                if (allowed <= 0) break
                out.write(buf, 0, allowed)
                total += allowed
            }
            return response.code to out.toString(Charsets.UTF_8.name())
        }
    }

    private fun extractErrorMessage(httpCode: Int, body: String): String {
        val parsed = runCatching {
            val root = JSONObject(body)
            val errObj = root.optJSONObject("error")
            errObj?.optString("message")?.takeIf { it.isNotBlank() }
                ?: root.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()
        val detail = parsed?.replace(Regex("\\s+"), " ")?.trim()?.take(200)
        return if (!detail.isNullOrBlank()) "HTTP $httpCode: $detail" else "HTTP $httpCode error."
    }
}
