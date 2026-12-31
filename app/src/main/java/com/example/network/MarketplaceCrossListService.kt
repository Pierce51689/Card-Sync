package com.example.network

import android.util.Log
import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.util.Locale

private const val TAG = "MarketplaceCrossList"

data class CrossListOutcome(
    val platform: MarketplacePlatform,
    val success: Boolean,
    val status: String,
    val externalListingId: String = "",
    val externalUrl: String = "",
    val message: String = "",
)

data class EbayBusinessPolicyEntry(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
)

data class EbayInventoryLocationEntry(
    val merchantLocationKey: String,
    val name: String,
    val status: String = "ENABLED",
    val addressSummary: String = "",
    val isEnabled: Boolean = true,
)

data class EbayBusinessPoliciesLookup(
    val fulfillmentPolicies: List<EbayBusinessPolicyEntry> = emptyList(),
    val paymentPolicies: List<EbayBusinessPolicyEntry> = emptyList(),
    val returnPolicies: List<EbayBusinessPolicyEntry> = emptyList(),
    val inventoryLocations: List<EbayInventoryLocationEntry> = emptyList(),
    val marketplaceId: String = "EBAY_US",
    val partialError: String? = null,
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
                    externalUrl = "https://${ApiCredentialsConfig.normalizedShopifyHost()}/admin/products/$remoteId",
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
        val priceCents = effectivePriceCents(card)
            ?: return missingPriceOutcome(MarketplacePlatform.EBAY)
        if (card.quantity <= 0L) {
            return outOfStockOutcome(MarketplacePlatform.EBAY)
        }
        return try {
            val bearer = "Bearer ${normalizeEbayBearerToken(credentials.ebayToken)}"
            val configuredLocationKey = credentials.ebayLocationKey.trim()
                .takeIf { ApiCredentialsConfig.isConfiguredValue(it) }
            val locationKey = configuredLocationKey ?: resolveDefaultLocationKey(bearer)
                ?: return CrossListOutcome(
                    platform = MarketplacePlatform.EBAY,
                    success = false,
                    status = "ERROR",
                    message = "No eBay inventory location found. Create a Merchant Location Key in Store & Marketplaces > Policy & Location IDs, or set EBAY_MERCHANT_LOCATION_KEY in AI Studio Secrets.",
                )

            val sku = sanitizedSku(card)
            val priceString = String.format(Locale.US, "%.2f", priceCents / 100.0)
            val qty = card.quantity.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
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
                        if (card.releaseYear > 0L) put("Year Manufactured", listOf(card.releaseYear.toString()))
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
                throw HttpException(putResponse)
            }

            val configuredFulfillment = credentials.ebayFulfillmentPolicyId.trim()
                .takeIf { ApiCredentialsConfig.isConfiguredPolicyId(it) }
            val configuredPayment = credentials.ebayPaymentPolicyId.trim()
                .takeIf { ApiCredentialsConfig.isConfiguredPolicyId(it) }
            val configuredReturn = credentials.ebayReturnPolicyId.trim()
                .takeIf { ApiCredentialsConfig.isConfiguredPolicyId(it) }

            val resolvedFulfillment = configuredFulfillment ?: resolveDefaultPolicyId {
                ebayApi.getFulfillmentPolicies(bearerAuth = bearer)
                    .fulfillmentPolicies
                    .map { it.fulfillmentPolicyId to it.categoryTypes.any(EbayPolicyCategoryTypeDto::default) }
            }
            val resolvedPayment = configuredPayment ?: resolveDefaultPolicyId {
                ebayApi.getPaymentPolicies(bearerAuth = bearer)
                    .paymentPolicies
                    .map { it.paymentPolicyId to it.categoryTypes.any(EbayPolicyCategoryTypeDto::default) }
            }
            val resolvedReturn = configuredReturn ?: resolveDefaultPolicyId {
                ebayApi.getReturnPolicies(bearerAuth = bearer)
                    .returnPolicies
                    .map { it.returnPolicyId to it.categoryTypes.any(EbayPolicyCategoryTypeDto::default) }
            }

            val missingPolicies = buildList {
                if (resolvedFulfillment.isNullOrBlank()) add("EBAY_FULFILLMENT_POLICY_ID")
                if (resolvedPayment.isNullOrBlank()) add("EBAY_PAYMENT_POLICY_ID")
                if (resolvedReturn.isNullOrBlank()) add("EBAY_RETURN_POLICY_ID")
            }
            if (missingPolicies.isNotEmpty()) {
                return CrossListOutcome(
                    platform = MarketplacePlatform.EBAY,
                    success = false,
                    status = "ERROR",
                    message = "Missing eBay business policy IDs (${missingPolicies.joinToString(", ")}). " +
                        "Set default Business Policies in eBay Seller Hub or add them in AI Studio Secrets.",
                )
            }

            val policies = EbayListingPoliciesDto(
                fulfillmentPolicyId = resolvedFulfillment,
                paymentPolicyId = resolvedPayment,
                returnPolicyId = resolvedReturn,
            )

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
            val listingId = published.listingId.ifBlank { offer.offerId }.trim()
            if (listingId.isBlank()) {
                return CrossListOutcome(
                    platform = MarketplacePlatform.EBAY,
                    success = false,
                    status = "ERROR",
                    message = "eBay did not return a listing or offer ID. Verify Seller Hub and retry.",
                )
            }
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
            logError("eBay cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.EBAY,
                success = false,
                status = "ERROR",
                message = formatMarketplaceError("eBay", e),
            )
        }
    }

    /**
     * Queries eBay Sell Account API (`getFulfillmentPolicies`, `getPaymentPolicies`,
     * `getReturnPolicies`) and Inventory API (`getInventoryLocations`) in parallel so sellers
     * can view/copy their policy IDs and merchantLocationKey values.
     */
    suspend fun fetchEbayBusinessPolicies(
        marketplaceId: String = "EBAY_US",
        overrideOAuthToken: String? = null,
    ): Result<EbayBusinessPoliciesLookup> = withContext(Dispatchers.IO) {
        val rawToken = resolveEffectiveEbayToken(overrideOAuthToken)
            ?: return@withContext Result.failure(
                IllegalStateException(
                    "Set EBAY_OAUTH_TOKEN in AI Studio Secrets (or paste a temporary User OAuth token with sell.account & sell.inventory scopes) to look up IDs."
                )
            )
        val cleanMarketplaceId = marketplaceId.trim().uppercase(Locale.US).ifBlank { "EBAY_US" }
        val bearer = "Bearer $rawToken"
        val errors = mutableListOf<String>()

        coroutineScope {
            val fulfillmentDeferred = async {
                runCatching {
                    ebayApi.getFulfillmentPolicies(bearerAuth = bearer, marketplaceId = cleanMarketplaceId)
                        .fulfillmentPolicies
                        .filter { it.fulfillmentPolicyId.isNotBlank() }
                        .map {
                            EbayBusinessPolicyEntry(
                                id = it.fulfillmentPolicyId,
                                name = it.name.ifBlank { "Fulfillment Policy" },
                                isDefault = it.categoryTypes.any(EbayPolicyCategoryTypeDto::default),
                            )
                        }
                }.onFailure { if (it is CancellationException) throw it }
            }
            val paymentDeferred = async {
                runCatching {
                    ebayApi.getPaymentPolicies(bearerAuth = bearer, marketplaceId = cleanMarketplaceId)
                        .paymentPolicies
                        .filter { it.paymentPolicyId.isNotBlank() }
                        .map {
                            EbayBusinessPolicyEntry(
                                id = it.paymentPolicyId,
                                name = it.name.ifBlank { "Payment Policy" },
                                isDefault = it.categoryTypes.any(EbayPolicyCategoryTypeDto::default),
                            )
                        }
                }.onFailure { if (it is CancellationException) throw it }
            }
            val returnDeferred = async {
                runCatching {
                    ebayApi.getReturnPolicies(bearerAuth = bearer, marketplaceId = cleanMarketplaceId)
                        .returnPolicies
                        .filter { it.returnPolicyId.isNotBlank() }
                        .map {
                            EbayBusinessPolicyEntry(
                                id = it.returnPolicyId,
                                name = it.name.ifBlank { "Return Policy" },
                                isDefault = it.categoryTypes.any(EbayPolicyCategoryTypeDto::default),
                            )
                        }
                }.onFailure { if (it is CancellationException) throw it }
            }
            val locationsDeferred = async {
                runCatching {
                    ebayApi.getInventoryLocations(bearerAuth = bearer)
                        .locations
                        .filter { it.merchantLocationKey.isNotBlank() }
                        .map { it.toInventoryLocationEntry() }
                }.onFailure { if (it is CancellationException) throw it }
            }

            val fulfillmentRes = fulfillmentDeferred.await()
            val paymentRes = paymentDeferred.await()
            val returnRes = returnDeferred.await()
            val locationsRes = locationsDeferred.await()

            fulfillmentRes.exceptionOrNull()?.let { errors.add("Fulfillment: ${formatMarketplaceError("eBay", it)}") }
            paymentRes.exceptionOrNull()?.let { errors.add("Payment: ${formatMarketplaceError("eBay", it)}") }
            returnRes.exceptionOrNull()?.let { errors.add("Return: ${formatMarketplaceError("eBay", it)}") }
            locationsRes.exceptionOrNull()?.let { errors.add("Locations: ${formatMarketplaceError("eBay", it)}") }

            if (errors.size == 4) {
                Result.failure(IllegalStateException(errors.joinToString(" • ")))
            } else {
                Result.success(
                    EbayBusinessPoliciesLookup(
                        fulfillmentPolicies = fulfillmentRes.getOrDefault(emptyList()),
                        paymentPolicies = paymentRes.getOrDefault(emptyList()),
                        returnPolicies = returnRes.getOrDefault(emptyList()),
                        inventoryLocations = locationsRes.getOrDefault(emptyList()),
                        marketplaceId = cleanMarketplaceId,
                        partialError = errors.takeIf { it.isNotEmpty() }?.joinToString(" • "),
                    )
                )
            }
        }
    }

    /**
     * Creates an eBay Inventory Location via `POST /sell/inventory/v1/location/{merchantLocationKey}`
     * so sellers have a valid `EBAY_MERCHANT_LOCATION_KEY` for publishing Inventory API offers.
     */
    suspend fun createEbayInventoryLocation(
        merchantLocationKey: String,
        locationName: String,
        city: String,
        stateOrProvince: String,
        postalCode: String,
        country: String = "US",
        addressLine1: String = "",
        overrideOAuthToken: String? = null,
    ): Result<EbayInventoryLocationEntry> = withContext(Dispatchers.IO) {
        val rawToken = resolveEffectiveEbayToken(overrideOAuthToken)
            ?: return@withContext Result.failure(
                IllegalStateException("Set EBAY_OAUTH_TOKEN in AI Studio Secrets or enter a temporary User OAuth token first.")
            )
        val cleanKey = merchantLocationKey.trim()
        if (!EBAY_LOCATION_KEY_REGEX.matches(cleanKey)) {
            return@withContext Result.failure(
                IllegalArgumentException("Merchant Location Key must be 1–36 characters using letters, numbers, '-' or '_'.")
            )
        }
        val cleanCountry = country.trim().uppercase(Locale.US)
        if (!EBAY_COUNTRY_REGEX.matches(cleanCountry)) {
            return@withContext Result.failure(
                IllegalArgumentException("Country must be a 2-letter ISO code (e.g., US, GB, CA, AU).")
            )
        }
        val cleanCity = city.trim()
        val cleanPostal = postalCode.trim()
        val cleanState = stateOrProvince.trim()
        val cleanLine1 = addressLine1.trim()
        if (cleanCity.isBlank() && cleanPostal.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException("Enter at least a city or postal code for the inventory location.")
            )
        }

        val cleanName = locationName.trim().ifBlank { "CardSync Inventory ($cleanKey)" }.take(64)
        val request = EbayCreateInventoryLocationRequest(
            name = cleanName,
            merchantLocationStatus = "ENABLED",
            locationTypes = listOf("STORE"),
            location = EbayLocationDetailsDto(
                address = EbayLocationAddressDto(
                    addressLine1 = cleanLine1.ifBlank { null },
                    city = cleanCity.ifBlank { null },
                    stateOrProvince = cleanState.ifBlank { null },
                    postalCode = cleanPostal.ifBlank { null },
                    country = cleanCountry,
                )
            ),
        )

        try {
            val response = ebayApi.createInventoryLocation(
                bearerAuth = "Bearer $rawToken",
                merchantLocationKey = cleanKey,
                body = request,
            )
            if (!response.isSuccessful) {
                throw HttpException(response)
            }
            val summaryParts = listOfNotNull(
                cleanCity.takeIf { it.isNotBlank() },
                cleanState.takeIf { it.isNotBlank() },
                cleanPostal.takeIf { it.isNotBlank() },
                cleanCountry,
            )
            Result.success(
                EbayInventoryLocationEntry(
                    merchantLocationKey = cleanKey,
                    name = cleanName,
                    status = "ENABLED",
                    addressSummary = summaryParts.joinToString(", "),
                    isEnabled = true,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logWarn("Unable to create eBay inventory location '$cleanKey'", e)
            Result.failure(IllegalStateException(formatMarketplaceError("eBay", e)))
        }
    }

    private fun resolveEffectiveEbayToken(overrideOAuthToken: String?): String? {
        val overrideClean = normalizeEbayBearerToken(overrideOAuthToken.orEmpty())
        if (ApiCredentialsConfig.isConfiguredValue(overrideClean)) {
            return overrideClean
        }
        val configuredClean = normalizeEbayBearerToken(credentials.ebayToken)
        return configuredClean.takeIf {
            credentials.isEbayConfigured && ApiCredentialsConfig.isConfiguredValue(it)
        }
    }

    private fun normalizeEbayBearerToken(raw: String): String =
        raw.trim().let {
            when {
                it.startsWith("Bearer ", ignoreCase = true) -> it.substring(7).trim()
                else -> it
            }
        }

    private suspend fun resolveDefaultLocationKey(bearer: String): String? {
        return try {
            val locations = ebayApi.getInventoryLocations(bearerAuth = bearer)
                .locations
                .filter { it.merchantLocationKey.isNotBlank() }
            locations.firstOrNull {
                it.merchantLocationStatus.equals("ENABLED", ignoreCase = true)
            }?.merchantLocationKey?.trim()
                ?: locations.firstOrNull()?.merchantLocationKey?.trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (e.code() == 401 || e.code() == 403) {
                throw e
            }
            logWarn("Unable to auto-resolve eBay merchant location key", e)
            null
        } catch (e: Exception) {
            logWarn("Unable to auto-resolve eBay merchant location key", e)
            null
        }
    }

    private fun EbayInventoryLocationDto.toInventoryLocationEntry(): EbayInventoryLocationEntry {
        val addr = location?.address
        val summary = listOfNotNull(
            addr?.city?.takeIf { it.isNotBlank() },
            addr?.stateOrProvince?.takeIf { it.isNotBlank() },
            addr?.postalCode?.takeIf { it.isNotBlank() },
            addr?.country?.takeIf { it.isNotBlank() },
        ).joinToString(", ")
        val statusValue = merchantLocationStatus?.trim().orEmpty().ifBlank { "ENABLED" }
        return EbayInventoryLocationEntry(
            merchantLocationKey = merchantLocationKey.trim(),
            name = name?.trim().orEmpty().ifBlank { merchantLocationKey.trim() },
            status = statusValue,
            addressSummary = summary,
            isEnabled = statusValue.equals("ENABLED", ignoreCase = true),
        )
    }

    private suspend fun resolveDefaultPolicyId(
        fetcher: suspend () -> List<Pair<String, Boolean>>,
    ): String? {
        return try {
            val candidates = fetcher().filter { it.first.isNotBlank() }
            candidates.firstOrNull { it.second }?.first ?: candidates.firstOrNull()?.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logWarn("Unable to auto-resolve eBay business policy ID", e)
            null
        }
    }

    companion object {
        private val EBAY_LOCATION_KEY_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,36}$")
        private val EBAY_COUNTRY_REGEX = Regex("^[A-Z]{2}$")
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
        val priceCents = effectivePriceCents(card)
            ?: return missingPriceOutcome(MarketplacePlatform.TCGPLAYER)
        if (card.quantity <= 0L) {
            return outOfStockOutcome(MarketplacePlatform.TCGPLAYER)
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

            val priceDollars = priceCents / 100.0
            val qty = card.quantity.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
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
            logError("TCGPlayer cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.TCGPLAYER,
                success = false,
                status = "ERROR",
                message = formatMarketplaceError("TCGPlayer", e),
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
        val priceCents = effectivePriceCents(card)
            ?: return missingPriceOutcome(MarketplacePlatform.MERCARI)
        if (card.quantity <= 0L) {
            return outOfStockOutcome(MarketplacePlatform.MERCARI)
        }
        return try {
            val bearer = "Bearer ${credentials.mercariToken}"
            val wholeDollars = ((priceCents + 50L) / 100L).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            val isSports = card.category.equals(CardCategory.SPORTS.label, ignoreCase = true)
            val req = MercariCreateListingRequest(
                name = card.title.take(80),
                description = buildRichDescription(card).take(1000),
                price = wholeDollars,
                conditionId = mapToMercariConditionId(CardCondition.fromLabel(card.condition)),
                categoryId = if (isSports) 1369 else 1370,
                sku = sanitizedSku(card),
                quantity = card.quantity.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt(),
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
            logError("Mercari cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.MERCARI,
                success = false,
                status = "ERROR",
                message = formatMarketplaceError("Mercari", e),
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
        val rawPriceCents = effectivePriceCents(card)
            ?: return missingPriceOutcome(MarketplacePlatform.FACEBOOK_MARKETPLACE)
        return try {
            val bearer = "Bearer ${credentials.facebookToken}"
            val priceCents = rawPriceCents.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            val sku = sanitizedSku(card)
            val fallbackUrl = if (credentials.isShopifyConfigured) {
                val domain = ApiCredentialsConfig.normalizedShopifyHost()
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
            logError("Facebook Marketplace cross-list failed", e)
            CrossListOutcome(
                platform = MarketplacePlatform.FACEBOOK_MARKETPLACE,
                success = false,
                status = "ERROR",
                message = formatMarketplaceError("Facebook Marketplace", e),
            )
        }
    }

    private fun effectivePriceCents(card: TradingCard): Long? =
        card.listedPriceCents.takeIf { it > 0L }
            ?: card.medianPriceCents.takeIf { it > 0L }

    private fun missingPriceOutcome(platform: MarketplacePlatform): CrossListOutcome =
        CrossListOutcome(
            platform = platform,
            success = false,
            status = "ERROR",
            message = "Set a valid asking or market price greater than $0.00 before publishing to ${platform.displayName}.",
        )

    private fun outOfStockOutcome(platform: MarketplacePlatform): CrossListOutcome =
        CrossListOutcome(
            platform = platform,
            success = false,
            status = "ERROR",
            message = "Card quantity is 0 (out of stock). Update quantity before publishing to ${platform.displayName}.",
        )

    private fun formatMarketplaceError(platformName: String, error: Throwable): String = when (error) {
        is JsonEncodingException ->
            "$platformName returned an invalid non-JSON response. Verify your API credentials and endpoint."
        is JsonDataException ->
            "$platformName returned an unexpected response format. Verify your API credentials and endpoint."
        is HttpException -> when (error.code()) {
            401, 403 -> "$platformName token expired or rejected (HTTP ${error.code()}). Reconnect or update credentials in AI Studio Secrets."
            404 -> "$platformName resource not found (HTTP 404). Verify store/catalog IDs and try again."
            429 -> "$platformName rate limit reached (HTTP 429). Wait a moment and retry."
            in 500..599 -> "$platformName service is temporarily unavailable (HTTP ${error.code()}). Retry shortly."
            else -> "$platformName API rejected the request (HTTP ${error.code()})."
        }
        else -> error.localizedMessage ?: "$platformName API listing failed."
    }

    private fun logError(message: String, error: Throwable) {
        try {
            Log.e(TAG, message, error)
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
