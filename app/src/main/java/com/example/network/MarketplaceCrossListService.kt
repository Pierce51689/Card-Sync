package com.example.network

import android.util.Log
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private const val TAG = "MarketplaceCrossList"

data class CrossListOutcome(
    val platform: MarketplacePlatform,
    val success: Boolean,
    val status: String,
    val externalListingId: String = "",
    val externalUrl: String = "",
    val message: String = "",
)

class MarketplaceCrossListService(
    private val marketPriceService: MarketPriceService = MarketPriceService(),
    private val ebayApi: EbayApiService = MarketplaceRetrofitFactory.ebayService,
    private val tcgPlayerApi: TcgPlayerApiService = MarketplaceRetrofitFactory.tcgPlayerService,
    private val mercariApi: MercariApiService = MarketplaceRetrofitFactory.mercariService,
    private val facebookApi: FacebookMarketplaceApiService = MarketplaceRetrofitFactory.facebookMarketplaceService,
    private val credentials: CredentialsProvider = DefaultCredentialsProvider,
) {
    interface CredentialsProvider {
        val isShopifyConfigured: Boolean
        val isEbayConfigured: Boolean
        val isTcgPlayerConfigured: Boolean
        val isMercariConfigured: Boolean
        val isFacebookConfigured: Boolean

        val ebayToken: String
        val ebayLocationKey: String
        val ebayFulfillmentPolicyId: String
        val ebayPaymentPolicyId: String
        val ebayReturnPolicyId: String

        val tcgPlayerToken: String
        val tcgPlayerStoreKey: String

        val mercariToken: String

        val facebookToken: String
        val facebookCatalogId: String
    }

    object DefaultCredentialsProvider : CredentialsProvider {
        override val isShopifyConfigured: Boolean get() = ApiCredentialsConfig.isShopifyConfigured()
        override val isEbayConfigured: Boolean get() = ApiCredentialsConfig.isEbayConfigured()
        override val isTcgPlayerConfigured: Boolean get() = ApiCredentialsConfig.isTcgPlayerConfigured()
        override val isMercariConfigured: Boolean get() = ApiCredentialsConfig.isMercariConfigured()
        override val isFacebookConfigured: Boolean get() = ApiCredentialsConfig.isFacebookMarketplaceConfigured()

        override val ebayToken: String get() = ApiCredentialsConfig.ebayOAuthToken
        override val ebayLocationKey: String get() = ApiCredentialsConfig.ebayMerchantLocationKey
        override val ebayFulfillmentPolicyId: String get() = ApiCredentialsConfig.ebayFulfillmentPolicyId
        override val ebayPaymentPolicyId: String get() = ApiCredentialsConfig.ebayPaymentPolicyId
        override val ebayReturnPolicyId: String get() = ApiCredentialsConfig.ebayReturnPolicyId

        override val tcgPlayerToken: String get() = ApiCredentialsConfig.tcgPlayerBearerToken
        override val tcgPlayerStoreKey: String get() = ApiCredentialsConfig.tcgPlayerStoreKey

        override val mercariToken: String get() = ApiCredentialsConfig.mercariAccessToken

        override val facebookToken: String get() = ApiCredentialsConfig.facebookAccessToken
        override val facebookCatalogId: String get() = ApiCredentialsConfig.facebookCatalogId
    }

    fun eligibleDirectApiPlatforms(card: TradingCard): List<MarketplacePlatform> {
        val isSports = card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)
        return MarketplacePlatform.entries.filter { platform ->
            platform.supportsDirectApi && if (isSports) platform.supportsSports else platform.supportsTcg
        }
    }

    suspend fun crossListToAllDirectPlatforms(
        card: TradingCard,
        platforms: List<MarketplacePlatform> = eligibleDirectApiPlatforms(card),
    ): List<CrossListOutcome> = coroutineScope {
        platforms.map { platform ->
            async { crossListSingle(card, platform) }
        }.awaitAll()
    }

    suspend fun crossListSingle(
        card: TradingCard,
        platform: MarketplacePlatform,
    ): CrossListOutcome = withContext(Dispatchers.IO) {
        when (platform) {
            MarketplacePlatform.SHOPIFY -> pushToShopify(card)
            MarketplacePlatform.EBAY -> pushToEbay(card)
            MarketplacePlatform.TCGPLAYER -> pushToTcgPlayer(card)
            MarketplacePlatform.MERCARI -> pushToMercari(card)
            MarketplacePlatform.FACEBOOK_MARKETPLACE -> pushToFacebookMarketplace(card)
            else -> CrossListOutcome(
                platform = platform,
                success = true,
                status = "LISTED",
                externalUrl = platform.webUrl,
                message = "Prepared share payload for ${platform.displayName}",
            )
        }
    }

    private suspend fun pushToShopify(card: TradingCard): CrossListOutcome {
        return marketPriceService.pushCardToShopify(card).fold(
            onSuccess = { remoteId ->
                CrossListOutcome(
                    platform = MarketplacePlatform.SHOPIFY,
                    success = true,
                    status = "SYNCED",
                    externalListingId = remoteId,
                    externalUrl = "https://${ApiCredentialsConfig.shopifyDomain.removePrefix("https://").removePrefix("http://").trimEnd('/')}/admin/products/$remoteId",
                    message = "Published to Shopify (#$remoteId)",
                )
            },
            onFailure = { err ->
                CrossListOutcome(
                    platform = MarketplacePlatform.SHOPIFY,
                    success = false,
                    status = "ERROR",
                    message = err.localizedMessage ?: "Shopify API publish failed.",
                )
            }
        )
    }

    private suspend fun pushToEbay(card: TradingCard): CrossListOutcome {
        if (!credentials.isEbayConfigured) {
            return CrossListOutcome(
                platform = MarketplacePlatform.EBAY,
                success = false,
                status = "ERROR",
                message = "Set EBAY_OAUTH_TOKEN in AI Studio Secrets for 1-click eBay Inventory API cross-listing.",
            )
        }
        val missingEbayListingConfig = buildList {
            if (!ApiCredentialsConfig.isConfiguredValue(credentials.ebayLocationKey)) add("EBAY_MERCHANT_LOCATION_KEY")
            if (!ApiCredentialsConfig.isConfiguredValue(credentials.ebayFulfillmentPolicyId)) add("EBAY_FULFILLMENT_POLICY_ID")
            if (!ApiCredentialsConfig.isConfiguredValue(credentials.ebayPaymentPolicyId)) add("EBAY_PAYMENT_POLICY_ID")
            if (!ApiCredentialsConfig.isConfiguredValue(credentials.ebayReturnPolicyId)) add("EBAY_RETURN_POLICY_ID")
        }
        if (missingEbayListingConfig.isNotEmpty()) {
            return CrossListOutcome(
                platform = MarketplacePlatform.EBAY,
                success = false,
                status = "ERROR",
                message = "Set ${missingEbayListingConfig.joinToString(", ")} in AI Studio Secrets before publishing an eBay offer.",
            )
        }
        return try {
            val bearer = "Bearer ${credentials.ebayToken}"
            val sku = sanitizedSku(card)
            val priceCents = effectivePriceCents(card)
            val priceString = String.format(Locale.US, "%.2f", priceCents / 100.0)
            val qty = card.quantity.toInt().coerceAtLeast(1)
            val isSports = card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)

            val inventoryReq = EbayInventoryItemRequest(
                availability = EbayAvailabilityDto(
                    shipToLocationAvailability = EbayShipToLocationAvailabilityDto(quantity = qty)
                ),
                condition = mapToEbayCondition(CardCondition.fromLabel(card.condition)),
                conditionDescription = card.formattedDescription.take(200),
                product = EbayInventoryProductDto(
                    title = card.title.take(80),
                    description = buildRichDescription(card),
                    aspects = buildMap {
                        put("Card Name", listOf(card.characterOrPlayer.ifBlank { card.title }.take(65)))
                        put("Set", listOf(card.cardSet.ifBlank { "Base Set" }.take(65)))
                        put("Year Manufactured", listOf(card.releaseYear.toString()))
                        if (card.cardNumber.isNotBlank()) put("Card Number", listOf(card.cardNumber.take(65)))
                        put("Game/Sport", listOf(card.sportOrGame.ifBlank { card.category }.take(65)))
                    },
                ),
            )
            val putResponse = ebayApi.createOrReplaceInventoryItem(
                bearerAuth = bearer,
                sku = sku,
                body = inventoryReq,
            )
            if (!putResponse.isSuccessful) {
                throw retrofit2.HttpException(putResponse)
            }

            val locationKey = credentials.ebayLocationKey.takeIf { ApiCredentialsConfig.isConfiguredValue(it) }
            val policies = EbayListingPoliciesDto(
                fulfillmentPolicyId = credentials.ebayFulfillmentPolicyId.takeIf { ApiCredentialsConfig.isConfiguredValue(it) },
                paymentPolicyId = credentials.ebayPaymentPolicyId.takeIf { ApiCredentialsConfig.isConfiguredValue(it) },
                returnPolicyId = credentials.ebayReturnPolicyId.takeIf { ApiCredentialsConfig.isConfiguredValue(it) },
            ).takeIf {
                it.fulfillmentPolicyId != null || it.paymentPolicyId != null || it.returnPolicyId != null
            }

            val offer = ebayApi.createOffer(
                bearerAuth = bearer,
                body = EbayCreateOfferRequest(
                    sku = sku,
                    availableQuantity = qty,
                    categoryId = if (isSports) "261328" else "183454",
                    listingDescription = buildRichDescription(card),
                    pricingSummary = EbayPricingSummaryDto(
                        price = EbayOfferAmountDto(value = priceString, currency = "USD")
                    ),
                    merchantLocationKey = locationKey,
                    listingPolicies = policies,
                ),
            )

            val published = ebayApi.publishOffer(bearerAuth = bearer, offerId = offer.offerId)
            val listingId = published.listingId.ifBlank { offer.offerId }
            CrossListOutcome(
                platform = MarketplacePlatform.EBAY,
                success = true,
                status = "SYNCED",
                externalListingId = listingId,
                externalUrl = "https://www.ebay.com/itm/$listingId",
                message = "Live on eBay (#$listingId)",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "eBay cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.EBAY,
                success = false,
                status = "ERROR",
                message = e.localizedMessage ?: "eBay API listing failed.",
            )
        }
    }

    private suspend fun pushToTcgPlayer(card: TradingCard): CrossListOutcome {
        if (card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)) {
            return CrossListOutcome(
                platform = MarketplacePlatform.TCGPLAYER,
                success = false,
                status = "ERROR",
                message = "TCGPlayer only accepts TCG cards (Sports cards skipped).",
            )
        }
        if (!credentials.isTcgPlayerConfigured) {
            return CrossListOutcome(
                platform = MarketplacePlatform.TCGPLAYER,
                success = false,
                status = "ERROR",
                message = "Set TCGPLAYER_BEARER_TOKEN in AI Studio Secrets for 1-click TCGPlayer cross-listing.",
            )
        }
        return try {
            val bearer = "Bearer ${credentials.tcgPlayerToken}"
            val query = "${card.characterOrPlayer} ${card.cardSet} ${card.cardNumber}".trim()
            val searchRes = tcgPlayerApi.searchProducts(
                bearerAuth = bearer,
                categoryId = TcgPlayerCatalog.categoryIdFor(card.sportOrGame),
                queryBody = mapOf(
                    "sort" to "Relevance",
                    "limit" to 5,
                    "filters" to listOf(
                        mapOf("name" to "ProductName", "values" to listOf(query))
                    ),
                ),
            )
            val productId = searchRes.results.firstOrNull()
                ?: return CrossListOutcome(
                    platform = MarketplacePlatform.TCGPLAYER,
                    success = false,
                    status = "ERROR",
                    message = "No matching TCGPlayer catalog product found for \"$query\".",
                )

            val skusRes = tcgPlayerApi.getProductSkus(bearerAuth = bearer, productId = productId)
            val targetConditionId = mapToTcgPlayerConditionId(CardCondition.fromLabel(card.condition))
            val matchedSku = skusRes.results.firstOrNull { it.conditionId == targetConditionId }
                ?: skusRes.results.firstOrNull()
                ?: return CrossListOutcome(
                    platform = MarketplacePlatform.TCGPLAYER,
                    success = false,
                    status = "ERROR",
                    message = "No catalog SKU returned for TCGPlayer product #$productId.",
                )

            val storeKey = credentials.tcgPlayerStoreKey
                .takeIf { ApiCredentialsConfig.isConfiguredValue(it) }
                ?: tcgPlayerApi.getOwnStore(bearer).results.firstOrNull()?.storeKey.orEmpty()

            if (storeKey.isBlank()) {
                return CrossListOutcome(
                    platform = MarketplacePlatform.TCGPLAYER,
                    success = false,
                    status = "ERROR",
                    message = "Set TCGPLAYER_STORE_KEY in AI Studio Secrets to publish inventory to your TCGPlayer store.",
                )
            }

            val priceDollars = (effectivePriceCents(card) / 100.0)
            val qty = card.quantity.toInt().coerceAtLeast(1)
            val updateRes = tcgPlayerApi.updateStoreSkuInventory(
                bearerAuth = bearer,
                storeKey = storeKey,
                skuId = matchedSku.skuId,
                body = TcgSkuInventoryUpdateRequest(
                    price = priceDollars,
                    quantity = qty,
                    channelId = 0,
                ),
            )
            if (!updateRes.success && updateRes.results.isEmpty()) {
                return CrossListOutcome(
                    platform = MarketplacePlatform.TCGPLAYER,
                    success = false,
                    status = "ERROR",
                    message = "TCGPlayer rejected SKU #${matchedSku.skuId} update.",
                )
            }

            CrossListOutcome(
                platform = MarketplacePlatform.TCGPLAYER,
                success = true,
                status = "SYNCED",
                externalListingId = matchedSku.skuId.toString(),
                externalUrl = "https://www.tcgplayer.com/product/$productId",
                message = "Live on TCGPlayer (SKU #${matchedSku.skuId})",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "TCGPlayer cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.TCGPLAYER,
                success = false,
                status = "ERROR",
                message = e.localizedMessage ?: "TCGPlayer API listing failed.",
            )
        }
    }

    private suspend fun pushToMercari(card: TradingCard): CrossListOutcome {
        if (!credentials.isMercariConfigured) {
            return CrossListOutcome(
                platform = MarketplacePlatform.MERCARI,
                success = false,
                status = "ERROR",
                message = "Set MERCARI_ACCESS_TOKEN in AI Studio Secrets for 1-click Mercari cross-listing.",
            )
        }
        return try {
            val bearer = "Bearer ${credentials.mercariToken}"
            val wholeDollars = ((effectivePriceCents(card) + 50L) / 100L).toInt().coerceAtLeast(1)
            val isSports = card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)
            val req = MercariCreateListingRequest(
                name = card.title.take(80),
                description = buildRichDescription(card).take(1000),
                price = wholeDollars,
                conditionId = mapToMercariConditionId(CardCondition.fromLabel(card.condition)),
                categoryId = if (isSports) 1369 else 1370,
                sku = sanitizedSku(card),
                quantity = card.quantity.toInt().coerceAtLeast(1),
                tags = card.tags.take(3),
            )
            val res = mercariApi.createListing(bearerAuth = bearer, body = req)
            val remoteId = res.id.ifBlank { res.itemId.orEmpty() }.ifBlank { sanitizedSku(card) }
            val remoteUrl = res.url?.trim()?.takeIf {
                it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
            } ?: "https://www.mercari.com/us/item/$remoteId/"
            CrossListOutcome(
                platform = MarketplacePlatform.MERCARI,
                success = true,
                status = "SYNCED",
                externalListingId = remoteId,
                externalUrl = remoteUrl,
                message = "Live on Mercari (#$remoteId)",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Mercari cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.MERCARI,
                success = false,
                status = "ERROR",
                message = e.localizedMessage ?: "Mercari API listing failed.",
            )
        }
    }

    private suspend fun pushToFacebookMarketplace(card: TradingCard): CrossListOutcome {
        if (!credentials.isFacebookConfigured) {
            return CrossListOutcome(
                platform = MarketplacePlatform.FACEBOOK_MARKETPLACE,
                success = false,
                status = "ERROR",
                message = "Set FACEBOOK_ACCESS_TOKEN & FACEBOOK_CATALOG_ID in AI Studio Secrets for 1-click Facebook Marketplace cross-listing.",
            )
        }
        return try {
            val bearer = "Bearer ${credentials.facebookToken}"
            val priceCents = effectivePriceCents(card).toInt().coerceAtLeast(100)
            val sku = sanitizedSku(card)
            val fallbackUrl = if (credentials.isShopifyConfigured) {
                val domain = ApiCredentialsConfig.shopifyDomain
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                "https://$domain/products/$sku"
            } else {
                MarketplacePlatform.FACEBOOK_MARKETPLACE.webUrl
            }
            val req = FacebookCatalogProductRequest(
                retailerId = sku,
                name = card.title.take(150),
                description = buildRichDescription(card).take(5000),
                availability = if (card.quantity > 0L) "in stock" else "out of stock",
                condition = if (CardCondition.fromLabel(card.condition) == CardCondition.MINT) "new" else "used",
                price = priceCents,
                currency = "USD",
                brand = card.sportOrGame.ifBlank { "Collectible Card" },
                category = "Toys & Games > Trading Card Games",
                url = fallbackUrl,
            )
            val res = facebookApi.createCatalogProduct(
                catalogId = credentials.facebookCatalogId,
                bearerAuth = bearer,
                body = req,
            )
            val remoteId = res.id.ifBlank { sku }
            CrossListOutcome(
                platform = MarketplacePlatform.FACEBOOK_MARKETPLACE,
                success = true,
                status = "SYNCED",
                externalListingId = remoteId,
                externalUrl = "https://www.facebook.com/marketplace/you/selling",
                message = "Live on FB Marketplace (#$remoteId)",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Facebook Marketplace cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.FACEBOOK_MARKETPLACE,
                success = false,
                status = "ERROR",
                message = e.localizedMessage ?: "Facebook Marketplace API listing failed.",
            )
        }
    }

    private fun effectivePriceCents(card: TradingCard): Long =
        card.listedPriceCents.takeIf { it > 0L }
            ?: card.medianPriceCents.takeIf { it > 0L }
            ?: 100L

    private fun sanitizedSku(card: TradingCard): String {
        val raw = card.sku.ifBlank { "CS-${card.id.ifBlank { card.releaseYear.toString() }}" }
        return raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "-").take(50)
    }

    private fun buildRichDescription(card: TradingCard): String = buildString {
        append(card.formattedDescription)
        if (card.cardNumber.isNotBlank()) {
            append(" | Card #").append(card.cardNumber)
        }
        if (card.tags.isNotEmpty()) {
            append("\nTags: ").append(card.tags.joinToString(", ") { "#$it" })
        }
    }

    private fun mapToEbayCondition(condition: CardCondition): String = when (condition) {
        CardCondition.MINT -> "LIKE_NEW"
        CardCondition.NEAR_MINT -> "USED_EXCELLENT"
        CardCondition.LIGHTLY_PLAYED -> "USED_VERY_GOOD"
        CardCondition.MODERATELY_PLAYED -> "USED_GOOD"
        CardCondition.HEAVILY_PLAYED, CardCondition.DAMAGED -> "USED_ACCEPTABLE"
    }

    private fun mapToTcgPlayerConditionId(condition: CardCondition): Int = when (condition) {
        CardCondition.MINT, CardCondition.NEAR_MINT -> 1
        CardCondition.LIGHTLY_PLAYED -> 2
        CardCondition.MODERATELY_PLAYED -> 3
        CardCondition.HEAVILY_PLAYED -> 4
        CardCondition.DAMAGED -> 5
    }

    private fun mapToMercariConditionId(condition: CardCondition): Int = when (condition) {
        CardCondition.MINT -> 1
        CardCondition.NEAR_MINT -> 2
        CardCondition.LIGHTLY_PLAYED -> 3
        CardCondition.MODERATELY_PLAYED -> 4
        CardCondition.HEAVILY_PLAYED, CardCondition.DAMAGED -> 5
    }
}
