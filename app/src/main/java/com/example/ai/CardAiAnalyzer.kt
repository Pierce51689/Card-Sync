package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import androidx.core.graphics.scale
import com.example.model.AiCardAnalysis
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.buildStandardDescription
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.min

private const val TAG = "CardAiAnalyzer"
private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val STRUCTURED_MAX_OUTPUT_TOKENS = 4096

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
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

private const val CARD_ANALYSIS_PROMPT =
    "Inspect this trading card or sports card carefully. Identify the character or player name, " +
        "exact card set/edition, release year, card number, visual condition, whether it is TCG " +
        "or Sports, a catchy marketplace listingTitle (max 80 chars), and generate a short " +
        "description strictly in this exact format: " +
        "'Name of player or character, card set and year, condition' — for example: " +
        "'Pikachu 1999 Jungle edition in Mint condition'. " +
        "Also estimate the fair current market price in USD (estimatedPriceUsd) along with a " +
        "realistic recent sales range (estimatedLowUsd and estimatedHighUsd) and confidence " +
        "(High, Medium, or Low) based on the card identity and visible condition. " +
        "Finally return clean lowercase inventory tags for spreadsheet filtering."

class CardAiAnalyzer {

    private val cardSchema = Schema.obj(
        properties = mapOf(
            "characterOrPlayer" to Schema.string(description = "Primary player or character name on the card, e.g. Pikachu or Michael Jordan"),
            "cardSet" to Schema.string(description = "Exact set, edition, or brand name, e.g. Jungle or Upper Deck"),
            "releaseYear" to Schema.integer(description = "Four-digit release year, e.g. 1999"),
            "cardNumber" to Schema.string(description = "Collector card number shown on card, e.g. 60/64 or #57"),
            "condition" to Schema.enumeration(
                values = listOf("Mint", "Near Mint", "Lightly Played", "Moderately Played", "Heavily Played", "Damaged"),
                description = "Visual condition grade based on corners, edges, and surface",
            ),
            "category" to Schema.enumeration(
                values = listOf("TCG", "Sports"),
                description = "TCG for trading card games (Pokemon, MTG, Yu-Gi-Oh!, Lorcana, One Piece) or Sports for athletic cards",
            ),
            "sportOrGame" to Schema.string(description = "Specific game or sport such as Pokemon, Magic, Yu-Gi-Oh!, Baseball, Basketball, or Football"),
            "formattedDescription" to Schema.string(
                description = "Concise standardized description strictly matching the format: '<Player or Character> <Year> <Set> edition in <Condition> condition'. Example: 'Pikachu 1999 Jungle edition in Mint condition'",
            ),
            "listingTitle" to Schema.string(
                description = "Marketplace-ready listing title under 80 characters, e.g. '1999 Pokemon Jungle Pikachu #60/64 Mint'",
            ),
            "estimatedPriceUsd" to Schema.double(
                description = "Best instant estimate of current fair market value in USD for this card and visible condition (e.g. 24.50). Use 0 if impossible to identify.",
            ),
            "estimatedLowUsd" to Schema.double(
                description = "Typical low end of recent market value in USD (e.g. 18.00).",
            ),
            "estimatedHighUsd" to Schema.double(
                description = "Typical high end of recent market value in USD (e.g. 32.00).",
            ),
            "priceConfidence" to Schema.enumeration(
                values = listOf("High", "Medium", "Low"),
                description = "Confidence level of the instant price estimate based on card legibility and market clarity.",
            ),
            "tags" to Schema.array(
                items = Schema.string(),
                description = "5 to 8 concise lowercase inventory filter tags (game/sport, set, year, rarity, condition)",
            ),
        ),
        optionalProperties = listOf(
            "cardNumber",
            "listingTitle",
            "estimatedPriceUsd",
            "estimatedLowUsd",
            "estimatedHighUsd",
            "priceConfidence",
        ),
    )

    private fun buildModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = cardSchema
                temperature = 0.2f
                maxOutputTokens = STRUCTURED_MAX_OUTPUT_TOKENS
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL; LOW minimizes latency safely.
        buildModel(modelName = PRIMARY_MODEL_NAME, level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        buildModel(modelName = FALLBACK_MODEL_NAME, level = ThinkingLevel.MINIMAL)
    }

