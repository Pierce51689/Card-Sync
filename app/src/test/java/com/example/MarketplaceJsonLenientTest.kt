package com.example

import com.example.network.FacebookCatalogProductRequest
import com.example.network.FacebookMarketplaceApiService
import com.example.network.MarketplaceRetrofitFactory
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit

class MarketplaceJsonLenientTest {

    private fun buildService(
        body: String,
        factory: retrofit2.Converter.Factory,
    ): FacebookMarketplaceApiService {
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        return Retrofit.Builder()
            .baseUrl("https://graph.facebook.com/v21.0/")
            .client(fakeClient)
            .addConverterFactory(factory)
            .build()
            .create(FacebookMarketplaceApiService::class.java)
    }

    private fun sampleRequest() = FacebookCatalogProductRequest(
        retailerId = "r1",
        name = "Pikachu",
        description = "Card",
        condition = "used",
        price = 1000,
        brand = "Pokemon",
        category = "Trading Cards",
        url = "https://example.com",
    )

    @Test
    fun moshiConverterFactory_acceptsLenientJsonViaSetLenient() = runTest {
        // Comment, unquoted key, and single-quoted string — rejected unless JsonReader.setLenient(true).
        val lenientBody = "/* comment */ { id: 'fb_12345' }"
        val service = buildService(lenientBody, MarketplaceRetrofitFactory.moshiConverterFactory)
        val response = service.createCatalogProduct("cat_1", "Bearer test", sampleRequest())
        assertEquals("fb_12345", response.id)
    }

    @Test(expected = com.squareup.moshi.JsonEncodingException::class)
    fun strictMoshiConverterFactory_rejectsSameLenientJson() = runTest {
        val strictMoshi = com.squareup.moshi.Moshi.Builder()
            .addLast(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
            .build()
        val strictFactory = retrofit2.converter.moshi.MoshiConverterFactory.create(strictMoshi)
        val service = buildService("/* comment */ { id: 'fb_12345' }", strictFactory)
        service.createCatalogProduct("cat_1", "Bearer test", sampleRequest())
    }
}
