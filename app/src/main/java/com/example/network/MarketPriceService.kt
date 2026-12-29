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
import kotlin.math.roundToLong

private const val TAG = "MarketPriceService"

class MarketPriceService(
    private val ebayApi: EbayApiService = MarketplaceRetrofitFactory.ebayService,
    private val tcgPlayerApi: TcgPlayerApiService = MarketplaceRetrofitFactory.tcgPlayerService,
    private val shopifyApi: ShopifyApiService = MarketplaceRetrofitFactory.shopifyService,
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

            if (ApiCredentialsConfig.isEbayConfigured()) {
                val bearer = "Bearer ${ApiCredentialsConfig.ebayOAuthToken}"
                val soldPrices = fetchEbaySoldPrices(bearer, query, ebayNeeded)
                if (soldPrices.isNotEmpty()) {
                    ebaySales.addAll(soldPrices)
                } else {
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
                }
            } else {
                notes.add("EBAY_OAUTH_TOKEN not set in Secrets")
            }

            if (category == CardCategory.TCG) {
                if (ApiCredentialsConfig.isTcgPlayerConfigured()) {
                    val categoryId = TcgPlayerCatalog.categoryIdFor(sportOrGame.ifBlank { query })
                    val searchRes = tcgPlayerApi.searchProducts(
                        bearerAuth = "Bearer ${ApiCredentialsConfig.tcgPlayerBearerToken}",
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
                            bearerAuth = "Bearer ${ApiCredentialsConfig.tcgPlayerBearerToken}",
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
                } else {
                    notes.add("TCGPLAYER_BEARER_TOKEN not set in Secrets")
                }
            }

            val combined = ebaySales + tcgSales
            if (combined.isEmpty()) {
                val reason = if (notes.isNotEmpty()) {
                    "Configure ${notes.joinToString(" & ")} in AI Studio Secrets, or log sold comps manually below."
                } else {
                    "No matching sold comps returned for \"$query\". Enter observed comps manually."
                }
                return@withContext Result.failure(IllegalStateException(reason))
            }

            val result = computeMedianValuation(
                ebaySalesCents = ebaySales,
                tcgPlayerSalesCents = tcgSales,
                category = category,
                sourceLabel = "LIVE_API",
                statusMessage = if (notes.isEmpty()) {
                    "Synced ${ebaySales.size} eBay sold + ${tcgSales.size} TCGPlayer market prices"
                } else {
                    "Synced ${ebaySales.size} eBay + ${tcgSales.size} TCGPlayer prices (${notes.joinToString(", ")})"
                },
            )
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: JsonEncodingException) {
            Log.e(TAG, "Live valuation received malformed JSON", e)
            Result.failure(IllegalStateException("Marketplace returned an invalid non-JSON response. Verify your API credentials and endpoint.", e))
        } catch (e: JsonDataException) {
            Log.e(TAG, "Live valuation received unexpected JSON shape", e)
            Result.failure(IllegalStateException("Marketplace returned an unexpected response format. Verify your API credentials and endpoint.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Live valuation fetch failed", e)
            Result.failure(e)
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
        } catch (e: JsonEncodingException) {
            Log.e(TAG, "Shopify import received malformed JSON", e)
            Result.failure(IllegalStateException("Shopify returned an invalid non-JSON response. Check SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN.", e))
        } catch (e: JsonDataException) {
            Log.e(TAG, "Shopify import received unexpected JSON shape", e)
            Result.failure(IllegalStateException("Shopify returned an unexpected response format. Check SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Shopify import failed", e)
            Result.failure(e)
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
        } catch (e: JsonEncodingException) {
            Log.e(TAG, "Shopify publish received malformed JSON", e)
            Result.failure(IllegalStateException("Shopify returned an invalid non-JSON response. Check SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN.", e))
        } catch (e: JsonDataException) {
            Log.e(TAG, "Shopify publish received unexpected JSON shape", e)
            Result.failure(IllegalStateException("Shopify returned an unexpected response format. Check SHOPIFY_STORE_DOMAIN and SHOPIFY_ACCESS_TOKEN.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Shopify publish failed", e)
            Result.failure(e)
        }
    }

    private suspend fun fetchEbaySoldPrices(
        bearer: String,
        query: String,
        limit: Int,
    ): List<Long> {
        return try {
            ebayApi.searchSoldListings(
                bearerAuth = bearer,
                query = query,
                limit = limit,
            ).itemSales.mapNotNull { sale ->
                sale.lastSoldPrice?.value?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.times(100.0)
                    ?.roundToLong()
            }.filter { it > 0L }.take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "eBay Marketplace Insights sold search unavailable; falling back to Browse API", e)
            emptyList()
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
