package com.example.network

import com.example.BuildConfig
import com.example.model.MarketplacePlatform
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url
import java.util.concurrent.TimeUnit

object ApiCredentialsConfig {
    val shopifyDomain: String get() = BuildConfig.SHOPIFY_STORE_DOMAIN.trim()
    val shopifyAccessToken: String get() = BuildConfig.SHOPIFY_ACCESS_TOKEN.trim()

    val ebayOAuthToken: String get() = BuildConfig.EBAY_OAUTH_TOKEN.trim()
    val ebayMerchantLocationKey: String get() = BuildConfig.EBAY_MERCHANT_LOCATION_KEY.trim()
    val ebayFulfillmentPolicyId: String get() = BuildConfig.EBAY_FULFILLMENT_POLICY_ID.trim()
    val ebayPaymentPolicyId: String get() = BuildConfig.EBAY_PAYMENT_POLICY_ID.trim()
    val ebayReturnPolicyId: String get() = BuildConfig.EBAY_RETURN_POLICY_ID.trim()

    val tcgPlayerBearerToken: String get() = BuildConfig.TCGPLAYER_BEARER_TOKEN.trim()
    val tcgPlayerStoreKey: String get() = BuildConfig.TCGPLAYER_STORE_KEY.trim()

    val mercariAccessToken: String get() = BuildConfig.MERCARI_ACCESS_TOKEN.trim()

    val facebookAccessToken: String get() = BuildConfig.FACEBOOK_ACCESS_TOKEN.trim()
    val facebookCatalogId: String get() = BuildConfig.FACEBOOK_CATALOG_ID.trim()

    val openAiApiKey: String get() = BuildConfig.OPENAI_API_KEY.trim()
    val anthropicApiKey: String get() = BuildConfig.ANTHROPIC_API_KEY.trim()
    val xAiApiKey: String get() = BuildConfig.XAI_API_KEY.trim()

    val googlePhotosAccessToken: String get() = BuildConfig.GOOGLE_PHOTOS_ACCESS_TOKEN.trim()
    val onedriveAccessToken: String get() = BuildConfig.ONEDRIVE_ACCESS_TOKEN.trim()

    fun isConfiguredValue(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.isNotBlank() &&
            !trimmed.startsWith("YOUR_", ignoreCase = true) &&
            !trimmed.startsWith("your-", ignoreCase = true) &&
            !trimmed.endsWith("...") &&
            trimmed != "<" &&
            !trimmed.startsWith("<")
    }

    fun isConfiguredPolicyId(value: String): Boolean {
        val trimmed = value.trim()
        return isConfiguredValue(trimmed) && trimmed.none(Char::isWhitespace)
    }

    fun normalizedShopifyHost(raw: String = shopifyDomain): String {
        val trimmed = raw.trim()
        val withoutScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            else -> trimmed
        }
        return withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#').trimEnd('/')
    }

    fun isShopifyConfigured(): Boolean =
        isConfiguredValue(normalizedShopifyHost(shopifyDomain)) && isConfiguredValue(shopifyAccessToken)

    fun isEbayConfigured(): Boolean =
        isConfiguredValue(ebayOAuthToken)

    fun isTcgPlayerConfigured(): Boolean =
        isConfiguredValue(tcgPlayerBearerToken)

    fun isMercariConfigured(): Boolean =
        isConfiguredValue(mercariAccessToken)

    fun isFacebookMarketplaceConfigured(): Boolean =
        isConfiguredValue(facebookAccessToken) && isConfiguredValue(facebookCatalogId)

    fun isOpenAiConfigured(): Boolean = isConfiguredValue(openAiApiKey)

    fun isAnthropicConfigured(): Boolean = isConfiguredValue(anthropicApiKey)

    fun isXAiConfigured(): Boolean = isConfiguredValue(xAiApiKey)

    fun isGooglePhotosConfigured(): Boolean = isConfiguredValue(googlePhotosAccessToken)

    fun isOnedriveConfigured(): Boolean = isConfiguredValue(onedriveAccessToken)

    fun isPlatformApiConfigured(platform: MarketplacePlatform): Boolean = when (platform) {
        MarketplacePlatform.SHOPIFY -> isShopifyConfigured()
        MarketplacePlatform.EBAY -> isEbayConfigured()
        MarketplacePlatform.TCGPLAYER -> isTcgPlayerConfigured()
        MarketplacePlatform.MERCARI -> isMercariConfigured()
        MarketplacePlatform.FACEBOOK_MARKETPLACE -> isFacebookMarketplaceConfigured()
        else -> false
    }
}

