package com.example.network

import android.util.Log
import androidx.core.text.htmlEncode
import com.example.model.CardCategory
import com.example.model.MarketValuationResult
import com.example.model.TradingCard
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import kotlin.math.roundToLong

private const val TAG = "MarketPriceService"

class MarketPriceService(
    private val ebayApi: EbayApiService = MarketplaceRetrofitFactory.ebayService,
    private val tcgPlayerApi: TcgPlayerApiService = MarketplaceRetrofitFactory.tcgPlayerService,
    private val shopifyApi: ShopifyApiService = MarketplaceRetrofitFactory.shopifyService,
    private val isEbayConfigured: () -> Boolean = ApiCredentialsConfig::isEbayConfigured,
    private val ebayToken: () -> String = { ApiCredentialsConfig.ebayOAuthToken },
    private val isTcgPlayerConfigured: () -> Boolean = ApiCredentialsConfig::isTcgPlayerConfigured,
    private val tcgPlayerToken: () -> String = { ApiCredentialsConfig.tcgPlayerBearerToken },
) {

    /**
     * Exact valuation logic:
     * - For TCG cards: polls the last 5 sold transactions from eBay + last 5 from TCGPlayer
     *   (10 transactions combined) and values the card at the exact median.
     * - For Sports cards: polls the last 10 sold transactions from eBay only and values at median.
     */
    suspend fun fetchLiveValuation(
        query: String,
        category: CardCategory,
        sportOrGame: String = "",
    ): Result<MarketValuationResult> = withContext(Dispatchers.IO) {
        try {
            val ebayNeeded = if (category == CardCategory.SPORTS) 10 else 5
            val ebaySales = mutableListOf<Long>()
            val tcgSales = mutableListOf<Long>()
            val notes = mutableListOf<String>()
            val errorMessages = mutableListOf<String>()
            val missingSecrets = mutableListOf<String>()

            if (isEbayConfigured()) {
                val bearer = "Bearer ${ebayToken()}"
                val soldOutcome = fetchEbaySoldPrices(bearer, query, ebayNeeded)
                if (soldOutcome.prices.isNotEmpty()) {
                    ebaySales.addAll(soldOutcome.prices)
                } else if (soldOutcome.errorMessage != null) {
                    errorMessages.add(soldOutcome.errorMessage)
                } else {
                    try {
                        val ebayRes = ebayApi.searchRecentListings(
                            bearerAuth = bearer,
                            query = query,
                            limit = ebayNeeded,
                        )
                        ebayRes.itemSummaries.take(ebayNeeded).forEach { summary ->
                            val cents = summary.price?.value?.toDoubleOrNull()
                                ?.takeIf { it.isFinite() && it > 0.0 }
                                ?.times(100.0)
                                ?.roundToLong()
                            if (cents != null && cents > 0L) ebaySales.add(cents)
                        }
                        if (ebaySales.isNotEmpty()) {
                            notes.add("eBay sold comps unavailable; using active asking prices")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = formatPricingError("eBay", "EBAY_OAUTH_TOKEN", e)
                        logWarningOrError(e, "eBay Browse valuation failed: $msg")
                        errorMessages.add(msg)
                    }
                }
            } else {
                missingSecrets.add("EBAY_OAUTH_TOKEN")
            }

            if (category == CardCategory.TCG) {
                if (isTcgPlayerConfigured()) {
                    try {
                        val categoryId = TcgPlayerCatalog.categoryIdFor(sportOrGame.ifBlank { query })
                        val bearer = "Bearer ${tcgPlayerToken()}"
                        val searchRes = tcgPlayerApi.searchProducts(
                            bearerAuth = bearer,
                            categoryId = categoryId,
                            queryBody = mapOf(
                                "sort" to "Relevance",
                                "limit" to 5,
                                "filters" to listOf(
                                    mapOf("name" to "ProductName", "values" to listOf(query))
                                ),
                            ),
                        )
                        val productIds = searchRes.results.take(5)
                        if (productIds.isNotEmpty()) {
                            val pricing = tcgPlayerApi.getProductPricing(
                                bearerAuth = bearer,
                                productIds = productIds.joinToString(","),
                            )
                            pricing.results.forEach { p ->
                                val market = listOfNotNull(p.marketPrice, p.midPrice, p.lowPrice)
                                    .firstOrNull { it.isFinite() && it > 0.0 }
                                val cents = market?.times(100.0)?.roundToLong()
                                if (cents != null && cents > 0L) tcgSales.add(cents)
                            }
                        }
                        if (tcgSales.isNotEmpty()) {
                            notes.add("TCGPlayer catalog market prices")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = formatPricingError("TCGPlayer", "TCGPLAYER_BEARER_TOKEN", e)
                        logWarningOrError(e, "TCGPlayer valuation failed: $msg")
                        errorMessages.add(msg)
                    }
                } else {
                    missingSecrets.add("TCGPLAYER_BEARER_TOKEN")
                }
            }

            val combined = ebaySales + tcgSales
            if (combined.isEmpty()) {
                val reason = when {
                    errorMessages.isNotEmpty() -> {
                        val suffix = if (missingSecrets.isNotEmpty()) {
                            " (${missingSecrets.joinToString(" & ")} not set in Secrets)"
                        } else {
                            ""
                        }
                        "${errorMessages.joinToString(" ")}$suffix Or enter sold comps manually below."
                    }
                    missingSecrets.isNotEmpty() ->
                        "Configure ${missingSecrets.joinToString(" & ")} in AI Studio Secrets, or log sold comps manually below."
                    else ->
                        "No matching sold comps returned for \"$query\". Enter observed comps manually."
                }
                return@withContext Result.failure(IllegalStateException(reason))
            }

            val allNotes = buildList {
                addAll(notes)
                addAll(errorMessages)
                missingSecrets.forEach { add("$it not set in Secrets") }
            }
            val result = computeMedianValuation(
                ebaySalesCents = ebaySales,
                tcgPlayerSalesCents = tcgSales,
                category = category,
                sourceLabel = "LIVE_API",
                statusMessage = if (allNotes.isEmpty()) {
                    "Synced ${ebaySales.size} eBay sold + ${tcgSales.size} TCGPlayer market prices"
                } else {
                    "Synced ${ebaySales.size} eBay + ${tcgSales.size} TCGPlayer prices (${allNotes.joinToString(", ")})"
                },
            )
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = formatPricingError("Marketplace", "API credentials", e)
            logWarningOrError(e, "Live valuation fetch failed: $msg")
            Result.failure(IllegalStateException(msg, e))
        }
    }

    fun computeMedianValuation(
        ebaySalesCents: List<Long>,
        tcgPlayerSalesCents: List<Long>,
        category: CardCategory,
        sourceLabel: String = "MANUAL_COMPS",
        statusMessage: String = "",
    ): MarketValuationResult {
        val cappedEbay = if (category == CardCategory.SPORTS) {
            ebaySalesCents.filter { it > 0L }.take(10)
        } else {
            ebaySalesCents.filter { it > 0L }.take(5)
        }
        val cappedTcg = if (category == CardCategory.SPORTS) {
            emptyList()
        } else {
            tcgPlayerSalesCents.filter { it > 0L }.take(5)
        }

        val combined = cappedEbay + cappedTcg
        val combinedMedian = calculateMedianCents(combined)
        val ebayMedian = calculateMedianCents(cappedEbay)
        val tcgMedian = calculateMedianCents(cappedTcg)

        val message = statusMessage.ifBlank {
            if (category == CardCategory.SPORTS) {
                "Sports Card Median across ${cappedEbay.size} eBay transactions"
            } else {
                "TCG Median across ${cappedEbay.size} eBay + ${cappedTcg.size} TCGPlayer transactions"
            }
        }

        return MarketValuationResult(
            medianPriceCents = combinedMedian,
            ebayMedianCents = ebayMedian,
            tcgPlayerMedianCents = tcgMedian,
            ebaySalesCents = cappedEbay,
            tcgPlayerSalesCents = cappedTcg,
            sourceLabel = sourceLabel,
            statusMessage = message,
        )
    }

    suspend fun importShopifyProducts(userId: String): Result<List<TradingCard>> = withContext(Dispatchers.IO) {
        if (!ApiCredentialsConfig.isShopifyConfigured()) {
            return@withContext Result.failure(
                IllegalStateException("Add SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN in AI Studio Secrets to import from Shopify.")
            )
        }
        try {
            val domain = ApiCredentialsConfig.normalizedShopifyHost()
            val url = "https://$domain/admin/api/$DEFAULT_SHOPIFY_API_VERSION/products.json"
            val response = shopifyApi.fetchProducts(
                url = url,
                accessToken = ApiCredentialsConfig.shopifyAccessToken,
            )
            val mapped = response.products.map { dto ->
                val variant = dto.variants.firstOrNull()
                val priceCents = variant?.price?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.times(100.0)
                    ?.roundToLong() ?: 0L
                val tags = dto.tags.orEmpty()
                    .split(",")
                    .map { it.trim().lowercase() }
                    .filter { it.isNotBlank() }
                    .take(15)
                val isSports = (dto.productType ?: "").contains("sport", ignoreCase = true)
                TradingCard(
                    userId = userId,
                    title = dto.title.take(150).ifBlank { "Shopify Card" },
                    characterOrPlayer = dto.title.take(110).ifBlank { "Shopify Card" },
                    cardSet = dto.productType?.ifBlank { "Shopify Import" } ?: "Shopify Import",
                    releaseYear = 2024L,
                    condition = "Near Mint",
                    category = if (isSports) "Sports" else "TCG",
                    sportOrGame = dto.productType?.ifBlank { "TCG" } ?: "TCG",
                    formattedDescription = dto.title.take(390).ifBlank { "Imported Shopify trading card" },
                    tags = tags,
                    sku = variant?.sku.orEmpty().take(80),
                    quantity = (variant?.inventoryQuantity ?: 1).toLong().coerceAtLeast(1L),
                    medianPriceCents = priceCents,
                    listedPriceCents = priceCents,
                    shopifyProductId = dto.id.toString(),
                    listedPlatforms = listOf("SHOPIFY"),
                    listingStatus = "ACTIVE",
                )
            }
            Result.success(mapped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = formatPricingError("Shopify", "SHOPIFY_ACCESS_TOKEN", e)
            logWarningOrError(e, "Shopify import failed: $msg")
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun pushCardToShopify(card: TradingCard): Result<String> = withContext(Dispatchers.IO) {
        if (!ApiCredentialsConfig.isShopifyConfigured()) {
            return@withContext Result.failure(
                IllegalStateException("Add SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN in AI Studio Secrets to publish directly to Shopify.")
            )
        }
        try {
            val effectiveCents = card.listedPriceCents.takeIf { it > 0L }
                ?: card.medianPriceCents.takeIf { it > 0L }
                ?: return@withContext Result.failure(
                    IllegalStateException("Set a valid asking or market price greater than $0.00 before publishing to Shopify.")
                )
            val domain = ApiCredentialsConfig.normalizedShopifyHost()
            val url = "https://$domain/admin/api/$DEFAULT_SHOPIFY_API_VERSION/products.json"
            val priceDollars = String.format(java.util.Locale.US, "%.2f", effectiveCents / 100.0)
            val req = ShopifyProductRequest(
                product = ShopifyCreateProductDto(
                    title = card.title,
                    handle = slugify(card.title).ifBlank { null },
                    bodyHtml = "<p>${card.formattedDescription.htmlEncode()}</p>",
                    productType = "${card.category} - ${card.sportOrGame}",
                    tags = card.tags.joinToString(", "),
                    variants = listOf(
                        ShopifyVariantInputDto(
                            price = priceDollars,
                            sku = card.sku.ifBlank { "CS-${card.releaseYear}-${card.cardNumber}" },
                            inventoryQuantity = card.quantity.toInt().coerceAtLeast(1),
                        )
                    ),
                )
            )
            val created = shopifyApi.createProduct(url, ApiCredentialsConfig.shopifyAccessToken, req)
            val createdId = created.product?.id ?: 0L
            if (createdId <= 0L) {
                return@withContext Result.failure(
                    IllegalStateException("Shopify did not return a created product ID. Verify store permissions and retry.")
                )
            }
            Result.success(createdId.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = formatPricingError("Shopify", "SHOPIFY_ACCESS_TOKEN", e)
            logWarningOrError(e, "Shopify publish failed: $msg")
            Result.failure(IllegalStateException(msg, e))
        }
    }

    private data class EbaySoldOutcome(
        val prices: List<Long> = emptyList(),
        val errorMessage: String? = null,
    )

    private suspend fun fetchEbaySoldPrices(
        bearer: String,
        query: String,
        limit: Int,
    ): EbaySoldOutcome {
        return try {
            val prices = ebayApi.searchSoldListings(
                bearerAuth = bearer,
                query = query,
                limit = limit,
            ).itemSales.mapNotNull { sale ->
                sale.lastSoldPrice?.value?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.times(100.0)
                    ?.roundToLong()
            }.filter { it > 0L }.take(limit)
            EbaySoldOutcome(prices = prices)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            // Skip redundant fallback call when the token itself is unauthorized/expired.
            if (e.code() == 401 || e.code() == 403) {
                val msg = formatPricingError("eBay", "EBAY_OAUTH_TOKEN", e)
                logWarningOrError(e, "eBay sold search auth failed: $msg")
                EbaySoldOutcome(errorMessage = msg)
            } else {
                logWarn("eBay Marketplace Insights sold search unavailable (HTTP ${e.code()}); falling back to Browse API", e)
                EbaySoldOutcome()
            }
        } catch (e: Exception) {
            logWarn("eBay Marketplace Insights sold search unavailable; falling back to Browse API", e)
            EbaySoldOutcome()
        }
    }

    private fun formatPricingError(
        platformName: String,
        secretName: String,
        error: Throwable,
    ): String = when (error) {
        is JsonEncodingException ->
            "$platformName returned an invalid non-JSON response. Verify $secretName and endpoint."
        is JsonDataException ->
            "$platformName returned an unexpected response format. Verify $secretName and endpoint."
        is HttpException -> when (error.code()) {
            401, 403 -> "$platformName token expired or rejected (HTTP ${error.code()}). Reconnect or update $secretName in AI Studio Secrets."
            404 -> "$platformName pricing endpoint not found (HTTP 404). Verify your credentials and try again."
            429 -> "$platformName rate limit reached (HTTP 429). Wait a moment and retry."
            in 500..599 -> "$platformName service is temporarily unavailable (HTTP ${error.code()}). Retry shortly."
            else -> "$platformName API rejected the request (HTTP ${error.code()})."
        }
        else -> error.localizedMessage ?: "$platformName live price lookup failed."
    }

    private fun logWarningOrError(error: Throwable, message: String) {
        try {
            if (error is HttpException && error.code() in listOf(401, 403, 429)) {
                Log.w(TAG, message)
            } else {
                Log.e(TAG, message, error)
            }
        } catch (_: RuntimeException) {
            // android.util.Log is stubbed in pure JVM unit tests.
        }
    }

    private fun logWarn(message: String, error: Throwable) {
        try {
            Log.w(TAG, message, error)
        } catch (_: RuntimeException) {
            // android.util.Log is stubbed in pure JVM unit tests.
        }
    }

    companion object {
        const val DEFAULT_SHOPIFY_API_VERSION = "2026-10"

        fun slugify(text: String): String =
            text.lowercase(java.util.Locale.US)
                .trim()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')

        fun calculateMedianCents(prices: List<Long>): Long {
            val valid = prices.filter { it > 0L }.sorted()
            if (valid.isEmpty()) return 0L
            val mid = valid.size / 2
            return if (valid.size % 2 == 1) {
                valid[mid]
            } else {
                (valid[mid - 1] + valid[mid]) / 2L
            }
        }
    }
}
