package com.example

import com.example.network.UrlInventorySyncService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlInventorySyncServiceTest {

    @Test
    fun `accepts public https and http URLs`() {
        val https = UrlInventorySyncService.validatePublicHttpUrl("https://example.com/cards")
        assertTrue(https.isSuccess)
        assertEquals("https://example.com/cards", https.getOrThrow())

        val http = UrlInventorySyncService.validatePublicHttpUrl("http://shop.cards.example/list?p=1")
        assertTrue(http.isSuccess)
    }

    @Test
    fun `rejects non-http schemes, embedded credentials, and private or local addresses`() {
        val blocked = listOf(
            "file:///etc/passwd",
            "javascript:alert(1)",
            "data:text/csv,a,b",
            "ftp://example.com/sheet.csv",
            "https://user:pass@example.com/private",
            "http://localhost/admin",
            "http://sub.localhost/test",
            "http://printer.local/status",
            "http://service.internal/data",
            "http://127.0.0.1/secret",
            "http://169.254.169.254/latest/meta-data",
            "http://10.0.0.1/internal",
            "http://172.16.5.10/internal",
            "http://192.168.1.1/router",
            "http://100.64.0.1/cgnat",
            "http://[::1]/loopback",
            "http://[fc00::1]/ula",
            "http://0.0.0.0/",
            "short",
        )
        for (url in blocked) {
            assertTrue(
                "Expected URL to be rejected: $url",
                UrlInventorySyncService.validatePublicHttpUrl(url).isFailure,
            )
        }
    }

    @Test
    fun `normalizes Google Sheets edit links to CSV export URLs`() {
        val editUrl = "https://docs.google.com/spreadsheets/d/1AbC_xYz-98765/edit#gid=4242"
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1AbC_xYz-98765/export?format=csv&gid=4242",
            UrlInventorySyncService.normalizeGoogleSheetsCsvUrl(editUrl),
        )

        val defaultGid = "https://docs.google.com/spreadsheets/d/1AbC_xYz-98765/view?usp=sharing"
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1AbC_xYz-98765/export?format=csv&gid=0",
            UrlInventorySyncService.normalizeGoogleSheetsCsvUrl(defaultGid),
        )

        val published = "https://docs.google.com/spreadsheets/d/e/2PACX-1vTest/pub?output=csv"
        assertEquals(published, UrlInventorySyncService.normalizeGoogleSheetsCsvUrl(published))

        assertNull(UrlInventorySyncService.normalizeGoogleSheetsCsvUrl("https://www.ebay.com/itm/123"))
    }

    @Test
    fun `detects marketplace platform hints`() {
        assertEquals("Google Sheets", UrlInventorySyncService.detectPlatformHint("https://docs.google.com/spreadsheets/d/123/edit"))
        assertEquals("eBay", UrlInventorySyncService.detectPlatformHint("https://www.ebay.com/usr/test"))
        assertEquals("TCGPlayer", UrlInventorySyncService.detectPlatformHint("https://www.tcgplayer.com/product/42"))
        assertEquals("Shopify", UrlInventorySyncService.detectPlatformHint("https://mystore.myshopify.com/collections/all"))
        assertEquals("Mercari", UrlInventorySyncService.detectPlatformHint("https://www.mercari.com/us/item/m1/"))
        assertEquals("FB Marketplace", UrlInventorySyncService.detectPlatformHint("https://www.facebook.com/marketplace/item/9/"))
    }
}