    suspend fun analyzeCardImage(bitmap: Bitmap): Result<AiCardAnalysis> {
        val scaledForAi = scaleForInlineUpload(bitmap)
        return try {
            val prompt = content {
                image(scaledForAi)
                text(CARD_ANALYSIS_PROMPT)
            }
            val jsonText = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonText.isBlank()) {
                return Result.failure(IllegalStateException("AI identification returned an empty response."))
            }

            Result.success(parseAnalysisJson(jsonText))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI card analysis timed out after fallback attempt", e)
            Result.failure(IllegalStateException("AI identification timed out. Please retry.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI card analysis failed", e)
            Result.failure(e)
        } finally {
            if (scaledForAi != bitmap) {
                scaledForAi.recycle()
            }
        }
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun parseAnalysisJson(jsonText: String): AiCardAnalysis {
        val json = JSONObject(jsonText)
        val characterOrPlayer = json.optString("characterOrPlayer").trim().ifBlank { "Unknown Card" }
        val cardSet = json.optString("cardSet").trim().ifBlank { "Base Set" }
        val releaseYear = json.optInt("releaseYear", 2024).coerceIn(1850, 2100)
        val cardNumber = json.optString("cardNumber").trim()
        val condition = CardCondition.fromLabel(json.optString("condition"))
        val category = CardCategory.fromLabel(json.optString("category"))
        val sportOrGame = json.optString("sportOrGame").trim().ifBlank {
            if (category == CardCategory.SPORTS) "Sports" else "Pokemon"
        }

        val rawDesc = json.optString("formattedDescription").trim()
        val formattedDescription = rawDesc.ifBlank {
            buildStandardDescription(characterOrPlayer, cardSet, releaseYear, condition.label)
        }

        val tagsArr = json.optJSONArray("tags")
        val tags = buildList {
            if (tagsArr != null) {
                for (i in 0 until min(tagsArr.length(), 12)) {
                    val tag = tagsArr.optString(i).trim().lowercase()
                    if (tag.isNotBlank() && !contains(tag)) add(tag)
                }
            }
            if (isEmpty()) {
                add(sportOrGame.lowercase())
                add(releaseYear.toString())
                add(condition.label.lowercase().replace(" ", "-"))
            }
        }

        val rawListingTitle = json.optString("listingTitle").trim()
        val listingTitle = rawListingTitle.ifBlank {
            buildString {
                append(releaseYear)
                append(" ")
                append(sportOrGame)
                append(" ")
                append(cardSet)
                append(" ")
                append(characterOrPlayer)
                if (cardNumber.isNotBlank()) append(" #$cardNumber")
                append(" ")
                append(condition.label)
            }.trim().take(80)
        }

        val estCents = parseUsdToCents(json.optDouble("estimatedPriceUsd", 0.0))
        val rawLow = parseUsdToCents(json.optDouble("estimatedLowUsd", 0.0))
        val rawHigh = parseUsdToCents(json.optDouble("estimatedHighUsd", 0.0))
        val lowCents = when {
            rawLow > 0L && (rawHigh == 0L || rawLow <= rawHigh) -> rawLow
            estCents > 0L -> (estCents * 0.85).toLong().coerceAtLeast(1L)
            else -> 0L
        }
        val highCents = when {
            rawHigh > 0L && rawHigh >= lowCents -> rawHigh
            estCents > 0L -> (estCents * 1.15).toLong().coerceAtLeast(lowCents)
            else -> 0L
        }
        val confidence = json.optString("priceConfidence").trim()
            .takeIf { it in setOf("High", "Medium", "Low") }
            ?: if (estCents > 0L) "Medium" else ""

        return AiCardAnalysis(
            characterOrPlayer = characterOrPlayer,
            cardSet = cardSet,
            releaseYear = releaseYear,
            cardNumber = cardNumber,
            condition = condition,
            category = category,
            sportOrGame = sportOrGame,
            formattedDescription = formattedDescription,
            tags = tags,
            estimatedPriceCents = estCents,
            estimatedLowCents = lowCents,
            estimatedHighCents = highCents,
            priceConfidence = confidence,
            listingTitle = listingTitle,
        )
    }

    private fun parseUsdToCents(value: Double): Long {
        if (!value.isFinite() || value <= 0.0) return 0L
        return Math.round(value * 100.0).coerceIn(1L, 1_000_000_000L)
    }

    private fun scaleForInlineUpload(source: Bitmap): Bitmap {
        val maxSide = 1536
        val scale = min(maxSide.toFloat() / source.width, maxSide.toFloat() / source.height)
        if (scale >= 1f) return source
        return source.scale(
            width = (source.width * scale).toInt().coerceAtLeast(1),
            height = (source.height * scale).toInt().coerceAtLeast(1),
        )
    }
}
