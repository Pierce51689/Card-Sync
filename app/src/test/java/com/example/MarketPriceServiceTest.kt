package com.example

import com.example.data.CardRepository
import com.example.model.CardCategory
import com.example.model.buildStandardDescription
import com.example.network.EbayApiService
import com.example.network.EbayCreateInventoryLocationRequest
import com.example.network.EbayCreateOfferRequest
import com.example.network.EbayCreateOfferResponse
import com.example.network.EbayFulfillmentPoliciesResponse
import com.example.network.EbayInventoryItemRequest
import com.example.network.EbayInventoryLocationsResponse
import com.example.network.EbayPaymentPoliciesResponse
import com.example.network.EbayPublishOfferResponse
import com.example.network.EbayReturnPoliciesResponse
import com.example.network.EbaySalesSearchResponse
import com.example.network.EbaySearchResponse
import com.example.network.MarketPriceService
import com.example.network.TcgCatalogSearchResponse
import com.example.network.TcgPlayerApiService
import com.example.network.TcgPricingResponse
import com.example.network.TcgProductPriceDto
import com.example.network.TcgSkuInventoryResponse
import com.example.network.TcgSkuInventoryUpdateRequest
import com.example.network.TcgSkusResponse
import com.example.network.TcgStoreInfoResponse
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class MarketPriceServiceTest {

    @Test
    fun `tcg median averages middle two of 5 ebay and 5 tcgplayer sales`() {
        val service = MarketPriceService()
        val ebay = listOf(5000L, 5200L, 4800L, 5500L, 5100L)
        val tcg = listOf(4500L, 4700L, 4900L, 4600L, 5300L)
        // Sorted combined 10: 4500, 4600, 4700, 4800, 4900, 5000, 5100, 5200, 5300, 5500 -> median = (4900+5000)/2 = 4950
        val result = service.computeMedianValuation(ebay, tcg, CardCategory.TCG)
        assertEquals(4950L, result.medianPriceCents)
        assertEquals(5100L, result.ebayMedianCents)
        assertEquals(4700L, result.tcgPlayerMedianCents)
    }

    @Test
    fun `sports median ignores tcgplayer and uses up to 10 ebay sales`() {
        val service = MarketPriceService()
        val ebay = listOf(10000L, 12000L, 11000L, 13000L, 14000L, 15000L, 9000L, 16000L, 17000L, 18000L)
        val tcg = listOf(1000L, 2000L)
        // Sorted 10 ebay: 9000,10000,11000,12000,13000,14000,15000,16000,17000,18000 -> median = 13500
        val result = service.computeMedianValuation(ebay, tcg, CardCategory.SPORTS)
        assertEquals(13500L, result.medianPriceCents)
        assertEquals(0L, result.tcgPlayerMedianCents)
        assertEquals(10, result.ebaySalesCents.size)
    }

    @Test
    fun `standard description matches requested format`() {
        val desc = buildStandardDescription("Pikachu", "Jungle", 1999, "Mint")
        assertEquals("Pikachu 1999 Jungle edition in Mint condition", desc)
    }

    private fun failingEbayApi(
        error: HttpException,
        onBrowse: () -> Unit = {},
    ) = object : EbayApiService {
        override suspend fun searchSoldListings(
            bearerAuth: String,
            query: String,
            limit: Int,
            sort: String,
        ): EbaySalesSearchResponse = throw error

        override suspend fun searchRecentListings(
            bearerAuth: String,
            query: String,
            limit: Int,
            sort: String,
            filter: String,
        ): EbaySearchResponse {
            onBrowse()
            throw error
        }

        override suspend fun createOrReplaceInventoryItem(
            bearerAuth: String,
            contentLanguage: String,
            sku: String,
            body: EbayInventoryItemRequest,
        ): Response<Unit> = error("unused")

        override suspend fun createOffer(
            bearerAuth: String,
            contentLanguage: String,
            body: EbayCreateOfferRequest,
        ): EbayCreateOfferResponse = error("unused")

        override suspend fun publishOffer(bearerAuth: String, offerId: String): EbayPublishOfferResponse = error("unused")
        override suspend fun getFulfillmentPolicies(bearerAuth: String, marketplaceId: String): EbayFulfillmentPoliciesResponse = error("unused")
        override suspend fun getPaymentPolicies(bearerAuth: String, marketplaceId: String): EbayPaymentPoliciesResponse = error("unused")
        override suspend fun getReturnPolicies(bearerAuth: String, marketplaceId: String): EbayReturnPoliciesResponse = error("unused")
        override suspend fun getInventoryLocations(bearerAuth: String, limit: Int): EbayInventoryLocationsResponse = error("unused")
        override suspend fun createInventoryLocation(
            bearerAuth: String,
            merchantLocationKey: String,
            body: EbayCreateInventoryLocationRequest,
        ): Response<Unit> = error("unused")
    }

    @Test
    fun `ebay 401 short-circuits fallback browse call and returns friendly reconnect message`() = runTest {
        var browseCalls = 0
        val unauthorized = HttpException(Response.error<Any>(401, "{}".toResponseBody(null)))
        val service = MarketPriceService(
            ebayApi = failingEbayApi(unauthorized) { browseCalls += 1 },
            isEbayConfigured = { true },
            ebayToken = { "expired-token" },
            isTcgPlayerConfigured = { false },
        )

        val result = service.fetchLiveValuation("Charizard", CardCategory.SPORTS, "Sports")
        assertTrue(result.isFailure)
        assertEquals(0, browseCalls)
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected token expired message, got: $msg", msg.contains("EBAY_OAUTH_TOKEN"))
        assertTrue("Expected HTTP 401 mention, got: $msg", msg.contains("401"))
    }

    @Test
    fun `tcg valuation still succeeds with tcgplayer prices when ebay returns 401`() = runTest {
        val unauthorized = HttpException(Response.error<Any>(401, "{}".toResponseBody(null)))
        val fakeTcg = object : TcgPlayerApiService {
            override suspend fun searchProducts(
                bearerAuth: String,
                categoryId: Int,
                queryBody: Map<String, Any>,
            ): TcgCatalogSearchResponse = TcgCatalogSearchResponse(results = listOf(101L))

            override suspend fun getProductPricing(
                bearerAuth: String,
                productIds: String,
            ): TcgPricingResponse = TcgPricingResponse(
                results = listOf(TcgProductPriceDto(productId = 101L, marketPrice = 24.50))
            )

            override suspend fun getProductSkus(bearerAuth: String, productId: Long): TcgSkusResponse = error("unused")
            override suspend fun getOwnStore(bearerAuth: String): TcgStoreInfoResponse = error("unused")
            override suspend fun updateStoreSkuInventory(
                bearerAuth: String,
                storeKey: String,
                skuId: Long,
                body: TcgSkuInventoryUpdateRequest,
            ): TcgSkuInventoryResponse = error("unused")
        }
        val service = MarketPriceService(
            ebayApi = failingEbayApi(unauthorized),
            tcgPlayerApi = fakeTcg,
            isEbayConfigured = { true },
            ebayToken = { "expired-token" },
            isTcgPlayerConfigured = { true },
            tcgPlayerToken = { "valid-token" },
        )

        val result = service.fetchLiveValuation("Pikachu", CardCategory.TCG, "Pokemon")
        assertTrue(result.isSuccess)
        val valuation = result.getOrThrow()
        assertEquals(2450L, valuation.medianPriceCents)
        assertTrue(valuation.statusMessage.contains("EBAY_OAUTH_TOKEN"))
    }

    @Test
    fun `legacy user profile coerces string dailySyncEnabled cleanly`() {
        val falseProfile = CardRepository.mapUserProfileFromData(
            id = "u1",
            data = mapOf(
                "userId" to "u1",
                "displayName" to "Alex",
                "dailySyncEnabled" to "false",
                "defaultMarginPercent" to "15",
            ),
        )
        assertFalse(falseProfile.dailySyncEnabled)
        assertEquals(15L, falseProfile.defaultMarginPercent)

        val trueProfile = CardRepository.mapUserProfileFromData(
            id = "u2",
            data = mapOf(
                "userId" to "u2",
                "dailySyncEnabled" to "TRUE",
            ),
        )
        assertTrue(trueProfile.dailySyncEnabled)
        assertEquals(10L, trueProfile.defaultMarginPercent)
    }
}
