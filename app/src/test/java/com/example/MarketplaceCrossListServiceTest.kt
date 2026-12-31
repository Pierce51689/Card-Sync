package com.example

import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.MarketplacePlatform
import com.example.model.TradingCard
import com.example.network.ApiCredentialsConfig
import com.example.network.EbayApiService
import com.example.network.EbayCreateInventoryLocationRequest
import com.example.network.EbayCreateOfferRequest
import com.example.network.EbayCreateOfferResponse
import com.example.network.EbayFulfillmentPoliciesResponse
import com.example.network.EbayFulfillmentPolicyDto
import com.example.network.EbayInventoryItemRequest
import com.example.network.EbayInventoryLocationDto
import com.example.network.EbayInventoryLocationsResponse
import com.example.network.EbayLocationAddressDto
import com.example.network.EbayLocationDetailsDto
import com.example.network.EbayPaymentPoliciesResponse
import com.example.network.EbayPaymentPolicyDto
import com.example.network.EbayPolicyCategoryTypeDto
import com.example.network.EbayPublishOfferResponse
import com.example.network.EbayReturnPoliciesResponse
import com.example.network.EbayReturnPolicyDto
import com.example.network.EbaySalesSearchResponse
import com.example.network.EbaySearchResponse
import com.example.network.FacebookCatalogProductRequest
import com.example.network.FacebookCatalogProductResponse
import com.example.network.FacebookMarketplaceApiService
import com.example.network.MarketPriceService
import com.example.network.MarketplaceCrossListService
import com.example.network.MercariApiService
import com.example.network.MercariCreateListingRequest
import com.example.network.MercariCreateListingResponse
import com.example.network.TcgCatalogSearchResponse
import com.example.network.TcgPlayerApiService
import com.example.network.TcgPricingResponse
import com.example.network.TcgSkuDto
import com.example.network.TcgSkuInventoryResponse
import com.example.network.TcgSkuInventoryResultDto
import com.example.network.TcgSkuInventoryUpdateRequest
import com.example.network.TcgSkusResponse
import com.example.network.TcgStoreDto
import com.example.network.TcgStoreInfoResponse
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketplaceCrossListServiceTest {

    private class FakeCredentialsProvider(
        override val isShopifyConfigured: Boolean = false,
        override val isEbayConfigured: Boolean = true,
        override val isTcgPlayerConfigured: Boolean = true,
        override val isMercariConfigured: Boolean = true,
        override val isFacebookConfigured: Boolean = true,
        override val ebayToken: String = "ebay-token-123",
        override val ebayLocationKey: String = "loc-us-1",
        override val ebayFulfillmentPolicyId: String = "ful-1",
        override val ebayPaymentPolicyId: String = "pay-1",
        override val ebayReturnPolicyId: String = "ret-1",
        override val tcgPlayerToken: String = "tcg-token-123",
        override val tcgPlayerStoreKey: String = "store-abc",
        override val mercariToken: String = "mercari-token-123",
        override val facebookToken: String = "fb-token-123",
        override val facebookCatalogId: String = "cat-999",
    ) : MarketplaceCrossListService.CredentialsProvider

    private open class FakeEbayApi(
        private val locations: List<EbayInventoryLocationDto> = listOf(
            EbayInventoryLocationDto(
                merchantLocationKey = "loc-disabled-0",
                name = "Old Warehouse",
                merchantLocationStatus = "DISABLED",
                location = EbayLocationDetailsDto(
                    address = EbayLocationAddressDto(city = "Austin", stateOrProvince = "TX", country = "US")
                ),
            ),
            EbayInventoryLocationDto(
                merchantLocationKey = "loc-auto-enabled",
                name = "CardSync Store",
                merchantLocationStatus = "ENABLED",
                location = EbayLocationDetailsDto(
                    address = EbayLocationAddressDto(city = "San Jose", stateOrProvince = "CA", postalCode = "95125", country = "US")
                ),
            ),
        ),
    ) : EbayApiService {
        var lastPutSku: String? = null
        var lastInventoryReq: EbayInventoryItemRequest? = null
        var lastOfferReq: EbayCreateOfferRequest? = null
        var lastPublishedOfferId: String? = null
        var lastAuthHeader: String? = null
        var lastCreatedLocationKey: String? = null
        var lastCreatedLocationReq: EbayCreateInventoryLocationRequest? = null

        override suspend fun searchRecentListings(
            bearerAuth: String,
            query: String,
            limit: Int,
            sort: String,
            filter: String,
        ) = EbaySearchResponse()

        override suspend fun searchSoldListings(
            bearerAuth: String,
            query: String,
            limit: Int,
            sort: String,
        ) = EbaySalesSearchResponse()

        override suspend fun createOrReplaceInventoryItem(
            bearerAuth: String,
            contentLanguage: String,
            sku: String,
            body: EbayInventoryItemRequest,
        ): retrofit2.Response<Unit> {
            lastPutSku = sku
            lastInventoryReq = body
            return retrofit2.Response.success(Unit)
        }

        override suspend fun createOffer(
            bearerAuth: String,
            contentLanguage: String,
            body: EbayCreateOfferRequest,
        ): EbayCreateOfferResponse {
            lastOfferReq = body
            return EbayCreateOfferResponse(offerId = "offer-777")
        }

        override suspend fun publishOffer(
            bearerAuth: String,
            offerId: String,
        ): EbayPublishOfferResponse {
            lastPublishedOfferId = offerId
            return EbayPublishOfferResponse(listingId = "ebay-item-888")
        }

        override suspend fun getFulfillmentPolicies(
            bearerAuth: String,
            marketplaceId: String,
        ): EbayFulfillmentPoliciesResponse {
            lastAuthHeader = bearerAuth
            return EbayFulfillmentPoliciesResponse(
                fulfillmentPolicies = listOf(
                    EbayFulfillmentPolicyDto(
                        fulfillmentPolicyId = "ful-default-1",
                        name = "Standard Shipping",
                        categoryTypes = listOf(EbayPolicyCategoryTypeDto(name = "ALL_EXCLUDING_MOTORS_VEHICLES", default = true)),
                    )
                )
            )
        }

        override suspend fun getPaymentPolicies(
            bearerAuth: String,
            marketplaceId: String,
        ) = EbayPaymentPoliciesResponse(
            paymentPolicies = listOf(
                EbayPaymentPolicyDto(
                    paymentPolicyId = "pay-default-1",
                    name = "Managed Payments",
                    categoryTypes = listOf(EbayPolicyCategoryTypeDto(name = "ALL_EXCLUDING_MOTORS_VEHICLES", default = true)),
                )
            )
        )

        override suspend fun getReturnPolicies(
            bearerAuth: String,
            marketplaceId: String,
        ) = EbayReturnPoliciesResponse(
            returnPolicies = listOf(
                EbayReturnPolicyDto(
                    returnPolicyId = "ret-default-1",
                    name = "30-Day Returns",
                    categoryTypes = listOf(EbayPolicyCategoryTypeDto(name = "ALL_EXCLUDING_MOTORS_VEHICLES", default = true)),
                )
            )
        )

        override suspend fun getInventoryLocations(
            bearerAuth: String,
            limit: Int,
        ): EbayInventoryLocationsResponse {
            lastAuthHeader = bearerAuth
            return EbayInventoryLocationsResponse(
                locations = locations,
                total = locations.size,
            )
        }

        override suspend fun createInventoryLocation(
            bearerAuth: String,
            merchantLocationKey: String,
            body: EbayCreateInventoryLocationRequest,
        ): retrofit2.Response<Unit> {
            lastAuthHeader = bearerAuth
            lastCreatedLocationKey = merchantLocationKey
            lastCreatedLocationReq = body
            return retrofit2.Response.success(Unit)
        }
    }

    private class FakeTcgPlayerApi(
        private val resolvedStoreKey: String = "store-from-self",
    ) : TcgPlayerApiService {
        var lastUpdatedStoreKey: String? = null
        var lastUpdatedSkuId: Long? = null
        var lastInventoryBody: TcgSkuInventoryUpdateRequest? = null

        override suspend fun searchProducts(
            bearerAuth: String,
            categoryId: Int,
            queryBody: Map<String, Any>,
        ) = TcgCatalogSearchResponse(results = listOf(4242L))

        override suspend fun getProductPricing(
            bearerAuth: String,
            productIds: String,
        ) = TcgPricingResponse()

        override suspend fun getProductSkus(
            bearerAuth: String,
            productId: Long,
        ) = TcgSkusResponse(
            results = listOf(
                TcgSkuDto(skuId = 1001L, productId = 4242L, conditionId = 2),
                TcgSkuDto(skuId = 1002L, productId = 4242L, conditionId = 1),
            )
        )

        override suspend fun getOwnStore(bearerAuth: String) =
            TcgStoreInfoResponse(results = listOf(TcgStoreDto(storeKey = resolvedStoreKey, name = "Demo Store")))

        override suspend fun updateStoreSkuInventory(
            bearerAuth: String,
            storeKey: String,
            skuId: Long,
            body: TcgSkuInventoryUpdateRequest,
        ): TcgSkuInventoryResponse {
            lastUpdatedStoreKey = storeKey
            lastUpdatedSkuId = skuId
            lastInventoryBody = body
            return TcgSkuInventoryResponse(
                success = true,
                results = listOf(TcgSkuInventoryResultDto(skuId = skuId, quantity = body.quantity, price = body.price)),
            )
        }
    }

    private class FakeMercariApi : MercariApiService {
        var lastRequest: MercariCreateListingRequest? = null

        override suspend fun createListing(
            bearerAuth: String,
            body: MercariCreateListingRequest,
        ): MercariCreateListingResponse {
            lastRequest = body
            return MercariCreateListingResponse(
                id = "m-555",
                url = "https://www.mercari.com/us/item/m-555/",
                status = "on_sale",
            )
        }
    }

    private class FakeFacebookApi : FacebookMarketplaceApiService {
        var lastCatalogId: String? = null
        var lastRequest: FacebookCatalogProductRequest? = null

        override suspend fun createCatalogProduct(
            catalogId: String,
            bearerAuth: String,
            body: FacebookCatalogProductRequest,
        ): FacebookCatalogProductResponse {
            lastCatalogId = catalogId
            lastRequest = body
            return FacebookCatalogProductResponse(id = "fb-prod-321")
        }
    }

    private fun sampleTcgCard() = TradingCard(
        id = "card-pikachu-1999",
        title = "Pikachu 1999 Jungle Mint",
        characterOrPlayer = "Pikachu",
        cardSet = "Jungle",
        releaseYear = 1999,
        cardNumber = "60/64",
        category = CardCategory.TCG.label,
        sportOrGame = "Pokemon",
        condition = CardCondition.MINT.label,
        formattedDescription = "Pikachu 1999 Jungle edition in Mint condition",
        sku = "PKM-JNG-60",
        quantity = 2L,
        listedPriceCents = 4950L,
        medianPriceCents = 4950L,
        tags = listOf("pokemon", "jungle", "vintage"),
    )

    private fun sampleSportsCard() = TradingCard(
        id = "card-jordan-1986",
        title = "Michael Jordan 1986 Fleer",
        characterOrPlayer = "Michael Jordan",
        cardSet = "Fleer",
        releaseYear = 1986,
        cardNumber = "57",
        category = CardCategory.SPORTS.label,
        sportOrGame = "Basketball",
        condition = CardCondition.NEAR_MINT.label,
        formattedDescription = "Michael Jordan 1986 Fleer edition in Near Mint condition",
        sku = "NBA-FLR-57",
        quantity = 1L,
        listedPriceCents = 250000L,
        medianPriceCents = 250000L,
        tags = listOf("nba", "rookie"),
    )

    @Test
    fun `one click cross list publishes TCG card across eBay TCGPlayer Mercari and Facebook`() = runTest {
        val ebayApi = FakeEbayApi()
        val tcgApi = FakeTcgPlayerApi()
        val mercariApi = FakeMercariApi()
        val facebookApi = FakeFacebookApi()

        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, tcgApi),
            ebayApi = ebayApi,
            tcgPlayerApi = tcgApi,
            mercariApi = mercariApi,
            facebookApi = facebookApi,
            credentials = FakeCredentialsProvider(),
        )

        val card = sampleTcgCard()
        val targets = listOf(
            MarketplacePlatform.EBAY,
            MarketplacePlatform.TCGPLAYER,
            MarketplacePlatform.MERCARI,
            MarketplacePlatform.FACEBOOK_MARKETPLACE,
        )

        val outcomes = service.crossListToAllDirectPlatforms(card, targets)
        assertEquals(4, outcomes.size)
        assertTrue(outcomes.all { it.success && it.status == "SYNCED" })

        val byPlatform = outcomes.associateBy { it.platform }

        // eBay assertions
        assertEquals("PKM-JNG-60", ebayApi.lastPutSku)
        assertEquals("LIKE_NEW", ebayApi.lastInventoryReq?.condition)
        assertEquals("49.50", ebayApi.lastOfferReq?.pricingSummary?.price?.value)
        assertEquals("offer-777", ebayApi.lastPublishedOfferId)
        assertEquals("ebay-item-888", byPlatform[MarketplacePlatform.EBAY]?.externalListingId)

        // TCGPlayer assertions (conditionId=1 matched for Mint -> skuId 1002)
        assertEquals("store-abc", tcgApi.lastUpdatedStoreKey)
        assertEquals(1002L, tcgApi.lastUpdatedSkuId)
        assertEquals(49.50, tcgApi.lastInventoryBody?.price ?: 0.0, 0.001)
        assertEquals("1002", byPlatform[MarketplacePlatform.TCGPLAYER]?.externalListingId)

        // Mercari assertions ($49.50 rounds to $50 whole dollars, condition_id=1 for Mint)
        assertEquals(50, mercariApi.lastRequest?.price)
        assertEquals(1, mercariApi.lastRequest?.conditionId)
        assertEquals("m-555", byPlatform[MarketplacePlatform.MERCARI]?.externalListingId)

        // Facebook Marketplace assertions
        assertEquals("cat-999", facebookApi.lastCatalogId)
        assertEquals(4950, facebookApi.lastRequest?.price)
        assertEquals("new", facebookApi.lastRequest?.condition)
        assertEquals("fb-prod-321", byPlatform[MarketplacePlatform.FACEBOOK_MARKETPLACE]?.externalListingId)
    }

    @Test
    fun `tcgplayer resolves store key from self endpoint when secret omitted`() = runTest {
        val tcgApi = FakeTcgPlayerApi(resolvedStoreKey = "auto-store-key")
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(),
            ebayApi = FakeEbayApi(),
            tcgPlayerApi = tcgApi,
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(tcgPlayerStoreKey = ""),
        )

        val outcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.TCGPLAYER)
        assertTrue(outcome.success)
        assertEquals("SYNCED", outcome.status)
        assertEquals("auto-store-key", tcgApi.lastUpdatedStoreKey)
    }

    @Test
    fun `sports card excludes tcgplayer from eligible direct APIs and rejects direct tcgplayer push`() = runTest {
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(),
            ebayApi = FakeEbayApi(),
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(),
        )

        val sportsCard = sampleSportsCard()
        val eligible = service.eligibleDirectApiPlatforms(sportsCard)
        assertFalse(eligible.contains(MarketplacePlatform.TCGPLAYER))
        assertTrue(eligible.contains(MarketplacePlatform.EBAY))
        assertTrue(eligible.contains(MarketplacePlatform.MERCARI))
        assertTrue(eligible.contains(MarketplacePlatform.FACEBOOK_MARKETPLACE))

        val tcgAttempt = service.crossListSingle(sportsCard, MarketplacePlatform.TCGPLAYER)
        assertFalse(tcgAttempt.success)
        assertEquals("ERROR", tcgAttempt.status)
    }

    @Test
    fun `missing API credentials return ERROR status without invoking network`() = runTest {
        val ebayApi = FakeEbayApi()
        val tcgApi = FakeTcgPlayerApi()
        val mercariApi = FakeMercariApi()
        val facebookApi = FakeFacebookApi()

        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, tcgApi),
            ebayApi = ebayApi,
            tcgPlayerApi = tcgApi,
            mercariApi = mercariApi,
            facebookApi = facebookApi,
            credentials = FakeCredentialsProvider(
                isShopifyConfigured = false,
                isEbayConfigured = false,
                isTcgPlayerConfigured = false,
                isMercariConfigured = false,
                isFacebookConfigured = false,
            ),
        )

        val outcomes = service.crossListToAllDirectPlatforms(
            sampleTcgCard(),
            listOf(
                MarketplacePlatform.EBAY,
                MarketplacePlatform.TCGPLAYER,
                MarketplacePlatform.MERCARI,
                MarketplacePlatform.FACEBOOK_MARKETPLACE,
            ),
        )

        assertEquals(4, outcomes.size)
        assertTrue(outcomes.all { !it.success && it.status == "ERROR" && it.message.contains("Secrets") })
        assertEquals(null, ebayApi.lastPutSku)
        assertEquals(null, tcgApi.lastUpdatedSkuId)
        assertEquals(null, mercariApi.lastRequest)
        assertEquals(null, facebookApi.lastRequest)
    }

    @Test
    fun `ebay auto-resolves default fulfillment payment and return policies when secret placeholders are used`() = runTest {
        val ebayApi = FakeEbayApi()
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, FakeTcgPlayerApi()),
            ebayApi = ebayApi,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(
                ebayLocationKey = "loc-us-1",
                ebayFulfillmentPolicyId = "YOUR_EBAY_FULFILLMENT_POLICY_ID",
                ebayPaymentPolicyId = "",
                ebayReturnPolicyId = "YOUR_EBAY_RETURN_POLICY_ID",
            ),
        )

        val outcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.EBAY)
        assertTrue(outcome.success)
        assertEquals("SYNCED", outcome.status)
        assertEquals("ful-default-1", ebayApi.lastOfferReq?.listingPolicies?.fulfillmentPolicyId)
        assertEquals("pay-default-1", ebayApi.lastOfferReq?.listingPolicies?.paymentPolicyId)
        assertEquals("ret-default-1", ebayApi.lastOfferReq?.listingPolicies?.returnPolicyId)
    }

    @Test
    fun `api credentials config rejects template and ellipsis placeholders`() {
        val placeholders = listOf(
            "",
            "   ",
            "YOUR_EBAY_OAUTH_TOKEN",
            "your-custom-location-key",
            "your-fulfillment-policy-id",
            "your-payment-policy-id",
            "your-return-policy-id",
            "your-existing-tcgplayer-seller-or-store-key",
            "sk-...",
            "sk-ant-...",
            "xai-...",
            "<paste-key-here>",
        )
        placeholders.forEach { raw ->
            assertFalse("Expected placeholder '$raw' to be rejected", ApiCredentialsConfig.isConfiguredValue(raw))
        }

        assertTrue(ApiCredentialsConfig.isConfiguredValue("v^1.1#i^1#r^1#I^3#p^3#f^0#t^H4sI"))
        assertTrue(ApiCredentialsConfig.isConfiguredValue("sk-proj-abc123xyz"))
        assertTrue(ApiCredentialsConfig.isConfiguredValue("warehouse-us-east-1"))
    }

    @Test
    fun `normalizedShopifyHost strips case-insensitive scheme and paths`() {
        assertEquals("my-store.myshopify.com", ApiCredentialsConfig.normalizedShopifyHost("HTTPS://my-store.myshopify.com/admin/products"))
        assertEquals("my-store.myshopify.com", ApiCredentialsConfig.normalizedShopifyHost("http://my-store.myshopify.com/"))
        assertEquals("my-store.myshopify.com", ApiCredentialsConfig.normalizedShopifyHost("  my-store.myshopify.com?foo=1#bar  "))
    }

    @Test
    fun `missing price or zero quantity blocks direct publishing instead of substituting placeholders`() = runTest {
        val ebayApi = FakeEbayApi()
        val tcgApi = FakeTcgPlayerApi()
        val mercariApi = FakeMercariApi()
        val facebookApi = FakeFacebookApi()
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, tcgApi),
            ebayApi = ebayApi,
            tcgPlayerApi = tcgApi,
            mercariApi = mercariApi,
            facebookApi = facebookApi,
            credentials = FakeCredentialsProvider(),
        )

        val unpricedCard = sampleTcgCard().copy(listedPriceCents = 0L, medianPriceCents = 0L)
        val unpricedOutcomes = service.crossListToAllDirectPlatforms(
            unpricedCard,
            listOf(
                MarketplacePlatform.EBAY,
                MarketplacePlatform.TCGPLAYER,
                MarketplacePlatform.MERCARI,
                MarketplacePlatform.FACEBOOK_MARKETPLACE,
            ),
        )
        assertTrue(unpricedOutcomes.all { !it.success && it.status == "ERROR" && it.message.contains("price") })
        assertEquals(null, ebayApi.lastPutSku)
        assertEquals(null, tcgApi.lastUpdatedSkuId)
        assertEquals(null, mercariApi.lastRequest)
        assertEquals(null, facebookApi.lastRequest)

        val soldOutCard = sampleTcgCard().copy(quantity = 0L)
        val ebaySoldOut = service.crossListSingle(soldOutCard, MarketplacePlatform.EBAY)
        val tcgSoldOut = service.crossListSingle(soldOutCard, MarketplacePlatform.TCGPLAYER)
        val mercariSoldOut = service.crossListSingle(soldOutCard, MarketplacePlatform.MERCARI)
        assertFalse(ebaySoldOut.success)
        assertTrue(ebaySoldOut.message.contains("quantity is 0"))
        assertFalse(tcgSoldOut.success)
        assertFalse(mercariSoldOut.success)
    }

    @Test
    fun `http 401 surfaces token expired message and blank ebay listing id fails cleanly`() = runTest {
        val unauthorizedMercari = object : MercariApiService {
            override suspend fun createListing(
                bearerAuth: String,
                body: MercariCreateListingRequest,
            ): MercariCreateListingResponse {
                throw retrofit2.HttpException(
                    retrofit2.Response.error<MercariCreateListingResponse>(
                        401,
                        "{}".toResponseBody(null),
                    )
                )
            }
        }
        val blankIdEbay = object : EbayApiService by FakeEbayApi() {
            override suspend fun createOffer(
                bearerAuth: String,
                contentLanguage: String,
                body: EbayCreateOfferRequest,
            ) = EbayCreateOfferResponse(offerId = "")

            override suspend fun publishOffer(
                bearerAuth: String,
                offerId: String,
            ) = EbayPublishOfferResponse(listingId = "")
        }

        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(blankIdEbay, FakeTcgPlayerApi()),
            ebayApi = blankIdEbay,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = unauthorizedMercari,
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(),
        )

        val mercariOutcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.MERCARI)
        assertFalse(mercariOutcome.success)
        assertTrue("Expected token expired guidance, got: ${mercariOutcome.message}", mercariOutcome.message.contains("token expired"))

        val ebayOutcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.EBAY)
        assertFalse(ebayOutcome.success)
        assertTrue("Expected missing ID error, got: ${ebayOutcome.message}", ebayOutcome.message.contains("listing or offer ID"))
    }

    @Test
    fun `ebay auto-resolves enabled merchant location key when secret placeholder is used`() = runTest {
        val ebayApi = FakeEbayApi()
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, FakeTcgPlayerApi()),
            ebayApi = ebayApi,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(ebayLocationKey = "YOUR_EBAY_LOCATION_KEY"),
        )

        val outcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.EBAY)
        assertTrue("Expected eBay auto-location publish success, got: ${outcome.message}", outcome.success)
        assertEquals("loc-auto-enabled", ebayApi.lastOfferReq?.merchantLocationKey)
    }

    @Test
    fun `ebay fails cleanly when no merchant location key in secrets and account has no locations`() = runTest {
        val emptyLocationEbay = FakeEbayApi(locations = emptyList())
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(emptyLocationEbay, FakeTcgPlayerApi()),
            ebayApi = emptyLocationEbay,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(ebayLocationKey = ""),
        )

        val outcome = service.crossListSingle(sampleTcgCard(), MarketplacePlatform.EBAY)
        assertFalse(outcome.success)
        assertEquals("ERROR", outcome.status)
        assertTrue(outcome.message.contains("EBAY_MERCHANT_LOCATION_KEY"))
        assertEquals(null, emptyLocationEbay.lastPutSku)
    }

    @Test
    fun `fetchEbayBusinessPolicies retrieves policies and inventory locations with session token override`() = runTest {
        val ebayApi = FakeEbayApi()
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, FakeTcgPlayerApi()),
            ebayApi = ebayApi,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(isEbayConfigured = false, ebayToken = ""),
        )

        val result = service.fetchEbayBusinessPolicies(
            marketplaceId = "EBAY_GB",
            overrideOAuthToken = "Bearer session-token-999",
        )
        assertTrue(result.isSuccess)
        val lookup = result.getOrThrow()
        assertEquals("EBAY_GB", lookup.marketplaceId)
        assertEquals(1, lookup.fulfillmentPolicies.size)
        assertEquals(1, lookup.paymentPolicies.size)
        assertEquals(1, lookup.returnPolicies.size)
        assertEquals(2, lookup.inventoryLocations.size)
        assertEquals("loc-auto-enabled", lookup.inventoryLocations[1].merchantLocationKey)
        assertEquals("San Jose, CA, 95125, US", lookup.inventoryLocations[1].addressSummary)
        assertEquals("Bearer session-token-999", ebayApi.lastAuthHeader)
    }

    @Test
    fun `createEbayInventoryLocation validates key and creates location cleanly`() = runTest {
        val ebayApi = FakeEbayApi()
        val service = MarketplaceCrossListService(
            marketPriceService = MarketPriceService(ebayApi, FakeTcgPlayerApi()),
            ebayApi = ebayApi,
            tcgPlayerApi = FakeTcgPlayerApi(),
            mercariApi = FakeMercariApi(),
            facebookApi = FakeFacebookApi(),
            credentials = FakeCredentialsProvider(),
        )

        val invalid = service.createEbayInventoryLocation(
            merchantLocationKey = "invalid key!",
            locationName = "Main Store",
            city = "Austin",
            stateOrProvince = "TX",
            postalCode = "78701",
            country = "US",
        )
        assertTrue(invalid.isFailure)
        assertEquals(null, ebayApi.lastCreatedLocationKey)

        val created = service.createEbayInventoryLocation(
            merchantLocationKey = "cardsync-tx-1",
            locationName = "Austin Vault",
            city = "Austin",
            stateOrProvince = "TX",
            postalCode = "78701",
            country = "us",
        )
        assertTrue(created.isSuccess)
        assertEquals("cardsync-tx-1", ebayApi.lastCreatedLocationKey)
        assertEquals("US", ebayApi.lastCreatedLocationReq?.location?.address?.country)
        assertEquals("Austin, TX, 78701, US", created.getOrThrow().addressSummary)
    }
}
