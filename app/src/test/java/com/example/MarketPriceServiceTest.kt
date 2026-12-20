package com.example

import com.example.model.CardCategory
import com.example.model.buildStandardDescription
import com.example.network.MarketPriceService
import org.junit.Assert.assertEquals
import org.junit.Test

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
}
