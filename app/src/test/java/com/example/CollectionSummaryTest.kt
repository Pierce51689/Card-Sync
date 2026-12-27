package com.example

import com.example.model.TradingCard
import com.example.ui.screens.CollectionSummary
import com.example.ui.screens.displayUnitPriceCents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSummaryTest {

    @Test
    fun compute_aggregatesListedAndMedianPricesWithQuantities() {
        val cards = listOf(
            TradingCard(
                id = "1",
                title = "Pikachu 1999 Jungle",
                listedPriceCents = 2500L,
                medianPriceCents = 2000L,
                costBasisCents = 1000L,
                quantity = 2L,
            ),
            TradingCard(
                id = "2",
                title = "Charizard Base",
                listedPriceCents = 0L,
                medianPriceCents = 15000L,
                costBasisCents = 10000L,
                quantity = 1L,
            ),
        )

        val summary = CollectionSummary.compute(cards)
        assertEquals(20000L, summary.totalValueCents) // (2500 * 2) + (15000 * 1)
        assertEquals(12000L, summary.totalCostBasisCents) // (1000 * 2) + (10000 * 1)
        assertEquals(8000L, summary.netGainCents)
        assertTrue(summary.hasCostBasis)
        assertEquals(3L, summary.totalCardCount)
        assertEquals(2, summary.uniqueCount)
        assertEquals(6666L, summary.averageValueCents)
        assertEquals(2500L, cards[0].displayUnitPriceCents())
        assertEquals(15000L, cards[1].displayUnitPriceCents())
    }

    @Test
    fun compute_handlesEmptyCollectionSafely() {
        val summary = CollectionSummary.compute(emptyList())
        assertEquals(0L, summary.totalValueCents)
        assertEquals(0L, summary.totalCardCount)
        assertEquals(0, summary.uniqueCount)
        assertEquals(0L, summary.averageValueCents)
        assertFalse(summary.hasCostBasis)
    }
}