// --- Shopify Admin REST API DTOs & Service ---
@JsonClass(generateAdapter = true)
data class ShopifyProductsResponse(
    val products: List<ShopifyProductDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ShopifyProductRequest(
    val product: ShopifyCreateProductDto,
)

@JsonClass(generateAdapter = true)
data class ShopifyCreateProductDto(
    val title: String,
    val handle: String? = null,
    @Json(name = "body_html") val bodyHtml: String,
    val vendor: String = "CardSync",
    @Json(name = "product_type") val productType: String,
    val tags: String,
    val variants: List<ShopifyVariantInputDto>,
)

@JsonClass(generateAdapter = true)
data class ShopifyVariantInputDto(
    val price: String,
    val sku: String,
    @Json(name = "inventory_quantity") val inventoryQuantity: Int = 1,
)

@JsonClass(generateAdapter = true)
data class ShopifyProductResponse(
    val product: ShopifyProductDto? = null,
)

@JsonClass(generateAdapter = true)
data class ShopifyProductDto(
    val id: Long = 0L,
    val title: String = "",
    @Json(name = "body_html") val bodyHtml: String? = null,
    @Json(name = "product_type") val productType: String? = null,
    val tags: String? = null,
    val variants: List<ShopifyVariantDto> = emptyList(),
    val image: ShopifyImageDto? = null,
)

@JsonClass(generateAdapter = true)
data class ShopifyVariantDto(
    val id: Long = 0L,
    val price: String = "0.00",
    val sku: String? = null,
    @Json(name = "inventory_quantity") val inventoryQuantity: Int? = 1,
)

@JsonClass(generateAdapter = true)
data class ShopifyImageDto(
    val src: String? = null,
)

interface ShopifyApiService {
    @GET
    suspend fun fetchProducts(
        @Url url: String,
        @Header("X-Shopify-Access-Token") accessToken: String,
        @Query("limit") limit: Int = 50,
    ): ShopifyProductsResponse

    @POST
    suspend fun createProduct(
        @Url url: String,
        @Header("X-Shopify-Access-Token") accessToken: String,
        @Body body: ShopifyProductRequest,
    ): ShopifyProductResponse
}

// --- eBay Browse & Sell Inventory API DTOs & Service ---
@JsonClass(generateAdapter = true)
data class EbaySearchResponse(
    val itemSummaries: List<EbayItemSummaryDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class EbayItemSummaryDto(
    val itemId: String = "",
    val title: String = "",
    val price: EbayPriceDto? = null,
)

@JsonClass(generateAdapter = true)
data class EbayPriceDto(
    val value: String? = null,
    val currency: String? = null,
)

@JsonClass(generateAdapter = true)
data class EbayInventoryItemRequest(
    val availability: EbayAvailabilityDto,
    val condition: String,
    val conditionDescription: String? = null,
    val product: EbayInventoryProductDto,
)

@JsonClass(generateAdapter = true)
data class EbayAvailabilityDto(
    val shipToLocationAvailability: EbayShipToLocationAvailabilityDto,
)

@JsonClass(generateAdapter = true)
data class EbayShipToLocationAvailabilityDto(
    val quantity: Int,
)

@JsonClass(generateAdapter = true)
data class EbayInventoryProductDto(
    val title: String,
    val description: String,
    val aspects: Map<String, List<String>> = emptyMap(),
)

@JsonClass(generateAdapter = true)
data class EbayCreateOfferRequest(
    val sku: String,
    val marketplaceId: String = "EBAY_US",
    val format: String = "FIXED_PRICE",
    val availableQuantity: Int,
    val categoryId: String,
    val listingDescription: String,
    val pricingSummary: EbayPricingSummaryDto,
    val merchantLocationKey: String? = null,
    val listingPolicies: EbayListingPoliciesDto? = null,
)

@JsonClass(generateAdapter = true)
data class EbayPricingSummaryDto(
    val price: EbayOfferAmountDto,
)

@JsonClass(generateAdapter = true)
data class EbayOfferAmountDto(
    val value: String,
    val currency: String = "USD",
)

@JsonClass(generateAdapter = true)
data class EbayListingPoliciesDto(
    val fulfillmentPolicyId: String? = null,
    val paymentPolicyId: String? = null,
    val returnPolicyId: String? = null,
)

@JsonClass(generateAdapter = true)
data class EbayCreateOfferResponse(
    val offerId: String = "",
)

@JsonClass(generateAdapter = true)
data class EbayPublishOfferResponse(
    val listingId: String = "",
)

@JsonClass(generateAdapter = true)
data class EbaySalesSearchResponse(
    val itemSales: List<EbayItemSaleDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class EbayItemSaleDto(
    val itemId: String = "",
    val title: String = "",
    val lastSoldPrice: EbayPriceDto? = null,
    val lastSoldDate: String? = null,
)

@JsonClass(generateAdapter = true)
data class EbayPolicyCategoryTypeDto(
    val name: String = "",
    val default: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class EbayFulfillmentPolicyDto(
    val fulfillmentPolicyId: String = "",
    val name: String = "",
    val description: String? = null,
    val categoryTypes: List<EbayPolicyCategoryTypeDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class EbayFulfillmentPoliciesResponse(
    val fulfillmentPolicies: List<EbayFulfillmentPolicyDto> = emptyList(),
    val total: Int = 0,
)

@JsonClass(generateAdapter = true)
data class EbayPaymentPolicyDto(
    val paymentPolicyId: String = "",
    val name: String = "",
    val description: String? = null,
    val categoryTypes: List<EbayPolicyCategoryTypeDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class EbayPaymentPoliciesResponse(
    val paymentPolicies: List<EbayPaymentPolicyDto> = emptyList(),
    val total: Int = 0,
)

@JsonClass(generateAdapter = true)
data class EbayReturnPolicyDto(
    val returnPolicyId: String = "",
    val name: String = "",
    val description: String? = null,
    val categoryTypes: List<EbayPolicyCategoryTypeDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class EbayReturnPoliciesResponse(
    val returnPolicies: List<EbayReturnPolicyDto> = emptyList(),
    val total: Int = 0,
)

@JsonClass(generateAdapter = true)
data class EbayLocationAddressDto(
    val addressLine1: String? = null,
    val city: String? = null,
    val stateOrProvince: String? = null,
    val postalCode: String? = null,
    val country: String? = null,
)

@JsonClass(generateAdapter = true)
data class EbayLocationDetailsDto(
    val address: EbayLocationAddressDto? = null,
)

@JsonClass(generateAdapter = true)
data class EbayInventoryLocationDto(
    val merchantLocationKey: String = "",
    val name: String? = null,
    val merchantLocationStatus: String? = null,
    val locationTypes: List<String> = emptyList(),
    val location: EbayLocationDetailsDto? = null,
)

@JsonClass(generateAdapter = true)
data class EbayInventoryLocationsResponse(
    val locations: List<EbayInventoryLocationDto> = emptyList(),
    val total: Int = 0,
)

@JsonClass(generateAdapter = true)
data class EbayCreateInventoryLocationRequest(
    val name: String? = null,
    val merchantLocationStatus: String = "ENABLED",
    val locationTypes: List<String> = listOf("STORE"),
    val location: EbayLocationDetailsDto,
)

interface EbayApiService {
    @GET("buy/browse/v1/item_summary/search")
    suspend fun searchRecentListings(
        @Header("Authorization") bearerAuth: String,
        @Query("q") query: String,
        @Query("limit") limit: Int = 10,
        @Query("sort") sort: String = "newlyListed",
        @Query("filter") filter: String = "buyingOptions:{FIXED_PRICE|AUCTION}",
    ): EbaySearchResponse

    @GET("buy/marketplace_insights/v1_beta/item_sales/search")
    suspend fun searchSoldListings(
        @Header("Authorization") bearerAuth: String,
        @Query("q") query: String,
        @Query("limit") limit: Int = 10,
        @Query("sort") sort: String = "-lastSoldDate",
    ): EbaySalesSearchResponse

    @PUT("sell/inventory/v1/inventory_item/{sku}")
    suspend fun createOrReplaceInventoryItem(
        @Header("Authorization") bearerAuth: String,
        @Header("Content-Language") contentLanguage: String = "en-US",
        @Path("sku") sku: String,
        @Body body: EbayInventoryItemRequest,
    ): Response<Unit>

    @POST("sell/inventory/v1/offer")
    suspend fun createOffer(
        @Header("Authorization") bearerAuth: String,
        @Header("Content-Language") contentLanguage: String = "en-US",
        @Body body: EbayCreateOfferRequest,
    ): EbayCreateOfferResponse

    @POST("sell/inventory/v1/offer/{offerId}/publish")
    suspend fun publishOffer(
        @Header("Authorization") bearerAuth: String,
        @Path("offerId") offerId: String,
    ): EbayPublishOfferResponse

    @GET("sell/account/v1/fulfillment_policy")
    suspend fun getFulfillmentPolicies(
        @Header("Authorization") bearerAuth: String,
        @Query("marketplace_id") marketplaceId: String = "EBAY_US",
    ): EbayFulfillmentPoliciesResponse

    @GET("sell/account/v1/payment_policy")
    suspend fun getPaymentPolicies(
        @Header("Authorization") bearerAuth: String,
        @Query("marketplace_id") marketplaceId: String = "EBAY_US",
    ): EbayPaymentPoliciesResponse

    @GET("sell/account/v1/return_policy")
    suspend fun getReturnPolicies(
        @Header("Authorization") bearerAuth: String,
        @Query("marketplace_id") marketplaceId: String = "EBAY_US",
    ): EbayReturnPoliciesResponse

    @GET("sell/inventory/v1/location")
    suspend fun getInventoryLocations(
        @Header("Authorization") bearerAuth: String,
        @Query("limit") limit: Int = 50,
    ): EbayInventoryLocationsResponse

    @POST("sell/inventory/v1/location/{merchantLocationKey}")
    suspend fun createInventoryLocation(
        @Header("Authorization") bearerAuth: String,
        @Path("merchantLocationKey") merchantLocationKey: String,
        @Body body: EbayCreateInventoryLocationRequest,
    ): Response<Unit>
}

// --- TCGPlayer Partner & Store Inventory API DTOs & Service ---
@JsonClass(generateAdapter = true)
data class TcgCatalogSearchResponse(
    val results: List<Long> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TcgPricingResponse(
    val results: List<TcgProductPriceDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TcgProductPriceDto(
    val productId: Long = 0L,
    val marketPrice: Double? = null,
    val midPrice: Double? = null,
    val lowPrice: Double? = null,
    val highPrice: Double? = null,
    val directLowPrice: Double? = null,
)

@JsonClass(generateAdapter = true)
data class TcgSkusResponse(
    val results: List<TcgSkuDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TcgSkuDto(
    val skuId: Long = 0L,
    val productId: Long = 0L,
    val conditionId: Int = 0,
    val languageId: Int = 0,
    val printingId: Int = 0,
)

@JsonClass(generateAdapter = true)
data class TcgStoreInfoResponse(
    val results: List<TcgStoreDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TcgStoreDto(
    val storeKey: String = "",
    val name: String = "",
)

@JsonClass(generateAdapter = true)
data class TcgSkuInventoryUpdateRequest(
    val price: Double,
    val quantity: Int,
    val channelId: Int = 0,
)

@JsonClass(generateAdapter = true)
data class TcgSkuInventoryResponse(
    val success: Boolean = false,
    val results: List<TcgSkuInventoryResultDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class TcgSkuInventoryResultDto(
    val skuId: Long = 0L,
    val quantity: Int = 0,
    val price: Double = 0.0,
)

interface TcgPlayerApiService {
    @POST("catalog/categories/{categoryId}/search")
    suspend fun searchProducts(
        @Header("Authorization") bearerAuth: String,
        @Path("categoryId") categoryId: Int,
        @Body queryBody: Map<String, @JvmSuppressWildcards Any>,
    ): TcgCatalogSearchResponse

    @GET("pricing/product/{productIds}")
    suspend fun getProductPricing(
        @Header("Authorization") bearerAuth: String,
        @Path("productIds") productIds: String,
    ): TcgPricingResponse

    @GET("catalog/products/{productId}/skus")
    suspend fun getProductSkus(
        @Header("Authorization") bearerAuth: String,
        @Path("productId") productId: Long,
    ): TcgSkusResponse

    @GET("stores/self")
    suspend fun getOwnStore(
        @Header("Authorization") bearerAuth: String,
    ): TcgStoreInfoResponse

    @PUT("stores/{storeKey}/inventory/skus/{skuId}")
    suspend fun updateStoreSkuInventory(
        @Header("Authorization") bearerAuth: String,
        @Path("storeKey") storeKey: String,
        @Path("skuId") skuId: Long,
        @Body body: TcgSkuInventoryUpdateRequest,
    ): TcgSkuInventoryResponse
}

// --- Mercari Direct Listing API DTOs & Service ---
@JsonClass(generateAdapter = true)
data class MercariCreateListingRequest(
    val name: String,
    val description: String,
    val price: Int,
    @Json(name = "condition_id") val conditionId: Int,
    @Json(name = "category_id") val categoryId: Int,
    @Json(name = "shipping_payer_id") val shippingPayerId: Int = 2,
    val sku: String,
    val quantity: Int = 1,
    val tags: List<String> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class MercariCreateListingResponse(
    val id: String = "",
    @Json(name = "item_id") val itemId: String? = null,
    val url: String? = null,
    val status: String? = null,
)

interface MercariApiService {
    @POST("v1/items")
    suspend fun createListing(
        @Header("Authorization") bearerAuth: String,
        @Body body: MercariCreateListingRequest,
    ): MercariCreateListingResponse
}

// --- Facebook Marketplace / Meta Commerce Catalog Graph API DTOs & Service ---
@JsonClass(generateAdapter = true)
data class FacebookCatalogProductRequest(
    @Json(name = "retailer_id") val retailerId: String,
    val name: String,
    val description: String,
    val availability: String = "in stock",
    val condition: String,
    val price: Int,
    val currency: String = "USD",
    val brand: String,
    val category: String,
    val url: String,
)

@JsonClass(generateAdapter = true)
data class FacebookCatalogProductResponse(
    val id: String = "",
)

interface FacebookMarketplaceApiService {
    @POST("{catalogId}/products")
    suspend fun createCatalogProduct(
        @Path("catalogId") catalogId: String,
        @Header("Authorization") bearerAuth: String,
        @Body body: FacebookCatalogProductRequest,
    ): FacebookCatalogProductResponse
}

object MarketplaceRetrofitFactory {
    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    // Enables JsonReader.setLenient(true) via Moshi's lenient adapter mode for all marketplace APIs.
    internal val moshiConverterFactory: MoshiConverterFactory by lazy {
        MoshiConverterFactory.create(moshi).asLenient()
    }

    private val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            level = HttpLoggingInterceptor.Level.BASIC
                        }
                    )
                }
            }
            .build()
    }

    val shopifyService: ShopifyApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://shopify.dev/")
            .client(okHttp)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(ShopifyApiService::class.java)
    }

    val ebayService: EbayApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.ebay.com/")
            .client(okHttp)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(EbayApiService::class.java)
    }

    val tcgPlayerService: TcgPlayerApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.tcgplayer.com/")
            .client(okHttp)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(TcgPlayerApiService::class.java)
    }

    val mercariService: MercariApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.mercari.com/")
            .client(okHttp)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(MercariApiService::class.java)
    }

    val facebookMarketplaceService: FacebookMarketplaceApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://graph.facebook.com/v21.0/")
            .client(okHttp)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(FacebookMarketplaceApiService::class.java)
    }
}
