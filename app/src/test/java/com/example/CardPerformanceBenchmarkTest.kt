package com.example

import com.example.model.CardCategory
import com.example.model.CardCondition
import com.example.model.TradingCard
import com.example.network.MarketPriceService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime

class CardPerformanceBenchmarkTest {

    @Test
    fun `benchmark large inventory valuation and spreadsheet filtering`() {
        val service = MarketPriceService()
        val ebaySample = listOf(4200L, 4500L, 4100L, 4400L, 4300L)
        val tcgSample = listOf(3999L, 4150L, 4050L, 4250L, 4175L)

        // Warm-up JIT
        repeat(500) {
            service.computeMedianValuation(ebaySample, tcgSample, CardCategory.TCG)
        }

        // 1. Benchmark 10,000 5+5 median valuations
        var checksum = 0L
        val valuationNanos = measureNanoTime {
            repeat(10_000) { idx ->
                val res = service.computeMedianValuation(
                    ebaySalesCents = ebaySample.map { it + (idx % 7) * 10L },
                    tcgPlayerSalesCents = tcgSample,
                    category = CardCategory.TCG,
                )
                checksum += res.medianPriceCents
            }
        }
        assertTrue(checksum > 0L)

        // 2. Build 10,000-card inventory dataset
        val dataset = List(10_000) { idx ->
            TradingCard(
                id = "card_$idx",
                userId = "bench_user",
                title = if (idx % 5 == 0) "Pikachu $idx/64" else "Charizard Holo #$idx",
                characterOrPlayer = if (idx % 5 == 0) "Pikachu" else "Charizard",
                cardSet = if (idx % 2 == 0) "Jungle" else "Base Set",
                releaseYear = 1999L,
                condition = CardCondition.MINT.label,
                category = CardCategory.TCG.label,
                sportOrGame = "Pokemon",
                formattedDescription = "Pikachu 1999 Jungle edition in Mint condition",
                tags = listOf("pokemon", "wotc", if (idx % 2 == 0) "jungle" else "base", "mint"),
                sku = "PKM-1999-$idx",
                quantity = 1L,
                medianPriceCents = 4200L + (idx % 500) * 10L,
                previousMedianCents = 4000L,
                listedPriceCents = 4500L,
                listedPlatforms = listOf("SHOPIFY", "EBAY", "TCGPLAYER"),
            )
        }

        // 3. Benchmark filtering + sorting 10,000 cards by tag + search + growth sort
        var filteredCount = 0
        val filterSortNanos = measureNanoTime {
            val query = "pikachu"
            val result = dataset.asSequence()
                .filter { card ->
                    card.category == CardCategory.TCG.label &&
                        "jungle" in card.tags &&
                        (card.title.lowercase().contains(query) ||
                            card.tags.any { it.contains(query) })
                }
                .sortedByDescending { it.dailyChangePercent() }
                .toList()
            filteredCount = result.size
        }
        assertEquals(1000, filteredCount)

        val valuationMs = valuationNanos / 1_000_000.0
        val filterSortMs = filterSortNanos / 1_000_000.0
        println(
            "BENCHMARK_RESULT: 10000_valuations_ms=${"%.2f".format(valuationMs)}, " +
                "10000_card_filter_sort_ms=${"%.2f".format(filterSortMs)}, matched=$filteredCount"
        )

        assertTrue("Expected < 2000ms for 10k valuations, took $valuationMs ms", valuationMs < 2000.0)
        assertTrue("Expected < 2000ms for 10k filter/sort, took $filterSortMs ms", filterSortMs < 2000.0)
    }
}
